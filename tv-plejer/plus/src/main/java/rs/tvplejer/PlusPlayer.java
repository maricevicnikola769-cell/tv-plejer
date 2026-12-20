package rs.tvplejer;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.PictureInPictureParams;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Rational;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.exoplayer2.ui.StyledPlayerView;
import com.google.android.exoplayer2.ui.SubtitleView;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Ekran plejera na telefonu: uspravno snimak + dugmad, položeno ceo ekran, mali prozor. */
public class PlusPlayer extends Activity implements PlusCore.Listener {
    private static final String EXTRA_URL = "url";

    static void open(Context c, String url) {
        c.startActivity(new Intent(c, PlusPlayer.class).putExtra(EXTRA_URL, url));
    }

    private PlusCore core;
    private StyledPlayerView pv;
    private TextView title, msg;
    private View panel, videoBox;
    private boolean resumed;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable clearMsg = () -> { if (msg != null) msg.setText(""); };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.p_player);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        core = PlusCore.get(this);
        pv = findViewById(R.id.pv);
        title = findViewById(R.id.title);
        msg = findViewById(R.id.msg);
        panel = findViewById(R.id.panel);
        videoBox = findViewById(R.id.videoBox);
        pv.setPlayer(core.player);
        SubtitleView sv = pv.getSubtitleView();
        if (sv != null) sv.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * 1.15f);

        findViewById(R.id.btnTv).setOnClickListener(v -> sendToTv());
        findViewById(R.id.btnSubs).setOnClickListener(v -> chooseSub());
        findViewById(R.id.btnQuality).setOnClickListener(v -> chooseQuality());
        findViewById(R.id.btnAudio).setOnClickListener(v -> chooseAudio());
        findViewById(R.id.btnPip).setOnClickListener(v -> enterPip());
        if (Build.VERSION.SDK_INT < 26) findViewById(R.id.btnPip).setVisibility(View.GONE);

        askNotificationPermission();
        layoutFor(getResources().getConfiguration());
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    /** Snimak iz aplikacije, iz YouTube linka ili iz "Deli → Plejer+". */
    private void handleIntent(Intent intent) {
        String url = intent.getStringExtra(EXTRA_URL);
        if (url == null && Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            url = intent.getData().toString();
        }
        if (url == null && Intent.ACTION_SEND.equals(intent.getAction())) {
            String text = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (text != null) {
                Matcher m = Pattern.compile("https?://\\S+").matcher(text);
                if (m.find()) url = m.group();
            }
        }
        if (url == null) { onChanged(); return; } // otvoreno iz obaveštenja: nastavi
        if (ImageLoader.videoId(url) == null) {
            Toast.makeText(this, "Ovaj link nije YouTube snimak.", Toast.LENGTH_LONG).show();
            if (core.url == null) finish();
            return;
        }
        if (!url.equals(core.url)) core.play(url, 0);
        onChanged();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        core.setListener(this);
        onChanged();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
    }

    @Override
    public void onBackPressed() {
        core.stop();
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (core.player != null) pv.setPlayer(null);
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ---------- Prikaz ----------

    @Override
    public void onChanged() {
        String t = core.title();
        title.setText(t.isEmpty() ? "Učitavam…" : t);
    }

    @Override
    public void onMessage(String text) {
        msg.setText(text);
        handler.removeCallbacks(clearMsg);
        if (!text.isEmpty()) handler.postDelayed(clearMsg, 6000);
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        layoutFor(c);
    }

    /** Uspravno: snimak 16:9 gore i dugmad ispod. Položeno: ceo ekran. */
    private void layoutFor(Configuration c) {
        boolean land = c.orientation == Configuration.ORIENTATION_LANDSCAPE || isInPip();
        panel.setVisibility(land ? View.GONE : View.VISIBLE);
        ViewGroup.LayoutParams lp = videoBox.getLayoutParams();
        if (land) {
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
        } else {
            lp.height = getResources().getDisplayMetrics().widthPixels * 9 / 16;
        }
        videoBox.setLayoutParams(lp);
        View decor = getWindow().getDecorView();
        decor.setSystemUiVisibility(land
                ? View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                : View.SYSTEM_UI_FLAG_VISIBLE);
    }

    // ---------- Mali prozor ----------

    private boolean isInPip() {
        return Build.VERSION.SDK_INT >= 24 && isInPictureInPictureMode();
    }

    private void enterPip() {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            enterPictureInPictureMode(new PictureInPictureParams.Builder()
                    .setAspectRatio(new Rational(16, 9)).build());
        } catch (Exception e) {
            Toast.makeText(this, "Mali prozor nije dozvoljen na ovom telefonu.", Toast.LENGTH_LONG).show();
        }
    }

    /** Dugme "Početna" dok se snimak pušta: pređi u mali prozor. */
    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (core.player.isPlaying()) enterPip();
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inPip, Configuration c) {
        super.onPictureInPictureModeChanged(inPip, c);
        pv.setUseController(!inPip);
        layoutFor(c);
        if (!inPip) {
            // Ako je mali prozor zatvoren (a ne vraćen na ceo ekran), zaustavi snimak
            handler.postDelayed(() -> {
                if (!resumed && !isFinishing()) {
                    core.stop();
                    finishAndRemoveTask();
                }
            }, 600);
        }
    }

    // ---------- Dugmad ----------

    private void sendToTv() {
        final String url = core.url;
        if (url == null) return;
        final long pos = Math.max(0, core.player.getCurrentPosition() / 1000);
        onMessage("Tražim TV plejer…");
        new Thread(() -> {
            String err = null, host = null;
            try {
                host = PlusTv.play(this, url, pos);
            } catch (Exception e) {
                err = e.getMessage();
            }
            final String error = err, h = host;
            runOnUiThread(() -> {
                if (error != null) { onMessage(error); return; }
                core.player.setPlayWhenReady(false);
                core.saveHistory();
                onMessage("Pušta se na TV-u (" + h + "), od " + History.fmt(pos) + ".");
                PlusRemote.open(this); // odmah dugmad za TV
            });
        }).start();
    }

    private void chooseSub() {
        Yt.Playback p = core.playback;
        if (p == null || p.subs.isEmpty()) { onMessage("Ovaj snimak nema titlove."); return; }
        String[] names = new String[p.subs.size() + 1];
        names[0] = "Isključeni";
        for (int i = 0; i < p.subs.size(); i++) names[i + 1] = p.subs.get(i).name;
        new AlertDialog.Builder(this)
                .setTitle("Titlovi")
                .setSingleChoiceItems(names, core.subIndex + 1, (d, w) -> { d.dismiss(); core.setSub(w - 1); })
                .show();
    }

    private void chooseQuality() {
        final int[] h = {360, 480, 720, 1080};
        String[] names = {"360p (štedi internet)", "480p", "720p", "1080p"};
        int sel = 2;
        for (int i = 0; i < h.length; i++) if (h[i] == Yt.MAX_HEIGHT) sel = i;
        new AlertDialog.Builder(this)
                .setTitle("Kvalitet slike")
                .setSingleChoiceItems(names, sel, (d, w) -> { d.dismiss(); core.setQuality(h[w]); })
                .show();
    }

    private void chooseAudio() {
        Yt.Playback p = core.playback;
        if (p == null || p.tracks.size() < 2) { onMessage("Ovaj snimak ima samo jedan jezik zvuka."); return; }
        String[] names = new String[p.tracks.size()];
        for (int i = 0; i < names.length; i++) names[i] = p.tracks.get(i).name;
        new AlertDialog.Builder(this)
                .setTitle("Jezik zvuka")
                .setSingleChoiceItems(names, core.trackIndex, (d, w) -> { d.dismiss(); core.setTrack(w); })
                .show();
    }

    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }
}
