package rs.tvplejer;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Pamti dokle ste gledali snimke ("Nastavi gde ste stali"). */
final class History {
    private static final String PREFS = "istorija", KEY = "lista";
    private static final int MAX = 40;

    /** Sačuvaj poziciju (sekunde). Pred kraj snimka zapis se briše: odgledan je. */
    static synchronized void save(Context c, String url, String title, long posSec, long durSec) {
        if (url == null || title == null || title.isEmpty() || durSec <= 0) return;
        JSONArray arr = load(c), out = new JSONArray();
        boolean finished = posSec >= durSec - 20;
        try {
            if (!finished && posSec >= 15) {
                JSONObject o = new JSONObject();
                o.put("url", url);
                o.put("title", title);
                o.put("pos", posSec);
                o.put("dur", durSec);
                o.put("at", System.currentTimeMillis());
                out.put(o);
            }
            for (int i = 0; i < arr.length() && out.length() < MAX; i++) {
                JSONObject o = arr.getJSONObject(i);
                if (!url.equals(o.optString("url"))) out.put(o);
            }
        } catch (Exception ignored) { }
        store(c, out);
    }

    static synchronized void remove(Context c, String url) {
        JSONArray arr = load(c), out = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && !String.valueOf(url).equals(o.optString("url"))) out.put(o);
        }
        store(c, out);
    }

    /** Sekunda od koje treba nastaviti (0 = od početka). */
    static synchronized long position(Context c, String url) {
        JSONArray arr = load(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && String.valueOf(url).equals(o.optString("url"))) return o.optLong("pos", 0);
        }
        return 0;
    }

    /** Nedovršeni snimci, poslednji gledan prvi. */
    static synchronized List<Yt.Item> items(Context c) {
        List<Yt.Item> list = new ArrayList<>();
        JSONArray arr = load(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Yt.Item it = new Yt.Item();
            it.url = o.optString("url");
            it.title = o.optString("title");
            it.channel = "";
            it.duration = "";
            it.when = "Stali ste na " + fmt(o.optLong("pos")) + " od " + fmt(o.optLong("dur"));
            list.add(it);
        }
        return list;
    }

    static String fmt(long sec) {
        long h = sec / 3600, m = sec % 3600 / 60, s = sec % 60;
        return h > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
                : String.format(Locale.ROOT, "%d:%02d", m, s);
    }

    private static JSONArray load(Context c) {
        try {
            return new JSONArray(prefs(c).getString(KEY, "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private static void store(Context c, JSONArray arr) {
        prefs(c).edit().putString(KEY, arr.toString()).apply();
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private History() {}
}
