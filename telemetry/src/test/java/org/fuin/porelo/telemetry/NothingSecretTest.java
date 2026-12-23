package org.fuin.porelo.telemetry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.http.HttpHeaders;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.fuin.porelo.contracts.http.TraceContext;
import org.fuin.porelo.forge.http.Http;
import org.fuin.porelo.forge.http.Observed;
import org.fuin.porelo.forge.http.Route;
import org.junit.jupiter.api.Test;

/**
 * Plants values in every place a caller can reach and looks for them in every byte sent. Harm: a
 * token, a prompt or an address leaves the process.
 */
class NothingSecretTest {

    private static final String PLANTED = "marker-value";

    private static final String ADDRESS =
            "https://" + PLANTED + ":" + PLANTED + "@example.org/" + PLANTED + "?q=" + PLANTED;

    private static final String TRACE = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";

    private final ByteArrayOutputStream printed = new ByteArrayOutputStream();

    private final PrintStream lines = new PrintStream(printed, true, StandardCharsets.UTF_8);

    @Test
    void noPlantedValueAndNoKeyOutsideTheListIsSent() throws Exception {
        try (Collector collector = new Collector()) {
            try (Telemetry telemetry =
                    Telemetry.service("service", "1", collector.environment(), lines)) {
                everyPlace(telemetry);
                Collector.sent(telemetry);
            }
            assertThat(collector.requests())
                    .as("what was sent")
                    .extracting(Collector.Request::path)
                    .contains("/v1/traces", "/v1/metrics", "/v1/logs");
            assertThat(collector.everything())
                    .as("every byte sent")
                    .contains("the end of the test")
                    .doesNotContain(PLANTED);
            assertThat(AttributeKeys.ALL)
                    .as("the keys that may be sent")
                    .containsAll(new Exported(collector).keys);
        }
        assertThat(printed.toString(StandardCharsets.UTF_8))
                .as("the lines are printed whole")
                .contains(ADDRESS, "said " + PLANTED);
    }

    private static void everyPlace(final Telemetry telemetry) {
        final Map<String, Object> attributes =
                Map.of(
                        "prompt", PLANTED,
                        "url.full", ADDRESS,
                        "porelo.target", ADDRESS,
                        "porelo.board", List.of(PLANTED),
                        "error.type", "It said " + PLANTED);
        try (Span span =
                telemetry
                        .span("work at " + ADDRESS)
                        .parent(TRACE + PLANTED)
                        .link(TRACE + "-" + PLANTED)
                        .start()) {
            span.put("authorization", PLANTED).put("porelo.repository", ADDRESS);
            span.put(PLANTED, 1).event("asked " + ADDRESS, attributes);
            span.failed("java.io.IOException: refused " + PLANTED);
            telemetry.duration("porelo.command.duration").record(Duration.ofMillis(1), attributes);
            telemetry.duration(PLANTED).record(Duration.ofMillis(1), Map.of());
            final Log log = telemetry.logger("log of " + ADDRESS);
            log.line("asked " + ADDRESS);
            log.line("another said " + PLANTED, "another said something");
            log.line("the end of the test");
        }
        final Observed request =
                Http.observe(
                        telemetry.observer(),
                        new Route("forge", "GET", "/{id}"),
                        "example.org",
                        443);
        request.answered(
                401,
                HttpHeaders.of(Map.of("authorization", List.of(PLANTED)), (name, value) -> true));
        request.detail("query", PLANTED);
        request.failed("refused " + PLANTED);
        request.close();
        telemetry.tracer().begin(Contracts.LIST).ended("refused " + PLANTED);
    }

    @Test
    void anErrorsTextLeavesOnlyItsName() throws Exception {
        try (Collector collector = new Collector()) {
            try (Telemetry telemetry =
                    Telemetry.service("service", "1", collector.environment(), lines)) {
                final var routes =
                        telemetry.served(
                                Contracts.routes(
                                        (call, answers) -> {
                                            throw new IOException("refused " + PLANTED);
                                        }),
                                true);
                assertThatThrownBy(() -> Contracts.ask(routes, null))
                        .as("what the handler threw reaches the server as it is")
                        .isInstanceOf(IOException.class)
                        .hasMessage("refused " + PLANTED);
                Collector.sent(telemetry);
            }
            assertThat(collector.everything())
                    .as("every byte sent")
                    .contains("IOException")
                    .doesNotContain(PLANTED);
        }
    }

    @Test
    void aTracestateIsNeverSentOn() throws Exception {
        final AtomicReference<TraceContext> sentOn = new AtomicReference<>();
        try (Collector collector = new Collector()) {
            try (Telemetry telemetry =
                    Telemetry.service("service", "1", collector.environment(), lines)) {
                final TraceContext sent = new TraceContext(TRACE, "vendor=" + PLANTED);
                final var routes =
                        Contracts.routes(
                                (call, answers) ->
                                        sentOn.set(
                                                telemetry.tracer().begin(Contracts.LIST).trace()));
                Contracts.ask(telemetry.served(routes, true), sent);
                Contracts.ask(telemetry.served(routes, false), sent);
                Collector.sent(telemetry);
            }
            assertThat(new Exported(collector).spans).as("the spans sent").hasSize(2);
            assertThat(collector.everything()).as("every byte sent").doesNotContain(PLANTED);
        }
        assertThat(sentOn.get().tracestate()).as("the tracestate sent on").isNull();
    }
}
