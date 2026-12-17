package rs.tvplejer;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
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

    static void load(final ImageView iv, final String url) { load(iv, url, false); }

    /** Okrugla slika (za kanale). */
    static void loadRound(final ImageView iv, final String url) { load(iv, url, true); }

    private static void load(final ImageView iv, final String url, final boolean round) {
        final String key = url == null ? null : (round ? url + "#okruglo" : url);
        iv.setTag(key);
        if (url == null) { iv.setImageDrawable(null); return; }
        Bitmap cached = cache.get(key);
        if (cached != null) { iv.setImageBitmap(cached); return; }
        iv.setImageDrawable(null);
        pool.execute(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(15000);
                InputStream in = c.getInputStream();
                Bitmap raw = BitmapFactory.decodeStream(in);
                in.close();
                c.disconnect();
                if (raw == null) return;
                final Bitmap bm = round ? circle(raw) : raw;
                cache.put(key, bm);
                main.post(() -> { if (key.equals(iv.getTag())) iv.setImageBitmap(bm); });
            } catch (Throwable ignored) { }
        });
    }

    private static Bitmap circle(Bitmap src) {
        int w = src.getWidth(), h = src.getHeight(), size = Math.min(w, h);
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        BitmapShader shader = new BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        Matrix m = new Matrix();
        m.setTranslate(-(w - size) / 2f, -(h - size) / 2f);
        shader.setLocalMatrix(m);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(shader);
        new Canvas(out).drawCircle(size / 2f, size / 2f, size / 2f, p);
        return out;
    }

    private ImageLoader() {}
}
