import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;

/** Simulates only Android detection / ClassValue absence, not the Android framework. */
public final class PresenceProbe {
    public static void main(String[] args) throws Exception {
        boolean absent = Boolean.parseBoolean(args[2]);
        System.setProperty("compat.fixture.sdk", absent ? "26" : "34");
        URL[] urls = {new File(args[0]).toURI().toURL(), new File(args[1]).toURI().toURL()};
        try (URLClassLoader loader = new URLClassLoader(urls, null) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (absent && name.startsWith("java.lang.ClassValue")) throw new ClassNotFoundException(name);
                return super.loadClass(name, resolve);
            }
        }) {
            loader.loadClass("cn.shishu.core.StartupProbe").getMethod("main", String[].class)
                .invoke(null, (Object) new String[0]);
        }
    }
}
