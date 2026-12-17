package rs.tvplejer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Proverava na GitHub-u da li postoji novija verzija aplikacije
 * i nudi da je preuzme i instalira.
 */
public final class Updater {
    private static final String REPO = "maricevicnikola769-cell/tv-plejer";
    private static final String API = "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static boolean checkedThisRun = false;

    public static void checkOnce(final Activity a) {
        if (checkedThisRun) return;
        checkedThisRun = true;
        new Thread(() -> {
            try {
                JSONObject rel = new JSONObject(get(API));
                // Oznaka izdanja je "v<broj>", npr. v12
                int latest = Integer.parseInt(rel.getString("tag_name").replaceAll("[^0-9]", ""));
                int mine = a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionCode;
                if (latest <= mine) return;

                String apkUrl = null;
                JSONArray assets = rel.getJSONArray("assets");
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject as = assets.getJSONObject(i);
                    // Izdanje sadrži i aplikaciju za telefon; ovde nam treba ona za TV
                    if (as.getString("name").equals("TvPlejer.apk")) {
                        apkUrl = as.getString("browser_download_url");
                        break;
                    }
                }
                if (apkUrl == null) return;
                final String url = apkUrl;
                a.runOnUiThread(() -> askToInstall(a, url));
            } catch (Exception ignored) {
                // Nema interneta ili nema izdanja: probaće sledeći put
            }
        }).start();
    }

    private static void askToInstall(final Activity a, final String url) {
        if (a.isFinishing()) return;
        new AlertDialog.Builder(a)
                .setTitle("Nova verzija")
                .setMessage("Dostupna je nova verzija TV plejera. Da li želite da je instalirate?")
                .setPositiveButton("Instaliraj", (d, w) -> download(a, url))
                .setNegativeButton("Kasnije", null)
                .show();
    }

    private static void download(final Activity a, final String url) {
        Toast.makeText(a, "Preuzimam novu verziju…", Toast.LENGTH_LONG).show();
        new Thread(() -> {
            try {
                File dir = a.getExternalCacheDir();
                if (dir == null) dir = a.getCacheDir();
                final File apk = new File(dir, "tvplejer-update.apk");
                HttpURLConnection c = open(url);
                InputStream in = c.getInputStream();
                FileOutputStream out = new FileOutputStream(apk);
                byte[] buf = new byte[32768];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                out.close();
                in.close();
                c.disconnect();
                apk.setReadable(true, false);
                a.runOnUiThread(() -> install(a, apk, url));
            } catch (Exception e) {
                a.runOnUiThread(() -> Toast.makeText(a,
                        "Preuzimanje nije uspelo: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private static void install(Activity a, File apk, String url) {
        if (Build.VERSION.SDK_INT >= 24) {
            // Na novijim Androidima samo otvaramo link u pregledaču
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            return;
        }
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(Uri.fromFile(apk), "application/vnd.android.package-archive");
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        a.startActivity(i);
    }

    private static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(20000);
        c.setReadTimeout(60000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "TvPlejer");
        // GitHub preusmerava preuzimanje na drugu adresu (https → https)
        int code = c.getResponseCode();
        int hops = 0;
        while ((code == 301 || code == 302 || code == 303 || code == 307 || code == 308) && hops++ < 5) {
            String loc = c.getHeaderField("Location");
            c.disconnect();
            c = (HttpURLConnection) new URL(loc).openConnection();
            c.setConnectTimeout(20000);
            c.setReadTimeout(60000);
            c.setRequestProperty("User-Agent", "TvPlejer");
            code = c.getResponseCode();
        }
        if (code >= 400) throw new Exception("HTTP " + code);
        return c;
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = open(url);
        c.getResponseCode();
        InputStream in = c.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
        in.close();
        c.disconnect();
        return bos.toString("UTF-8");
    }

    private Updater() {}
}
