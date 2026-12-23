package org.fuin.porelo.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.fuin.porelo.forge.http.Before;
import org.fuin.porelo.forge.http.Http;
import org.fuin.porelo.forge.http.Route;
import org.fuin.porelo.telemetry.TelemetryInMemory.FinishedSpan;
import org.fuin.porelo.telemetry.TelemetryInMemory.Measured;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Sends through the shared HTTP block. Harm: a request missing from its caller's trace. */
class RequestsTest {

    private static final Route ROUTE = new Route("forge", "GET", "/repos/{owner}");

    private final TelemetryInMemory telemetry =
            TelemetryInMemory.service(
                    "service",
                    "1",
                    Map.of(),
                    new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8));

    private final List<String> traces = new CopyOnWriteArrayList<>();

    private HttpServer server;

    private HttpClient client;

    @BeforeEach
    void open() throws IOException {
        client = HttpClient.newHttpClient();
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext(
                "/",
                exchange -> {
                    traces.add(exchange.getRequestHeaders().getFirst("traceparent"));
                    exchange.getResponseHeaders().add("x-ratelimit-remaining", "41");
                    exchange.sendResponseHeaders(
                            exchange.getRequestURI().getPath().endsWith("gone") ? 404 : 200, 2);
                    exchange.getResponseBody().write(new byte[2]);
                    exchange.close();
                });
        server.start();
    }

    @AfterEach
    void close() {
        server.stop(0);
        client.close();
        telemetry.close();
    }

    private void send(final Http http, final String path, final Duration reading) {
        final URI address =
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/repos/" + path);
        try (var sent =
                http.send(ROUTE, HttpRequest.newBuilder(address), BodyHandlers.ofString())) {
            Thread.sleep(reading);
            sent.detail("porelo.graphql.cost", 7);
        } catch (final IOException ex) {
            throw new UncheckedIOException(ex);
        } catch (final InterruptedException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Test
    void aDetailSetAfterTheBodyStandsOnTheSpanWhoseTimeEndedWithTheBody() {
        final Duration reading = Duration.ofMillis(400);
        send(new Http(client, telemetry.observer()), "example", reading);
        final Instant closed = Instant.now();

        final FinishedSpan span = telemetry.spans().getFirst();
        assertThat(span.name()).as("the span's name").isEqualTo("GET /repos/{owner}");
        assertThat(span.attributes())
                .as("the span's attributes")
                .containsEntry("porelo.graphql.cost", 7L)
                .containsEntry("http.response.status_code", 200L)
                .containsEntry("http.response.body.size", 2L)
                .containsEntry("porelo.ratelimit.remaining", 41L);
        assertThat(Duration.between(span.ended(), closed))
                .as("from the end of the span's time to its close")
                .isGreaterThan(reading.minusMillis(50));
        assertThat(traces).as("the trace sent").hasSize(1).allMatch(t -> t.contains(span.spanId()));
    }

    @Test
    void twoRequestsSideBySideAreChildrenOfTheCallersSpan() throws Exception {
        final Http http = new Http(client, telemetry.observer());
        try (Span outer = telemetry.span("outer").start()) {
            outer.put("server.port", 1);
            final Thread one =
                    Thread.ofPlatform().start(http.carried(() -> send(http, "one", Duration.ZERO)));
            final Thread two =
                    Thread.ofPlatform().start(http.carried(() -> send(http, "two", Duration.ZERO)));
            one.join();
            two.join();
        }

        final List<FinishedSpan> spans = telemetry.spans();
        final FinishedSpan outer = spans.getLast();
        assertThat(spans).as("both requests and their caller").hasSize(3);
        assertThat(spans.subList(0, 2))
                .as("the span above each request")
                .allMatch(each -> outer.spanId().equals(each.parentId()));
    }

    @Test
    void aTryAfterTheFirstIsCountedAndAnErrorIsMeasuredByItsStatus() {
        final Http http = new Http(client, telemetry.observer());
        final Before before = new Before(2, Duration.ofMillis(1500), Duration.ZERO, "rate limit");
        ScopedValue.where(Http.BEFORE, before).run(() -> send(http, "gone", Duration.ZERO));

        assertThat(telemetry.spans().getFirst().attributes())
                .as("the span's attributes")
                .containsEntry("porelo.http.tries", 2L)
                .containsEntry("http.request.resend_count", 1L)
                .containsEntry("porelo.http.queued_seconds", 1.5)
                .containsEntry("error.type", "404");
        final List<Measured> measures = telemetry.measures();
        assertThat(measures)
                .as("what was measured")
                .extracting(Measured::name)
                .containsExactlyInAnyOrder(
                        "porelo.http.client.retries",
                        "porelo.ratelimit.remaining",
                        "http.client.request.duration",
                        "http.client.request.body.size",
                        "http.client.response.body.size");
        assertThat(measures)
                .filteredOn(each -> each.name().equals("http.client.request.duration"))
                .as("the duration by its error, without a detail of the one request")
                .hasSize(1)
                .allMatch(each -> "404".equals(each.attributes().get("error.type")))
                .noneMatch(each -> each.attributes().containsKey("porelo.graphql.cost"));
    }
}
