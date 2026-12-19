package rs.tvplejer;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Stranica kanala preko vašeg Google naloga (YouTube Data API),
 * da aplikacija manje traži od YouTube-a anonimno.
 */
final class ChannelApi {
    static final class Info {
        String name, avatar;
        long subs = -1;
    }

    static final class Page {
        final List<Yt.Item> items = new ArrayList<>();
        String next;
    }

    static final int TAB_VIDEOS = 0, TAB_LIVE = 1, TAB_SHORTS = 2;

    /** "https://www.youtube.com/channel/UCxxxx" → "UCxxxx" (ili null). */
    static String channelId(String url) {
        if (url == null) return null;
        int i = url.indexOf("/channel/");
        if (i < 0) return null;
        String s = url.substring(i + 9);
        int end = 0;
        while (end < s.length() && (Character.isLetterOrDigit(s.charAt(end)) || s.charAt(end) == '-' || s.charAt(end) == '_')) end++;
        s = s.substring(0, end);
        return s.startsWith("UC") && s.length() > 10 ? s : null;
    }

    /** Lista snimaka kanala: UULF = obični, UULV = uživo, UUSH = kratki, UU = svi. */
    static String playlist(String channelId, int tab, boolean all) {
        String rest = channelId.substring(2);
        if (all) return "UU" + rest;
        return (tab == TAB_LIVE ? "UULV" : tab == TAB_SHORTS ? "UUSH" : "UULF") + rest;
    }

    static Info info(Context c, String channelId) throws Exception {
        JSONObject r = Account.api(c, "channels?part=snippet,statistics&id=" + channelId);
        JSONArray a = r.optJSONArray("items");
        if (a == null || a.length() == 0) throw new Exception("Kanal nije pronađen.");
        JSONObject o = a.getJSONObject(0);
        JSONObject sn = o.getJSONObject("snippet");
        Info info = new Info();
        info.name = sn.optString("title", "");
        JSONObject th = sn.optJSONObject("thumbnails");
        if (th != null) {
            JSONObject t = th.optJSONObject("medium");
            if (t == null) t = th.optJSONObject("default");
            if (t != null) info.avatar = t.optString("url", null);
        }
        JSONObject st = o.optJSONObject("statistics");
        if (st != null && !st.optBoolean("hiddenSubscriberCount", false)) {
            try { info.subs = Long.parseLong(st.optString("subscriberCount", "-1")); } catch (Exception ignored) { }
        }
        return info;
    }

