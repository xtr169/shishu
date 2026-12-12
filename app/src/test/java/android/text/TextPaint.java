package android.text;

import android.graphics.Paint;
import java.util.Locale;

public class TextPaint extends Paint {
    public int baselineShift, bgColor, linkColor, underlineColor;
    public float density, underlineThickness;
    public int[] drawableState;
    private Locale locale = Locale.ROOT;

    public TextPaint(int flags) { super(flags); }
    @Override public Locale getTextLocale() { return locale; }
    @Override public void setTextLocale(Locale next) { locale = next; }
}
