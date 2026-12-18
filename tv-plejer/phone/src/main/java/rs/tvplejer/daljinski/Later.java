package rs.tvplejer.daljinski;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

/** "Za kasnije": snimci sačuvani na telefonu, i kad TV nije uključen. */
public final class Later {
    private static final String PREFS = "kasnije", KEY = "lista";

    public static synchronized JSONArray all(Context c) {
        try {
            return new JSONArray(prefs(c).getString(KEY, "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    public static synchronized void add(Context c, String url, String title) {
        if (url == null || url.trim().isEmpty()) return;
        JSONArray arr = all(c);
        try {
            for (int i = 0; i < arr.length(); i++) {
                if (url.equals(arr.getJSONObject(i).optString("url"))) return; // već sačuvan
            }
            JSONObject o = new JSONObject();
            o.put("url", url.trim());
            o.put("title", title == null || title.trim().isEmpty() ? "Sačuvan snimak" : title.trim());
            o.put("added", System.currentTimeMillis());
            arr.put(o);
        } catch (Exception ignored) { }
        save(c, arr);
    }

    public static synchronized void remove(Context c, int index) {
        JSONArray arr = all(c), out = new JSONArray();
        for (int i = 0; i < arr.length(); i++) if (i != index) out.put(arr.opt(i));
        save(c, out);
    }

    public static synchronized void clear(Context c) {
        save(c, new JSONArray());
    }

    private static void save(Context c, JSONArray arr) {
        prefs(c).edit().putString(KEY, arr.toString()).apply();
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private Later() {}
}