    /** Jedna grupa od 30 snimaka; next je oznaka za sledeću grupu (ili null). */
    static Page videos(Context c, String playlistId, String pageToken) throws Exception {
        JSONObject r = Account.api(c, "playlistItems?part=contentDetails&maxResults=30&playlistId=" + playlistId
                + (pageToken != null ? "&pageToken=" + Account.enc(pageToken) : ""));
        Page page = new Page();
        String next = r.optString("nextPageToken", "");
        page.next = next.isEmpty() ? null : next;
        JSONArray arr = r.optJSONArray("items");
        if (arr == null || arr.length() == 0) return page;

        List<String> ids = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject cd = arr.getJSONObject(i).optJSONObject("contentDetails");
            if (cd != null && !cd.optString("videoId", "").isEmpty()) ids.add(cd.optString("videoId", ""));
        }
        page.items.addAll(byIds(c, ids));
        return page;
    }

    /** Detalji (naslov, trajanje, kanal, datum) za do 50 snimaka odjednom, istim redom. */
    static List<Yt.Item> byIds(Context c, List<String> ids) throws Exception {
        List<Yt.Item> out = new ArrayList<>();
        if (ids.isEmpty()) return out;
        StringBuilder joined = new StringBuilder();
        for (String id : ids) { if (joined.length() > 0) joined.append(','); joined.append(id); }

        JSONObject v = Account.api(c, "videos?part=snippet,contentDetails&id=" + joined);
        Map<String, JSONObject> byId = new HashMap<>();
        JSONArray vids = v.optJSONArray("items");
        if (vids != null) for (int i = 0; i < vids.length(); i++) {
            JSONObject o = vids.getJSONObject(i);
            byId.put(o.optString("id", ""), o);
        }
        for (String id : ids) {
            JSONObject o = byId.get(id);
            if (o == null) continue; // privatan ili obrisan snimak
            JSONObject sn = o.getJSONObject("snippet");
            JSONObject cd = o.optJSONObject("contentDetails");
            Yt.Item it = new Yt.Item();
            it.title = sn.optString("title", "");
            it.channel = sn.optString("channelTitle", "");
            it.url = "https://www.youtube.com/watch?v=" + id;
            it.channelUrl = "https://www.youtube.com/channel/" + sn.optString("channelId", "");
            String lb = sn.optString("liveBroadcastContent", "none");
            if ("live".equals(lb)) it.duration = "UŽIVO";
            else if ("upcoming".equals(lb)) it.duration = "USKORO";
            else it.duration = duration(cd == null ? "" : cd.optString("duration", ""));
            it.when = ago(sn.optString("publishedAt", ""));
            out.add(it);
        }
        return out;
    }

    /** Pretraga preko naloga (zvanični API; ~100 pretraga dnevno). */
    static List<Yt.Item> search(Context c, String q) throws Exception {
        JSONObject r = Account.api(c, "search?part=id&type=video&maxResults=25&q=" + Account.enc(q));
        List<String> ids = new ArrayList<>();
        JSONArray arr = r.optJSONArray("items");
        if (arr != null) for (int i = 0; i < arr.length(); i++) {
            JSONObject id = arr.getJSONObject(i).optJSONObject("id");
            if (id != null && !id.optString("videoId", "").isEmpty()) ids.add(id.optString("videoId", ""));
        }
        return byIds(c, ids);
    }

    /** Vaše plejliste (kao stavke sa playlistId i sličicom). */
    static List<Yt.Item> playlists(Context c) throws Exception {
        List<Yt.Item> out = new ArrayList<>();
        String page = "";
        for (int n = 0; n < 4; n++) {
            JSONObject r = Account.api(c, "playlists?part=snippet,contentDetails&mine=true&maxResults=50" + page);
            JSONArray arr = r.optJSONArray("items");
            if (arr != null) for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                JSONObject sn = o.getJSONObject("snippet");
                JSONObject cd = o.optJSONObject("contentDetails");
                Yt.Item it = new Yt.Item();
                it.playlistId = o.optString("id", "");
                it.title = sn.optString("title", "");
                it.channel = "";
                int count = cd == null ? 0 : cd.optInt("itemCount", 0);
                it.when = count + " " + (count % 10 == 1 && count % 100 != 11 ? "snimak" : "snimaka");
                it.duration = "";
                it.url = "";
                JSONObject th = sn.optJSONObject("thumbnails");
                if (th != null) {
                    JSONObject t = th.optJSONObject("medium");
                    if (t == null) t = th.optJSONObject("default");
                    if (t != null) it.thumb = t.optString("url", null);
                }
                if (!it.playlistId.isEmpty()) out.add(it);
            }
            String next = r.optString("nextPageToken", "");
            if (next.isEmpty()) break;
            page = "&pageToken=" + Account.enc(next);
        }
        return out;
    }

    private static final Pattern ISO = Pattern.compile("P(?:(\\d+)D)?T?(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?");

    /** "PT1H2M3S" → "1:02:03". */
    static String duration(String iso) {
        Matcher m = ISO.matcher(iso == null ? "" : iso);
        if (!m.matches()) return "";
        long d = num(m.group(1)), h = num(m.group(2)) + d * 24, min = num(m.group(3)), s = num(m.group(4));
        if (h == 0 && min == 0 && s == 0) return "";
        return h > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", h, min, s)
                : String.format(Locale.ROOT, "%d:%02d", min, s);
    }

    private static long num(String g) { return g == null ? 0 : Long.parseLong(g); }

    /** "2026-12-15T10:00:00Z" → "pre 3 dana". */
    static String ago(String iso) {
        if (iso == null || iso.length() < 19) return "";
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            long diff = (System.currentTimeMillis() - f.parse(iso.substring(0, 19)).getTime()) / 1000;
            if (diff < 0) diff = 0;
            long min = diff / 60, h = min / 60, d = h / 24;
            if (min < 60) return min <= 1 ? "upravo" : "pre " + min + " min";
            if (h < 24) return "pre " + h + " " + plural(h, "sat", "sata", "sati");
            if (d == 1) return "juče";
            if (d < 7) return "pre " + d + " dana";
            if (d < 30) { long w = d / 7; return w == 1 ? "pre nedelju dana" : "pre " + w + " " + plural(w, "nedelje", "nedelje", "nedelja"); }
            if (d < 365) { long mo = d / 30; return mo == 1 ? "pre mesec dana" : "pre " + mo + " " + plural(mo, "meseca", "meseca", "meseci"); }
            long y = d / 365;
            return y == 1 ? "pre godinu dana" : "pre " + y + " " + plural(y, "godine", "godine", "godina");
        } catch (Exception e) {
            return "";
        }
    }

    /** Srpski: 1 sat, 2-4 sata, 5+ sati (11-14 uvek "sati"). */
    private static String plural(long n, String one, String few, String many) {
        long n10 = n % 10, n100 = n % 100;
        if (n10 == 1 && n100 != 11) return one;
        if (n10 >= 2 && n10 <= 4 && (n100 < 12 || n100 > 14)) return few;
        return many;
    }

    private ChannelApi() {}
}
