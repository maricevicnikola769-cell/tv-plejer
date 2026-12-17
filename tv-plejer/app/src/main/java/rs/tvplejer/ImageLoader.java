package rs.tvplejer;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Učitava sličice snimaka u pozadini i pamti ih u memoriji. */
final class ImageLoader {
    private static final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(8 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getRowBytes() * b.getHeight(); }
    };
    private static final ExecutorService pool = Executors.newFixedThreadPool(3);
    private static final Handler main = new Handler(Looper.getMainLooper());

    /** Sličica srednje veličine (320x180) za YouTube snimak. */
    static String thumbFor(String videoUrl) {
        String id = videoId(videoUrl);
        return id == null ? null : "https://i.ytimg.com/vi/" + id + "/mqdefault.jpg";
    }

    static String videoId(String url) {
        if (url == null) return null;
        String s = null;
        int i = url.indexOf("v=");
        if (i >= 0) s = url.substring(i + 2);
        else if ((i = url.indexOf("/shorts/")) >= 0) s = url.substring(i + 8);
        else if ((i = url.indexOf("youtu.be/")) >= 0) s = url.substring(i + 9);
        if (s == null) return null;
        for (int k = 0; k < s.length(); k++) {
            char ch = s.charAt(k);
            if (!(Character.isLetterOrDigit(ch) || ch == '-' || ch == '_')) { s = s.substring(0, k); break; }
        }
        return s.isEmpty() ? null : s;
    }

    static void load(final ImageView iv, final String url) {
        iv.setTag(url);
        if (url == null) { iv.setImageDrawable(null); return; }
        Bitmap cached = cache.get(url);
        if (cached != null) { iv.setImageBitmap(cached); return; }
        iv.setImageDrawable(null);
        pool.execute(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(15000);
                InputStream in = c.getInputStream();
                final Bitmap bm = BitmapFactory.decodeStream(in);
                in.close();
                c.disconnect();
                if (bm == null) return;
                cache.put(url, bm);
                main.post(() -> { if (url.equals(iv.getTag())) iv.setImageBitmap(bm); });
            } catch (Throwable ignored) { }
        });
    }

    private ImageLoader() {}
}
