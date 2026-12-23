package org.fuin.porelo.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.fuin.porelo.forge.http.HttpObserver;
import org.junit.jupiter.api.Test;

/** Harm: a program whose telemetry is off loses its log lines, or fails at a call. */
class UnrecordedTest {

    private final ByteArrayOutputStream printed = new ByteArrayOutputStream();

    private final Telemetry telemetry =
            new Unrecorded(new PrintStream(printed, true, StandardCharsets.UTF_8));

    @Test
    void itsLogPrintsEveryLineWhole() {
        final Log log = telemetry.logger("test");
        log.line("one");
        log.line("two, with another's words", "two");
        log.under(null).line("three");

        assertThat(printed.toString(StandardCharsets.UTF_8).lines())
                .as("the lines printed")
                .containsExactly("one", "two, with another's words", "three");
    }

    @Test
    void everyCallDoesNothingAndGivesNoTrace() {
        try (Span span =
                telemetry.span("work").server().client().parent("x").root().link(null).start()) {
            span.put("error.type", "x").put("server.port", 1).event("e", Map.of()).failed("X");
            assertThat(span.trace()).as("the trace of a span not recorded").isNull();
            assertThat(telemetry.current().trace()).as("the current trace").isNull();
        }
        telemetry.duration("porelo.command.duration").record(Duration.ofMillis(1), Map.of());
        final Runnable work = () -> {};
        assertThat(telemetry.carried(work)).as("work handed on").isSameAs(work);
        assertThat(telemetry.observer()).as("the observer").isSameAs(HttpObserver.NONE);
        telemetry.close();
        assertThat(printed.size()).as("bytes printed").isZero();
    }
}
