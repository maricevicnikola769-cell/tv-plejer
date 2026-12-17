package rs.tvplejer.daljinski;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/** Pamti adresu TV-a i šalje mu komande. */
public final class Tv {
    public static final String SERVICE_TYPE = "_tvplejer._tcp.";
    private static final String PREFS = "tv";
    private static final String KEY_HOST = "host";

    /** Adresa TV-a u obliku "192.168.1.8:8080", ili null ako još nije pronađen. */
    public static String host(Context c) {
        return prefs(c).getString(KEY_HOST, null);
    }

    public static void setHost(Context c, String host) {
        prefs(c).edit().putString(KEY_HOST, host).apply();
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Šalje komandu TV-u, npr. path="/api/play", param="url", value=link. */
    public static void send(String host, String path, String param, String value) throws Exception {
        String url = "http://" + host + path;
        if (param != null) url += "?" + param + "=" + URLEncoder.encode(value, "UTF-8");
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(5000);
        c.setReadTimeout(10000);
        int code = c.getResponseCode();
        InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
        if (in != null) in.close();
        c.disconnect();
        if (code >= 400) throw new Exception("TV je odgovorio greškom " + code);
    }

    private Tv() {}
}
