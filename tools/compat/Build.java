package android.os;

/** Presence marker only for the JVM harness; never packaged into the application. */
public final class Build {
    public static final class VERSION {
        public static final int SDK_INT = Integer.getInteger("compat.fixture.sdk", 26);
    }
}
