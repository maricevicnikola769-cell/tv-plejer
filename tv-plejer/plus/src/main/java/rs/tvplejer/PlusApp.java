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
        // Telefon lako pušta 720p
        Yt.MAX_HEIGHT = getSharedPreferences("podesavanja", MODE_PRIVATE).getInt("kvalitet", 720);
        NewPipe.init(new HttpDownloader(), new Localization("sr", "RS"), new ContentCountry("RS"));
    }
}
