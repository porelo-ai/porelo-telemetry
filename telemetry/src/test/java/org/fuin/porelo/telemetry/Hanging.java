package org.fuin.porelo.telemetry;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/** Takes each connection and what comes over it, and never answers. */
final class Hanging implements AutoCloseable {

    private final ServerSocket server;

    private final List<Socket> taken = new CopyOnWriteArrayList<>();

    private volatile boolean asked;

    Hanging() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        Thread.ofPlatform().daemon().start(this::take);
    }

    Map<String, String> environment() {
        return Collector.at(server.getLocalPort());
    }

    /** Whether anything came over a connection. */
    boolean asked() {
        return asked;
    }

    private void take() {
        try {
            while (true) {
                final Socket socket = server.accept();
                taken.add(socket);
                Thread.ofPlatform().daemon().start(() -> read(socket));
            }
        } catch (final IOException ex) {
            // It was closed.
        }
    }

    private void read(final Socket socket) {
        try {
            while (socket.getInputStream().read() >= 0) {
                asked = true;
            }
        } catch (final IOException ex) {
            // It was closed.
        }
    }

    @Override
    public void close() throws IOException {
        server.close();
        for (final Socket each : taken) {
            each.close();
        }
    }
}
