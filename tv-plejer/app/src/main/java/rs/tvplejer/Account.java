package rs.tvplejer;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Prijava na Google nalog (zvanični OAuth "uređaj" način) i čitanje
 * pretplata i snimaka koji vam se sviđaju preko zvaničnog YouTube Data API-ja.
 */
public final class Account {
    // "youtube" (a ne samo čitanje) da bi moglo i pretplaćivanje na kanale
    private static final String SCOPE = "https://www.googleapis.com/auth/youtube";
    private static final String PREFS = "nalog";

    // Stanje prijave koja je u toku (kod koji korisnik upisuje na telefonu)
    private static volatile String pendingUserCode, pendingUrl, pendingDeviceCode;
    private static volatile long pendingUntil;
    private static volatile String accessToken;
    private static volatile long accessTokenUntil;

    /** Ključevi iz GitHub "Secrets", bez slučajnih razmaka i novih redova. */
    private static String cid() { return BuildConfig.GOOGLE_CLIENT_ID.trim(); }
    private static String csec() { return BuildConfig.GOOGLE_CLIENT_SECRET.trim(); }

    /** Za proveru: početak i kraj Client ID-ja (Client ID nije tajna). */
    public static String clientIdHint() {
        String id = cid();
        if (id.length() < 20) return id + " (dužina " + id.length() + ")";
        return id.substring(0, 15) + "…" + id.substring(id.length() - 30) + " (dužina " + id.length() + ")";
    }

    public static boolean configured() {
        return !cid().isEmpty() && !csec().isEmpty();
    }

    public static boolean loggedIn(Context c) {
        return prefs(c).getString("refresh", null) != null;
    }

    public static String userName(Context c) {
        return prefs(c).getString("name", "");
    }

    public static void logout(Context c) {
        prefs(c).edit().clear().apply();
        accessToken = null;
        feedCache = null;
    }

    // ---------- Prijava ----------

    /** Počinje prijavu; vraća {user_code, verification_url}. */
    public static synchronized JSONObject start() throws Exception {
        if (!configured()) throw new Exception("Prijava nije podešena (nema Google ključeva).");
        if (pendingUserCode != null && System.currentTimeMillis() < pendingUntil) {
            return pendingJson();
        }
        JSONObject r = post("https://oauth2.googleapis.com/device/code",
                "client_id=" + enc(cid()) + "&scope=" + enc(SCOPE));
        pendingDeviceCode = r.getString("device_code");
        pendingUserCode = r.getString("user_code");
        pendingUrl = r.optString("verification_url", "https://www.google.com/device");
        pendingUntil = System.currentTimeMillis() + r.optLong("expires_in", 1800) * 1000;
        return pendingJson();
    }

    private static JSONObject pendingJson() throws Exception {
        JSONObject o = new JSONObject();
        o.put("user_code", pendingUserCode);
        o.put("verification_url", pendingUrl);
        return o;
    }

    /**
     * Proverava da li je korisnik odobrio pristup na telefonu.
     * Vraća "ok", "pending" ili "none".
     */
    public static synchronized String poll(Context c) {
        if (loggedIn(c)) return "ok";
        if (pendingDeviceCode == null || System.currentTimeMillis() > pendingUntil) return "none";
        try {
            JSONObject r = post("https://oauth2.googleapis.com/token",
                    "client_id=" + enc(cid())
                            + "&client_secret=" + enc(csec())
                            + "&device_code=" + enc(pendingDeviceCode)
                            + "&grant_type=" + enc("urn:ietf:params:oauth:grant-type:device_code"));
            if (r.has("access_token")) {
                accessToken = r.getString("access_token");
                accessTokenUntil = System.currentTimeMillis() + (r.optLong("expires_in", 3600) - 60) * 1000;
                prefs(c).edit().putString("refresh", r.optString("refresh_token", null)).apply();
                pendingDeviceCode = null;
                pendingUserCode = null;
                saveChannelName(c);
                return "ok";
            }
        } catch (Exception ignored) {
            // "authorization_pending" dolazi kao greška 428: korisnik još nije odobrio
        }
        return "pending";
    }

