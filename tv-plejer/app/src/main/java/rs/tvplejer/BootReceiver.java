package rs.tvplejer;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Kad se TV kutija uključi, Android pokrene TV plejer u pozadini
 * (App pokreće daljinski server), pa telefon može odmah da se poveže.
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        // Ništa ne treba: samo pokretanje procesa poziva App.onCreate().
    }
}
