package rs.tvplejer.daljinski;

import android.app.Activity;
import android.webkit.JavascriptInterface;

/** Veza između stranice daljinskog i telefona (lista "Za kasnije"). */
public final class Bridge {
    private final Activity act;
    private final Runnable retry;

    Bridge(Activity act, Runnable retry) {
        this.act = act;
        this.retry = retry;
    }

    @JavascriptInterface public String laterJson() { return Later.all(act).toString(); }
    @JavascriptInterface public void laterAdd(String url, String title) { Later.add(act, url, title); }
    @JavascriptInterface public void laterRemove(int i) { Later.remove(act, i); }
    @JavascriptInterface public void laterClear() { Later.clear(act); }
    @JavascriptInterface public void retry() { act.runOnUiThread(retry); }
    @JavascriptInterface public String host() { String h = Tv.host(act); return h == null ? "" : h; }
}
