package app.ambisync.helper;

import android.graphics.Bitmap;
import android.hardware.HardwareBuffer;
import android.os.IBinder;

import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Captures single small screenshots of the display instead of a permanent mirror display.
 *
 * A mirror display makes the compositor render the full picture into the mirror for every new
 * video frame; on TV SoCs that extra GPU work makes videos drop frames. A screenshot costs one
 * render per captured frame and nothing in between. Uses the hidden
 * {@code SurfaceControl.captureDisplay(DisplayCaptureArgs)} (Android 12+).
 */
final class Screenshotter {
    private final Method captureDisplay;
    private final Object args;
    private final Method getHardwareBuffer;
    private final int width;
    private final int height;
    private final ByteBuffer pixels;

    Screenshotter(int width, int height) throws Exception {
        this.width = width;
        this.height = height;
        Class<?> sc = Class.forName("android.view.SurfaceControl");
        IBinder token = displayToken(sc);
        Class<?> argsClass = Class.forName("android.view.SurfaceControl$DisplayCaptureArgs");
        Class<?> builderClass = Class.forName("android.view.SurfaceControl$DisplayCaptureArgs$Builder");
        Object builder = builderClass.getConstructor(IBinder.class).newInstance(token);
        builderClass.getMethod("setSize", int.class, int.class).invoke(builder, width, height);
        args = builderClass.getMethod("build").invoke(builder);
        captureDisplay = sc.getMethod("captureDisplay", argsClass);
        Class<?> resultClass = Class.forName("android.view.SurfaceControl$ScreenshotHardwareBuffer");
        getHardwareBuffer = resultClass.getMethod("getHardwareBuffer");
        pixels = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder());
    }

    private static IBinder displayToken(Class<?> sc) throws Exception {
        try {
            return (IBinder) sc.getMethod("getInternalDisplayToken").invoke(null);
        } catch (NoSuchMethodException e) {
            long[] ids = (long[]) sc.getMethod("getPhysicalDisplayIds").invoke(null);
            return (IBinder) sc.getMethod("getPhysicalDisplayToken", long.class).invoke(null, ids[0]);
        }
    }

    int rowStride() {
        return width * 4;
    }

    /** One RGBA frame (rowStride = width * 4), or null if the compositor returned nothing. */
    ByteBuffer capture() throws Exception {
        Object shot = captureDisplay.invoke(null, args);
        if (shot == null) return null;
        HardwareBuffer hb = (HardwareBuffer) getHardwareBuffer.invoke(shot);
        if (hb == null) return null;
        try {
            Bitmap wrapped = Bitmap.wrapHardwareBuffer(hb, null);
            if (wrapped == null) return null;
            Bitmap soft = wrapped.copy(Bitmap.Config.ARGB_8888, false);
            wrapped.recycle();
            if (soft == null) return null;
            pixels.clear();
            if (soft.getWidth() == width && soft.getHeight() == height) {
                soft.copyPixelsToBuffer(pixels);
            } else {
                Bitmap scaled = Bitmap.createScaledBitmap(soft, width, height, true);
                scaled.copyPixelsToBuffer(pixels);
                scaled.recycle();
            }
            soft.recycle();
            pixels.flip();
            return pixels;
        } finally {
            hb.close();
        }
    }
}
