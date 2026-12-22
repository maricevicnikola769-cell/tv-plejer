package rs.tvplejer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Početni ekran Plejer+: pretraga, pretplate, nastavi gledanje, plejliste, kanali. */
public class PlusHome extends Activity {
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Yt.Item> items = new ArrayList<>();
    private final List<Account.Channel> channels = new ArrayList<>();
    private VideoAdapter videoAdapter;
    private ChannelAdapter channelAdapter;
    private GridView grid;
    private TextView status, sectionTitle, btnAccount, btnSub;
    /** Kanal koji je trenutno otvoren (za dugme Pretplati se), inače null. */
    private String openChannelId, openChannelSub;
    private EditText query;
    private View[] chips;
    private String section = "";
    private boolean channelMode;

    // Lista kanala/plejliste koja se učitava u delovima
    private String pagedList;
    private String pagedNext;
    private boolean pagedLoading;
    /** Šta prikazati na "Nazad" (npr. iz kanala nazad na spisak kanala). */
    private Runnable back;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.p_home);
        grid = findViewById(R.id.results);
        status = findViewById(R.id.status);
        sectionTitle = findViewById(R.id.sectionTitle);
        btnAccount = findViewById(R.id.btnAccount);
        btnSub = findViewById(R.id.btnSub);
        btnSub.setOnClickListener(v -> toggleSubscription());
        query = findViewById(R.id.query);
        chips = new View[]{findViewById(R.id.chipSubs), findViewById(R.id.chipHistory), findViewById(R.id.chipLiked),
                findViewById(R.id.chipPlaylists), findViewById(R.id.chipChannels)};

        videoAdapter = new VideoAdapter(this, items, true);
        channelAdapter = new ChannelAdapter(this, channels);
        grid.setAdapter(videoAdapter);
        grid.setOnItemClickListener((p, v, pos, id) -> {
            if (channelMode) {
                Account.Channel ch = channels.get(pos);
                openChannel(ch.id, ch.title);
                return;
            }
            Yt.Item it = items.get(pos);
            if (it.playlistId != null) openPlaylist(it.playlistId, it.title);
            else PlusPlayer.open(this, it.url);
        });
        grid.setOnItemLongClickListener((p, v, pos, id) -> { itemMenu(pos); return true; });
        grid.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView v, int s) { }
            @Override public void onScroll(AbsListView v, int first, int visible, int total) {
                if (total > 0 && first + visible >= total - 4) loadMore();
            }
        });

        findViewById(R.id.chipSubs).setOnClickListener(v -> loadFeed(false));
        findViewById(R.id.chipLiked).setOnClickListener(v -> loadFeed(true));
        findViewById(R.id.chipHistory).setOnClickListener(v -> showHistory());
        findViewById(R.id.chipPlaylists).setOnClickListener(v -> showPlaylists());
        findViewById(R.id.chipChannels).setOnClickListener(v -> showChannels());
        btnAccount.setOnClickListener(v -> accountDialog());
        findViewById(R.id.btnRemote).setOnClickListener(v -> PlusRemote.open(this));
        query.setOnEditorActionListener((v, action, ev) -> {
            if (action == EditorInfo.IME_ACTION_SEARCH
                    || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                doSearch();
                return true;
            }
            return false;
        });

        if (Account.loggedIn(this)) loadFeed(false); else showHistory();
        PlusUpdate.checkOnce(this);
        showLastCrash();
    }

    @Override
    protected void onResume() {
        super.onResume();
        btnAccount.setText(Account.loggedIn(this) ? firstName(Account.userName(this)) : "Prijava");
        if ("Nastavi gledanje".equals(section)) showHistory();
    }

    @Override
    public void onBackPressed() {
        if (back != null) {
            Runnable r = back;
            back = null;
            r.run();
            return;
        }
        super.onBackPressed();
    }

    private static String firstName(String n) {
        if (n == null || n.trim().isEmpty()) return "Nalog";
        String t = n.trim();
        int sp = t.indexOf(' ');
        return sp > 0 ? t.substring(0, sp) : t;
    }

    private void select(int chipId) {
        for (View c : chips) c.setActivated(c.getId() == chipId);
        openChannelId = null;
        btnSub.setVisibility(View.GONE);
    }

    private int videoColumns() {
        return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE ? 2 : 1;
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (!channelMode) grid.setNumColumns(videoColumns());
    }

    // ---------- Prikaz liste ----------

    private void showItems(String title, List<Yt.Item> found, String message) {
        channelMode = false;
        pagedList = null;
        if (grid.getAdapter() != videoAdapter) grid.setAdapter(videoAdapter);
        grid.setNumColumns(videoColumns());
        section = title;
        sectionTitle.setText(title);
        items.clear();
        items.addAll(found);
        videoAdapter.notifyDataSetChanged();
        String m = message != null ? message : (found.isEmpty() ? "Nema rezultata." : "");
        status.setText(m);
        status.setVisibility(m.isEmpty() ? View.GONE : View.VISIBLE);
        if (!found.isEmpty()) grid.setSelection(0);
    }

    private void loading(String title, String text) {
        section = title;
        sectionTitle.setText(title);
        status.setVisibility(View.VISIBLE);
        status.setText(text);
    }

    private interface Loader { List<Yt.Item> load() throws Exception; }

    /** Učita listu u pozadini i prikaže je (ako korisnik u međuvremenu nije otišao drugde). */
    private void run(final String title, final String wait, final Loader l, final String empty) {
        loading(title, wait);
        bg.execute(() -> {
            try {
                final List<Yt.Item> found = l.load();
                main.post(() -> { if (title.equals(section)) showItems(title, found, found.isEmpty() ? empty : null); });
            } catch (Exception e) {
                main.post(() -> { if (title.equals(section)) status.setText("Greška: " + e.getMessage()); });
            }
        });
    }

    private boolean needLogin(String title, int chip) {
        select(chip);
        back = null;
        if (Account.loggedIn(this)) return false;
        showItems(title, new ArrayList<>(), "Prvo se prijavite (dugme „Prijava“ gore desno).");
        return true;
    }

    private void loadFeed(final boolean liked) {
        String title = liked ? "Sviđa mi se" : "Novo sa pretplata";
        if (needLogin(title, liked ? R.id.chipLiked : R.id.chipSubs)) return;
        run(title, liked ? "Učitavam…" : "Učitavam pretplate… (prvi put do jedan minut)",
                () -> liked ? Account.liked(this) : Account.subscriptionsFeed(this), "Nema snimaka.");
    }

    private void showHistory() {
        select(R.id.chipHistory);
        back = null;
        List<Yt.Item> list = History.items(this);
        showItems("Nastavi gledanje", list, list.isEmpty()
                ? "Ovde će biti snimci koje ste počeli da gledate. Plejer+ pamti dokle ste stigli." : null);
    }

    private void showPlaylists() {
        if (needLogin("Moje plejliste", R.id.chipPlaylists)) return;
        run("Moje plejliste", "Učitavam plejliste…", () -> ChannelApi.playlists(this),
                "Nemate nijednu plejlistu na YouTube nalogu.");
    }

    private void showChannels() {
        final String title = "Moji kanali";
        if (needLogin(title, R.id.chipChannels)) return;
        loading(title, "Učitavam kanale…");
        bg.execute(() -> {
            try {
                final List<Account.Channel> found = Account.channels(this);
                main.post(() -> {
                    if (!title.equals(section)) return;
                    channelMode = true;
                    pagedList = null;
                    channels.clear();
                    channels.addAll(found);
                    grid.setNumColumns(3);
                    grid.setAdapter(channelAdapter);
                    channelAdapter.notifyDataSetChanged();
                    sectionTitle.setText(title + " (" + found.size() + ")");
                    status.setText(found.isEmpty() ? "Ne pratite nijedan kanal." : "Tačka znači da kanal ima nov snimak.");
                });
            } catch (Exception e) {
                main.post(() -> status.setText("Greška: " + e.getMessage()));
            }
        });
    }

    /** Snimci kanala, najnoviji prvi (u delovima od po 30). */
    private void openChannel(String channelId, String name) {
        if (!Account.loggedIn(this)) { status.setText("Za kanale se prvo prijavite."); return; }
        final boolean fromList = channelMode;
        openPaged(name == null ? "Kanal" : name, ChannelApi.playlist(channelId, ChannelApi.TAB_VIDEOS, false),
                ChannelApi.playlist(channelId, ChannelApi.TAB_VIDEOS, true));
        back = fromList ? this::showChannels : null;
        showSubscribeButton(channelId);
    }

    // ---------- Pretplata na kanal ----------

    private void showSubscribeButton(final String channelId) {
        openChannelId = channelId;
        openChannelSub = null;
        btnSub.setVisibility(View.VISIBLE);
        btnSub.setText("…");
        bg.execute(() -> {
            String sub = null;
            try { sub = Account.subscriptionId(this, channelId); } catch (Exception ignored) { }
            final String s = sub;
            main.post(() -> { if (channelId.equals(openChannelId)) setSubState(s); });
        });
    }

    private void setSubState(String subscriptionId) {
        openChannelSub = subscriptionId;
        boolean on = subscriptionId != null;
        btnSub.setText(on ? "✓ Pretplaćeni ste" : "Pretplati se");
        btnSub.setBackgroundResource(on ? R.drawable.p_btn : R.drawable.p_btn_accent);
        btnSub.setTextColor(on ? 0xFFF2F2F0 : 0xFF0F1115);
    }

    private void toggleSubscription() {
        final String ch = openChannelId;
        if (ch == null) return;
        if (openChannelSub != null) {
            final String sub = openChannelSub;
            new AlertDialog.Builder(this)
                    .setTitle("Otkaži pretplatu?")
                    .setMessage("Kanal: " + section)
                    .setPositiveButton("Otkaži pretplatu", (d, w) -> runSub(ch, sub))
                    .setNegativeButton("Ne", null)
                    .show();
        } else {
            runSub(ch, null);
        }
    }

    /** subscriptionId == null: pretplati se; inače otkaži tu pretplatu. */
    private void runSub(final String channelId, final String subscriptionId) {
        btnSub.setText("…");
        bg.execute(() -> {
            String err = null, newSub = null;
            try {
                if (subscriptionId == null) {
                    Account.subscribe(this, channelId);
                    newSub = Account.subscriptionId(this, channelId);
                } else {
                    Account.unsubscribe(this, subscriptionId);
                }
            } catch (Exception e) {
                err = e.getMessage();
            }
            final String error = err, s = newSub;
            main.post(() -> {
                if (error != null) {
                    Toast.makeText(this, error, Toast.LENGTH_LONG).show();
                    if (channelId.equals(openChannelId)) setSubState(subscriptionId);
                    return;
                }
                Toast.makeText(this, subscriptionId == null ? "Pretplaćeni ste." : "Pretplata je otkazana.",
                        Toast.LENGTH_SHORT).show();
                if (channelId.equals(openChannelId)) setSubState(subscriptionId == null ? (s != null ? s : "da") : null);
            });
        });
    }

    private void openPlaylist(String playlistId, String name) {
        openPaged(name, playlistId, null);
        back = this::showPlaylists;
    }

    private void openPaged(final String title, final String list, final String fallback) {
        loading(title, "Učitavam…");
        bg.execute(() -> {
            ChannelApi.Page page = null;
            String used = list;
            try {
                page = ChannelApi.videos(this, list, null);
            } catch (Exception e) {
                if (fallback != null) {
                    try { page = ChannelApi.videos(this, fallback, null); used = fallback; } catch (Exception ignored) { }
                }
            }
            final ChannelApi.Page p = page;
            final String usedList = used;
            main.post(() -> {
                if (!title.equals(section)) return;
                if (p == null) { status.setText("Ne mogu da učitam snimke."); return; }
                showItems(title, p.items, p.items.isEmpty() ? "Nema snimaka." : null);
                pagedList = usedList;
                pagedNext = p.next;
            });
        });
    }

    private void loadMore() {
        if (pagedList == null || pagedNext == null || pagedLoading) return;
        pagedLoading = true;
        final String list = pagedList, token = pagedNext, title = section;
        bg.execute(() -> {
            try {
                final ChannelApi.Page p = ChannelApi.videos(this, list, token);
                main.post(() -> {
                    pagedLoading = false;
                    if (!title.equals(section) || !list.equals(pagedList)) return;
                    items.addAll(p.items);
                    videoAdapter.notifyDataSetChanged();
                    pagedNext = p.next;
                });
            } catch (Exception e) {
                main.post(() -> pagedLoading = false);
            }
        });
    }

    private void doSearch() {
        final String q = query.getText().toString().trim();
        if (q.isEmpty()) return;
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(query.getWindowToken(), 0);
        if (q.contains("youtu") && ImageLoader.videoId(q) != null) { // nalepljen link
            PlusPlayer.open(this, q);
            return;
        }
        select(-1);
        back = null;
        run("Rezultati: " + q, "Tražim…", () -> Search.run(this, q), "Nema rezultata.");
    }

    // ---------- Snimak: dodatne opcije ----------

    private void itemMenu(int pos) {
        if (channelMode || pos < 0 || pos >= items.size()) return;
        final Yt.Item it = items.get(pos);
        if (it.playlistId != null) return;
        final String chId = ChannelApi.channelId(it.channelUrl);
        List<String> opts = new ArrayList<>();
        opts.add("Pusti");
        opts.add("Pusti na TV-u");
        if (chId != null) opts.add("Otvori kanal" + (it.channel == null || it.channel.isEmpty() ? "" : ": " + it.channel));
        if (chId != null && Account.loggedIn(this)) opts.add("Pretplati se na kanal");
        new AlertDialog.Builder(this)
                .setTitle(it.title)
                .setItems(opts.toArray(new String[0]), (d, w) -> {
                    if (w == 0) PlusPlayer.open(this, it.url);
                    else if (w == 1) sendToTv(it.url);
                    else if (w == 2) { openChannel(chId, it.channel); back = null; }
                    else quickSubscribe(chId);
                })
                .show();
    }

    private void quickSubscribe(final String channelId) {
        bg.execute(() -> {
            String msg;
            try {
                Account.subscribe(this, channelId);
                msg = "Pretplaćeni ste.";
            } catch (Exception e) {
                msg = e.getMessage();
            }
            final String m = msg;
            main.post(() -> Toast.makeText(this, m, Toast.LENGTH_LONG).show());
        });
    }

    private void sendToTv(final String url) {
        Toast.makeText(this, "Tražim TV plejer…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String msg;
            boolean ok = false;
            try {
                PlusTv.play(this, url, History.position(this, url));
                msg = "Pušta se na TV-u.";
                ok = true;
            } catch (Exception e) {
                msg = e.getMessage();
            }
            final String m = msg;
            final boolean success = ok;
            runOnUiThread(() -> {
                Toast.makeText(this, m, Toast.LENGTH_LONG).show();
                if (success) PlusRemote.open(this);
            });
        }).start();
    }

    /** Ako se aplikacija prošli put srušila, prikaži razlog (za popravku). */
    private void showLastCrash() {
        java.io.File f = new java.io.File(getFilesDir(), "greska.txt");
        if (!f.exists()) return;
        String text;
        try {
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            byte[] b = new byte[(int) f.length()];
            int n = in.read(b);
            in.close();
            text = new String(b, 0, Math.max(0, n), "UTF-8");
        } catch (Exception e) {
            text = String.valueOf(e);
        }
        f.delete();
        final String report = text;
        new AlertDialog.Builder(this)
                .setTitle("Plejer+ se prošli put zatvorio")
                .setMessage("Pošaljite sliku ovog ekrana da popravim grešku:\n\n" + report)
                .setPositiveButton("Kopiraj", (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("greska", report));
                    Toast.makeText(this, "Kopirano.", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Zatvori", null)
                .show();
    }

    // ---------- Nalog ----------

    private void accountDialog() {
        if (!Account.configured()) {
            Toast.makeText(this, "Prijava nije podešena (nedostaju Google ključevi).", Toast.LENGTH_LONG).show();
            return;
        }
        if (Account.loggedIn(this)) {
            new AlertDialog.Builder(this)
                    .setTitle(Account.userName(this))
                    .setMessage("Prijavljeni ste. Pretplate, kanali i plejliste dolaze sa ovog naloga.")
                    .setPositiveButton("U redu", null)
                    .setNegativeButton("Odjavi se", (d, w) -> {
                        Account.logout(this);
                        btnAccount.setText("Prijava");
                        showHistory();
                    })
                    .show();
            return;
        }
        Toast.makeText(this, "Pokrećem prijavu…", Toast.LENGTH_SHORT).show();
        bg.execute(() -> {
            try {
                final JSONObject o = Account.start();
                main.post(() -> showLoginCode(o.optString("user_code"), o.optString("verification_url")));
            } catch (Exception e) {
                main.post(() -> Toast.makeText(this, "Greška: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private AlertDialog loginDialog;

    /** Google prijava za uređaje: kod se upiše na Google stranici. */
    private void showLoginCode(final String code, final String link) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("kod", code));
        loginDialog = new AlertDialog.Builder(this)
                .setTitle("Prijava")
                .setMessage("1. Pritisnite „Otvori Google“.\n2. Kad Google zatraži kod, upišite (već je kopiran):\n\n"
                        + code + "\n\n3. Potvrdite nalog i vratite se ovde.")
                .setPositiveButton("Otvori Google", null)
                .setNegativeButton("Otkaži", null)
                .create();
        loginDialog.setOnShowListener(d -> loginDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v ->
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(link)))));
        loginDialog.show();
        pollLogin(1000); // ako je kod već potvrđen, prijava se završi odmah
    }

    private void pollLogin() { pollLogin(4000); }

    private void pollLogin(long delay) {
        main.postDelayed(() -> {
            if (loginDialog == null || !loginDialog.isShowing()) return;
            bg.execute(() -> {
                final String state = Account.poll(this);
                main.post(() -> {
                    if ("ok".equals(state)) {
                        loginDialog.dismiss();
                        btnAccount.setText(firstName(Account.userName(this)));
                        Toast.makeText(this, "Prijavljeni ste: " + Account.userName(this), Toast.LENGTH_LONG).show();
                        loadFeed(false);
                    } else {
                        pollLogin();
                    }
                });
            });
        }, delay);
    }
}
