package rs.tvplejer;

import android.app.Activity;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final List<Yt.Item> items = new ArrayList<>();
    private VideoAdapter adapter;
    private EditText query;
    private TextView status, sectionTitle, remoteChip;
    private GridView grid;
    private View[] navs;
    private String section = "";
    private boolean queueMode;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);
        query = findViewById(R.id.query);
        status = findViewById(R.id.status);
        sectionTitle = findViewById(R.id.sectionTitle);
        remoteChip = findViewById(R.id.remoteChip);
        grid = findViewById(R.id.results);
        navs = new View[]{findViewById(R.id.navSubs), findViewById(R.id.navSearch),
                findViewById(R.id.navLiked), findViewById(R.id.navQueue), findViewById(R.id.navPhone)};

        adapter = new VideoAdapter();
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((p, v, pos, id) -> {
            Yt.Item it = items.get(pos);
            if (queueMode) PlayQueue.remove(pos);
            PlayerActivity.play(this, it.url);
        });
        // Dugo pritisnut OK: dodaj u red za puštanje
        grid.setOnItemLongClickListener((p, v, pos, id) -> { addToQueue(pos); return true; });
        grid.setOnKeyListener((v, code, ev) -> {
            if (code == KeyEvent.KEYCODE_MENU && ev.getAction() == KeyEvent.ACTION_UP) {
                addToQueue(grid.getSelectedItemPosition());
                return true;
            }
            return false;
        });

        findViewById(R.id.navSubs).setOnClickListener(v -> loadFeed("subs"));
        findViewById(R.id.navLiked).setOnClickListener(v -> loadFeed("liked"));
        findViewById(R.id.navQueue).setOnClickListener(v -> showQueue());
        findViewById(R.id.navPhone).setOnClickListener(v -> showConnect());
        remoteChip.setOnClickListener(v -> showConnect());
        findViewById(R.id.navSearch).setOnClickListener(v -> {
            select(R.id.navSearch);
            query.requestFocus();
            ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                    .showSoftInput(query, InputMethodManager.SHOW_IMPLICIT);
        });
        query.setOnEditorActionListener((v, action, ev) -> {
            if (action == EditorInfo.IME_ACTION_SEARCH
                    || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                doSearch();
                return true;
            }
            return false;
        });

        if (Account.loggedIn(this)) loadFeed("subs"); else showConnect();
        findViewById(R.id.navSubs).requestFocus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        String url = Net.remoteUrl();
        if (App.serverError != null || url == null) {
            remoteChip.setText(App.serverError != null ? "Daljinski ne radi" : "Nema mreže");
            remoteChip.setCompoundDrawablesWithIntrinsicBounds(R.drawable.dot_grey, 0, 0, 0);
        } else {
            remoteChip.setText("Daljinski: " + url.replace("http://", ""));
            remoteChip.setCompoundDrawablesWithIntrinsicBounds(R.drawable.dot_green, 0, 0, 0);
        }
        Updater.checkOnce(this);
        TextView acc = findViewById(R.id.accountInfo);
        acc.setText(Account.loggedIn(this)
                ? "Prijavljeni ste:\n" + Account.userName(this)
                : "Niste prijavljeni");
        if (queueMode) showQueue();
    }

    private void select(int navId) {
        for (View n : navs) n.setActivated(n.getId() == navId);
    }

    private void addToQueue(int pos) {
        if (queueMode || pos < 0 || pos >= items.size()) return;
        Yt.Item it = items.get(pos);
        PlayQueue.add(it.url, it.title);
        Toast.makeText(this, "Dodato u red (" + PlayQueue.size() + "): " + it.title, Toast.LENGTH_SHORT).show();
    }

    /** Pretplate ili snimci koji vam se sviđaju (traži prijavu). */
    private void loadFeed(final String kind) {
        final boolean liked = "liked".equals(kind);
        select(liked ? R.id.navLiked : R.id.navSubs);
        final String title = liked ? "Sviđa mi se" : "Novo sa pretplata";
        if (!Account.loggedIn(this)) {
            showItems(title, new ArrayList<>(), "Prvo se prijavite: TV daljinski na telefonu → Prijavi se.");
            return;
        }
        section = title;
        queueMode = false;
        sectionTitle.setText(title);
        status.setText("Učitavam…");
        bg.execute(() -> {
            try {
                List<Yt.Item> found = liked ? Account.liked(this) : Account.subscriptionsFeed(this);
                runOnUiThread(() -> { if (title.equals(section)) showItems(title, found, null); });
            } catch (Exception e) {
                runOnUiThread(() -> status.setText("Greška: " + e.getMessage()));
            }
        });
    }

    private void showQueue() {
        select(R.id.navQueue);
        List<Yt.Item> list = new ArrayList<>();
        JSONArray arr = PlayQueue.toJson();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            Yt.Item it = new Yt.Item();
            it.title = o.optString("title", "");
            it.url = o.optString("url", "");
            it.channel = (i + 1) + ". u redu";
            it.duration = "";
            list.add(it);
        }
        showItems("Red za puštanje", list,
                list.isEmpty() ? "Red je prazan. Na snimku dugo pritisnite OK (ili MENU) da ga dodate u red." : null);
        queueMode = true;
    }

    private void showConnect() {
        select(R.id.navPhone);
        String url = Net.remoteUrl();
        String addr = url == null ? "(uređaj nije na mreži)" : url.replace("http://", "");
        showItems("Poveži telefon", new ArrayList<>(),
                "1. Na telefonu otvorite aplikaciju TV daljinski. Sama pronalazi televizor.\n"
                        + "2. Ili u pregledaču na telefonu upišite:  " + addr + "\n"
                        + "3. Iz YouTube aplikacije: Deli → TV daljinski.\n\n"
                        + "Telefon i TV moraju biti na istoj mreži."
                        + (App.serverError != null ? "\n\nDaljinski ne radi: " + App.serverError : ""));
    }

    private void showItems(String title, List<Yt.Item> found, String message) {
        section = title;
        queueMode = false;
        sectionTitle.setText(title);
        items.clear();
        items.addAll(found);
        adapter.notifyDataSetChanged();
        status.setText(message != null ? message : (found.isEmpty() ? "Nema rezultata." : ""));
        status.setVisibility(status.getText().length() == 0 ? View.GONE : View.VISIBLE);
        if (!found.isEmpty()) grid.setSelection(0);
    }

    private void doSearch() {
        final String q = query.getText().toString().trim();
        if (q.isEmpty()) return;
        select(R.id.navSearch);
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(query.getWindowToken(), 0);
        final String title = "Rezultati: " + q;
        section = title;
        queueMode = false;
        sectionTitle.setText(title);
        status.setVisibility(View.VISIBLE);
        status.setText("Tražim…");
        bg.execute(() -> {
            try {
                List<Yt.Item> found = Yt.search(q);
                runOnUiThread(() -> {
                    if (!title.equals(section)) return;
                    showItems(title, found, null);
                    if (!found.isEmpty()) grid.requestFocus();
                });
            } catch (Exception e) {
                runOnUiThread(() -> status.setText("Greška pri pretrazi: " + e.getMessage()));
            }
        });
    }

    /** Kartica snimka: sličica, trajanje, naslov i kanal. */
    private final class VideoAdapter extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int pos, View v, ViewGroup parent) {
            if (v == null) v = LayoutInflater.from(MainActivity.this).inflate(R.layout.item_video, parent, false);
            Yt.Item it = items.get(pos);
            String d = it.duration == null ? "" : it.duration;
            boolean live = d.equals("UŽIVO");
            boolean date = d.matches("\\d{4}-\\d{2}-\\d{2}");
            ((TextView) v.findViewById(R.id.title)).setText(it.title);
            String ch = it.channel == null ? "" : it.channel;
            if (date) ch = ch + "  ·  " + d.substring(8, 10) + "." + d.substring(5, 7) + "." + d.substring(0, 4) + ".";
            ((TextView) v.findViewById(R.id.subtitle)).setText(ch);
            v.findViewById(R.id.live).setVisibility(live ? View.VISIBLE : View.GONE);
            TextView len = v.findViewById(R.id.len);
            boolean showLen = !live && !date && !d.isEmpty();
            len.setVisibility(showLen ? View.VISIBLE : View.GONE);
            len.setText(d);
            ImageLoader.load((ImageView) v.findViewById(R.id.thumb), ImageLoader.thumbFor(it.url));
            return v;
        }
    }
}
