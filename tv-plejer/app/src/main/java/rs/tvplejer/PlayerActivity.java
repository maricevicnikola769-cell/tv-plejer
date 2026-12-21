package rs.tvplejer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.DefaultLoadControl;
import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.PlaybackException;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.source.MediaSource;
import com.google.android.exoplayer2.source.MergingMediaSource;
import com.google.android.exoplayer2.source.ProgressiveMediaSource;
import com.google.android.exoplayer2.source.SingleSampleMediaSource;
import com.google.android.exoplayer2.ui.SubtitleView;
import com.google.android.exoplayer2.util.MimeTypes;
import com.google.android.exoplayer2.ui.StyledPlayerView;
import com.google.android.exoplayer2.upstream.HttpDataSource;
import com.google.android.exoplayer2.upstream.DefaultDataSource;
import com.google.android.exoplayer2.upstream.DefaultHttpDataSource;
import com.google.android.exoplayer2.source.hls.HlsMediaSource;
import com.google.android.exoplayer2.trackselection.DefaultTrackSelector;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class PlayerActivity extends Activity {
    private static final String EXTRA_URL = "url";
    static final String EXTRA_START = "start";
    private static volatile PlayerActivity current;

    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private ExoPlayer player;
    private StyledPlayerView view;
    private TextView overlay;
    private Yt.Playback playback;
    private int trackIndex = 0;
    private String loadingUrl;
    private boolean destroyed = false;
    /** Snimak je predat SmartTube-u; kad se vratite (Nazad), nastavljamo red. */
    private boolean handedOff = false;
    /** Naslov iz reda (poznat pre učitavanja), da daljinski zna šta se pušta. */
    private String queueTitle;
    /** Pozicija od koje treba nastaviti posle ponovnog učitavanja (npr. promena kvaliteta). */
    private long resumeAtMs = 0;
    /** Koliko puta smo za trenutni snimak ponovo pokusali posle greske 403. */
    private int retry = 0;
    private static final int MAX_RETRY = 3;

    private DefaultTrackSelector selector;
    /** Izabrani titl (-1 = isključeni). */
    private int subIndex = -1;
    /** Sponzorski delovi trenutnog snimka (SponsorBlock). */
    private volatile List<SponsorBlock.Segment> segments = new ArrayList<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int ticks;

    /** Tajmer za spavanje: vreme gašenja (0 = isključen) ili "posle ovog snimka". */
    private static long sleepAt = 0;
    private static boolean sleepAfterCurrent = false;

    /** Svake sekunde: preskakanje sponzorskih delova, pamćenje pozicije, tajmer. */
    /** Odbrojavanje 0–100 % dok se snimak učitava pre puštanja. */
    private boolean startedOnce, showingProgress;
    private String infoMsg; // naslov i napomene; prikažu se kad snimak krene
    private final Runnable progress = new Runnable() {
        @Override public void run() {
            handler.postDelayed(this, 500);
            if (playback == null || playback.hlsUrl != null) return;
            if (player.isPlaying()) {
                startedOnce = true;
                if (showingProgress) {
                    showingProgress = false;
                    if (infoMsg != null) showMessage(infoMsg, 5000); else overlay.setVisibility(TextView.GONE);
                }
                return;
            }
            if (!player.getPlayWhenReady() || player.getPlaybackState() != Player.STATE_BUFFERING) return;
            long need = startedOnce ? 5000 : 15000; // isto kao podešavanje plejera
            long ahead = Math.max(0, player.getBufferedPosition() - player.getCurrentPosition());
            int pct = (int) Math.min(99, ahead * 100 / need);
            showingProgress = true;
            showMessage((startedOnce ? "Učitavam dalje… " : "Učitavam snimak… ") + pct + " %", 0);
        }
    };

    private long lastBuffered = -1;
    private int stuckSeconds;

    /**
     * Ako snimak "čeka" a ništa novo ne stiže 8 sekundi, veza sa YouTube-om je zapela:
     * ponovo je otvaramo na istom mestu (isto kao ručno pauza/pusti, samo automatski).
     */
    private void unstick() {
        if (playback == null || !player.getPlayWhenReady() || player.getPlaybackState() != Player.STATE_BUFFERING) {
            stuckSeconds = 0;
            lastBuffered = -1;
            return;
        }
        long buf = player.getBufferedPosition();
        if (buf != lastBuffered) {
            lastBuffered = buf;
            stuckSeconds = 0;
        } else if (++stuckSeconds >= 8) {
            stuckSeconds = 0;
            player.seekTo(player.getCurrentPosition());
        }
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (destroyed) return;
            handler.postDelayed(this, 1000);
            if (sleepAt > 0 && System.currentTimeMillis() >= sleepAt) {
                sleepAt = 0;
                goToSleep();
                return;
            }
            unstick();
            if (playback == null || playback.hlsUrl != null || !player.isPlaying()) return;
            long pos = player.getCurrentPosition();
            for (SponsorBlock.Segment sg : segments) {
                if (pos >= sg.startMs && pos < sg.endMs - 500) {
                    player.seekTo(sg.endMs);
                    showMessage(SponsorBlock.label(sg.category), 2500);
                    break;
                }
            }
            if (++ticks % 5 == 0) saveHistory();
        }
    };

    /** Pokreće snimak na TV-u (iz liste ili sa telefona). */
    public static void play(Context ctx, String url) { play(ctx, url, 0); }

    /** startSec > 0: nastavi od te sekunde (npr. kad telefon prebaci snimak na TV). */
    public static void play(Context ctx, String url, long startSec) {
        Intent i = new Intent(ctx, PlayerActivity.class);
        i.putExtra(EXTRA_URL, url);
        if (startSec > 0) i.putExtra(EXTRA_START, startSec);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(i);
    }

    public static PlayerActivity current() { return current; }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        view = new StyledPlayerView(this);
        root.addView(view, new FrameLayout.LayoutParams(-1, -1));

        overlay = new TextView(this);
        overlay.setTextColor(Color.WHITE);
        overlay.setTextSize(20);
        overlay.setBackgroundColor(0xCC0F1115);
        overlay.setPadding(32, 20, 32, 20);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.LEFT);
        lp.setMargins(40, 40, 40, 40);
        root.addView(overlay, lp);
        setContentView(root);

        // Veći bafer: učitava do 2 minuta unapred, kreće posle 2,5 s
        // (najviše 32 MB u memoriji, jer stari box ima malo RAM-a)
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(30000, 120000, 15000, 5000) // kreni kad ima 15 s snimka (ređi zastoji)
                .setTargetBufferBytes(32 * 1024 * 1024)
                .build();
        // Prenosi uživo nude i visoke rezolucije; stari box glatko pušta do 480p
        selector = new DefaultTrackSelector(this);
        selector.setParameters(selector.buildUponParameters().setMaxVideoSize(854, 480));
        player = new ExoPlayer.Builder(this).setLoadControl(loadControl)
                .setTrackSelector(selector).build();
        view.setPlayer(player);
        SubtitleView sv = view.getSubtitleView();
        if (sv != null) sv.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * 1.25f);
        player.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int state) {
                // Snimak je završen: pusti sledeći iz reda
                if (state == Player.STATE_ENDED) {
                    if (loadingUrl != null) History.remove(PlayerActivity.this, loadingUrl);
                    if (sleepAfterCurrent) {
                        sleepAfterCurrent = false;
                        goToSleep();
                    } else {
                        playNext();
                    }
                }
            }

            @Override public void onPlayerError(PlaybackException e) {
                // YouTube je odbio vezu (403): probaj nove adrese i druge formate
                if (is403(e) && retry < MAX_RETRY && loadingUrl != null) {
                    retry++;
                    // 1. put: iste postavke, nove adrese (najčešće uspe, kvalitet ostaje)
                    // 2. put: stepen slabiji video;  3. put: obični 360p
                    int mode = retry == 1 ? Yt.MODE_NORMAL : retry == 2 ? Yt.MODE_SMALL : Yt.MODE_MUXED;
                    final int keep = retry;
                    String url = loadingUrl;
                    showMessage("YouTube je odbio snimak, pokušavam ponovo (" + retry + "/" + MAX_RETRY + ")…", 0);
                    load(url, mode);
                    retry = keep;
                    return;
                }
                if (is403(e)) {
                    showMessage("YouTube je odbio ovaj snimak (403), i posle " + (MAX_RETRY + 1)
                            + " pokušaja.\nProbajte ponovo kasnije ili pustite snimak u SmartTube-u.", 0);
                    return;
                }
                Throwable c = e.getCause();
                showMessage("Greška pri puštanju: " + e.getErrorCodeName()
                        + (c != null ? "\n" + c.getClass().getSimpleName() + ": " + c.getMessage() : ""), 0);
            }
        });
        current = this;
        handler.postDelayed(tick, 1000);
        handler.postDelayed(progress, 500);
        resumeAtMs = getIntent().getLongExtra(EXTRA_START, 0) * 1000;
        load(getIntent().getStringExtra(EXTRA_URL));
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handedOff = false;
        queueTitle = null;
        resumeAtMs = intent.getLongExtra(EXTRA_START, 0) * 1000;
        load(intent.getStringExtra(EXTRA_URL));
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        // Vratili ste se iz SmartTube-a: pusti sledeći iz reda, ili zatvori plejer
        if (handedOff) {
            handedOff = false;
            if (PlayQueue.peek() != null) playNext();
            else finish();
        }
    }

    @Override
    protected void onDestroy() {
        saveHistory();
        handler.removeCallbacksAndMessages(null);
        destroyed = true;
        if (current == this) current = null;
        player.release();
        bg.shutdownNow();
        super.onDestroy();
    }

    private void load(final String url) {
        retry = 0;
        load(url, Yt.MODE_NORMAL);
    }

    private void load(final String url, final int mode) {
        if (url == null) return;
        if (!url.equals(loadingUrl)) saveHistory(); // pamtimo dokle smo stigli u prethodnom
        loadingUrl = url;
        player.stop();
        startedOnce = false;
        infoMsg = null;
        playback = null;
        segments = new ArrayList<>();
        showMessage("Učitavam…", 0);
        bg.execute(() -> {
            try {
                Yt.Playback p = Yt.resolve(url, mode);
                runOnUiThread(() -> {
                    // Korisnik je u međuvremenu izašao ili pustio drugi snimak
                    if (destroyed || !url.equals(loadingUrl)) return;
                    playback = p;
                    trackIndex = p.tracks.isEmpty() ? 0 : Yt.preferredTrack(p.tracks);
                    subIndex = preferredSub(p.subs);
                    long at = resumeAtMs;
                    resumeAtMs = 0;
                    boolean resumed = false;
                    if (at == 0 && p.hlsUrl == null) {
                        long saved = History.position(PlayerActivity.this, url);
                        if (saved > 0) { at = saved * 1000; resumed = true; }
                    }
                    start(at);
                    fetchSegments(url);
                    String msg = p.title;
                    if (resumed) msg += "\nNastavljam od " + History.fmt(at / 1000) + "   (MENU → Od početka)";
                    if (subIndex >= 0) msg += "\nTitlovi: " + p.subs.get(subIndex).name;
                    if (p.hlsUrl != null) msg += "\n● UŽIVO";
                    if (mode != Yt.MODE_NORMAL) msg += "\n(slabiji kvalitet, YouTube je odbio prvi format."
                            + " Pritisnite MENU → Kvalitet da probate ponovo.)";
                    if (p.tracks.size() > 1) msg += "\nZvuk: " + p.tracks.get(trackIndex).name
                            + "   (taster MENU = promena jezika)";
                    PlayQueue.Entry nxt = PlayQueue.peek();
                    if (nxt != null) msg += "\nSledeće: " + nxt.title;
                    infoMsg = msg;
                    showMessage(msg, 6000);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (!destroyed && url.equals(loadingUrl)) {
                        if (isBotBlock(e) && openInSmartTube(url)) {
                            handedOff = true;
                            showMessage("Snimak se pušta u SmartTube-u (YouTube trenutno blokira TV plejer).\n"
                                    + "Kad završi, pritisnite Nazad: nastavljam sa sledećim iz reda.", 0);
                            android.widget.Toast.makeText(getApplicationContext(),
                                    "YouTube trenutno blokira TV plejer. Puštam u SmartTube-u.",
                                    android.widget.Toast.LENGTH_LONG).show();
                            return;
                        }
                        showMessage("Ne mogu da učitam snimak:\n" + e.getMessage(), 0);
                    }
                });
            }
        });
    }

    /** YouTube traži "potvrdite da niste bot" (blokada adrese). */
    private static boolean isBotBlock(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String m = String.valueOf(t.getMessage()) + " " + t.getClass().getSimpleName();
            if (m.contains("LOGIN_REQUIRED") || m.contains("not a bot") || m.contains("SignInConfirmNotBot")) return true;
        }
        return false;
    }

    /** Ako je SmartTube instaliran, pušta snimak u njemu. */
    private boolean openInSmartTube(String url) {
        android.content.pm.PackageManager pm = getPackageManager();
        // 1) Ko sve na uređaju otvara YouTube linkove? Tražimo SmartTube među njima.
        String[] links = {url, "vnd.youtube:" + ImageLoader.videoId(url)};
        for (String link : links) {
            try {
                Intent probe = new Intent(Intent.ACTION_VIEW, Uri.parse(link));
                for (android.content.pm.ResolveInfo ri : pm.queryIntentActivities(probe, 0)) {
                    String pkg = ri.activityInfo.packageName;
                    if (!isSmartTube(pkg)) continue;
                    Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(link));
                    i.setClassName(pkg, ri.activityInfo.name);
                    // bez NEW_TASK: Nazad iz SmartTube-a vraća u TV plejer
                    startActivity(i);
                    return true;
                }
            } catch (Exception ignored) { }
        }
        // 2) Poznata imena paketa, sa linkom
        String[] pkgs = {"com.teamsmart.videomanager.tv", "com.liskovsoft.smarttubetv.beta", "com.liskovsoft.smarttubetv"};
        for (String pkg : pkgs) {
            try {
                pm.getPackageInfo(pkg, 0);
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                i.setPackage(pkg);
                startActivity(i);
                return true;
            } catch (Exception ignored) { }
        }
        // 3) Bar otvori SmartTube
        for (android.content.pm.ApplicationInfo ai : pm.getInstalledApplications(0)) {
            if (!isSmartTube(ai.packageName)) continue;
            Intent launch = pm.getLaunchIntentForPackage(ai.packageName);
            if (launch == null) continue;
            try {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(launch);
                return true;
            } catch (Exception ignored) { }
        }
        return false;
    }

    private static boolean isSmartTube(String pkg) {
        String p = pkg.toLowerCase(java.util.Locale.ROOT);
        return p.contains("smarttube") || p.contains("videomanager") || p.contains("liskovsoft");
    }

    private void start(long positionMs) {
        if (playback == null) return;
        if (playback.hlsUrl != null) {
            DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                    .setUserAgent(HttpDownloader.BROWSER_UA)
                    .setAllowCrossProtocolRedirects(true);
            player.setMediaSource(new HlsMediaSource.Factory(http)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(playback.hlsUrl))));
            player.prepare();
            player.setPlayWhenReady(true);
            return;
        }
        List<MediaSource> parts = new ArrayList<>();
        parts.add(source(playback.videoUrl));
        if (!playback.muxed && !playback.tracks.isEmpty()) {
            parts.add(source(playback.tracks.get(trackIndex).url));
        }
        if (subIndex >= 0 && subIndex < playback.subs.size() && playback.subs.get(subIndex).url == null) {
            translateSub(subIndex); // pustimo snimak odmah, titl stiže kad se prevede
        } else if (subIndex >= 0 && subIndex < playback.subs.size()) {
            Yt.Sub sub = playback.subs.get(subIndex);
            MediaItem.SubtitleConfiguration cfg = new MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub.url))
                    .setMimeType(MimeTypes.TEXT_VTT)
                    .setLanguage(sub.lang)
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .build();
            DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                    .setUserAgent(HttpDownloader.BROWSER_UA)
                    .setAllowCrossProtocolRedirects(true);
            DefaultDataSource.Factory any = new DefaultDataSource.Factory(this, http); // i lokalni fajl (prevod)
            parts.add(new SingleSampleMediaSource.Factory(any).createMediaSource(cfg, C.TIME_UNSET));
            selector.setParameters(selector.buildUponParameters().setPreferredTextLanguage(sub.lang));
        }
        MediaSource src = parts.size() == 1 ? parts.get(0)
                : new MergingMediaSource(parts.toArray(new MediaSource[0]));
        player.setMediaSource(src);
        player.prepare();
        if (positionMs > 0) player.seekTo(positionMs);
        player.setPlayWhenReady(true);
    }

    private static boolean is403(Throwable t) {
        while (t != null) {
            if (t instanceof HttpDataSource.InvalidResponseCodeException
                    && ((HttpDataSource.InvalidResponseCodeException) t).responseCode == 403) {
                return true;
            }
            t = t.getCause();
        }
        return false;
    }

    private MediaSource source(String url) {
        // Isti način slanja zahteva kao u NewPipe-u (POST, parametar "rn",
        // ispravan User-Agent), inače YouTube vraća grešku 403
        YoutubeHttpDataSource.Factory yt = new YoutubeHttpDataSource.Factory()
                .setRangeParameterEnabled(false)
                .setRnParameterEnabled(true)
                .setConnectTimeoutMs(20000)
                .setReadTimeoutMs(30000);
        return new ProgressiveMediaSource.Factory(yt)
                .createMediaSource(MediaItem.fromUri(Uri.parse(url)));
    }

    private void showMessage(String text, long hideAfterMs) {
        overlay.setText(text);
        overlay.setVisibility(TextView.VISIBLE);
        overlay.removeCallbacks(hideOverlay);
        if (hideAfterMs > 0) overlay.postDelayed(hideOverlay, hideAfterMs);
    }

    private final Runnable hideOverlay = () -> overlay.setVisibility(TextView.GONE);

    // ---------- Jezik zvuka ----------

    private void showMenu() {
        String subName = playback != null && subIndex >= 0 && subIndex < playback.subs.size()
                ? playback.subs.get(subIndex).name : "isključeni";
        String[] items = {"Jezik zvuka", "Titlovi: " + subName, "Kvalitet: " + Yt.MAX_HEIGHT + "p",
                "Tajmer za spavanje: " + sleepText(), "Od početka"};
        new AlertDialog.Builder(this)
                .setTitle("Podešavanja")
                .setItems(items, (d, which) -> {
                    if (which == 0) chooseTrackDialog();
                    else if (which == 1) chooseSubDialog();
                    else if (which == 2) chooseQualityDialog();
                    else if (which == 3) chooseSleepDialog();
                    else command("restart");
                })
                .show();
    }

    // ---------- Titlovi ----------

    /** Po zapamćenom izboru: "off", "sr" (srpski ili prevod na srpski) ili oznaka jezika. */
    private int preferredSub(List<Yt.Sub> subs) {
        String pref = getSharedPreferences("podesavanja", MODE_PRIVATE).getString("titlovi", "off");
        if ("off".equals(pref) || subs.isEmpty()) return -1;
        // prvo pravi titl na tom jeziku, pa automatski, pa prevod
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < subs.size(); i++) {
                Yt.Sub s = subs.get(i);
                if (s.lang == null || !s.lang.startsWith(pref)) continue;
                boolean auto = s.name.contains("(automatski");
                if (pass == 0 && !auto) return i;
                if (pass == 1) return i;
            }
        }
        return -1;
    }

    private void chooseSubDialog() {
        if (playback == null || playback.subs.isEmpty()) {
            showMessage("Ovaj snimak nema titlove.", 3000);
            return;
        }
        String[] names = new String[playback.subs.size() + 1];
        names[0] = "Isključeni";
        for (int i = 0; i < playback.subs.size(); i++) names[i + 1] = playback.subs.get(i).name;
        new AlertDialog.Builder(this)
                .setTitle("Titlovi")
                .setSingleChoiceItems(names, subIndex + 1, (d, which) -> {
                    d.dismiss();
                    setSub(which - 1);
                })
                .show();
    }

    /** -1 = isključi. Izbor se pamti i za sledeće snimke. */
    public void setSub(int index) {
        if (playback == null || index < -1 || index >= playback.subs.size() || index == subIndex) return;
        subIndex = index;
        String pref = index < 0 ? "off" : playback.subs.get(index).lang;
        if (pref == null) pref = "off";
        if (pref.contains("-")) pref = pref.substring(0, pref.indexOf('-'));
        getSharedPreferences("podesavanja", MODE_PRIVATE).edit().putString("titlovi", pref).apply();
        start(player.getCurrentPosition());
        showMessage(index < 0 ? "Titlovi isključeni" : "Titlovi: " + playback.subs.get(index).name, 3000);
    }

    private boolean translating;

    /** Prevodi titl u pozadini, pa ga uključi bez prekida mesta u snimku. */
    private void translateSub(final int index) {
        if (translating || playback == null) return;
        final Yt.Playback pb = playback;
        final Yt.Sub sub = pb.subs.get(index);
        final String vid = ImageLoader.videoId(loadingUrl);
        translating = true;
        showMessage("Prevodim titlove na srpski…", 4000);
        new Thread(() -> {
            String err = null;
            java.io.File f = null;
            try {
                f = SubTranslator.translate(PlayerActivity.this, vid, sub.translateFrom);
            } catch (Exception e) {
                err = e.getMessage();
            }
            final java.io.File file = f;
            final String error = err;
            runOnUiThread(() -> {
                translating = false;
                if (destroyed || playback != pb) return;
                if (file == null) {
                    showMessage("Prevod titlova nije uspeo: " + error, 5000);
                    return;
                }
                sub.url = Uri.fromFile(file).toString();
                if (subIndex == index) {
                    start(player.getCurrentPosition());
                    showMessage("Titlovi: " + sub.name, 3000);
                }
            });
        }).start();
    }

    // ---------- SponsorBlock i istorija ----------

    private void fetchSegments(final String url) {
        new Thread(() -> {
            final List<SponsorBlock.Segment> found = SponsorBlock.fetch(ImageLoader.videoId(url));
            runOnUiThread(() -> { if (url.equals(loadingUrl)) segments = found; });
        }).start();
    }

    private void saveHistory() {
        if (playback == null || playback.hlsUrl != null || loadingUrl == null || player == null) return;
        long dur = player.getDuration();
        if (dur <= 0) return;
        History.save(this, loadingUrl, playback.title, player.getCurrentPosition() / 1000, dur / 1000);
    }

    // ---------- Tajmer za spavanje ----------

    private static String sleepText() {
        if (sleepAfterCurrent) return "posle ovog snimka";
        if (sleepAt <= 0) return "isključen";
        long min = Math.max(1, (sleepAt - System.currentTimeMillis() + 59999) / 60000);
        return "još " + min + " min";
    }

    private void chooseSleepDialog() {
        final String[] codes = {"sleepoff", "sleep15", "sleep30", "sleep60", "sleep90", "sleepend"};
        String[] names = {"Isključen", "15 minuta", "30 minuta", "60 minuta", "90 minuta", "Posle ovog snimka"};
        new AlertDialog.Builder(this)
                .setTitle("Tajmer za spavanje")
                .setItems(names, (d, which) -> command(codes[which]))
                .show();
    }

    private void setSleep(int minutes, boolean afterCurrent) {
        sleepAfterCurrent = afterCurrent;
        sleepAt = minutes > 0 ? System.currentTimeMillis() + minutes * 60000L : 0;
        showMessage("Tajmer za spavanje: " + sleepText(), 3000);
    }

    /** Vreme je: zaustavi snimak i zatvori plejer. */
    private void goToSleep() {
        sleepAfterCurrent = false;
        sleepAt = 0;
        saveHistory();
        player.setPlayWhenReady(false);
        android.widget.Toast.makeText(getApplicationContext(), "Tajmer za spavanje: laku noć!",
                android.widget.Toast.LENGTH_LONG).show();
        finish();
    }

    private void chooseQualityDialog() {
        final int[] heights = {360, 480, 720};
        String[] names = {"360p (najglađe)", "480p", "720p (najoštrije)"};
        int current = 1;
        for (int i = 0; i < heights.length; i++) if (heights[i] == Yt.MAX_HEIGHT) current = i;
        new AlertDialog.Builder(this)
                .setTitle("Kvalitet slike")
                .setSingleChoiceItems(names, current, (d, which) -> {
                    d.dismiss();
                    setQuality(heights[which]);
                })
                .show();
    }

    public void setQuality(int height) {
        if (height == Yt.MAX_HEIGHT) return;
        Yt.MAX_HEIGHT = height;
        getSharedPreferences("podesavanja", MODE_PRIVATE).edit().putInt("kvalitet", height).apply();
        showMessage("Kvalitet: " + height + "p", 3000);
        // Ponovo učitaj trenutni snimak u novom kvalitetu, od istog mesta
        if (loadingUrl != null && playback != null && playback.hlsUrl == null) {
            String url = loadingUrl;
            long pos = player.getCurrentPosition();
            load(url);
            resumeAtMs = pos;
        }
    }

    private void chooseTrackDialog() {
        if (playback == null || playback.tracks.size() < 2) {
            showMessage("Ovaj snimak ima samo jedan zvučni zapis.", 3000);
            return;
        }
        String[] names = new String[playback.tracks.size()];
        for (int i = 0; i < names.length; i++) names[i] = playback.tracks.get(i).name;
        new AlertDialog.Builder(this)
                .setTitle("Zvučni zapis")
                .setSingleChoiceItems(names, trackIndex, (d, which) -> {
                    d.dismiss();
                    setTrack(which);
                })
                .show();
    }

    public void setTrack(int index) {
        if (playback == null || index < 0 || index >= playback.tracks.size() || index == trackIndex) return;
        trackIndex = index;
        long pos = player.getCurrentPosition();
        start(pos);
        showMessage("Zvuk: " + playback.tracks.get(index).name, 3000);
    }

    // ---------- Komande (daljinski od TV-a i telefon) ----------

    public void command(String c) {
        switch (c) {
            case "toggle": player.setPlayWhenReady(!player.getPlayWhenReady()); break;
            case "play": player.setPlayWhenReady(true); break;
            case "pause": player.setPlayWhenReady(false); break;
            case "fwd": player.seekTo(player.getCurrentPosition() + 10000); break;
            case "back": player.seekTo(Math.max(0, player.getCurrentPosition() - 10000)); break;
            case "next": playNext(); break;
            case "q360": setQuality(360); break;
            case "q480": setQuality(480); break;
            case "q720": setQuality(720); break;
            case "stop": finish(); break;
            case "restart":
                if (loadingUrl != null) History.remove(this, loadingUrl);
                player.seekTo(0);
                showMessage("Od početka", 2000);
                break;
            case "sleepoff": setSleep(0, false); break;
            case "sleep15": setSleep(15, false); break;
            case "sleep30": setSleep(30, false); break;
            case "sleep60": setSleep(60, false); break;
            case "sleep90": setSleep(90, false); break;
            case "sleepend": setSleep(0, true); break;
            default: break;
        }
    }

    /** Pušta sledeći snimak iz reda; ako je red prazan, ne radi ništa. */
    public void playNext() {
        handedOff = false;
        PlayQueue.Entry e = PlayQueue.next();
        if (e == null) {
            showMessage("Red je prazan.", 3000);
            return;
        }
        queueTitle = e.title;
        load(e.url);
    }

    public JSONObject state() throws Exception {
        JSONObject o = new JSONObject();
        String title = playback != null ? playback.title : "";
        if (handedOff && title.isEmpty()) title = queueTitle != null ? queueTitle : "Snimak u SmartTube-u";
        o.put("title", title);
        o.put("player", handedOff ? "smarttube" : "tvplejer");
        o.put("url", loadingUrl == null ? "" : loadingUrl);
        o.put("playing", player.getPlayWhenReady());
        o.put("position", player.getCurrentPosition() / 1000);
        o.put("duration", Math.max(0, player.getDuration()) / 1000);
        o.put("track", trackIndex);
        o.put("quality", Yt.MAX_HEIGHT);
        JSONArray t = new JSONArray();
        if (playback != null) for (Yt.Track tr : playback.tracks) t.put(tr.name);
        o.put("tracks", t);
        JSONArray sb = new JSONArray();
        if (playback != null) for (Yt.Sub su : playback.subs) sb.put(su.name);
        o.put("subs", sb);
        o.put("sub", subIndex);
        o.put("sleep", sleepAfterCurrent ? "end" : sleepAt > 0 ? sleepText() : "");
        return o;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            showMenu();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_NEXT) {
            playNext();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            command("toggle");
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }
}
