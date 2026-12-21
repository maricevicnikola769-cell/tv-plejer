package rs.tvplejer;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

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
import com.google.android.exoplayer2.source.hls.HlsMediaSource;
import com.google.android.exoplayer2.trackselection.DefaultTrackSelector;
import com.google.android.exoplayer2.upstream.DefaultDataSource;
import com.google.android.exoplayer2.upstream.DefaultHttpDataSource;
import com.google.android.exoplayer2.upstream.HttpDataSource;
import com.google.android.exoplayer2.util.MimeTypes;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Srce Plejer+: jedan plejer za celu aplikaciju. Živi i kad ekran nije
 * otvoren (zvuk sa ugašenim ekranom), a ekran samo "zakači" prikaz na njega.
 */
final class PlusCore {

    interface Listener {
        /** Promenio se snimak, titlovi, kvalitet... */
        void onChanged();
        /** Kratka poruka za korisnika. */
        void onMessage(String text);
    }

    private static PlusCore instance;

    static synchronized PlusCore get(Context c) {
        if (instance == null) instance = new PlusCore(c.getApplicationContext());
        return instance;
    }

    private static final int MAX_RETRY = 3;

    final ExoPlayer player;
    private final DefaultTrackSelector selector;
    private final Context ctx;
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    Yt.Playback playback;
    String url;
    int trackIndex = 0;
    int subIndex = -1;
    private int retry = 0;
    private long resumeAtMs = 0;
    private boolean translating;
    private volatile List<SponsorBlock.Segment> segments = new ArrayList<>();
    private int ticks;
    private Listener listener;

