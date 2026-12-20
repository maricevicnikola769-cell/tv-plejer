package rs.tvplejer;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import fi.iki.elonen.NanoHTTPD;

/** Mali veb server: telefon u pregledaču otvori http://<adresa>:8080 i dobije daljinski. */
public class RemoteServer extends NanoHTTPD {
    private final Context ctx;
    private String page;

    public RemoteServer(Context ctx, int port) {
        super(port);
        this.ctx = ctx.getApplicationContext();
    }

    @Override
    public Response serve(IHTTPSession s) {
        String uri = s.getUri();
        Map<String, String> p = s.getParms();
        try {
            switch (uri) {
                case "/":
                    return newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", page());

                case "/api/search": {
                    String q = p.get("q");
                    if (q == null || q.trim().isEmpty()) return json("[]");
                    return json(itemsJson(Search.run(ctx, q.trim())));
                }

                case "/api/play": {
                    final String url = p.get("url");
                    if (url == null || url.trim().isEmpty()) return json("{\"ok\":false}");
                    long t = 0;
                    try { t = Long.parseLong(p.get("t")); } catch (Exception ignored) { }
                    final long start = t;
                    App.get().runOnMain(() -> PlayerActivity.play(ctx, url.trim(), start));
                    return json("{\"ok\":true}");
                }

                case "/api/cmd": {
                    final String c = p.get("c");
                    App.get().runOnMain(() -> {
                        PlayerActivity a = PlayerActivity.current();
                        if (a != null && c != null) a.command(c);
                    });
                    return json("{\"ok\":true}");
                }

                case "/api/sub": {
                    final int i = Integer.parseInt(p.get("i"));
                    App.get().runOnMain(() -> {
                        PlayerActivity a = PlayerActivity.current();
                        if (a != null) a.setSub(i);
                    });
                    return json("{\"ok\":true}");
                }

                case "/api/history":
                    return json(itemsJson(History.items(ctx)));

                case "/api/playlists":
                    return json(itemsJson(ChannelApi.playlists(ctx)));

                case "/api/playlist": {
                    String id = p.get("id");
                    if (id == null || id.isEmpty()) return json("[]");
                    return json(itemsJson(ChannelApi.videos(ctx, id, null).items));
                }

                case "/api/track": {
                    final int i = Integer.parseInt(p.get("i"));
                    App.get().runOnMain(() -> {
                        PlayerActivity a = PlayerActivity.current();
                        if (a != null) a.setTrack(i);
                    });
                    return json("{\"ok\":true}");
                }

                case "/api/queue/add": {
                    final String url = p.get("url");
                    final String title = p.get("title");
                    PlayQueue.add(url, title);
                    // Ako se ništa ne pušta, odmah kreni sa prvim iz reda
                    App.get().runOnMain(() -> {
                        if (PlayerActivity.current() == null) {
                            PlayQueue.Entry e = PlayQueue.next();
                            if (e != null) PlayerActivity.play(ctx, e.url);
                        }
                    });
                    return json("{\"ok\":true}");
                }

                case "/api/queue":
                    return json(PlayQueue.toJson().toString());

                case "/api/queue/remove":
                    PlayQueue.remove(Integer.parseInt(p.get("i")));
                    return json("{\"ok\":true}");

                case "/api/queue/clear":
                    PlayQueue.clear();
                    return json("{\"ok\":true}");

                case "/api/login/start": {
                    String err = Lock.check(ctx, p.get("pin"));
                    if (err != null) return json(errorJson(err));
                    return json(Account.start().toString());
                }

                case "/api/login/status": {
                    JSONObject o = new JSONObject();
                    o.put("configured", Account.configured());
                    o.put("state", Account.poll(ctx));
                    o.put("name", Account.userName(ctx));
                    o.put("locked", Lock.locked(ctx));
                    return json(o.toString());
                }

                case "/api/logout": {
                    String err = Lock.clear(ctx, p.get("pin")); // odjava skida i zaključavanje
                    if (err != null) return json(errorJson(err));
                    Account.logout(ctx);
                    return json("{\"ok\":true}");
                }

                case "/api/lock/set": {
                    String err = Lock.set(ctx, p.get("pin"));
                    return json(err != null ? errorJson(err) : "{\"ok\":true}");
                }

                case "/api/lock/clear": {
                    String err = Lock.clear(ctx, p.get("pin"));
                    return json(err != null ? errorJson(err) : "{\"ok\":true}");
                }

                case "/api/feed": {
                    String kind = p.get("kind");
                    List<Yt.Item> items = "liked".equals(kind)
                            ? Account.liked(ctx) : Account.subscriptionsFeed(ctx);
                    return json(itemsJson(items));
                }

                case "/api/state":
                    return json(stateOnMain());

                default:
                    return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Nema");
            }
        } catch (Exception e) {
            JSONObject err = new JSONObject();
            try { err.put("error", String.valueOf(e.getMessage())); } catch (Exception ignored) { }
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR,
                    "application/json; charset=utf-8", err.toString());
        }
    }

    private static String errorJson(String msg) throws Exception {
        JSONObject o = new JSONObject();
        o.put("error", msg);
        return o.toString();
    }

    private static String itemsJson(List<Yt.Item> items) throws Exception {
        JSONArray arr = new JSONArray();
        for (Yt.Item it : items) {
            JSONObject o = new JSONObject();
            o.put("title", it.title);
            o.put("channel", it.channel);
            o.put("duration", it.duration);
            o.put("url", it.url);
            if (it.when != null) o.put("when", it.when);
            if (it.thumb != null) o.put("thumb", it.thumb);
            if (it.playlistId != null) o.put("playlistId", it.playlistId);
            arr.put(o);
        }
        return arr.toString();
    }

    /** Stanje plejera čita se na glavnoj niti. */
    private String stateOnMain() throws InterruptedException {
        final AtomicReference<String> out = new AtomicReference<>("{\"title\":\"\",\"tracks\":[]}");
        final CountDownLatch done = new CountDownLatch(1);
        App.get().runOnMain(() -> {
            try {
                PlayerActivity a = PlayerActivity.current();
                if (a != null) out.set(a.state().toString());
            } catch (Exception ignored) {
            } finally {
                done.countDown();
            }
        });
        done.await(2, TimeUnit.SECONDS);
        return out.get();
    }

    private Response json(String body) {
        Response r = newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", body);
        r.addHeader("Cache-Control", "no-store");
        return r;
    }

    private synchronized String page() throws Exception {
        if (page == null) {
            InputStream in = ctx.getAssets().open("remote.html");
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
            in.close();
            page = bos.toString("UTF-8");
        }
        return page;
    }
}
