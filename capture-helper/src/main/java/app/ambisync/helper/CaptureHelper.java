package app.ambisync.helper;

import android.graphics.PixelFormat;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;

import java.io.InputStream;
import java.util.concurrent.CountDownLatch;

/**
 * Entry point, started under the shell UID:
 * <pre>
 * CLASSPATH=/data/local/tmp/ambisync-helper.jar app_process / app.ambisync.helper.CaptureHelper [key=value ...]
 * </pre>
 * Mirrors the display into a tiny ImageReader and streams raw RGBA frames (no video encoding)
 * to exactly one client. Exits when the client disconnects.
 */
public final class CaptureHelper {

    private CaptureHelper() {}

    public static void main(String[] args) {
        try {
            run(Options.parse(args));
            System.exit(0);
        } catch (Throwable t) {
            Ln.e("Fatal error", t);
            System.exit(1);
        }
    }

    private static void run(Options opts) throws Exception {
        Workarounds.apply();

        DisplayProps display = DisplayProps.read(opts.displayId);
        int width = opts.width & ~1;
        int height = opts.height > 0
                ? opts.height
                : Math.max(2, Math.round((float) width * display.height / display.width));
        height &= ~1;
        Ln.i("Display " + opts.displayId + ": " + display + ", capture " + width + "x" + height + " @ max " + opts.fps + " fps");

        startAcceptWatchdog(opts.acceptTimeoutSec);
        Transport transport = Transport.accept(opts);
        acceptedClient = true;
        Ln.i("Client connected");

        CountDownLatch done = new CountDownLatch(1);
        FrameSender sender = new FrameSender(transport.output(), width, height, done::countDown);
        sender.writeHandshake();
        sender.start();
        watchDisconnect(transport.input(), done);

        HandlerThread captureThread = new HandlerThread("ambisync-capture");
        captureThread.start();
        ImageReader reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3);
        reader.setOnImageAvailableListener(new Grabber(sender, opts.fps), new Handler(captureThread.getLooper()));

        DisplayMirror mirror = DisplayMirror.create(opts.displayId, display, width, height, reader.getSurface());
        Ln.i("Mirroring via " + mirror.method());
        Thread cleanupHook = new Thread(mirror::release);
        Runtime.getRuntime().addShutdownHook(cleanupHook);

        done.await();

        Ln.i("Shutting down");
        sender.stop();
        mirror.release();
        Runtime.getRuntime().removeShutdownHook(cleanupHook);
        reader.close();
        captureThread.quitSafely();
        transport.close();
    }

    private static volatile boolean acceptedClient;

    private static void startAcceptWatchdog(int timeoutSec) {
        if (timeoutSec <= 0) {
            return;
        }
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(timeoutSec * 1000L);
            } catch (InterruptedException e) {
                return;
            }
            if (!acceptedClient) {
                Ln.i("No client within " + timeoutSec + " s, exiting");
                System.exit(2);
            }
        }, "ambisync-accept-watchdog");
        t.setDaemon(true);
        t.start();
    }

    /** The client never sends data yet; EOF on its side means it went away. */
    private static void watchDisconnect(InputStream in, CountDownLatch done) {
        Thread t = new Thread(() -> {
            try {
                byte[] buf = new byte[64];
                while (in.read(buf) != -1) {
                    // Reserved for future control messages.
                }
                Ln.i("Client closed the connection");
            } catch (Exception e) {
                Ln.i("Client connection error: " + e.getMessage());
            }
            done.countDown();
        }, "ambisync-client-watch");
        t.setDaemon(true);
        t.start();
    }

    /** Runs on the capture thread; throttles to the target fps and hands frames to the sender. */
    private static final class Grabber implements ImageReader.OnImageAvailableListener {
        private final FrameSender sender;
        private final long minIntervalNs;
        private long lastTimestamp = Long.MIN_VALUE;

        Grabber(FrameSender sender, int fps) {
            this.sender = sender;
            // 25 % slack so that e.g. 30 fps on a 60 Hz display does not drop to 20 fps due to jitter.
            this.minIntervalNs = (long) (1e9 / fps * 0.75);
        }

        @Override
        public void onImageAvailable(ImageReader reader) {
            Image image;
            try {
                image = reader.acquireLatestImage();
            } catch (IllegalStateException e) {
                return;
            }
            if (image == null) {
                return;
            }
            try {
                long ts = image.getTimestamp();
                if (lastTimestamp != Long.MIN_VALUE && ts - lastTimestamp < minIntervalNs) {
                    return;
                }
                lastTimestamp = ts;
                Image.Plane plane = image.getPlanes()[0];
                sender.submit(plane.getBuffer(), plane.getRowStride(), plane.getPixelStride(), ts);
            } finally {
                image.close();
            }
        }
    }
}
