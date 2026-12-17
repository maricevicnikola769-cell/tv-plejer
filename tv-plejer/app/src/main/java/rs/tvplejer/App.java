package rs.tvplejer;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.multidex.MultiDexApplication;

import org.conscrypt.Conscrypt;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;

import java.security.Security;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;

public class App extends MultiDexApplication {
    public static final String TAG = "TvPlejer";
    public static final int PORT = 8080;

    private static App instance;
    private final Handler main = new Handler(Looper.getMainLooper());
    private RemoteServer server;
    /** Ako daljinski server nije mogao da se pokrene, ovde piše zašto. */
    public static volatile String serverError;

    public static App get() { return instance; }
    public void runOnMain(Runnable r) { main.post(r); }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        installModernTls();

        NewPipe.init(new HttpDownloader(),
                new Localization("sr", "RS"),
                new ContentCountry("RS"));

        server = new RemoteServer(this, PORT);
        try {
            server.start();
        } catch (Exception e) {
            serverError = e.getClass().getSimpleName() + ": " + e.getMessage();
            Log.e(TAG, "Daljinski server nije pokrenut", e);
        }
    }

    /** Android 4.4 ne podržava moderan HTTPS sam od sebe: ubacujemo Conscrypt. */
    private void installModernTls() {
        try {
            Security.insertProviderAt(Conscrypt.newProvider(), 1);
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, null, null);
            HttpsURLConnection.setDefaultSSLSocketFactory(ctx.getSocketFactory());
        } catch (Throwable t) {
            Log.e(TAG, "Conscrypt nije učitan", t);
        }
    }
}
