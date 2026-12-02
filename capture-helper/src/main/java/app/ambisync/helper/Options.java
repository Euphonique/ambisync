package app.ambisync.helper;

/**
 * Command line options in the form key=value.
 *
 * <pre>
 * width=160           target width in pixels
 * height=0            target height, 0 = derived from the display aspect ratio
 * fps=30              maximum frame rate (the client can change it at runtime, one byte = fps)
 * shot=1              single screenshots (default); shot=0 uses a mirror display
 * pulse=1             mirror display only: pause it between frames (default)
 * display=0           display id to mirror
 * socket=ambisync     abstract unix socket name (used unless tcp is set)
 * tcp=0               if > 0, listen on 127.0.0.1:port instead of the unix socket
 * accept_timeout=30   seconds to wait for a client before exiting
 * </pre>
 */
final class Options {
    int width = 160;
    int height = 0;
    int fps = 30;
    /** 1 = pause the mirror between frames (much less GPU load while videos play), 0 = continuous. */
    boolean pulse = true;
    /** 1 = single screenshots instead of a mirror display (no extra work between frames); default. */
    boolean shot = true;
    int displayId = 0;
    String socketName = "ambisync";
    int tcpPort = 0;
    int acceptTimeoutSec = 30;

    static Options parse(String[] args) {
        Options o = new Options();
        for (String arg : args) {
            int eq = arg.indexOf('=');
            if (eq <= 0) {
                throw new IllegalArgumentException("Expected key=value, got: " + arg);
            }
            String key = arg.substring(0, eq);
            String value = arg.substring(eq + 1);
            switch (key) {
                case "width": o.width = Integer.parseInt(value); break;
                case "height": o.height = Integer.parseInt(value); break;
                case "fps": o.fps = Integer.parseInt(value); break;
                case "pulse": o.pulse = !"0".equals(value); break;
                case "shot": o.shot = !"0".equals(value); break;
                case "display": o.displayId = Integer.parseInt(value); break;
                case "socket": o.socketName = value; break;
                case "tcp": o.tcpPort = Integer.parseInt(value); break;
                case "accept_timeout": o.acceptTimeoutSec = Integer.parseInt(value); break;
                default: throw new IllegalArgumentException("Unknown option: " + key);
            }
        }
        if (o.width < 8 || o.width > 1920) throw new IllegalArgumentException("width out of range: " + o.width);
        if (o.height < 0 || o.height > 1920) throw new IllegalArgumentException("height out of range: " + o.height);
        if (o.fps < 1 || o.fps > 120) throw new IllegalArgumentException("fps out of range: " + o.fps);
        return o;
    }
}
