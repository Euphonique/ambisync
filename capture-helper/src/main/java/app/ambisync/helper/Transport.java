package app.ambisync.helper;

import android.net.LocalServerSocket;
import android.net.LocalSocket;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

/** A single accepted client connection, either on an abstract unix socket or on loopback TCP. */
abstract class Transport implements Closeable {

    abstract InputStream input() throws IOException;

    abstract OutputStream output() throws IOException;

    /** Blocks until one client is connected. The listening socket is closed afterwards. */
    static Transport accept(Options opts) throws IOException {
        if (opts.tcpPort > 0) {
            try (ServerSocket server = new ServerSocket(opts.tcpPort, 1, InetAddress.getLoopbackAddress())) {
                Ln.i("Listening on tcp 127.0.0.1:" + opts.tcpPort);
                return new Tcp(server.accept());
            }
        }
        LocalServerSocket server = new LocalServerSocket(opts.socketName);
        try {
            Ln.i("Listening on localabstract:" + opts.socketName);
            return new Local(server.accept());
        } finally {
            server.close();
        }
    }

    private static final class Local extends Transport {
        private final LocalSocket socket;

        Local(LocalSocket socket) {
            this.socket = socket;
        }

        @Override InputStream input() throws IOException { return socket.getInputStream(); }

        @Override OutputStream output() throws IOException { return socket.getOutputStream(); }

        @Override public void close() throws IOException { socket.close(); }
    }

    private static final class Tcp extends Transport {
        private final Socket socket;

        Tcp(Socket socket) throws IOException {
            this.socket = socket;
            socket.setTcpNoDelay(true);
        }

        @Override InputStream input() throws IOException { return socket.getInputStream(); }

        @Override OutputStream output() throws IOException { return socket.getOutputStream(); }

        @Override public void close() throws IOException { socket.close(); }
    }
}
