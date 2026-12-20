package rs.tvplejer;

import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.ListExtractor;
import org.schabi.newpipe.extractor.MediaFormat;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.search.SearchExtractor;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.DeliveryMethod;
import org.schabi.newpipe.extractor.stream.StreamExtractor;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.stream.StreamType;
import org.schabi.newpipe.extractor.stream.SubtitlesStream;
import org.schabi.newpipe.extractor.stream.VideoStream;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Sve što pričamo sa YouTube-om ide kroz ovu klasu. */
public final class Yt {
    /** Stari TV box-ovi glatko puštaju H.264 do 480p. */
    /** Najveća rezolucija videa; menja se u meniju (MENU → Kvalitet) i pamti se. */
    public static volatile int MAX_HEIGHT = 480;

    public static class Item {
        public String title, channel, url, duration;
        public String channelUrl; // adresa kanala (za "Otvori kanal")
        public String when;       // kada je objavljeno, npr. "pre 2 dana"
        public String thumb;      // sopstvena sličica (npr. za plejlistu); inače iz adrese snimka
        public String playlistId; // ako je ovo plejlista, a ne snimak
        @Override public String toString() { return title; }
    }

    public static class Track {
        public String id, name, url;
        public boolean original;
    }

    public static class Playback {
        public String title, videoUrl;
        public boolean muxed; // video već ima zvuk u sebi
        public String hlsUrl;  // prenos uživo (HLS)
        public List<Track> tracks = new ArrayList<>();
        public List<Sub> subs = new ArrayList<>(); // titlovi
    }

    /** Titl: ime za prikaz, adresa (WebVTT) i jezik. */
    public static class Sub {
        public String name, url, lang;
        /** Prevod: sami prevodimo ovaj izvorni titl (url je prazan dok se ne prevede). */
        public String translateFrom;
    }

    public static List<Item> search(String query) throws Exception {
        SearchExtractor ex = ServiceList.YouTube.getSearchExtractor(query);
        ex.fetchPage();
        ListExtractor.InfoItemsPage<InfoItem> page = ex.getInitialPage();
        List<Item> out = new ArrayList<>();
        for (InfoItem it : page.getItems()) {
            if (!(it instanceof StreamInfoItem)) continue;
            out.add(fromStream((StreamInfoItem) it));
        }
        return out;
    }

    /** Rezim 0: najbolji kvalitet do MAX_HEIGHT. */
    public static final int MODE_NORMAL = 0;
    /** Rezim 1: za jedan stepen slabiji video (npr. 480p umesto 720p), ako je prvi odbijen. */
    public static final int MODE_SMALL = 1;
    /** Rezim 2: samo obican video sa ugradjenim zvukom (obicno 360p). */
    public static final int MODE_MUXED = 2;

    public static Playback resolve(String url) throws Exception {
        return resolve(url, MODE_NORMAL);
    }