    private static void saveChannelName(Context c) {
        try {
            JSONObject r = api(c, "channels?part=snippet&mine=true");
            JSONArray items = r.optJSONArray("items");
            if (items != null && items.length() > 0) {
                String name = items.getJSONObject(0).getJSONObject("snippet").optString("title", "");
                prefs(c).edit().putString("name", name).apply();
            }
        } catch (Exception ignored) { }
    }

    // ---------- Podaci ----------

    /** Snimci koji vam se sviđaju. */
    public static List<Yt.Item> liked(Context c) throws Exception {
        JSONObject r = api(c, "videos?part=snippet,contentDetails&myRating=like&maxResults=50");
        return toItems(r.optJSONArray("items"), false);
    }

    private static List<Yt.Item> feedCache;
    private static long feedCacheAt;

    /** Najnoviji snimci sa kanala na koje ste pretplaćeni (pamti se 10 minuta). */
    private static final Object FEED_LOCK = new Object();

    public static List<Yt.Item> subscriptionsFeed(Context c) throws Exception {
        synchronized (FEED_LOCK) {
            if (feedCache != null && System.currentTimeMillis() - feedCacheAt < 10 * 60 * 1000) return feedCache;
            List<Yt.Item> fresh = loadSubscriptionsFeed(c);
            if (!fresh.isEmpty()) { // prazan spisak ne pamtimo
                feedCache = fresh;
                feedCacheAt = System.currentTimeMillis();
            }
            return fresh;
        }
    }

    private static List<Yt.Item> loadSubscriptionsFeed(Context c) throws Exception {
        List<String> channels = new ArrayList<>();
        String page = "";
        for (int i = 0; i < 4; i++) { // do 200 kanala
            JSONObject r = api(c, "subscriptions?part=snippet&mine=true&maxResults=50" + page);
            JSONArray items = r.optJSONArray("items");
            if (items != null) {
                for (int k = 0; k < items.length(); k++) {
                    channels.add(items.getJSONObject(k).getJSONObject("snippet")
                            .getJSONObject("resourceId").getString("channelId"));
                }
            }
            String next = r.optString("nextPageToken", "");
            if (next.isEmpty()) break;
            page = "&pageToken=" + enc(next);
        }

        // Kanale pitamo po 6 odjednom, da bude brže na starom box-u
        token(c); // dozvolu uzimamo unapred, jednom
        final Exception[] firstError = new Exception[1];
        final List<String[]> rows = Collections.synchronizedList(new ArrayList<>()); // {publishedAt, title, channel, videoId, channelId}
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(6);
        for (final String ch : channels) {
            if (!ch.startsWith("UC")) continue;
            final String uploads = "UU" + ch.substring(2);
            pool.execute(() -> {
                try {
                    JSONObject r = api(c, "playlistItems?part=snippet&maxResults=3&playlistId=" + enc(uploads));
                    JSONArray items = r.optJSONArray("items");
                    if (items == null) return;
                    for (int k = 0; k < items.length(); k++) {
                        JSONObject sn = items.getJSONObject(k).getJSONObject("snippet");
                        rows.add(new String[]{
                                sn.optString("publishedAt", ""),
                                sn.optString("title", ""),
                                sn.optString("channelTitle", ""),
                                sn.getJSONObject("resourceId").optString("videoId", ""),
                                sn.optString("channelId", ch)});
                    }
                } catch (Exception e) {
                    synchronized (firstError) { if (firstError[0] == null) firstError[0] = e; }
                }
            });
        }
        pool.shutdown();
        pool.awaitTermination(90, java.util.concurrent.TimeUnit.SECONDS);
        if (rows.isEmpty() && firstError[0] != null) throw firstError[0];

        Collections.sort(rows, (a, b) -> b[0].compareTo(a[0]));

        List<Yt.Item> out = new ArrayList<>();
        for (String[] row : rows) {
            if (row[3].isEmpty()) continue;
            Yt.Item it = new Yt.Item();
            it.title = row[1];
            it.channel = row[2];
            it.url = "https://www.youtube.com/watch?v=" + row[3];
            it.duration = row[0].length() >= 10 ? row[0].substring(0, 10) : "";
            it.channelUrl = "https://www.youtube.com/channel/" + row[4];
            out.add(it);
            if (out.size() >= 60) break;
        }
        return out;
    }

