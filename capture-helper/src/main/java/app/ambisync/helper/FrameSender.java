package app.ambisync.helper;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;

/**
 * Single-slot frame handoff between the capture thread and a sender thread.
 * If the client is slower than the capture, intermediate frames are dropped
 * (only the latest one is sent), so latency never builds up.
 *
 * Wire format: see docs/protocol.md (keep in sync with core FrameProtocol).
 */
final class FrameSender {
    static final int MAGIC = 0x414D4249; // "AMBI"
    static final int VERSION = 1;
    static final int FORMAT_RGBA_8888 = 1;

    private final DataOutputStream out;
    private final int width;
    private final int height;
    private final int frameBytes;
    private final Runnable onFailure;

    private byte[] back;
    private byte[] front;
    private long backTimestamp;
    private boolean pending;
    private volatile boolean stopped;
    private boolean warnedStride;

    // Stats, only touched by the sender thread.
    private long statsStart;
    private int statsFrames;
    private long statsLatencySum;

    FrameSender(OutputStream os, int width, int height, Runnable onFailure) {
        this.out = new DataOutputStream(new BufferedOutputStream(os, 64 * 1024));
        this.width = width;
        this.height = height;
        this.frameBytes = width * height * 4;
        this.back = new byte[frameBytes];
        this.front = new byte[frameBytes];
        this.onFailure = onFailure;
    }

    void writeHandshake() throws IOException {
        out.writeInt(MAGIC);
        out.writeInt(VERSION);
        out.writeInt(FORMAT_RGBA_8888);
        out.flush();
    }

    /** Called on the capture thread. Copies the image rows into the back buffer (removes row padding). */
    synchronized void submit(ByteBuffer src, int rowStride, int pixelStride, long timestampNanos) {
        if (pixelStride != 4) {
            if (!warnedStride) {
                Ln.w("Unsupported pixel stride " + pixelStride + ", dropping frames");
                warnedStride = true;
            }
            return;
        }
        int rowBytes = width * 4;
        for (int y = 0; y < height; y++) {
            src.position(y * rowStride);
            src.get(back, y * rowBytes, rowBytes);
        }
        backTimestamp = timestampNanos;
        pending = true;
        notifyAll();
    }

    void start() {
        Thread t = new Thread(this::loop, "ambisync-sender");
        t.setDaemon(true);
        t.start();
    }

    synchronized void stop() {
        stopped = true;
        notifyAll();
    }

    private void loop() {
        statsStart = System.nanoTime();
        try {
            while (true) {
                long timestamp;
                synchronized (this) {
                    while (!pending && !stopped) {
                        wait();
                    }
                    if (stopped) {
                        return;
                    }
                    byte[] tmp = front;
                    front = back;
                    back = tmp;
                    timestamp = backTimestamp;
                    pending = false;
                }
                out.writeInt(width);
                out.writeInt(height);
                out.writeLong(timestamp);
                out.writeInt(frameBytes);
                out.write(front, 0, frameBytes);
                out.flush();
                updateStats(timestamp);
            }
        } catch (IOException e) {
            if (!stopped) {
                Ln.i("Client connection lost: " + e.getMessage());
                onFailure.run();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void updateStats(long frameTimestamp) {
        long now = System.nanoTime();
        statsFrames++;
        // Image timestamps use CLOCK_MONOTONIC like System.nanoTime(); ignore if the source clock differs.
        long latency = now - frameTimestamp;
        if (latency > 0 && latency < 5_000_000_000L) {
            statsLatencySum += latency;
        }
        long elapsed = now - statsStart;
        if (elapsed >= 5_000_000_000L) {
            double fps = statsFrames * 1e9 / elapsed;
            double latencyMs = statsFrames > 0 ? statsLatencySum / 1e6 / statsFrames : 0;
            Ln.i(String.format(java.util.Locale.ROOT,
                    "%.1f fps sent, avg capture->send %.1f ms", fps, latencyMs));
            statsStart = now;
            statsFrames = 0;
            statsLatencySum = 0;
        }
    }
}