    public static Playback resolve(String url, int mode) throws Exception {
        StreamExtractor ex = ServiceList.YouTube.getStreamExtractor(url);
        ex.fetchPage();
        Playback p = new Playback();
        p.title = ex.getName();

        // Prenos uživo: YouTube ga šalje kao HLS (niz kratkih delova)
        StreamType type = ex.getStreamType();
        if (type == StreamType.LIVE_STREAM || type == StreamType.AUDIO_LIVE_STREAM) {
            String hls = ex.getHlsUrl();
            if (hls == null || hls.isEmpty()) throw new Exception("Za ovaj prenos uživo nema adrese.");
            p.hlsUrl = hls;
            return p;
        }

        // Svaku vrstu tokova čitamo posebno, da jedna greška ne obori sve
        StringBuilder errors = new StringBuilder();
        List<VideoStream> videoOnly = new ArrayList<>();
        List<AudioStream> audio = new ArrayList<>();
        List<VideoStream> muxedList = new ArrayList<>();
        try { videoOnly = ex.getVideoOnlyStreams(); } catch (Exception e) { note(errors, "video", e); }
        try { audio = ex.getAudioStreams(); } catch (Exception e) { note(errors, "zvuk", e); }
        try { muxedList = ex.getVideoStreams(); } catch (Exception e) { note(errors, "video+zvuk", e); }

        // 1) Video bez zvuka: prvo H.264 (MP4), a ako njega nema, WebM (VP9)
        VideoStream best = pickVideo(videoOnly, MediaFormat.MPEG_4, mode);
        if (best == null) best = pickVideo(videoOnly, MediaFormat.WEBM, mode);

        // 2) Zvučni zapisi, po jednom za svaki jezik (M4A; Android 4.4 ne zna Opus/WebM zvuk)
        Map<String, AudioStream> byTrack = new LinkedHashMap<>();
        for (AudioStream a : audio) {
            if (!usable(a.getDeliveryMethod(), a.isUrl())) continue;
            if (a.getFormat() != MediaFormat.M4A) continue;
            String key = a.getAudioTrackId() != null ? a.getAudioTrackId() : "default";
            AudioStream prev = byTrack.get(key);
            boolean better = prev == null || a.getAverageBitrate() > prev.getAverageBitrate();
            if (better) byTrack.put(key, a);
        }

        // 3) Obični video sa ugrađenim zvukom (obično 360p)
        VideoStream muxed = null;
        for (VideoStream v : muxedList) {
            if (!usable(v.getDeliveryMethod(), v.isUrl())) continue;
            if (v.getFormat() != MediaFormat.MPEG_4) continue;
            if (muxed == null || v.getHeight() > muxed.getHeight()) muxed = v;
        }

        boolean separate = best != null && !byTrack.isEmpty();
        // U rezimu MODE_MUXED prvo probamo video sa zvukom, ako postoji
        boolean useMuxed = muxed != null && (mode == MODE_MUXED || !separate);

        if (separate || useMuxed) addSubtitles(ex, p);
        if (useMuxed) {
            p.videoUrl = muxed.getContent();
            p.muxed = true;
            return p;
        }
        if (separate) {
            p.videoUrl = best.getContent();
            for (Map.Entry<String, AudioStream> e : byTrack.entrySet()) {
                AudioStream a = e.getValue();
                Track t = new Track();
                t.id = e.getKey();
                t.url = a.getContent();
                t.name = trackName(a);
                t.original = a.getAudioTrackType() != null
                        && "ORIGINAL".equals(a.getAudioTrackType().name());
                p.tracks.add(t);
            }
            return p;
        }

        throw new Exception("Ovaj snimak nema format koji ovaj uređaj može da pusti.\n"
                + "Video: " + describeVideo(videoOnly) + "\nZvuk: " + describeAudio(audio)
                + "\nVideo+zvuk: " + describeVideo(muxedList)
                + (errors.length() > 0 ? "\n" + errors : ""));
    }

    /** Titlovi snimka (WebVTT) i, ako nema srpskog, automatski prevod na srpski. */
    private static void addSubtitles(StreamExtractor ex, Playback p) {
        try {
            List<SubtitlesStream> list = ex.getSubtitles(MediaFormat.VTT);
            SubtitlesStream base = null;
            boolean hasSerbian = false;
            for (SubtitlesStream s : list) {
                if (!s.isUrl()) continue;
                Sub sub = new Sub();
                sub.url = s.getContent();
                sub.lang = s.getLanguageTag();
                String name = s.getDisplayLanguageName();
                sub.name = (name == null || name.isEmpty() ? sub.lang : name)
                        + (s.isAutoGenerated() ? " (automatski)" : "");
                if (sub.lang != null && sub.lang.startsWith("sr")) hasSerbian = true;
                p.subs.add(sub);
                if (base == null || (base.isAutoGenerated() && !s.isAutoGenerated())) base = s;
            }
            if (base != null && !hasSerbian) {
                Sub tr = new Sub();
                tr.translateFrom = base.getContent();
                tr.lang = "sr";
                tr.name = "Srpski (prevod)";
                p.subs.add(tr);
            }
        } catch (Exception ignored) {
            // bez titlova
        }
    }

