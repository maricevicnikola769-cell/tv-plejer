package rs.tvplejer;

import androidx.multidex.MultiDexApplication;

import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;

/** Plejer+ (telefon): isto čitanje YouTube-a kao TV plejer, bez daljinskog servera. */
public class PlusApp extends MultiDexApplication {
    @Override
    public void onCreate() {
        super.onCreate();
        // Ako se aplikacija sruši, zapiši razlog; pri sledećem otvaranju ga prikažemo
        final Thread.UncaughtExceptionHandler old = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                java.io.StringWriter sw = new java.io.StringWriter();
                e.printStackTrace(new java.io.PrintWriter(sw));
                String text = sw.toString();
                if (text.length() > 3000) text = text.substring(0, 3000);
                java.io.FileOutputStream fo = openFileOutput("greska.txt", MODE_PRIVATE);
                fo.write(text.getBytes("UTF-8"));
                fo.close();
            } catch (Throwable ignored) { }
            if (old != null) old.uncaughtException(t, e);
        });
        // Telefon lako pušta 720p
        Yt.MAX_HEIGHT = getSharedPreferences("podesavanja", MODE_PRIVATE).getInt("kvalitet", 720);
        NewPipe.init(new HttpDownloader(), new Localization("sr", "RS"), new ContentCountry("RS"));
    }
}