    /** Kanal na koji ste pretplaćeni. */
    public static final class Channel {
        public String id, title, thumb;
        public boolean fresh; // ima nov snimak
        public String url() { return "https://www.youtube.com/channel/" + id; }
    }

    /** Svi kanali koje pratite: prvo oni sa novim snimkom, pa ostali po abecedi. */
    public static List<Channel> channels(Context c) throws Exception {
        List<Channel> out = new ArrayList<>();
        String page = "";
        for (int i = 0; i < 20; i++) { // do 1000 kanala
            JSONObject r = api(c, "subscriptions?part=snippet,contentDetails&mine=true&order=alphabetical&maxResults=50" + page);
            JSONArray items = r.optJSONArray("items");
            if (items != null) {
                for (int k = 0; k < items.length(); k++) {
                    JSONObject o = items.getJSONObject(k);
                    JSONObject sn = o.getJSONObject("snippet");
                    Channel ch = new Channel();
                    ch.id = sn.getJSONObject("resourceId").optString("channelId", "");
                    ch.title = sn.optString("title", "");
                    JSONObject th = sn.optJSONObject("thumbnails");
                    if (th != null) {
                        JSONObject t = th.optJSONObject("medium");
                        if (t == null) t = th.optJSONObject("default");
                        if (t != null) ch.thumb = t.optString("url", null);
                    }
                    JSONObject cd = o.optJSONObject("contentDetails");
                    ch.fresh = cd != null && cd.optInt("newItemCount", 0) > 0;
                    if (!ch.id.isEmpty()) out.add(ch);
                }
            }
            String next = r.optString("nextPageToken", "");
            if (next.isEmpty()) break;
            page = "&pageToken=" + enc(next);
        }
        // Ako su pretplate već učitane: kanal sa snimkom iz poslednja 2 dana je "nov"
        List<Yt.Item> feed = feedCache;
        if (feed != null) {
            String limit = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT)
                    .format(new java.util.Date(System.currentTimeMillis() - 2L * 24 * 3600 * 1000));
            java.util.Set<String> recent = new java.util.HashSet<>();
            for (Yt.Item it : feed) {
                if (it.channelUrl != null && it.duration != null && it.duration.compareTo(limit) >= 0) {
                    recent.add(it.channelUrl);
                }
            }
            for (Channel ch : out) if (recent.contains(ch.url())) ch.fresh = true;
        }
        List<Channel> sorted = new ArrayList<>();
        for (Channel ch : out) if (ch.fresh) sorted.add(ch);
        for (Channel ch : out) if (!ch.fresh) sorted.add(ch);
        return sorted;
    }

    private static List<Yt.Item> toItems(JSONArray items, boolean fromPlaylist) throws Exception {
        List<Yt.Item> out = new ArrayList<>();
        if (items == null) return out;
        for (int i = 0; i < items.length(); i++) {
            JSONObject v = items.getJSONObject(i);
            JSONObject sn = v.getJSONObject("snippet");
            Yt.Item it = new Yt.Item();
            it.title = sn.optString("title", "");
            it.channel = sn.optString("channelTitle", "");
            it.url = "https://www.youtube.com/watch?v=" + v.optString("id", "");
            it.duration = "";
            String chId = sn.optString("channelId", "");
            if (!chId.isEmpty()) it.channelUrl = "https://www.youtube.com/channel/" + chId;
            out.add(it);
        }
        return out;
    }

    // ---------- Mreža ----------

    static JSONObject api(Context c, String pathAndQuery) throws Exception {
        String token = token(c);
        HttpURLConnection con = (HttpURLConnection)
                new URL("https://www.googleapis.com/youtube/v3/" + pathAndQuery).openConnection();
        con.setConnectTimeout(15000);
        con.setReadTimeout(20000);
        con.setRequestProperty("Authorization", "Bearer " + token);
        return read(con);
    }

    // ---------- Pretplate ----------

    static final String NEED_RELOGIN = "Za pretplate treba nova dozvola: odjavite se i prijavite ponovo.";

    /** Id pretplate ako ste pretplaćeni na kanal, inače null. */
    static String subscriptionId(Context c, String channelId) throws Exception {
        JSONObject r = api(c, "subscriptions?part=id&mine=true&forChannelId=" + enc(channelId));
        JSONArray a = r.optJSONArray("items");
        return a != null && a.length() > 0 ? a.getJSONObject(0).optString("id", null) : null;
    }

    static void subscribe(Context c, String channelId) throws Exception {
        String body = "{\"snippet\":{\"resourceId\":{\"kind\":\"youtube#channel\",\"channelId\":\""
                + channelId.replace("\"", "") + "\"}}}";
        try {
            send(c, "POST", "subscriptions?part=snippet", body);
        } catch (Exception e) {
            if (String.valueOf(e.getMessage()).contains("subscriptionDuplicate")) return; // već pretplaćeni
            throw e;
        }
        feedCache = null;
    }

    static void unsubscribe(Context c, String subscriptionId) throws Exception {
        send(c, "DELETE", "subscriptions?id=" + enc(subscriptionId), null);
        feedCache = null;
    }

    private static JSONObject send(Context c, String method, String path, String json) throws Exception {
        HttpURLConnection con = (HttpURLConnection)
                new URL("https://www.googleapis.com/youtube/v3/" + path).openConnection();
        con.setConnectTimeout(15000);
        con.setReadTimeout(20000);
        con.setRequestMethod(method);
        con.setRequestProperty("Authorization", "Bearer " + token(c));
        if (json != null) {
            con.setDoOutput(true);
            con.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            java.io.OutputStream os = con.getOutputStream();
            os.write(json.getBytes("UTF-8"));
            os.close();
        }
        if (con.getResponseCode() == 204) { con.disconnect(); return new JSONObject(); }
        try {
            return read(con);
        } catch (Exception e) {
            String m = String.valueOf(e.getMessage());
            if (m.contains("insufficientPermissions") || m.contains("ACCESS_TOKEN_SCOPE_INSUFFICIENT")) {
                throw new Exception(NEED_RELOGIN);
            }
            throw e;
        }
    }

    private static synchronized String token(Context c) throws Exception {
        if (accessToken != null && System.currentTimeMillis() < accessTokenUntil) return accessToken;
        String refresh = prefs(c).getString("refresh", null);
        if (refresh == null) throw new Exception("Niste prijavljeni.");
        JSONObject r = post("https://oauth2.googleapis.com/token",
                "client_id=" + enc(cid())
                        + "&client_secret=" + enc(csec())
                        + "&refresh_token=" + enc(refresh)
                        + "&grant_type=refresh_token");
        accessToken = r.getString("access_token");
        accessTokenUntil = System.currentTimeMillis() + (r.optLong("expires_in", 3600) - 60) * 1000;
        return accessToken;
    }

    private static JSONObject post(String url, String form) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setConnectTimeout(15000);
        con.setReadTimeout(20000);
        con.setRequestMethod("POST");
        con.setDoOutput(true);
        con.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        OutputStream os = con.getOutputStream();
        os.write(form.getBytes("UTF-8"));
        os.close();
        return read(con);
    }

    private static JSONObject read(HttpURLConnection con) throws Exception {
        int code = con.getResponseCode();
        InputStream in = code >= 400 ? con.getErrorStream() : con.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        if (in != null) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
            in.close();
        }
        con.disconnect();
        String body = bos.toString("UTF-8");
        if (code >= 400) {
            String hint = body.contains("invalid_client") ? "\nClient ID u aplikaciji: " + clientIdHint() : "";
            throw new Exception("Google greška " + code + ": " + body + hint);
        }
        return new JSONObject(body);
    }

    static String enc(String s) throws Exception { return URLEncoder.encode(s, "UTF-8"); }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private Account() {}
}
