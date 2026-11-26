package app.ambisync.helper;

/** Minimal logging to stdout/stderr, which ends up in the `adb shell` output. */
final class Ln {
    private static final String PREFIX = "[ambisync-helper] ";

    private Ln() {}

    static void i(String msg) {
        System.out.println(PREFIX + msg);
        System.out.flush();
    }

    static void w(String msg) {
        System.err.println(PREFIX + "WARN " + msg);
    }

    static void w(String msg, Throwable t) {
        w(msg + ": " + t);
    }

    static void e(String msg, Throwable t) {
        System.err.println(PREFIX + "ERROR " + msg);
        if (t != null) {
            t.printStackTrace();
        }
    }
}