    private PlusCore(Context c) {
        ctx = c;
        selector = new DefaultTrackSelector(c);
        DefaultLoadControl load = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(30000, 120000, 15000, 5000) // kreni kad ima 15 s snimka (ređi zastoji)
                .build();
        player = new ExoPlayer.Builder(c).setLoadControl(load).setTrackSelector(selector).build();
        player.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_ENDED && url != null) History.remove(ctx, url);
            }

            @Override public void onPlayerError(PlaybackException e) {
                if (is403(e) && retry < MAX_RETRY && url != null) {
                    retry++;
                    int mode = retry == 1 ? Yt.MODE_NORMAL : retry == 2 ? Yt.MODE_SMALL : Yt.MODE_MUXED;
                    int keep = retry;
                    message("YouTube je odbio snimak, pokušavam ponovo (" + retry + "/" + MAX_RETRY + ")…");
                    resumeAtMs = Math.max(0, player.getCurrentPosition());
                    load(url, mode);
                    retry = keep;
                    return;
                }
                Throwable cause = e.getCause();
                message(is403(e) ? "YouTube je odbio ovaj snimak (403). Probajte kasnije."
                        : "Greška pri puštanju: " + e.getErrorCodeName()
                        + (cause != null ? " (" + cause.getMessage() + ")" : ""));
            }
        });
        main.postDelayed(tick, 1000);
        main.postDelayed(progress, 500);
    }

    void setListener(Listener l) { listener = l; }

    private void message(String m) {
        final Listener l = listener;
        if (l != null) main.post(() -> l.onMessage(m));
    }

    private void changed() {
        final Listener l = listener;
        if (l != null) main.post(l::onChanged);
    }

    // ---------- Puštanje ----------

    /** Pusti snimak; startMs = 0 znači "od mesta gde ste stali" (ako postoji). */
    void play(String videoUrl, long startMs) {
        if (videoUrl == null) return;
        if (url != null && !videoUrl.equals(url)) saveHistory();
        retry = 0;
        botRetries = 0;
        resumeAtMs = startMs;
        applyNetworkQuality();
        load(videoUrl, Yt.MODE_NORMAL);
        startService();
    }

    private void load(final String videoUrl, final int mode) {
        url = videoUrl;
        player.stop();
        startedOnce = false;
        playback = null;
        segments = new ArrayList<>();
        changed();
        message("Učitavam…");
        bg.execute(() -> {
            try {
                final Yt.Playback p = Yt.resolve(videoUrl, mode);
                main.post(() -> {
                    if (!videoUrl.equals(url)) return;
                    playback = p;
                    trackIndex = p.tracks.isEmpty() ? 0 : Yt.preferredTrack(p.tracks);
                    subIndex = preferredSub(p.subs);
                    long at = resumeAtMs;
                    resumeAtMs = 0;
                    boolean resumed = false;
                    if (at == 0 && p.hlsUrl == null) {
                        long saved = History.position(ctx, videoUrl);
                        if (saved > 0) { at = saved * 1000; resumed = true; }
                    }
                    start(at);
                    fetchSegments(videoUrl);
                    changed();
                    message(resumed ? "Nastavljam od " + History.fmt(at / 1000) : "");
                });
            } catch (Exception e) {
                main.post(() -> {
                    if (!videoUrl.equals(url)) return;
                    if (isBotBlock(e)) {
                        if (botRetries++ < 1) { // ponekad prođe iz drugog pokušaja
                            message("YouTube traži proveru, pokušavam ponovo…");
                            main.postDelayed(() -> { if (videoUrl.equals(url)) load(videoUrl, mode); }, 3000);
                            return;
                        }
                        botRetries = 0;
                        openInYouTube(videoUrl);
                        return;
                    }
                    message("Ne mogu da učitam snimak: " + e.getMessage());
                });
            }
        });
    }

    private int botRetries;

    /** YouTube traži "potvrdite da niste bot" (blokada adrese, česta na mobilnom internetu). */
    private static boolean isBotBlock(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String m = String.valueOf(t.getMessage()) + " " + t.getClass().getSimpleName();
            if (m.contains("LOGIN_REQUIRED") || m.contains("not a bot") || m.contains("SignInConfirmNotBot")) return true;
        }
        return false;
    }

    /** Pusti ovaj snimak u zvaničnoj YouTube aplikaciji (ili pregledaču, ako nje nema). */
    private void openInYouTube(String videoUrl) {
        long at = History.position(ctx, videoUrl);
        String link = videoUrl + (at > 0 ? (videoUrl.contains("?") ? "&" : "?") + "t=" + at : "");
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(link));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            i.setPackage("com.google.android.youtube");
            ctx.startActivity(i);
        } catch (Exception e) {
            try {
                i.setPackage(null);
                ctx.startActivity(i);
            } catch (Exception ignored) { }
        }
        message("YouTube trenutno blokira Plejer+ na ovoj mreži, pa sam snimak otvorio u YouTube aplikaciji. "
                + "Na kućnom Wi-Fi-ju se ovo ređe dešava.");
        player.stop();
        ctx.stopService(new Intent(ctx, PlusService.class));
    }

    private void start(long positionMs) {
        if (playback == null) return;
        if (playback.hlsUrl != null) {
            DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                    .setUserAgent(HttpDownloader.BROWSER_UA).setAllowCrossProtocolRedirects(true);
            player.setMediaSource(new HlsMediaSource.Factory(http)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(playback.hlsUrl))));
            player.prepare();
            player.setPlayWhenReady(true);
            return;
        }
        List<MediaSource> parts = new ArrayList<>();
        parts.add(source(playback.videoUrl));
        if (!playback.muxed && !playback.tracks.isEmpty()) parts.add(source(playback.tracks.get(trackIndex).url));
        if (subIndex >= 0 && subIndex < playback.subs.size()) {
            Yt.Sub sub = playback.subs.get(subIndex);
            if (sub.url == null) {
                translateSub(subIndex);
            } else {
                MediaItem.SubtitleConfiguration cfg = new MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub.url))
                        .setMimeType(MimeTypes.TEXT_VTT)
                        .setLanguage(sub.lang)
                        .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                        .build();
                DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                        .setUserAgent(HttpDownloader.BROWSER_UA).setAllowCrossProtocolRedirects(true);
                parts.add(new SingleSampleMediaSource.Factory(new DefaultDataSource.Factory(ctx, http))
                        .createMediaSource(cfg, C.TIME_UNSET));
                selector.setParameters(selector.buildUponParameters().setPreferredTextLanguage(sub.lang));
            }
        }
        MediaSource src = parts.size() == 1 ? parts.get(0) : new MergingMediaSource(parts.toArray(new MediaSource[0]));
        player.setMediaSource(src);
        player.prepare();
        if (positionMs > 0) player.seekTo(positionMs);
        player.setPlayWhenReady(true);
    }

    private MediaSource source(String u) {
        YoutubeHttpDataSource.Factory yt = new YoutubeHttpDataSource.Factory()
                .setRangeParameterEnabled(false)
                .setRnParameterEnabled(true)
                .setConnectTimeoutMs(20000)
                .setReadTimeoutMs(30000);
        return new ProgressiveMediaSource.Factory(yt).createMediaSource(MediaItem.fromUri(Uri.parse(u)));
    }

    private static boolean is403(Throwable t) {
        while (t != null) {
            if (t instanceof HttpDataSource.InvalidResponseCodeException
                    && ((HttpDataSource.InvalidResponseCodeException) t).responseCode == 403) return true;
            t = t.getCause();
        }
        return false;
    }

    /** Zaustavi sve (dugme Nazad, zatvoren mali prozor). */
    void stop() {
        saveHistory();
        player.stop();
        playback = null;
        url = null;
        ctx.stopService(new Intent(ctx, PlusService.class));
        changed();
    }

    private void startService() {
        Intent i = new Intent(ctx, PlusService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i); else ctx.startService(i);
        } catch (Exception ignored) {
            // npr. aplikacija nije na ekranu: zvuk i dalje radi dok je ekran otvoren
        }
    }

    // ---------- Podešavanja ----------

    void setTrack(int i) {
        if (playback == null || i < 0 || i >= playback.tracks.size() || i == trackIndex) return;
        trackIndex = i;
        start(player.getCurrentPosition());
        changed();
    }

    /** Ručno izabran kvalitet važi i na mobilnom internetu (do zatvaranja aplikacije). */
    private boolean manualQuality;

    /** Na mobilnom internetu najviše 480p: brže se učita i ređe zastaje. Na Wi-Fi-ju izabrani kvalitet. */
    private void applyNetworkQuality() {
        int pref = ctx.getSharedPreferences("podesavanja", Context.MODE_PRIVATE).getInt("kvalitet", 720);
        boolean mobile = onMobileData();
        Yt.MAX_HEIGHT = (mobile && !manualQuality) ? Math.min(pref, 480) : pref;
        if (mobile && !manualQuality && pref > 480) message("Mobilni internet: 480p da se brže učita");
    }

    private boolean onMobileData() {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                    ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            if (Build.VERSION.SDK_INT >= 23) {
                android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
                return nc != null && nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR)
                        && !nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI);
            }
            android.net.NetworkInfo ni = cm.getActiveNetworkInfo();
            return ni != null && ni.getType() == android.net.ConnectivityManager.TYPE_MOBILE;
        } catch (Exception e) {
            return false;
        }
    }

    void setQuality(int height) {
        manualQuality = true;
        Yt.MAX_HEIGHT = height;
        ctx.getSharedPreferences("podesavanja", Context.MODE_PRIVATE).edit().putInt("kvalitet", height).apply();
        if (url == null) return;
        resumeAtMs = player.getCurrentPosition();
        retry = 0;
        load(url, Yt.MODE_NORMAL);
    }

    void setSub(int index) {
        if (playback == null || index < -1 || index >= playback.subs.size() || index == subIndex) return;
        subIndex = index;
        String pref = index < 0 ? "off" : playback.subs.get(index).lang;
        if (pref == null) pref = "off";
        if (pref.contains("-")) pref = pref.substring(0, pref.indexOf('-'));
        ctx.getSharedPreferences("podesavanja", Context.MODE_PRIVATE).edit().putString("titlovi", pref).apply();
        start(player.getCurrentPosition());
        changed();
    }

    private int preferredSub(List<Yt.Sub> subs) {
        String pref = ctx.getSharedPreferences("podesavanja", Context.MODE_PRIVATE).getString("titlovi", "off");
        if ("off".equals(pref) || subs.isEmpty()) return -1;
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < subs.size(); i++) {
                Yt.Sub s = subs.get(i);
                if (s.lang == null || !s.lang.startsWith(pref)) continue;
                boolean auto = s.name.contains("(automatski") || s.translateFrom != null;
                if (pass == 1 || !auto) return i;
            }
        }
        return -1;
    }

    private void translateSub(final int index) {
        if (translating || playback == null) return;
        final Yt.Playback pb = playback;
        final Yt.Sub sub = pb.subs.get(index);
        final String vid = ImageLoader.videoId(url);
        translating = true;
        message("Prevodim titlove na srpski…");
        new Thread(() -> {
            File f = null;
            String err = null;
            try {
                f = SubTranslator.translate(ctx, vid, sub.translateFrom);
            } catch (Exception e) {
                err = e.getMessage();
            }
            final File file = f;
            final String error = err;
            main.post(() -> {
                translating = false;
                if (playback != pb) return;
                if (file == null) { message("Prevod titlova nije uspeo: " + error); return; }
                sub.url = Uri.fromFile(file).toString();
                if (subIndex == index) {
                    start(player.getCurrentPosition());
                    message("Titlovi: " + sub.name);
                }
            });
        }).start();
    }

    // ---------- Sponzori i istorija ----------

    private void fetchSegments(final String u) {
        new Thread(() -> {
            final List<SponsorBlock.Segment> found = SponsorBlock.fetch(ImageLoader.videoId(u));
            main.post(() -> { if (u.equals(url)) segments = found; });
        }).start();
    }

    /** Odbrojavanje 0–100 % dok se snimak učitava pre puštanja. */
    private boolean startedOnce, showingProgress;
    private final Runnable progress = new Runnable() {
        @Override public void run() {
            main.postDelayed(this, 500);
            if (playback == null || playback.hlsUrl != null) return;
            if (player.isPlaying()) {
                startedOnce = true;
                if (showingProgress) { showingProgress = false; message(""); }
                return;
            }
            if (!player.getPlayWhenReady() || player.getPlaybackState() != Player.STATE_BUFFERING) return;
            long need = startedOnce ? 5000 : 15000; // isto kao podešavanje plejera
            long ahead = Math.max(0, player.getBufferedPosition() - player.getCurrentPosition());
            int pct = (int) Math.min(99, ahead * 100 / need);
            showingProgress = true;
            message((startedOnce ? "Učitavam dalje… " : "Učitavam snimak… ") + pct + " %");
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
            main.postDelayed(this, 1000);
            unstick();
            if (playback == null || playback.hlsUrl != null || !player.isPlaying()) return;
            long pos = player.getCurrentPosition();
            for (SponsorBlock.Segment sg : segments) {
                if (pos >= sg.startMs && pos < sg.endMs - 500) {
                    player.seekTo(sg.endMs);
                    message(SponsorBlock.label(sg.category));
                    break;
                }
            }
            if (++ticks % 5 == 0) saveHistory();
        }
    };

    void saveHistory() {
        if (playback == null || playback.hlsUrl != null || url == null) return;
        long dur = player.getDuration();
        if (dur <= 0) return;
        History.save(ctx, url, playback.title, player.getCurrentPosition() / 1000, dur / 1000);
    }

    String title() { return playback != null ? playback.title : ""; }
}
