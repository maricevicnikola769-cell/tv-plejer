package rs.tvplejer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/**
 * SponsorBlock: delovi snimka koje su gledaoci obeležili kao sponzorske,
 * samopromociju ili "lajkujte i pretplatite se". TV plejer ih preskače.
 */
final class SponsorBlock {
    /** Deo snimka: od-do u milisekundama. */
    static final class Segment {
        final long startMs, endMs;
        final String category;
        Segment(long s, long e, String c) { startMs = s; endMs = e; category = c; }
    }

    static List<Segment> fetch(String videoId) {
        List<Segment> out = new ArrayList<>();
        if (videoId == null) return out;
        HttpURLConnection c = null;
        try {
            String cats = URLEncoder.encode("[\"sponsor\",\"selfpromo\",\"interaction\"]", "UTF-8");
            c = (HttpURLConnection) new URL("https://sponsor.ajay.app/api/skipSegments?videoID="
                    + videoId + "&categories=" + cats).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            if (c.getResponseCode() != 200) return out; // 404 = nema obeleženih delova
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
            in.close();
            JSONArray arr = new JSONArray(bos.toString("UTF-8"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                JSONArray seg = o.getJSONArray("segment");
                long s = (long) (seg.getDouble(0) * 1000), e = (long) (seg.getDouble(1) * 1000);
                if (e - s >= 1000) out.add(new Segment(s, e, o.optString("category", "sponsor")));
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.disconnect();
        }
        return out;
    }

    static String label(String category) {
        if ("selfpromo".equals(category)) return "Preskočena samopromocija";
        if ("interaction".equals(category)) return "Preskočeno \"lajkujte i pretplatite se\"";
        return "Preskočen sponzorski deo";
    }

    private SponsorBlock() {}
}
