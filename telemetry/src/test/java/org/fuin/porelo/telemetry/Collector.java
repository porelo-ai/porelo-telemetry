package org.fuin.porelo.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

/** A collector on 127.0.0.1 that keeps every byte it is sent. */
final class Collector implements AutoCloseable {

    record Request(String path, String headers, byte[] body) {}

    /** What it answers to every request. */
    record Reply(int status, Map<String, String> headers, byte[] body) {}

    private final HttpServer server;

    private final ExecutorService threads = Executors.newCachedThreadPool();

    private final List<Request> requests = new CopyOnWriteArrayList<>();

    private volatile Reply reply = new Reply(200, Map.of(), new byte[0]);

    Collector() {
        this(0);
    }

    Collector(final int port) {
        try {
            server =
                    HttpServer.create(
                            new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        } catch (final IOException ex) {
            throw new UncheckedIOException(ex);
        }
        server.setExecutor(threads);
        server.createContext(
                "/",
                exchange -> {
                    requests.add(
                            new Request(
                                    exchange.getRequestURI().toString(),
                                    exchange.getRequestHeaders().entrySet().toString(),
                                    exchange.getRequestBody().readAllBytes()));
                    final Reply now = reply;
                    now.headers().forEach(exchange.getResponseHeaders()::set);
                    exchange.sendResponseHeaders(
                            now.status(), now.body().length == 0 ? -1 : now.body().length);
                    exchange.getResponseBody().write(now.body());
                    exchange.close();
                });
        server.start();
    }

    /** A port nobody listens on now. */
    static int freePort() {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        } catch (final IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    static Map<String, String> at(final int port) {
        return Map.of(Settings.ENDPOINT, "http://127.0.0.1:" + port);
    }

    /** Sends what was recorded without the end's limit, which a busy machine may pass. */
    static void sent(final Telemetry telemetry) {
        assertThat(telemetry).as("telemetry that records").isInstanceOf(Recording.class);
        ((Recording) telemetry).flush(Duration.ofSeconds(10));
    }

    void answers(final int status, final Map<String, String> headers, final byte[] body) {
        reply = new Reply(status, headers, body);
    }

    URI address() {
        return URI.create(environment().get(Settings.ENDPOINT));
    }

    Map<String, String> environment() {
        return at(server.getAddress().getPort());
    }

    List<Request> requests() {
        return List.copyOf(requests);
    }

    List<byte[]> bodies(final String path) {
        return requests.stream()
                .filter(each -> each.path().equals(path))
                .map(Request::body)
                .toList();
    }

    /** Everything it was sent, paths and headers included, each byte one character. */
    String everything() {
        return requests.stream()
                .map(
                        each ->
                                each.path()
                                        + '\n'
                                        + each.headers()
                                        + '\n'
                                        + new String(each.body(), StandardCharsets.ISO_8859_1))
                .collect(Collectors.joining("\n"));
    }

    @Override
    public void close() {
        server.stop(0);
        threads.shutdownNow();
    }
}
