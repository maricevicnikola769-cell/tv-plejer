package rs.tvplejer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.widget.AbsListView;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.Image;
import org.schabi.newpipe.extractor.ListExtractor;
import org.schabi.newpipe.extractor.Page;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.channel.ChannelInfo;
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo;
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Stranica kanala: svi snimci, prenosi uživo i kratki snimci. */
public class ChannelActivity extends Activity {
    private static final String EXTRA_URL = "url", EXTRA_NAME = "name",
            EXTRA_PLAYLIST = "playlist", EXTRA_THUMB = "thumb", EXTRA_INFO = "info";

    /** Ista stranica, ali za vašu plejlistu. */
    public static void openPlaylist(Context c, String playlistId, String title, String thumb, String info) {
        c.startActivity(new Intent(c, ChannelActivity.class)
                .putExtra(EXTRA_PLAYLIST, playlistId).putExtra(EXTRA_NAME, title)
                .putExtra(EXTRA_THUMB, thumb).putExtra(EXTRA_INFO, info));
    }

    public static void open(Context c, String url, String name) {
        if (url == null || url.isEmpty()) {
            Toast.makeText(c, "Kanal ovog snimka nije poznat.", Toast.LENGTH_SHORT).show();
            return;
        }
        c.startActivity(new Intent(c, ChannelActivity.class)
                .putExtra(EXTRA_URL, url).putExtra(EXTRA_NAME, name));
    }

    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final List<Yt.Item> items = new ArrayList<>();
    private VideoAdapter adapter;
    private GridView grid;
    private TextView status, name, subs;
    private TextView[] tabViews;
    private final ListLinkHandler[] tabs = new ListLinkHandler[3]; // snimci, uživo, kratki
    private int currentTab = -1;
    private Page next;
    private volatile boolean loading;
    private int generation; // da stari odgovori ne pomešaju kartice

    // Preko Google naloga (manje anonimnih zahteva ka YouTube-u)
    private boolean useApi;
    private String channelId;
    private String apiNext;
    private boolean apiAll; // ako lista samo "običnih" snimaka ne postoji, uzimamo sve
    private String playlistId; // ako je otvorena plejlista umesto kanala

    private String listFor(int tab, boolean all) {
        return playlistId != null ? playlistId : ChannelApi.playlist(channelId, tab, all);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_channel);
        grid = findViewById(R.id.results);
        status = findViewById(R.id.status);
        name = findViewById(R.id.channelName);
        subs = findViewById(R.id.channelSubs);
        tabViews = new TextView[]{findViewById(R.id.tabVideos), findViewById(R.id.tabLive), findViewById(R.id.tabShorts)};
        String startName = getIntent().getStringExtra(EXTRA_NAME);
        name.setText(startName == null ? "" : startName);
        setLetter(startName);

