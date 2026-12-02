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

        if (opts.shot) {
            Screenshotter shooter = null;
            try {
                shooter = new Screenshotter(width, height);
            } catch (Exception e) {
                Ln.w("Screenshots not available, using a mirror display", e);
            }
            if (shooter != null) {
                Ln.i("Capturing via screenshots @ " + opts.fps + " fps");
                runScreenshots(shooter, sender, opts.fps, done);
                Ln.i("Shutting down");
                sender.stop();
                transport.close();
                return;
            }
        }

        HandlerThread captureThread = new HandlerThread("ambisync-capture");
        captureThread.start();
        ImageReader reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3);
        Handler captureHandler = new Handler(captureThread.getLooper());
        Grabber grabber = new Grabber(sender, opts.fps, opts.pulse, captureHandler);
        reader.setOnImageAvailableListener(grabber, captureHandler);

        DisplayMirror mirror = DisplayMirror.create(opts.displayId, display, width, height, reader.getSurface());
        grabber.mirror = mirror;
        Ln.i("Mirroring via " + mirror.method() + (opts.pulse ? " (pulsed)" : ""));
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

    /**
     * Frame rate requested by the client (one byte per message, 1..60), e.g. lower while a video
     * plays: every capture of a 4K video frame costs the compositor ~40 ms on TV SoCs.
     */
    static volatile int requestedFps;

    /** Screenshot loop at the requested rate until the client disconnects. */
    private static void runScreenshots(Screenshotter shooter, FrameSender sender, int fps, CountDownLatch done)
            throws InterruptedException {
        long next = System.nanoTime();
        int failures = 0;
        while (done.getCount() > 0) {
            try {
                java.nio.ByteBuffer frame = shooter.capture();
                if (frame != null) {
                    sender.submit(frame, shooter.rowStride(), 4, System.nanoTime());
                    failures = 0;
                }
            } catch (Exception e) {
                if (++failures == 1 || failures % 100 == 0) Ln.w("Screenshot failed (" + failures + ")", e);
            }
            int rate = requestedFps > 0 ? requestedFps : fps;
            next += 1_000_000_000L / rate;
            long sleepMs = (next - System.nanoTime()) / 1_000_000;
            if (sleepMs > 0) {
                done.await(sleepMs, java.util.concurrent.TimeUnit.MILLISECONDS);
            } else {
                next = System.nanoTime();
            }
        }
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
                int b;
                while ((b = in.read()) != -1) {
                    // Control message: one byte = requested frame rate.
                    if (b >= 1 && b <= 60) {
                        if (b != requestedFps) Ln.i("Frame rate " + b + " fps");
                        requestedFps = b;
                    }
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

    /**
     * Runs on the capture thread; throttles to the target fps and hands frames to the sender.
     * Pulsed: after each frame the mirror is paused and resumed one interval later, so the
     * compositor renders the mirror only for the frames that are really used.
     */
    private static final class Grabber implements ImageReader.OnImageAvailableListener {
        private final FrameSender sender;
        private final long minIntervalNs;
        private final int fps;
        private final boolean pulse;
        private final Handler handler;
        volatile DisplayMirror mirror;
        private long lastTimestamp = Long.MIN_VALUE;
        private boolean paused;
        /** Images composed before this time may still show the empty (paused) picture. */
        private long resumedAtNs;
        private final Runnable resume = new Runnable() {
            @Override
            public void run() {
                DisplayMirror m = mirror;
                if (m == null) return;
                resumedAtNs = System.nanoTime();
                paused = false;
                m.resume();
                // Static picture: the compositor may not render again. Check again later anyway.
                handler.postDelayed(this, 1000);
            }
        };

        Grabber(FrameSender sender, int fps, boolean pulse, Handler handler) {
            this.sender = sender;
            this.pulse = pulse;
            this.handler = handler;
            this.fps = fps;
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
                if (pulse) {
                    if (paused || ts < resumedAtNs) {
                        return; // the empty picture while paused
                    }
                } else if (lastTimestamp != Long.MIN_VALUE && ts - lastTimestamp < minIntervalNs) {
                    return;
                }
                lastTimestamp = ts;
                Image.Plane plane = image.getPlanes()[0];
                sender.submit(plane.getBuffer(), plane.getRowStride(), plane.getPixelStride(), ts);
            } finally {
                image.close();
            }
            DisplayMirror m = mirror;
            if (pulse && m != null) {
                paused = true;
                m.pause();
                handler.removeCallbacks(resume);
                int rate = requestedFps > 0 ? requestedFps : fps;
                handler.postDelayed(resume, Math.max(1, 1000 / rate));
            }
        }
    }
}
