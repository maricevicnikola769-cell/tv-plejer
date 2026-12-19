package rs.tvplejer;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.GridView;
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
    private final List<Account.Channel> channels = new ArrayList<>();
    private VideoAdapter videoAdapter;
    private ChannelAdapter channelAdapter;
    private EditText query;
    private TextView status, sectionTitle, remoteChip;
    private GridView grid;
    private View[] navs;
    private String section = "";
    private boolean queueMode, channelMode;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);
        query = findViewById(R.id.query);
        status = findViewById(R.id.status);
        sectionTitle = findViewById(R.id.sectionTitle);
        remoteChip = findViewById(R.id.remoteChip);
        grid = findViewById(R.id.results);
        navs = new View[]{findViewById(R.id.navSubs), findViewById(R.id.navHistory), findViewById(R.id.navChannels),
                findViewById(R.id.navPlaylists), findViewById(R.id.navSearch),
                findViewById(R.id.navLiked), findViewById(R.id.navQueue), findViewById(R.id.navPhone)};

        videoAdapter = new VideoAdapter(this, items, true);
        channelAdapter = new ChannelAdapter(this, channels);
        grid.setAdapter(videoAdapter);
        grid.setOnItemClickListener((p, v, pos, id) -> {
            if (channelMode) {
                Account.Channel ch = channels.get(pos);
                ChannelActivity.open(this, ch.url(), ch.title);
                return;
            }
            Yt.Item it = items.get(pos);
            if (it.playlistId != null) {
                ChannelActivity.openPlaylist(this, it.playlistId, it.title, it.thumb, it.when);
                return;
            }
            if (queueMode) PlayQueue.remove(pos);
            PlayerActivity.play(this, it.url);
        });
        // Dugo pritisnut OK ili MENU: izbor (red, kanal…)
        grid.setOnItemLongClickListener((p, v, pos, id) -> { showMenu(pos); return true; });
        grid.setOnKeyListener((v, code, ev) -> {
            if (code == KeyEvent.KEYCODE_MENU && ev.getAction() == KeyEvent.ACTION_UP) {
                showMenu(grid.getSelectedItemPosition());
                return true;
            }
            return false;
        });

        findViewById(R.id.navSubs).setOnClickListener(v -> loadFeed("subs"));
        findViewById(R.id.navChannels).setOnClickListener(v -> showChannels());
        findViewById(R.id.navHistory).setOnClickListener(v -> showHistory());
        findViewById(R.id.navPlaylists).setOnClickListener(v -> showPlaylists());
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
        else if ("Nastavi gledanje".equals(section)) showHistory();
    }

    private void select(int navId) {
        for (View n : navs) n.setActivated(n.getId() == navId);
    }

    /** Izbor za snimak: pusti, dodaj u red / ukloni iz reda, otvori kanal. */
    private void showMenu(final int pos) {
        if (channelMode || pos < 0 || pos >= items.size()) return;
        final Yt.Item it = items.get(pos);
        if (it.playlistId != null) return;
        final boolean hasChannel = it.channelUrl != null && !it.channelUrl.isEmpty();
        List<String> opts = new ArrayList<>();
        opts.add("Pusti");
        opts.add(queueMode ? "Ukloni iz reda" : "Dodaj u red");
        if (hasChannel) opts.add("Otvori kanal" + (it.channel == null || it.channel.isEmpty() ? "" : ": " + it.channel));
        new AlertDialog.Builder(this, AlertDialog.THEME_HOLO_DARK)
                .setTitle(it.title)
                .setItems(opts.toArray(new String[0]), (d, which) -> {
                    if (which == 0) {
                        if (queueMode) PlayQueue.remove(pos);
                        PlayerActivity.play(this, it.url);
                    } else if (which == 1) {
                        if (queueMode) {
                            PlayQueue.remove(pos);
                            showQueue();
                        } else {
                            PlayQueue.add(it.url, it.title);
                            Toast.makeText(this, "Dodato u red (" + PlayQueue.size() + "): " + it.title,
                                    Toast.LENGTH_SHORT).show();
                        }
                    } else {
                        ChannelActivity.open(this, it.channelUrl, it.channel);
                    }
                })
                .show();
    }

    private void useVideoGrid() {
        channelMode = false;
        if (grid.getAdapter() != videoAdapter) {
            grid.setNumColumns(4);
            grid.setAdapter(videoAdapter);
        }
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
        status.setVisibility(View.VISIBLE);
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

    /** Snimci koje niste dogledali. */
    private void showHistory() {
        select(R.id.navHistory);
        List<Yt.Item> list = History.items(this);
        showItems("Nastavi gledanje", list, list.isEmpty()
                ? "Ovde će biti snimci koje ste počeli da gledate. TV plejer pamti dokle ste stigli." : null);
    }

    /** Vaše YouTube plejliste. */
    private void showPlaylists() {
        select(R.id.navPlaylists);
        final String title = "Moje plejliste";
        if (!Account.loggedIn(this)) {
            showItems(title, new ArrayList<>(), "Prvo se prijavite: TV daljinski na telefonu → Prijavi se.");
            return;
        }
        section = title;
        queueMode = false;
        sectionTitle.setText(title);
        status.setVisibility(View.VISIBLE);
        status.setText("Učitavam plejliste…");
        bg.execute(() -> {
            try {
                final List<Yt.Item> found = ChannelApi.playlists(this);
                runOnUiThread(() -> {
                    if (title.equals(section)) showItems(title, found,
                            found.isEmpty() ? "Nemate nijednu plejlistu na YouTube nalogu." : null);
                });
            } catch (Exception e) {
                runOnUiThread(() -> status.setText("Greška: " + e.getMessage()));
            }
        });
    }

    /** Svi kanali koje pratite. */
    private void showChannels() {
        select(R.id.navChannels);
        final String title = "Moji kanali";
        if (!Account.loggedIn(this)) {
            showItems(title, new ArrayList<>(), "Prvo se prijavite: TV daljinski na telefonu → Prijavi se.");
            return;
        }
        section = title;
        queueMode = false;
        sectionTitle.setText(title);
        status.setVisibility(View.VISIBLE);
        status.setText("Učitavam kanale…");
        bg.execute(() -> {
            try {
                final List<Account.Channel> found = Account.channels(this);
                runOnUiThread(() -> {
                    if (!title.equals(section)) return;
                    channelMode = true;
                    channels.clear();
                    channels.addAll(found);
                    grid.setNumColumns(6);
                    grid.setAdapter(channelAdapter);
                    channelAdapter.notifyDataSetChanged();
                    sectionTitle.setText(title + "  (" + found.size() + ")");
                    status.setText(found.isEmpty() ? "Ne pratite nijedan kanal." : "Tačka znači da kanal ima nov snimak.");
                    if (!found.isEmpty()) grid.setSelection(0);
                });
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
                list.isEmpty() ? "Red je prazan. Na snimku pritisnite MENU (ili dugo OK) → Dodaj u red." : null);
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
        useVideoGrid();
        section = title;
        queueMode = false;
        sectionTitle.setText(title);
        items.clear();
        items.addAll(found);
        videoAdapter.notifyDataSetChanged();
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
                List<Yt.Item> found = Search.run(this, q);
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
}
