package rs.tvplejer;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;

/** Ugrađen TV daljinski: ista stranica kao aplikacija TV daljinski, sa TV plejera. */
public class PlusRemote extends Activity {

    static void open(Context c) {
        c.startActivity(new Intent(c, PlusRemote.class));
    }

    private WebView web;
    private TextView status;
    private String host;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0F1115);
        web = new WebView(this);
        web.setBackgroundColor(0xFF0F1115);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (host != null && host.equals(u.getAuthority())) return false;
                startActivity(new Intent(Intent.ACTION_VIEW, u)); // npr. Google prijava
                return true;
            }
        });
        status = new TextView(this);
        status.setTextColor(0xFFA9ADB5);
        status.setTextSize(16);
        status.setGravity(Gravity.CENTER);
        int pad = (int) (24 * getResources().getDisplayMetrics().density);
        status.setPadding(pad, pad, pad, pad);
        status.setText("Tražim TV plejer na kućnoj mreži…");
        status.setOnClickListener(v -> connect());
        root.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(status, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        connect();
    }

    private void connect() {
        status.setVisibility(TextView.VISIBLE);
        status.setText("Tražim TV plejer na kućnoj mreži…");
        new Thread(() -> {
            final String h = PlusTv.find(this);
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (h == null) {
                    status.setText("TV plejer nije pronađen.\n\nDa li je TV uključen i telefon na kućnom Wi-Fi-ju?\n\nDodirnite za ponovni pokušaj.");
                    return;
                }
                host = h;
                status.setVisibility(TextView.GONE);
                web.loadUrl("http://" + h + "/");
            });
        }).start();
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack(); else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        web.destroy();
        super.onDestroy();
    }
}
