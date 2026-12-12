package android.text;

import java.text.Bidi;

public final class TextDirectionHeuristics {
    private static TextDirectionHeuristic direction(int flag) {
        return new TextDirectionHeuristic() {
            public boolean isRtl(CharSequence text, int start, int count) {
                if (count == 0) return flag == Bidi.DIRECTION_RIGHT_TO_LEFT;
                StringBuilder sample = new StringBuilder(count);
                for (int at = start; at < start + count; at++) sample.append(text.charAt(at));
                return !new Bidi(sample.toString(), flag).baseIsLeftToRight();
            }
            public boolean isRtl(char[] text, int start, int count) {
                return isRtl(new String(text, start, count), 0, count);
            }
        };
    }
    public static final TextDirectionHeuristic LTR = direction(Bidi.DIRECTION_LEFT_TO_RIGHT);
    public static final TextDirectionHeuristic RTL = direction(Bidi.DIRECTION_RIGHT_TO_LEFT);
    public static final TextDirectionHeuristic FIRSTSTRONG_LTR = direction(Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT);
    public static final TextDirectionHeuristic FIRSTSTRONG_RTL = direction(Bidi.DIRECTION_DEFAULT_RIGHT_TO_LEFT);
}
