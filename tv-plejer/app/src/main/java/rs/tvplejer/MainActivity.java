package rs.tvplejer;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final List<Yt.Item> items = new ArrayList<>();
    private ArrayAdapter<Yt.Item> adapter;
    private EditText query;
    private TextView status, remoteInfo;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);
        query = findViewById(R.id.query);
        status = findViewById(R.id.status);
        remoteInfo = findViewById(R.id.remoteInfo);
        Button searchBtn = findViewById(R.id.searchBtn);
        ListView list = findViewById(R.id.results);

        adapter = new ArrayAdapter<Yt.Item>(this, R.layout.item_video, R.id.title, items) {
            @Override
            public View getView(int pos, View convert, ViewGroup parent) {
                View v = super.getView(pos, convert, parent);
                Yt.Item it = getItem(pos);
                ((TextView) v.findViewById(R.id.subtitle)).setText(
                        it.channel + (it.duration.isEmpty() ? "" : "  ·  " + it.duration));
                return v;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> PlayerActivity.play(this, items.get(pos).url));
        // Dugo pritisnut OK: dodaj u red za puštanje
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            Yt.Item it = items.get(pos);
            PlayQueue.add(it.url, it.title);
            Toast.makeText(this, "Dodato u red (" + PlayQueue.size() + "): " + it.title,
                    Toast.LENGTH_SHORT).show();
            return true;
        });

        searchBtn.setOnClickListener(v -> doSearch());
        findViewById(R.id.subsBtn).setOnClickListener(v -> loadFeed("subs"));
        findViewById(R.id.likedBtn).setOnClickListener(v -> loadFeed("liked"));
        query.setOnEditorActionListener((v, action, ev) -> {
            if (action == EditorInfo.IME_ACTION_SEARCH
                    || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                doSearch();
                return true;
            }
            return false;
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        String url = Net.remoteUrl();
        if (App.serverError != null) {
            remoteInfo.setText("Daljinski ne radi: " + App.serverError);
        } else if (url == null) {
            remoteInfo.setText("Uređaj nije povezan na mrežu.");
        } else {
            remoteInfo.setText("Daljinski na telefonu: u pregledaču otvorite  " + url);
        }
        Updater.checkOnce(this);
        TextView acc = findViewById(R.id.accountInfo);
        acc.setText(Account.loggedIn(this)
                ? "Prijavljeni ste: " + Account.userName(this)
                : "Niste prijavljeni. Prijava: TV daljinski na telefonu → Prijavi se");
    }

    /** Pretplate ili snimci koji vam se sviđaju (traži prijavu). */
    private void loadFeed(final String kind) {
        if (!Account.loggedIn(this)) {
            status.setText("Prvo se prijavite preko aplikacije TV daljinski na telefonu.");
            return;
        }
        status.setText("Učitavam…");
        bg.execute(() -> {
            try {
                List<Yt.Item> found = "liked".equals(kind) ? Account.liked(this) : Account.subscriptionsFeed(this);
                runOnUiThread(() -> showItems(found));
            } catch (Exception e) {
                runOnUiThread(() -> status.setText("Greška: " + e.getMessage()));
            }
        });
    }

    private void showItems(List<Yt.Item> found) {
        items.clear();
        items.addAll(found);
        adapter.notifyDataSetChanged();
        status.setText(found.isEmpty() ? "Nema rezultata." : "");
        findViewById(R.id.results).requestFocus();
    }

    private void doSearch() {
        final String q = query.getText().toString().trim();
        if (q.isEmpty()) return;
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(query.getWindowToken(), 0);
        status.setText("Tražim…");
        bg.execute(() -> {
            try {
                List<Yt.Item> found = Yt.search(q);
                runOnUiThread(() -> showItems(found));
            } catch (Exception e) {
                runOnUiThread(() -> status.setText("Greška pri pretrazi: " + e.getMessage()));
            }
        });
    }
}
