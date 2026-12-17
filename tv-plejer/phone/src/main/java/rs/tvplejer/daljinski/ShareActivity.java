package rs.tvplejer.daljinski;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** "Deli → TV daljinski": šalje link snimka na TV. */
public class ShareActivity extends Activity {
    private static final Pattern URL = Pattern.compile("https?://\\S+");

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String text = getIntent().getStringExtra(Intent.EXTRA_TEXT);
        Matcher m = URL.matcher(text == null ? "" : text);
        if (!m.find()) {
            toast("U podeljenom tekstu nema linka.");
            finish();
            return;
        }
        final String link = m.group();

        final String host = Tv.host(this);
        if (host == null) {
            toast("Prvo otvorite TV daljinski da pronađe TV.");
            startActivity(new Intent(this, MainActivity.class));
            finish();
            return;
        }

        new AlertDialog.Builder(this)
                .setTitle("Pošalji na TV")
                .setItems(new String[]{"Pusti sada", "Dodaj u red"}, (d, which) ->
                        send(host, which == 0 ? "/api/play" : "/api/queue/add", link,
                                which == 0 ? "Pušta se na TV-u." : "Dodato u red."))
                .setOnCancelListener(d -> finish())
                .show();
    }

    private void send(String host, String path, String link, String ok) {
        new Thread(() -> {
            String msg;
            try {
                Tv.send(host, path, "url", link);
                msg = ok;
            } catch (Exception e) {
                msg = "TV ne odgovara. Da li je TV plejer otvoren?";
            }
            final String m = msg;
            runOnUiThread(() -> {
                toast(m);
                finish();
            });
        }).start();
    }

    private void toast(String s) {
        Toast.makeText(getApplicationContext(), s, Toast.LENGTH_LONG).show();
    }
}
