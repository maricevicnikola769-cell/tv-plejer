package rs.tvplejer;

import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.ListExtractor;
import org.schabi.newpipe.extractor.MediaFormat;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.search.SearchExtractor;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.DeliveryMethod;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.stream.StreamType;
import org.schabi.newpipe.extractor.stream.VideoStream;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Sve što pričamo sa YouTube-om ide kroz ovu klasu. */
public final class Yt {
    /** Stari TV box-ovi pouzdano dekodiraju samo H.264 do 720p. */
    public static final int MAX_HEIGHT = 720;

    public static class Item {
        public String title, channel, url, duration;
        @Override public String toString() { return title; }
    }

    public static class Track {
        public String id, name, url;
        public boolean original;
    }

    public static class Playback {
        public String title, videoUrl;
        public boolean muxed; // video već ima zvuk u sebi
        public List<Track> tracks = new ArrayList<>();
    }

    public static List<Item> search(String query) throws Exception {
        SearchExtractor ex = ServiceList.YouTube.getSearchExtractor(query);
        ex.fetchPage();
        ListExtractor.InfoItemsPage<InfoItem> page = ex.getInitialPage();
        List<Item> out = new ArrayList<>();
        for (InfoItem it : page.getItems()) {
            if (!(it instanceof StreamInfoItem)) continue;
            StreamInfoItem s = (StreamInfoItem) it;
            if (s.getStreamType() == StreamType.LIVE_STREAM) continue;
            Item i = new Item();
            i.title = s.getName();
            i.channel = s.getUploaderName();
            i.url = s.getUrl();
            i.duration = formatDuration(s.getDuration());
            out.add(i);
        }
        return out;
    }

    public static Playback resolve(String url) throws Exception {
        StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, url);
        Playback p = new Playback();
        p.title = info.getName();

        // 1) Video bez zvuka: H.264 (MP4), najviše 720p
        VideoStream best = null;
        for (VideoStream v : info.getVideoOnlyStreams()) {
            if (!usable(v.getDeliveryMethod(), v.isUrl())) continue;
            if (v.getFormat() != MediaFormat.MPEG_4) continue;
            if (v.getHeight() > MAX_HEIGHT) continue;
            if (best == null || v.getHeight() > best.getHeight()) best = v;
        }

        // 2) Zvučni zapisi, po jednom za svaki jezik (najbolji M4A)
        Map<String, AudioStream> byTrack = new LinkedHashMap<>();
        for (AudioStream a : info.getAudioStreams()) {
            if (!usable(a.getDeliveryMethod(), a.isUrl())) continue;
            if (a.getFormat() != MediaFormat.M4A) continue;
            String key = a.getAudioTrackId() != null ? a.getAudioTrackId() : "default";
            AudioStream prev = byTrack.get(key);
            if (prev == null || a.getAverageBitrate() > prev.getAverageBitrate()) byTrack.put(key, a);
        }

        if (best != null && !byTrack.isEmpty()) {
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

        // 3) Rezerva: obični video sa zvukom (obično 360p)
        VideoStream muxed = null;
        for (VideoStream v : info.getVideoStreams()) {
            if (!usable(v.getDeliveryMethod(), v.isUrl())) continue;
            if (v.getFormat() != MediaFormat.MPEG_4) continue;
            if (muxed == null || v.getHeight() > muxed.getHeight()) muxed = v;
        }
        if (muxed == null) throw new Exception("Za ovaj snimak nema formata koji ovaj uređaj može da pusti.");
        p.videoUrl = muxed.getContent();
        p.muxed = true;
        return p;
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

    private static String formatDuration(long sec) {
        if (sec <= 0) return "";
        long h = sec / 3600, m = (sec % 3600) / 60, s = sec % 60;
        return h > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
                : String.format(Locale.ROOT, "%d:%02d", m, s);
    }

    private Yt() {}
}
