package app.ambisync.helper;

import android.os.Looper;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;

/**
 * app_process does not set up an application environment. Some framework code paths
 * expect a main Looper and an ActivityThread, so provide them (best effort, as scrcpy does).
 */
final class Workarounds {
    private Workarounds() {}

    static void apply() {
        if (Looper.getMainLooper() == null) {
            Looper.prepareMainLooper();
        }
        try {
            Class<?> activityThreadClass = Class.forName("android.app.ActivityThread");
            Constructor<?> ctor = activityThreadClass.getDeclaredConstructor();
            ctor.setAccessible(true);
            Object activityThread = ctor.newInstance();
            Field current = activityThreadClass.getDeclaredField("sCurrentActivityThread");
            current.setAccessible(true);
            current.set(null, activityThread);
        } catch (Throwable t) {
            Ln.w("Could not fake ActivityThread", t);
        }
    }
}
