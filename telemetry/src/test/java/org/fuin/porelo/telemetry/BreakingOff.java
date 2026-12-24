package org.fuin.porelo.telemetry;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Takes each request, answers with a head and the start of a body, and then either says no more or
 * closes the connection.
 */
final class BreakingOff implements AutoCloseable {

    /** More than any body here holds, so that each one ends too early. */
    private static final int ANNOUNCED = 1000;

    private final ServerSocket server;

    private final List<Socket> taken = new CopyOnWriteArrayList<>();

    private final int status;

    private final String headers;

    private final byte[] start;

    private final boolean closes;

    /**
     * Starts it.
     *
     * @param headers More header lines, each with its end of line.
     * @param start The part of the body that is sent.
     * @param closes Whether it closes the connection then.
     */
    BreakingOff(final int status, final String headers, final byte[] start, final boolean closes)
            throws IOException {
        this.status = status;
        this.headers = headers;
        this.start = start;
        this.closes = closes;
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        Thread.ofPlatform().daemon().start(this::take);
    }

    URI address() {
        return URI.create("http://127.0.0.1:" + server.getLocalPort());
    }

    /** How many connections were made to it. */
    int connections() {
        return taken.size();
    }

    private void take() {
        try {
            while (true) {
                final Socket socket = server.accept();
                taken.add(socket);
                Thread.ofPlatform().daemon().start(() -> answer(socket));
            }
        } catch (final IOException ex) {
            // It was closed.
        }
    }

    private void answer(final Socket socket) {
        try {
            // Unread input would make the close a reset, which takes back what was sent.
            request(socket.getInputStream());
            final String head =
                    "HTTP/1.1 " + status + " x\r\nContent-Length: " + ANNOUNCED + "\r\n" + headers;
            socket.getOutputStream().write((head + "\r\n").getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().write(start);
            socket.getOutputStream().flush();
            if (closes) {
                socket.close();
            }
        } catch (final IOException ex) {
            // The caller is gone.
        }
    }

    private static void request(final InputStream in) throws IOException {
        final StringBuilder head = new StringBuilder();
        while (head.indexOf("\r\n\r\n") < 0) {
            final int next = in.read();
            if (next < 0) {
                throw new IOException("The request ended within its head");
            }
            head.append((char) next);
        }
        final int length =
                head.toString()
                        .toLowerCase(Locale.ROOT)
                        .lines()
                        .filter(each -> each.startsWith("content-length:"))
                        .mapToInt(each -> Integer.parseInt(each.substring(15).strip()))
                        .findFirst()
                        .orElse(0);
        in.readNBytes(length);
    }

    @Override
    public void close() throws IOException {
        server.close();
        for (final Socket each : taken) {
            each.close();
        }
    }
}
