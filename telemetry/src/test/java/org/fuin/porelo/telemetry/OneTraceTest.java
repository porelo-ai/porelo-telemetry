package org.fuin.porelo.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Objects;
import org.fuin.porelo.contracts.http.ClientCall;
import org.fuin.porelo.contracts.http.ContractRoutes;
import org.fuin.porelo.contracts.http.TraceContext;
import org.junit.jupiter.api.Test;

/**
 * Sends for real, on the JVM and in a native image. Harm: a call that falls apart into several
 * traces, or a native program that sends nothing without saying so.
 */
class OneTraceTest {

    @Test
    void aClientAServerAndALogLineOfOneCallAreOneTrace() throws Exception {
        final ByteArrayOutputStream printed = new ByteArrayOutputStream();
        final PrintStream lines = new PrintStream(printed, true, StandardCharsets.UTF_8);
        try (Collector collector = new Collector()) {
            final TraceContext trace;
            try (Telemetry client =
                            Telemetry.process("caller", "1", collector.environment(), lines);
                    Telemetry server =
                            Telemetry.service("answerer", "1", collector.environment(), lines)) {
                final Log log = server.logger("tasks");
                final ContractRoutes routes =
                        server.served(
                                Contracts.routes((call, answers) -> log.line("listed")), true);
                final ClientCall call = client.tracer().begin(Contracts.LIST);
                trace = Objects.requireNonNull(call.trace(), "the trace sent with the call");
                Contracts.ask(routes, trace);
                call.ended(null);
                Collector.sent(client);
                Collector.sent(server);
            }

            final String id = text(HexFormat.of().parseHex(trace.traceparent().substring(3, 35)));
            assertThat(collector.bodies("/v1/traces"))
                    .as("each process sent its span under the one trace")
                    .hasSize(2)
                    .allMatch(body -> text(body).contains(id));
            assertThat(collector.bodies("/v1/logs"))
                    .as("the line was sent under the same trace")
                    .hasSize(1)
                    .allMatch(body -> text(body).contains(id) && text(body).contains("listed"));
            assertThat(collector.everything())
                    .as("both measures were sent")
                    .contains(Measures.CALL_DURATION, Measures.SERVED_DURATION);
        }
        assertThat(printed.toString(StandardCharsets.UTF_8).lines())
                .as("the lines printed")
                .containsExactly("listed");
    }

    private static String text(final byte[] body) {
        return new String(body, StandardCharsets.ISO_8859_1);
    }
}