        adapter = new VideoAdapter(this, items, false);
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((p, v, pos, id) -> PlayerActivity.play(this, items.get(pos).url));
        grid.setOnItemLongClickListener((p, v, pos, id) -> { showMenu(pos); return true; });
        grid.setOnKeyListener((v, code, ev) -> {
            if (code == KeyEvent.KEYCODE_MENU && ev.getAction() == KeyEvent.ACTION_UP) {
                showMenu(grid.getSelectedItemPosition());
                return true;
            }
            return false;
        });
        grid.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView v, int state) { }
            @Override public void onScroll(AbsListView v, int first, int visible, int total) {
                if (total > 0 && first + visible >= total - 6) loadMore();
            }
        });
        for (int i = 0; i < tabViews.length; i++) {
            final int idx = i;
            tabViews[i].setOnClickListener(v -> selectTab(idx));
            tabViews[i].setVisibility(View.GONE);
        }
        findViewById(R.id.playAll).setOnClickListener(v -> playAll());

        playlistId = getIntent().getStringExtra(EXTRA_PLAYLIST);
        if (playlistId != null) {
            useApi = true;
            String info = getIntent().getStringExtra(EXTRA_INFO);
            subs.setText(info == null ? "Plejlista" : "Plejlista · " + info);
            String thumb = getIntent().getStringExtra(EXTRA_THUMB);
            if (thumb != null) ImageLoader.loadRound((ImageView) findViewById(R.id.avatar), thumb);
            selectTab(0); // kartice se ne prikazuju
            return;
        }
        status.setText("Učitavam kanal…");
        final String url = getIntent().getStringExtra(EXTRA_URL);
        channelId = ChannelApi.channelId(url);
        if (channelId != null && Account.loggedIn(this)) {
            bg.execute(() -> {
                try {
                    final ChannelApi.Info info = ChannelApi.info(this, channelId);
                    runOnUiThread(() -> {
                        useApi = true;
                        name.setText(info.name);
                        setLetter(info.name);
                        subs.setText(info.subs >= 0 ? formatCount(info.subs) + " pretplatnika" : "");
                        if (info.avatar != null) ImageLoader.loadRound((ImageView) findViewById(R.id.avatar), info.avatar);
                        for (TextView t : tabViews) t.setVisibility(View.VISIBLE);
                        selectTab(0);
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> loadAnonymous(url)); // nalog ne radi: probamo bez njega
                }
            });
        } else {
            loadAnonymous(url);
        }
    }

    /** Stari način, bez naloga (preko NewPipe-a). */
    private void loadAnonymous(final String url) {
        useApi = false;
        bg.execute(() -> {
            try {
                final ChannelInfo info = ChannelInfo.getInfo(ServiceList.YouTube, url);
                for (ListLinkHandler h : info.getTabs()) {
                    List<String> f = h.getContentFilters();
                    if (f.contains(ChannelTabs.VIDEOS)) tabs[0] = h;
                    else if (f.contains(ChannelTabs.LIVESTREAMS)) tabs[1] = h;
                    else if (f.contains(ChannelTabs.SHORTS)) tabs[2] = h;
                }
                final String avatar = bestImage(info.getAvatars());
                runOnUiThread(() -> {
                    name.setText(info.getName());
                    setLetter(info.getName());
                    long n = info.getSubscriberCount();
                    subs.setText(n >= 0 ? formatCount(n) + " pretplatnika" : "");
                    if (avatar != null) ImageLoader.loadRound((ImageView) findViewById(R.id.avatar), avatar);
                    for (int i = 0; i < tabs.length; i++) {
                        tabViews[i].setVisibility(tabs[i] != null ? View.VISIBLE : View.GONE);
                    }
                    int first = tabs[0] != null ? 0 : tabs[1] != null ? 1 : tabs[2] != null ? 2 : -1;
                    if (first < 0) status.setText("Ovaj kanal nema snimaka.");
                    else selectTab(first);
                });
            } catch (Exception e) {
                runOnUiThread(() -> status.setText("Greška pri otvaranju kanala: " + e.getMessage()));
            }
        });
    }

    private void setLetter(String n) {
        String t = n == null ? "" : n.trim();
        ((TextView) findViewById(R.id.letter)).setText(
                t.isEmpty() ? "" : t.substring(0, 1).toUpperCase(Locale.getDefault()));
    }

    private void selectTab(final int idx) {
        if (useApi) { selectTabApi(idx); return; }
        if (tabs[idx] == null) return;
        currentTab = idx;
        for (int i = 0; i < tabViews.length; i++) tabViews[i].setActivated(i == idx);
        final int gen = ++generation;
        items.clear();
        adapter.notifyDataSetChanged();
        next = null;
        loading = true;
        status.setVisibility(View.VISIBLE);
        status.setText("Učitavam…");
        final ListLinkHandler h = tabs[idx];
        bg.execute(() -> {
            try {
                ChannelTabInfo ti = ChannelTabInfo.getInfo(ServiceList.YouTube, h);
                final List<Yt.Item> found = convert(ti.getRelatedItems());
                final Page nextPage = ti.getNextPage();
                runOnUiThread(() -> {
                    if (gen != generation) return;
                    items.addAll(found);
                    adapter.notifyDataSetChanged();
                    next = nextPage;
                    loading = false;
                    status.setText(items.isEmpty() ? "Nema snimaka." : "");
                    status.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
                    if (!items.isEmpty()) { grid.setSelection(0); grid.requestFocus(); }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (gen != generation) return;
                    loading = false;
                    status.setText("Greška: " + e.getMessage());
                });
            }
        });
    }

    private void selectTabApi(final int idx) {
        currentTab = idx;
        for (int i = 0; i < tabViews.length; i++) tabViews[i].setActivated(i == idx);
        final int gen = ++generation;
        items.clear();
        adapter.notifyDataSetChanged();
        apiNext = null;
        apiAll = false;
        loading = true;
        status.setVisibility(View.VISIBLE);
        status.setText("Učitavam…");
        bg.execute(() -> {
            ChannelApi.Page page;
            boolean all = false;
            try {
                page = ChannelApi.videos(this, listFor(idx, false), null);
            } catch (Exception e) {
                page = null;
            }
            if (page == null && idx == ChannelApi.TAB_VIDEOS) {
                try { // lista "običnih" ne postoji: prikaži sve snimke kanala
                    page = ChannelApi.videos(this, listFor(idx, true), null);
                    all = true;
                } catch (Exception e2) {
                    page = null;
                }
            }
            final ChannelApi.Page result = page;
            final boolean usedAll = all;
            runOnUiThread(() -> {
                if (gen != generation) return;
                loading = false;
                apiAll = usedAll;
                if (result == null) {
                    status.setText("Nema snimaka.");
                    return;
                }
                items.addAll(result.items);
                adapter.notifyDataSetChanged();
                apiNext = result.next;
                status.setText(items.isEmpty() ? "Nema snimaka." : "");
                status.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
                if (!items.isEmpty()) { grid.setSelection(0); grid.requestFocus(); }
            });
        });
    }

    private void loadMoreApi() {
        if (loading || currentTab < 0 || apiNext == null) return;
        loading = true;
        final int gen = generation;
        final String token = apiNext;
        final String list = listFor(currentTab, apiAll);
        bg.execute(() -> {
            try {
                final ChannelApi.Page p = ChannelApi.videos(this, list, token);
                runOnUiThread(() -> {
                    if (gen != generation) return;
                    items.addAll(p.items);
                    adapter.notifyDataSetChanged();
                    apiNext = p.next;
                    loading = false;
                });
            } catch (Exception e) {
                runOnUiThread(() -> { if (gen == generation) loading = false; });
            }
        });
    }

    /** Kad stignete do dna, učitava sledeću grupu snimaka. */
    private void loadMore() {
        if (useApi) { loadMoreApi(); return; }
        if (loading || currentTab < 0 || !Page.isValid(next)) return;
        loading = true;
        final int gen = generation;
        final ListLinkHandler h = tabs[currentTab];
        final Page page = next;
        bg.execute(() -> {
            try {
                ListExtractor.InfoItemsPage<InfoItem> p = ChannelTabInfo.getMoreItems(ServiceList.YouTube, h, page);
                final List<Yt.Item> found = convert(p.getItems());
                final Page nextPage = p.getNextPage();
                runOnUiThread(() -> {
                    if (gen != generation) return;
                    items.addAll(found);
                    adapter.notifyDataSetChanged();
                    next = nextPage;
                    loading = false;
                });
            } catch (Exception e) {
                runOnUiThread(() -> { if (gen == generation) loading = false; });
            }
        });
    }

    private static List<Yt.Item> convert(List<InfoItem> list) {
        List<Yt.Item> out = new ArrayList<>();
        if (list == null) return out;
        for (InfoItem it : list) {
            if (it instanceof StreamInfoItem) out.add(Yt.fromStream((StreamInfoItem) it));
        }
        return out;
    }

    private void showMenu(final int pos) {
        if (pos < 0 || pos >= items.size()) return;
        final Yt.Item it = items.get(pos);
        new AlertDialog.Builder(this, AlertDialog.THEME_HOLO_DARK)
                .setTitle(it.title)
                .setItems(new String[]{"Pusti", "Dodaj u red"}, (d, which) -> {
                    if (which == 0) PlayerActivity.play(this, it.url);
                    else {
                        PlayQueue.add(it.url, it.title);
                        Toast.makeText(this, "Dodato u red (" + PlayQueue.size() + ")", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    /** Pušta prvi snimak, a ostale stavlja u red (red se prvo isprazni). */
    private void playAll() {
        if (items.isEmpty()) return;
        PlayQueue.clear();
        for (int i = 1; i < items.size(); i++) PlayQueue.add(items.get(i).url, items.get(i).title);
        Toast.makeText(this, "Puštam redom " + items.size() + " snimaka", Toast.LENGTH_SHORT).show();
        PlayerActivity.play(this, items.get(0).url);
    }

    /** Najmanja slika visine bar 100 tačaka (dovoljno za krug), inače poslednja. */
    private static String bestImage(List<Image> images) {
        if (images == null || images.isEmpty()) return null;
        String best = null;
        int bestH = Integer.MAX_VALUE;
        for (Image im : images) {
            int h = im.getHeight();
            if (h >= 100 && h < bestH) { best = im.getUrl(); bestH = h; }
        }
        return best != null ? best : images.get(images.size() - 1).getUrl();
    }

    private static String formatCount(long n) {
        if (n >= 1_000_000) return String.format(Locale.ROOT, "%.1f mil.", n / 1_000_000.0).replace('.', ',').replace(",0 ", " ").replace("mil,", "mil.");
        if (n >= 1_000) return (n / 1000) + " hilj.";
        return String.valueOf(n);
    }
}
