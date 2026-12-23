package org.fuin.porelo.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Closes the telemetry, on the JVM and in a native image. Harm: a program held up by a collector,
 * or one that loses what it recorded because it was fast.
 */
@Timeout(60)
class CloseTest {

    private static final Duration LONGEST = Duration.ofMillis(600);

    private static final int SPANS = 20;

    private static Telemetry process(final Map<String, String> environment) {
        return Telemetry.process(
                "short",
                "1",
                environment,
                new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8));
    }

    /** Loads what sending needs, so each end is measured on its own. */
    @BeforeAll
    static void warm() {
        try (Collector collector = new Collector();
                Telemetry telemetry = process(collector.environment())) {
            work(telemetry);
            Collector.sent(telemetry);
        }
    }

    private static void work(final Telemetry telemetry) {
        for (int i = 0; i < SPANS; i++) {
            telemetry.span("one of many").start().close();
        }
        telemetry.logger("log").line("worked");
        telemetry.duration("porelo.command.duration").record(Duration.ofMillis(1), Map.of());
    }

    private static Duration closed(final Telemetry telemetry) {
        final long begun = System.nanoTime();
        telemetry.close();
        return Duration.ofNanos(System.nanoTime() - begun);
    }

    @Test
    void everythingAProcessRecordedBeforeTheCollectorAnsweredIsSent() {
        try (Collector collector = new Collector()) {
            final Telemetry telemetry = process(collector.environment());
            work(telemetry);
            assertThat(closed(telemetry)).as("how long the end took").isLessThan(LONGEST);
            telemetry.close();

            assertThat(Pattern.compile("one of many").matcher(collector.everything()).results())
                    .as("the spans that arrived")
                    .hasSize(SPANS);
            assertThat(collector.bodies("/v1/logs")).as("the log lines sent").hasSize(1);
            assertThat(collector.bodies("/v1/metrics")).as("the measures sent").hasSize(1);
            assertThat(telemetry.span("late").start().trace()).as("after the end").isNull();
        }
    }

    @Test
    void aThreadThatWasInterruptedSendsAllTheSameAndStaysInterrupted() {
        try (Collector collector = new Collector()) {
            final Telemetry telemetry = process(collector.environment());
            work(telemetry);
            Thread.currentThread().interrupt();
            telemetry.close();

            assertThat(Thread.interrupted()).as("still interrupted").isTrue();
            assertThat(Pattern.compile("one of many").matcher(collector.everything()).results())
                    .as("the spans that arrived")
                    .hasSize(SPANS);
        }
    }

    @Test
    void aSecondCloseWaitsForTheFirstWithinTheSameLimit() throws Exception {
        try (Hanging collector = new Hanging()) {
            final Telemetry telemetry = process(collector.environment());
            work(telemetry);
            final Thread first = Thread.ofPlatform().daemon().start(telemetry::close);
            while (!collector.asked() && first.isAlive()) {
                Thread.sleep(1);
            }
            assertThat(closed(telemetry)).as("how long the second took").isLessThan(LONGEST);
            // Both end together, so the first may need a moment more.
            first.join(50);
            assertThat(first.isAlive()).as("the first still sends").isFalse();
        }
    }

    @Test
    void theEndIsBoundedWithACollectorThatNeverAnswers() throws Exception {
        try (Hanging collector = new Hanging()) {
            final Telemetry telemetry = process(collector.environment());
            work(telemetry);

            assertThat(closed(telemetry)).as("how long the end took").isLessThan(LONGEST);
            assertThat(collector.asked()).as("the collector was sent something").isTrue();
        }
    }

    @Test
    void theEndIsBoundedWithACollectorThatWentAway() throws Exception {
        final Telemetry telemetry;
        try (Collector collector = new Collector()) {
            telemetry = process(collector.environment());
            work(telemetry);
            Thread.sleep(Watch.ASKING);
        }
        assertThat(closed(telemetry)).as("how long the end took").isLessThan(LONGEST);
    }
}
