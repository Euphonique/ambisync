package app.ambisync.helper;

import android.graphics.Rect;
import android.hardware.display.VirtualDisplay;
import android.os.Build;
import android.os.IBinder;
import android.view.Surface;

import java.lang.reflect.Method;

/**
 * Mirrors a display into a Surface using shell privileges.
 *
 * Two strategies, tried in an order depending on the Android version:
 * <ul>
 *   <li>{@code DisplayManager.createVirtualDisplay(name, w, h, displayIdToMirror, surface)} (hidden, static;
 *       the preferred way on newer Android versions)</li>
 *   <li>{@code SurfaceControl.createDisplay()} + display projection (classic way, removed on newer versions)</li>
 * </ul>
 * Both are hidden APIs reached via reflection. The approach follows scrcpy-server (Apache 2.0).
 */
abstract class DisplayMirror {

    abstract void release();

    /**
     * Stops mirroring the picture until {@link #resume()}. Without this the compositor renders the
     * full (e.g. 4K) picture into the mirror for every new frame of a video, even if only a few
     * frames per second are used; on TV SoCs that GPU work makes videos drop frames.
     */
    abstract void pause();

    abstract void resume();

    abstract String method();

    static DisplayMirror create(int displayId, DisplayProps props, int width, int height, Surface surface)
            throws Exception {
        boolean preferDisplayManager = Build.VERSION.SDK_INT >= 34;
        Exception firstError;
        try {
            return preferDisplayManager
                    ? VirtualDisplayMirror.create(displayId, width, height, surface)
                    : SurfaceControlMirror.create(props, width, height, surface);
        } catch (Exception e) {
            firstError = e;
            Ln.w("Primary mirror method failed, trying fallback", unwrap(e));
        }
        try {
            return preferDisplayManager
                    ? SurfaceControlMirror.create(props, width, height, surface)
                    : VirtualDisplayMirror.create(displayId, width, height, surface);
        } catch (Exception e) {
            e.addSuppressed(firstError);
            throw e;
        }
    }

    private static Throwable unwrap(Throwable t) {
        return t instanceof java.lang.reflect.InvocationTargetException && t.getCause() != null ? t.getCause() : t;
    }

    private static final class VirtualDisplayMirror extends DisplayMirror {
        private final VirtualDisplay display;
        private final Surface surface;

        private VirtualDisplayMirror(VirtualDisplay display, Surface surface) {
            this.display = display;
            this.surface = surface;
        }

        @Override
        void pause() {
            display.setSurface(null);
        }

        @Override
        void resume() {
            display.setSurface(surface);
        }

        static DisplayMirror create(int displayId, int width, int height, Surface surface) throws Exception {
            Method m = android.hardware.display.DisplayManager.class.getMethod(
                    "createVirtualDisplay", String.class, int.class, int.class, int.class, Surface.class);
            VirtualDisplay vd = (VirtualDisplay) m.invoke(null, "ambisync", width, height, displayId, surface);
            if (vd == null) {
                throw new IllegalStateException("createVirtualDisplay returned null");
            }
            return new VirtualDisplayMirror(vd, surface);
        }

        @Override
        void release() {
            display.release();
        }

        @Override
        String method() {
            return "DisplayManager.createVirtualDisplay";
        }
    }

    private static final class SurfaceControlMirror extends DisplayMirror {
        /** A layer stack without any layers: composing it costs (almost) nothing. */
        private static final int EMPTY_LAYER_STACK = 0x7ffffff0;

        private final Class<?> sc;
        private final IBinder token;
        private final int layerStack;

        private SurfaceControlMirror(Class<?> sc, IBinder token, int layerStack) {
            this.sc = sc;
            this.token = token;
            this.layerStack = layerStack;
        }

        @Override
        void pause() {
            setLayerStack(EMPTY_LAYER_STACK);
        }

        @Override
        void resume() {
            setLayerStack(layerStack);
        }

        private void setLayerStack(int stack) {
            try {
                sc.getMethod("openTransaction").invoke(null);
                try {
                    sc.getMethod("setDisplayLayerStack", IBinder.class, int.class).invoke(null, token, stack);
                } finally {
                    sc.getMethod("closeTransaction").invoke(null);
                }
            } catch (Exception e) {
                Ln.w("setDisplayLayerStack failed", e);
            }
        }

        static DisplayMirror create(DisplayProps props, int width, int height, Surface surface) throws Exception {
            Class<?> sc = Class.forName("android.view.SurfaceControl");
            // Since Android 12 the shell may no longer create secure displays.
            boolean secure = Build.VERSION.SDK_INT < 30
                    || (Build.VERSION.SDK_INT == 30 && !"S".equals(Build.VERSION.CODENAME));
            IBinder token = (IBinder) sc.getMethod("createDisplay", String.class, boolean.class)
                    .invoke(null, "ambisync", secure);

            Rect layerStackRect = new Rect(0, 0, props.width, props.height);
            Rect displayRect = new Rect(0, 0, width, height);

            sc.getMethod("openTransaction").invoke(null);
            try {
                sc.getMethod("setDisplaySurface", IBinder.class, Surface.class).invoke(null, token, surface);
                sc.getMethod("setDisplayProjection", IBinder.class, int.class, Rect.class, Rect.class)
                        .invoke(null, token, 0, layerStackRect, displayRect);
                sc.getMethod("setDisplayLayerStack", IBinder.class, int.class).invoke(null, token, props.layerStack);
            } finally {
                sc.getMethod("closeTransaction").invoke(null);
            }
            return new SurfaceControlMirror(sc, token, props.layerStack);
        }

        @Override
        void release() {
            try {
                sc.getMethod("destroyDisplay", IBinder.class).invoke(null, token);
            } catch (Exception e) {
                Ln.w("destroyDisplay failed", e);
            }
        }

        @Override
        String method() {
            return "SurfaceControl.createDisplay";
        }
    }
}
