package rs.tvplejer;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.List;

/** Kartica snimka: sličica, trajanje, naslov i kanal (ili datum). */
final class VideoAdapter extends BaseAdapter {
    private final Context ctx;
    private final List<Yt.Item> items;
    private final boolean showChannel;

    VideoAdapter(Context ctx, List<Yt.Item> items, boolean showChannel) {
        this.ctx = ctx;
        this.items = items;
        this.showChannel = showChannel;
    }

    @Override public int getCount() { return items.size(); }
    @Override public Object getItem(int i) { return items.get(i); }
    @Override public long getItemId(int i) { return i; }

    @Override
    public View getView(int pos, View v, ViewGroup parent) {
        if (v == null) v = LayoutInflater.from(ctx).inflate(R.layout.item_video, parent, false);
        Yt.Item it = items.get(pos);
        String d = it.duration == null ? "" : it.duration;
        boolean live = d.equals("UŽIVO");
        boolean date = d.matches("\\d{4}-\\d{2}-\\d{2}");
        ((TextView) v.findViewById(R.id.title)).setText(it.title);

        StringBuilder sub = new StringBuilder();
        if (showChannel && it.channel != null) sub.append(it.channel);
        String when = date ? d.substring(8, 10) + "." + d.substring(5, 7) + "." + d.substring(0, 4) + "."
                : (it.when == null ? "" : it.when);
        if (!when.isEmpty()) {
            if (sub.length() > 0) sub.append("  ·  ");
            sub.append(when);
        }
        ((TextView) v.findViewById(R.id.subtitle)).setText(sub);

        v.findViewById(R.id.live).setVisibility(live ? View.VISIBLE : View.GONE);
        TextView len = v.findViewById(R.id.len);
        boolean showLen = !live && !date && !d.isEmpty();
        len.setVisibility(showLen ? View.VISIBLE : View.GONE);
        len.setText(d);
        ImageLoader.load((ImageView) v.findViewById(R.id.thumb),
                it.thumb != null ? it.thumb : ImageLoader.thumbFor(it.url));
        return v;
    }
}
