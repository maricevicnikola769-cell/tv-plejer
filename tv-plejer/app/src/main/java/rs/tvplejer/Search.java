package rs.tvplejer;

import android.content.Context;

import java.util.List;

/** Pretraga: preko naloga kad ste prijavljeni (ređe blokade), inače ili posle greške anonimno. */
final class Search {
    static List<Yt.Item> run(Context c, String q) throws Exception {
        if (Account.loggedIn(c)) {
            try {
                List<Yt.Item> found = ChannelApi.search(c, q);
                if (!found.isEmpty()) return found;
            } catch (Exception ignored) {
                // npr. potrošena dnevna kvota: probamo anonimno
            }
        }
        return Yt.search(q);
    }

    private Search() {}
}
