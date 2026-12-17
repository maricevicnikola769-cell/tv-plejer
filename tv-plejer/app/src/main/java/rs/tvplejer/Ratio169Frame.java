package rs.tvplejer;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.FrameLayout;

/** Okvir za sličicu: visina je uvek 9/16 širine. */
public class Ratio169Frame extends FrameLayout {
    public Ratio169Frame(Context c) { super(c); }
    public Ratio169Frame(Context c, AttributeSet a) { super(c, a); }
    public Ratio169Frame(Context c, AttributeSet a, int s) { super(c, a, s); }

    @Override
    protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w);
        super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(width * 9 / 16, MeasureSpec.EXACTLY));
    }
}
