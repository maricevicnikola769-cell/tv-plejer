package rs.tvplejer;

import android.content.Context;

import org.json.JSONArray;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/**
 * Sami prevodimo titlove na srpski (latinicom): YouTube-ov automatski prevod
 * često odbija ovakve aplikacije (greška 429), a originalni titl uvek radi.
 */
final class SubTranslator {

    private static final class Cue {
        String timing, text;
    }

    /** Vraća fajl sa prevedenim titlom (WebVTT). */
    static File translate(Context c, String videoId, String vttUrl) throws Exception {
        File out = new File(c.getCacheDir(), "titl-sr-" + (videoId == null ? "x" : videoId) + ".vtt");
        if (out.exists() && out.length() > 20) return out;

        String vtt = get(vttUrl);
        List<Cue> cues = parse(vtt);
        if (cues.isEmpty()) throw new Exception("titl je prazan");

        // Prevod u grupama, svaka linija je jedan titl
        int i = 0;
        while (i < cues.size()) {
            int end = i, len = 0;
            while (end < cues.size() && end - i < 80 && len + cues.get(end).text.length() < 3500) {
                len += cues.get(end).text.length() + 1;
                end++;
            }
            if (end == i) end = i + 1;
            List<String> src = new ArrayList<>();
            for (int k = i; k < end; k++) src.add(cues.get(k).text);
            List<String> tr = translateLines(src);
            if (tr.size() != src.size()) { // Google je spojio ili podelio linije: idemo jednu po jednu
                tr = new ArrayList<>();
                for (String s : src) {
                    List<String> one = translateLines(java.util.Collections.singletonList(s));
                    tr.add(one.isEmpty() ? s : join(one));
                }
            }
            for (int k = i; k < end; k++) cues.get(k).text = latin(tr.get(k - i).trim());
            i = end;
        }

        StringBuilder sb = new StringBuilder("WEBVTT\n\n");
        for (Cue cue : cues) {
            if (cue.text.isEmpty()) continue;
            sb.append(cue.timing).append('\n').append(cue.text).append("\n\n");
        }
        OutputStream os = new FileOutputStream(out);
        os.write(sb.toString().getBytes("UTF-8"));
        os.close();
        return out;
    }

    /** Čita WebVTT; kod automatskih (govornih) titlova uzima samo nove reči svakog dela. */
    private static List<Cue> parse(String vtt) {
        List<Cue> list = new ArrayList<>();
        boolean asr = vtt.contains("<c>") || vtt.matches("(?s).*<\\d\\d:\\d\\d:\\d\\d\\.\\d{3}>.*");
        String[] blocks = vtt.replace("\r", "").split("\n\n+");
        String last = "";
        for (String b : blocks) {
            String[] lines = b.split("\n");
            int t = -1;
            for (int k = 0; k < lines.length; k++) if (lines[k].contains("-->")) { t = k; break; }
            if (t < 0) continue;
            String[] parts = lines[t].trim().split("\\s+");
            if (parts.length < 3) continue;
            String timing = parts[0] + " --> " + parts[2];
            StringBuilder text = new StringBuilder();
            for (int k = t + 1; k < lines.length; k++) {
                String line = lines[k];
                if (asr && !line.contains("<")) continue; // ponovljen prethodni red
                String clean = line.replaceAll("<[^>]*>", "").replace("&nbsp;", " ")
                        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").trim();
                if (clean.isEmpty()) continue;
                if (text.length() > 0) text.append(' ');
                text.append(clean);
            }
            String s = text.toString().replaceAll("\\s+", " ").trim();
            if (s.isEmpty() || s.equals(last)) continue;
            last = s;
            Cue cue = new Cue();
            cue.timing = timing;
            cue.text = s;
            list.add(cue);
        }
        return list;
    }

    /** Google prevodilac (besplatni pristup koji koristi i pregledač). */
    private static List<String> translateLines(List<String> lines) throws Exception {
        StringBuilder q = new StringBuilder();
        for (String l : lines) { if (q.length() > 0) q.append('\n'); q.append(l.replace('\n', ' ')); }
        HttpURLConnection c = (HttpURLConnection) new URL(
                "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=sr&dt=t").openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(20000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8");
        c.setRequestProperty("User-Agent", HttpDownloader.BROWSER_UA);
        OutputStream os = c.getOutputStream();
        os.write(("q=" + URLEncoder.encode(q.toString(), "UTF-8")).getBytes("UTF-8"));
        os.close();
        if (c.getResponseCode() != 200) throw new Exception("prevodilac je odbio zahtev (" + c.getResponseCode() + ")");
        String body = read(c.getInputStream());
        c.disconnect();
        JSONArray segs = new JSONArray(body).getJSONArray(0);
        StringBuilder all = new StringBuilder();
        for (int i = 0; i < segs.length(); i++) {
            JSONArray seg = segs.optJSONArray(i);
            if (seg != null && !seg.isNull(0)) all.append(seg.optString(0, ""));
        }
        List<String> out = new ArrayList<>();
        for (String s : all.toString().split("\n", -1)) out.add(s);
        while (out.size() > lines.size() && out.get(out.size() - 1).trim().isEmpty()) out.remove(out.size() - 1);
        return out;
    }

    private static String join(List<String> l) {
        StringBuilder sb = new StringBuilder();
        for (String s : l) { if (sb.length() > 0) sb.append(' '); sb.append(s); }
        return sb.toString();
    }

    /** Ćirilica → latinica. */
    static String latin(String s) {
        String[][] map = {
                {"Љ", "Lj"}, {"Њ", "Nj"}, {"Џ", "Dž"}, {"љ", "lj"}, {"њ", "nj"}, {"џ", "dž"},
                {"А", "A"}, {"Б", "B"}, {"В", "V"}, {"Г", "G"}, {"Д", "D"}, {"Ђ", "Đ"}, {"Е", "E"},
                {"Ж", "Ž"}, {"З", "Z"}, {"И", "I"}, {"Ј", "J"}, {"К", "K"}, {"Л", "L"}, {"М", "M"},
                {"Н", "N"}, {"О", "O"}, {"П", "P"}, {"Р", "R"}, {"С", "S"}, {"Т", "T"}, {"Ћ", "Ć"},
                {"У", "U"}, {"Ф", "F"}, {"Х", "H"}, {"Ц", "C"}, {"Ч", "Č"}, {"Ш", "Š"},
                {"а", "a"}, {"б", "b"}, {"в", "v"}, {"г", "g"}, {"д", "d"}, {"ђ", "đ"}, {"е", "e"},
                {"ж", "ž"}, {"з", "z"}, {"и", "i"}, {"ј", "j"}, {"к", "k"}, {"л", "l"}, {"м", "m"},
                {"н", "n"}, {"о", "o"}, {"п", "p"}, {"р", "r"}, {"с", "s"}, {"т", "t"}, {"ћ", "ć"},
                {"у", "u"}, {"ф", "f"}, {"х", "h"}, {"ц", "c"}, {"ч", "č"}, {"ш", "š"}};
        for (String[] m : map) s = s.replace(m[0], m[1]);
        return s;
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(20000);
        c.setRequestProperty("User-Agent", HttpDownloader.BROWSER_UA);
        int code = c.getResponseCode();
        if (code != 200) throw new Exception("YouTube nije dao titl (" + code + ")");
        String s = read(c.getInputStream());
        c.disconnect();
        return s;
    }

    private static String read(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
        in.close();
        return bos.toString("UTF-8");
    }

    private SubTranslator() {}
}
