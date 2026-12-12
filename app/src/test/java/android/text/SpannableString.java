package android.text;

import java.lang.reflect.Array;
import java.util.IdentityHashMap;

public class SpannableString implements Spannable {
    private final String text;
    private final IdentityHashMap<Object, int[]> spans = new IdentityHashMap<>();

    public SpannableString(CharSequence source) { text = source.toString(); }
    public int length() { return text.length(); }
    public char charAt(int at) { return text.charAt(at); }
    public CharSequence subSequence(int start, int end) { return text.subSequence(start, end); }
    public String toString() { return text; }
    public void setSpan(Object span, int start, int end, int flags) { spans.put(span, new int[]{start, end, flags}); }
    public void removeSpan(Object span) { spans.remove(span); }
    public int getSpanStart(Object span) { return spans.containsKey(span) ? spans.get(span)[0] : -1; }
    public int getSpanEnd(Object span) { return spans.containsKey(span) ? spans.get(span)[1] : -1; }
    public int getSpanFlags(Object span) { return spans.containsKey(span) ? spans.get(span)[2] : 0; }
    @SuppressWarnings("unchecked")
    public <T> T[] getSpans(int start, int end, Class<T> type) {
        return spans.keySet().stream().filter(span -> type.isInstance(span) && getSpanStart(span) < end && getSpanEnd(span) > start)
                .map(type::cast).toArray(size -> (T[]) Array.newInstance(type, size));
    }
    public int nextSpanTransition(int start, int limit, Class type) {
        int result = limit;
        for (Object span : spans.keySet()) if (type == null || type.isInstance(span)) {
            int begin = getSpanStart(span), end = getSpanEnd(span);
            if (begin > start) result = Math.min(begin, result);
            if (end > start) result = Math.min(end, result);
        }
        return result;
    }
}