    /**
     * Najveći video do MAX_HEIGHT u datom formatu.
     * U rezervnom režimu (MODE_SMALL) jedan stepen niže, ali ne ispod 360p ako postoji.
     */
    private static VideoStream pickVideo(List<VideoStream> list, MediaFormat format, int mode) {
        VideoStream best = null, smallest = null;
        for (VideoStream v : list) {
            if (!usable(v.getDeliveryMethod(), v.isUrl())) continue;
            if (v.getFormat() != format) continue;
            if (smallest == null || v.getHeight() < smallest.getHeight()) smallest = v;
            if (v.getHeight() > MAX_HEIGHT) continue;
            if (best == null || v.getHeight() > best.getHeight()) best = v;
        }
        if (best == null) return smallest;
        if (mode != MODE_SMALL) return best;
        VideoStream lower = null;
        for (VideoStream v : list) {
            if (!usable(v.getDeliveryMethod(), v.isUrl())) continue;
            if (v.getFormat() != format) continue;
            if (v.getHeight() >= best.getHeight() || v.getHeight() < 360) continue;
            if (lower == null || v.getHeight() > lower.getHeight()) lower = v;
        }
        return lower != null ? lower : best;
    }

    private static String describeVideo(List<VideoStream> list) {
        if (list.isEmpty()) return "nema";
        StringBuilder sb = new StringBuilder();
        for (VideoStream v : list) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(v.getFormat() != null ? v.getFormat().getName() : "?")
              .append(' ').append(v.getHeight()).append('p');
            if (v.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP) sb.append("*");
        }
        return sb.toString();
    }

    private static String describeAudio(List<AudioStream> list) {
        if (list.isEmpty()) return "nema";
        StringBuilder sb = new StringBuilder();
        for (AudioStream a : list) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(a.getFormat() != null ? a.getFormat().getName() : "?");
            if (a.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP) sb.append("*");
        }
        return sb.toString();
    }

    /** Bira podrazumevani zvuk: srpski, pa original, pa prvi. */
    public static int preferredTrack(List<Track> tracks) {
        for (int i = 0; i < tracks.size(); i++) {
            String id = tracks.get(i).id.toLowerCase(Locale.ROOT);
            if (id.startsWith("sr")) return i;
        }
        for (int i = 0; i < tracks.size(); i++) if (tracks.get(i).original) return i;
        return 0;
    }

    private static void note(StringBuilder sb, String what, Throwable e) {
        sb.append(what).append(": ").append(e.getClass().getSimpleName())
                .append(" ").append(e.getMessage());
        Throwable c = e.getCause();
        if (c != null && c != e) {
            sb.append(" / ").append(c.getClass().getSimpleName()).append(" ").append(c.getMessage());
        }
        sb.append('\n');
    }

    private static boolean usable(DeliveryMethod m, boolean isUrl) {
        return isUrl && m == DeliveryMethod.PROGRESSIVE_HTTP;
    }

    private static String trackName(AudioStream a) {
        String name = a.getAudioTrackName();
        if (name == null || name.isEmpty()) {
            Locale l = a.getAudioLocale();
            name = l != null ? l.getDisplayLanguage(new Locale("sr", "RS")) : "Zvuk";
        }
        if (a.getAudioTrackType() != null && "ORIGINAL".equals(a.getAudioTrackType().name())) {
            name += " (original)";
        }
        return name;
    }

    /** Pretvara snimak iz NewPipe-a u našu stavku. */
    public static Item fromStream(StreamInfoItem s) {
        Item i = new Item();
        i.title = s.getName();
        i.channel = s.getUploaderName() == null ? "" : s.getUploaderName();
        i.channelUrl = s.getUploaderUrl();
        i.url = s.getUrl();
        i.duration = s.getStreamType() == StreamType.LIVE_STREAM
                ? "UŽIVO" : formatDuration(s.getDuration());
        try { i.when = s.getTextualUploadDate(); } catch (Exception ignored) { }
        return i;
    }

    private static String formatDuration(long sec) {
        if (sec <= 0) return "";
        long h = sec / 3600, m = (sec % 3600) / 60, s = sec % 60;
        return h > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
                : String.format(Locale.ROOT, "%d:%02d", m, s);
    }

    private Yt() {}
}
