package rs.tvplejer;

import android.content.Context;
import android.content.SharedPreferences;

import java.security.MessageDigest;

/**
 * Zaključavanje naloga PIN-om: bez PIN-a niko sa drugog daljinskog
 * ne može da odjavi vaš nalog niti da prijavi drugi.
 */
final class Lock {
    private static final String PREFS = "podesavanja", KEY = "pin_hash";
    private static int wrong;          // pogrešni pokušaji zaredom
    private static long blockedUntil;  // posle 5 pogrešnih: pauza 5 minuta

    static boolean locked(Context c) {
        return prefs(c).getString(KEY, null) != null;
    }

    /** Zaključava (samo ako je prijavljen i još nije zaključano). */
    static String set(Context c, String pin) throws Exception {
        if (pin == null || !pin.matches("\\d{4,8}")) return "PIN mora imati 4 do 8 cifara.";
        if (locked(c)) return "Nalog je već zaključan.";
        if (!Account.loggedIn(c)) return "Prvo se prijavite.";
        prefs(c).edit().putString(KEY, hash(pin)).apply();
        return null;
    }

    /** null ako je PIN tačan (ili nalog nije zaključan), inače poruka o grešci. */
    static synchronized String check(Context c, String pin) throws Exception {
        String h = prefs(c).getString(KEY, null);
        if (h == null) return null;
        long now = System.currentTimeMillis();
        if (now < blockedUntil) {
            return "Previše pogrešnih pokušaja. Probajte ponovo za " + ((blockedUntil - now) / 60000 + 1) + " min.";
        }
        if (pin != null && hash(pin).equals(h)) {
            wrong = 0;
            return null;
        }
        if (++wrong >= 5) {
            wrong = 0;
            blockedUntil = now + 5 * 60 * 1000;
        }
        return pin == null || pin.isEmpty() ? "Nalog je zaključan. Upišite PIN." : "Pogrešan PIN.";
    }

    static String clear(Context c, String pin) throws Exception {
        String err = check(c, pin);
        if (err != null) return err;
        prefs(c).edit().remove(KEY).apply();
        return null;
    }

    private static String hash(String pin) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] d = md.digest(("tvplejer:" + pin).getBytes("UTF-8"));
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private Lock() {}
}
