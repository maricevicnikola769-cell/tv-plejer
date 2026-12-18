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
        // YouTube šalje naslov snimka kao "subject"
        String subject = getIntent().getStringExtra(Intent.EXTRA_SUBJECT);
        final String title = subject == null ? "" : subject.replaceFirst("^(Watch|Pogledajte) ", "")
                .replaceFirst(" on YouTube$", "").replaceAll("^\"|\"$", "");

        final String host = Tv.host(this);
        new AlertDialog.Builder(this)
                .setTitle("TV daljinski")
                .setItems(new String[]{"Pusti sada na TV-u", "Dodaj u red na TV-u", "Sačuvaj za kasnije"}, (d, which) -> {
                    if (which == 2 || host == null) {
                        Later.add(this, link, title);
                        toast(host == null && which != 2
                                ? "TV još nije pronađen. Sačuvano za kasnije."
                                : "Sačuvano za kasnije. Naći ćete ga u daljinskom: Red → Za kasnije.");
                        finish();
                        return;
                    }
                    send(host, which == 0 ? "/api/play" : "/api/queue/add", link, title,
                            which == 0 ? "Pušta se na TV-u." : "Dodato u red.");
                })
                .setOnCancelListener(d -> finish())
                .show();
    }

    private void send(String host, String path, String link, String title, String ok) {
        new Thread(() -> {
            String msg;
            try {
                Tv.send(host, path, "url", link);
                msg = ok;
            } catch (Exception e) {
                // TV nije uključen: ništa se ne gubi
                Later.add(this, link, title);
                msg = "TV nije dostupan. Snimak je sačuvan za kasnije.";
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
