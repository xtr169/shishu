/** Synthetic library-callback probe. JDK execution is NOT an Android/ART test. */
public final class CacheProbe {
    static final class Cache extends ClassValue<String> {
        @Override protected String computeValue(Class<?> type) {
            return "cached:" + type.getName();
        }
    }

    public static void main(String[] args) throws Exception {
        Class.forName("java.lang.ClassValue");
        String value = new Cache().get(String.class);
        if (!"cached:java.lang.String".equals(value)) throw new AssertionError(value);
        System.out.println(value);
    }
}
