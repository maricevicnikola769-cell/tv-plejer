package rs.tvplejer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.IBinder;

import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.ui.PlayerNotificationManager;

/**
 * Drži plejer živim kad je ekran ugašen ili je aplikacija u pozadini
 * (zvuk sa ugašenim ekranom), i prikazuje obaveštenje sa dugmadima.
 */
public class PlusService extends Service {
    private static final int ID = 7;
    private static final String CHANNEL = "puštanje";
    private PlayerNotificationManager notifications;

    @Override
    public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Puštanje", NotificationManager.IMPORTANCE_LOW);
            nm.createNotificationChannel(ch);
        }
        final PlusCore core = PlusCore.get(this);
        notifications = new PlayerNotificationManager.Builder(this, ID, CHANNEL)
                .setSmallIconResourceId(R.drawable.p_ic_notif)
                .setMediaDescriptionAdapter(new PlayerNotificationManager.MediaDescriptionAdapter() {
                    @Override public CharSequence getCurrentContentTitle(Player p) {
                        String t = core.title();
                        return t.isEmpty() ? "Plejer+" : t;
                    }
                    @Override public PendingIntent createCurrentContentIntent(Player p) {
                        Intent i = new Intent(PlusService.this, PlusPlayer.class);
                        return PendingIntent.getActivity(PlusService.this, 0, i,
                                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                    }
                    @Override public CharSequence getCurrentContentText(Player p) { return "Plejer+"; }
                    @Override public Bitmap getCurrentLargeIcon(Player p, PlayerNotificationManager.BitmapCallback cb) {
                        return null;
                    }
                })
                .setNotificationListener(new PlayerNotificationManager.NotificationListener() {
                    @Override public void onNotificationPosted(int id, Notification n, boolean ongoing) {
                        if (ongoing) goForeground(n);
                    }
                    @Override public void onNotificationCancelled(int id, boolean dismissedByUser) {
                        stopSelf();
                    }
                })
                .build();
        notifications.setUseNextAction(false);
        notifications.setUsePreviousAction(false);
        notifications.setPlayer(core.player);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Android traži obaveštenje odmah, pre nego što snimak krene
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        goForeground(b.setSmallIcon(R.drawable.p_ic_notif).setContentTitle("Plejer+")
                .setContentText("Učitavam snimak…").build());
        return START_NOT_STICKY;
    }

    private void goForeground(Notification n) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(ID, n);
            }
        } catch (Exception ignored) { }
    }

    @Override
    public void onDestroy() {
        notifications.setPlayer(null);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
