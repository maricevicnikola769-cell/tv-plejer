package rs.tvplejer;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;

import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** "Pusti na TV-u": pronalazi TV plejer na kućnoj mreži i šalje mu snimak. */
final class PlusTv {
    private static final String PREFS = "tv", KEY = "host";

    /** Šalje snimak na TV (od date sekunde). Vraća adresu TV-a; baca grešku ako TV nije nađen. */
    static String play(Context c, String url, long startSec) throws Exception {
        String host = prefs(c).getString(KEY, null);
        if (host != null && send(host, url, startSec)) return host;
        host = discover(c, 6000);
        if (host == null) throw new Exception("TV plejer nije pronađen. Da li je TV uključen i telefon na kućnom Wi-Fi-ju?");
        if (!send(host, url, startSec)) throw new Exception("TV ne odgovara (" + host + ").");
        prefs(c).edit().putString(KEY, host).apply();
        return host;
    }

    /** Adresa TV-a (zapamćena ako odgovara, inače traži na mreži); null ako TV nije nađen. */
    static String find(Context c) {
        String host = prefs(c).getString(KEY, null);
        if (host != null && ping(host)) return host;
        host = discover(c, 6000);
        if (host != null) prefs(c).edit().putString(KEY, host).apply();
        return host;
    }

    private static boolean ping(String host) {
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL("http://" + host + "/api/state").openConnection();
            con.setConnectTimeout(2500);
            con.setReadTimeout(4000);
            return con.getResponseCode() == 200;
        } catch (Exception e) {
            return false;
        } finally {
            if (con != null) con.disconnect();
        }
    }

    private static boolean send(String host, String url, long startSec) {
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL("http://" + host + "/api/play?url="
                    + URLEncoder.encode(url, "UTF-8") + "&t=" + startSec).openConnection();
            con.setConnectTimeout(3000);
            con.setReadTimeout(5000);
            return con.getResponseCode() == 200;
        } catch (Exception e) {
            return false;
        } finally {
            if (con != null) con.disconnect();
        }
    }

    /** Traži "_tvplejer._tcp" na mreži (isto kao aplikacija TV daljinski). */
    private static String discover(Context c, long timeoutMs) {
        final String[] found = {null};
        final CountDownLatch done = new CountDownLatch(1);
        final NsdManager nsd = (NsdManager) c.getApplicationContext().getSystemService(Context.NSD_SERVICE);
        WifiManager wifi = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        WifiManager.MulticastLock lock = wifi == null ? null : wifi.createMulticastLock("plejerplus");
        if (lock != null) { lock.setReferenceCounted(false); lock.acquire(); }
        NsdManager.DiscoveryListener listener = new NsdManager.DiscoveryListener() {
            @Override public void onStartDiscoveryFailed(String t, int e) { done.countDown(); }
            @Override public void onStopDiscoveryFailed(String t, int e) { }
            @Override public void onDiscoveryStarted(String t) { }
            @Override public void onDiscoveryStopped(String t) { }
            @Override public void onServiceLost(NsdServiceInfo i) { }
            @Override public void onServiceFound(NsdServiceInfo info) {
                nsd.resolveService(info, new NsdManager.ResolveListener() {
                    @Override public void onResolveFailed(NsdServiceInfo i, int e) { }
                    @Override public void onServiceResolved(NsdServiceInfo i) {
                        if (i.getHost() == null) return;
                        found[0] = i.getHost().getHostAddress() + ":" + i.getPort();
                        done.countDown();
                    }
                });
            }
        };
        try {
            nsd.discoverServices("_tvplejer._tcp.", NsdManager.PROTOCOL_DNS_SD, listener);
            done.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {
        } finally {
            try { nsd.stopServiceDiscovery(listener); } catch (Exception ignored) { }
            if (lock != null && lock.isHeld()) lock.release();
        }
        return found[0];
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private PlusTv() {}
}
