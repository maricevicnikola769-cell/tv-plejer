package rs.tvplejer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Red snimaka koji čekaju na puštanje. */
public final class PlayQueue {
    public static final class Entry {
        public final String url, title;
        Entry(String url, String title) { this.url = url; this.title = title; }
    }

    private static final List<Entry> items = new ArrayList<>();

    public static synchronized void add(String url, String title) {
        if (url == null || url.trim().isEmpty()) return;
        String t = (title == null || title.trim().isEmpty()) ? url.trim() : title.trim();
        items.add(new Entry(url.trim(), t));
    }

    /** Uzima prvi snimak iz reda (ili null ako je red prazan). */
    public static synchronized Entry next() {
        return items.isEmpty() ? null : items.remove(0);
    }

    public static synchronized Entry peek() {
        return items.isEmpty() ? null : items.get(0);
    }

    public static synchronized void remove(int index) {
        if (index >= 0 && index < items.size()) items.remove(index);
    }

    public static synchronized void clear() { items.clear(); }

    public static synchronized int size() { return items.size(); }

    public static synchronized JSONArray toJson() {
        JSONArray arr = new JSONArray();
        try {
            for (Entry e : items) {
                JSONObject o = new JSONObject();
                o.put("title", e.title);
                o.put("url", e.url);
                arr.put(o);
            }
        } catch (Exception ignored) { }
        return arr;
    }

    private PlayQueue() {}
}
