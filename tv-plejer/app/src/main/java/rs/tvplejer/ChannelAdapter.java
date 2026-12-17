package rs.tvplejer;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.List;
import java.util.Locale;

/** Krug sa slikom kanala i imenom; tačka ako ima nov snimak. */
final class ChannelAdapter extends BaseAdapter {
    private final Context ctx;
    private final List<Account.Channel> items;

    ChannelAdapter(Context ctx, List<Account.Channel> items) {
        this.ctx = ctx;
        this.items = items;
    }

    @Override public int getCount() { return items.size(); }
    @Override public Object getItem(int i) { return items.get(i); }
    @Override public long getItemId(int i) { return i; }

    @Override
    public View getView(int pos, View v, ViewGroup parent) {
        if (v == null) v = LayoutInflater.from(ctx).inflate(R.layout.item_channel, parent, false);
        Account.Channel ch = items.get(pos);
        ((TextView) v.findViewById(R.id.name)).setText(ch.title);
        String t = ch.title == null ? "" : ch.title.trim();
        ((TextView) v.findViewById(R.id.letter)).setText(
                t.isEmpty() ? "" : t.substring(0, 1).toUpperCase(Locale.getDefault()));
        v.findViewById(R.id.fresh).setVisibility(ch.fresh ? View.VISIBLE : View.GONE);
        ImageLoader.loadRound((ImageView) v.findViewById(R.id.avatar), ch.thumb);
        return v;
    }
}
