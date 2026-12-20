package rs.tvplejer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Proverava da li postoji novija verzija Plejer+ i nudi preuzimanje (preko pregledača). */
final class PlusUpdate {
    private static boolean checked;

    static void checkOnce(final Activity a) {
        if (checked) return;
        checked = true;
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(
                        "https://api.github.com/repos/maricevicnikola769-cell/tv-plejer/releases/latest").openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(10000);
                InputStream in = c.getInputStream();
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
                in.close();
                JSONObject rel = new JSONObject(bos.toString("UTF-8"));
                int latest = Integer.parseInt(rel.getString("tag_name").replaceAll("[^0-9]", ""));
                int mine = a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionCode;
                if (latest <= mine) return;
                JSONArray assets = rel.getJSONArray("assets");
                String apk = null;
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject as = assets.getJSONObject(i);
                    if ("PlejerPlus.apk".equals(as.getString("name"))) apk = as.getString("browser_download_url");
                }
                if (apk == null) return;
                final String url = apk;
                a.runOnUiThread(() -> {
                    if (a.isFinishing()) return;
                    new AlertDialog.Builder(a)
                            .setTitle("Nova verzija Plejer+")
                            .setMessage("Postoji novija verzija. Preuzmite je i instalirajte preko ove.")
                            .setPositiveButton("Preuzmi", (d, w) ->
                                    a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))))
                            .setNegativeButton("Kasnije", null)
                            .show();
                });
            } catch (Exception ignored) { }
        }).start();
    }

    private PlusUpdate() {}
}
