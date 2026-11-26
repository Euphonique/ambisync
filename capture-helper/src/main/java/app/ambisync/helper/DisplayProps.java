package app.ambisync.helper;

import android.os.IBinder;

import java.lang.reflect.Method;

/** Logical size and layer stack of a display, read from the hidden IDisplayManager service. */
final class DisplayProps {
    final int width;
    final int height;
    final int layerStack;

    private DisplayProps(int width, int height, int layerStack) {
        this.width = width;
        this.height = height;
        this.layerStack = layerStack;
    }

    static DisplayProps read(int displayId) throws Exception {
        Class<?> serviceManager = Class.forName("android.os.ServiceManager");
        IBinder binder = (IBinder) serviceManager.getMethod("getService", String.class).invoke(null, "display");
        if (binder == null) {
            throw new IllegalStateException("display service not available");
        }
        Class<?> stub = Class.forName("android.hardware.display.IDisplayManager$Stub");
        Object displayManager = stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
        Method getDisplayInfo = displayManager.getClass().getMethod("getDisplayInfo", int.class);
        Object info = getDisplayInfo.invoke(displayManager, displayId);
        if (info == null) {
            throw new IllegalArgumentException("No display with id " + displayId);
        }
        Class<?> cls = info.getClass();
        int w = cls.getField("logicalWidth").getInt(info);
        int h = cls.getField("logicalHeight").getInt(info);
        int layerStack = cls.getField("layerStack").getInt(info);
        return new DisplayProps(w, h, layerStack);
    }

    @Override
    public String toString() {
        return width + "x" + height + " (layerStack " + layerStack + ")";
    }
}
