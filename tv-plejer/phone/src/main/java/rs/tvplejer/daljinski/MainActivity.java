package rs.tvplejer.daljinski;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.graphics.Color;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Daljinski: sam pronalazi TV plejer na kućnoj mreži i prikazuje njegovu stranicu daljinskog.
 */
public class MainActivity extends Activity {
    private WebView web;
    private TextView status;
    private NsdManager nsd;
    private NsdManager.DiscoveryListener discovery;
    private WifiManager.MulticastLock lock;
    private String loadedHost;
    private boolean offline;
    private boolean pageOk; // stranica TV-a se zaista učitala
    private final Handler handler = new Handler(Looper.getMainLooper());

    /** Dok je TV nedostupan, svakih 5 sekundi proverava da li se pojavio. */
    private final Runnable ping = new Runnable() {
        @Override public void run() {
            if (!offline) return;
            final String h = Tv.host(MainActivity.this);
            if (h != null) {
                new Thread(() -> {
                    try {
                        Tv.send(h, "/api/state", null, null);
                        runOnUiThread(() -> { if (offline) { loadedHost = null; open(h); } });
                    } catch (Exception ignored) { }
                }).start();
            }
            handler.postDelayed(this, 5000);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0F1115);

        status = new TextView(this);
        status.setTextColor(0xFFA9ADB5);
        status.setTextSize(14);
        status.setPadding(32, 24, 32, 24);
        status.setGravity(Gravity.CENTER_VERTICAL);
        status.setOnClickListener(v -> askForAddress());
        root.addView(status, new LinearLayout.LayoutParams(-1, -2));

        web = new WebView(this);
        web.setBackgroundColor(0xFF0F1115);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        web.addJavascriptInterface(new Bridge(this, this::retryNow), "Daljinski");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError err) {
                if (req.isForMainFrame()) showOffline();
            }

            @Override
            @SuppressWarnings("deprecation")
            public void onReceivedError(WebView view, int code, String desc, String failingUrl) {
                // Android 5.x
                if (failingUrl != null && failingUrl.startsWith("http")) showOffline();
            }

            // Linkove van TV-a (npr. Google prijava) otvaramo u pregledaču,
            // jer Google ne dozvoljava prijavu unutar aplikacija
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                if ("file".equals(u.getScheme())) return false;
                if (loadedHost != null && loadedHost.equals(u.getAuthority())) return false;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, u));
                } catch (Exception ignored) { }
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (loadedHost != null && url != null && url.startsWith("http")) {
                    offline = false;
                    pageOk = true;
                    setStatus("Povezano sa TV-om (" + loadedHost + ")");
                }
            }
        });
        root.addView(web, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);

        nsd = (NsdManager) getSystemService(Context.NSD_SERVICE);
        String saved = Tv.host(this);
        if (saved != null) {
            open(saved);
        } else {
            setStatus("Tražim TV plejer na kućnoj mreži… (dodirnite ovde za ručni unos adrese)");
            // Ako ga ne nađemo brzo, prikaži "Za kasnije" da telefon bude koristan i bez TV-a
            handler.postDelayed(() -> { if (loadedHost == null && !offline) showOffline(); }, 6000);
        }
        startDiscovery();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        stopDiscovery();
        web.destroy();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack(); else super.onBackPressed();
    }

    private void open(String host) {
        if (host.equals(loadedHost)) return;
        loadedHost = host;
        Tv.setHost(this, host);
        setStatus("Povezujem se sa TV-om (" + host + ")…");
        pageOk = false;
        offline = false;
        handler.removeCallbacks(ping);
        web.loadUrl("http://" + host + "/");
        // Ako TV ne odgovori za 6 sekundi, ne čekamo: prikaži "Za kasnije"
        handler.postDelayed(() -> {
            if (!pageOk && !offline && host.equals(loadedHost)) {
                web.stopLoading();
                showOffline();
            }
        }, 6000);
    }

    /** TV nije dostupan: prikaži stranicu "Za kasnije" i nastavi da tražiš TV. */
    private void showOffline() {
        loadedHost = null;
        setStatus("TV nije dostupan. Tražim ga… (dodirnite ovde za ručni unos adrese)");
        if (!offline) {
            offline = true;
            web.loadUrl("file:///android_asset/offline.html");
            handler.removeCallbacks(ping);
            handler.postDelayed(ping, 5000);
        }
        startDiscovery();
    }

    /** "Pokušaj ponovo" sa stranice. */
    private void retryNow() {
        String h = Tv.host(this);
        loadedHost = null;
        if (h != null) {
            offline = false;
            open(h);
        } else {
            startDiscovery();
        }
    }

    private void setStatus(final String text) {
        runOnUiThread(() -> status.setText(text));
    }

    // ---------- Automatsko pronalaženje TV-a (mDNS / NSD) ----------

    private void startDiscovery() {
        if (discovery != null) return;
        WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wifi != null) {
            lock = wifi.createMulticastLock("tvplejer");
            lock.setReferenceCounted(false);
            lock.acquire();
        }
        discovery = new NsdManager.DiscoveryListener() {
            @Override public void onStartDiscoveryFailed(String t, int e) { discovery = null; }
            @Override public void onStopDiscoveryFailed(String t, int e) { }
            @Override public void onDiscoveryStarted(String t) { }
            @Override public void onDiscoveryStopped(String t) { }
            @Override public void onServiceLost(NsdServiceInfo info) { }

            @Override
            public void onServiceFound(NsdServiceInfo info) {
                nsd.resolveService(info, new NsdManager.ResolveListener() {
                    @Override public void onResolveFailed(NsdServiceInfo i, int e) { }

                    @Override
                    public void onServiceResolved(NsdServiceInfo i) {
                        if (i.getHost() == null) return;
                        final String host = i.getHost().getHostAddress() + ":" + i.getPort();
                        runOnUiThread(() -> open(host));
                    }
                });
            }
        };
        try {
            nsd.discoverServices(Tv.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery);
        } catch (Exception e) {
            discovery = null;
        }
    }

    private void stopDiscovery() {
        try {
            if (discovery != null) nsd.stopServiceDiscovery(discovery);
        } catch (Exception ignored) { }
        discovery = null;
        if (lock != null && lock.isHeld()) lock.release();
    }

    // ---------- Ručni unos adrese ----------

    private void askForAddress() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("npr. 192.168.1.8");
        String h = Tv.host(this);
        if (h != null) input.setText(h.replace(":8080", ""));
        new AlertDialog.Builder(this)
                .setTitle("Adresa TV-a")
                .setMessage("Upišite adresu koja piše na TV-u, u TV plejeru ispod pretrage.")
                .setView(input)
                .setPositiveButton("Poveži", (d, w) -> {
                    String a = input.getText().toString().trim()
                            .replace("http://", "").replace("/", "");
                    if (a.isEmpty()) return;
                    if (!a.contains(":")) a += ":8080";
                    loadedHost = null;
                    open(a);
                })
                .setNegativeButton("Otkaži", null)
                .show();
    }
}
