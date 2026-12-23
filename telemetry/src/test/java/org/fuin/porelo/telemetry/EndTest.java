package org.fuin.porelo.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Ends a process of its own. Harm: a command that hangs after its work because of a collector. */
@Timeout(60)
class EndTest {

    private static final Duration LONGEST = Duration.ofMillis(600);

    private static final String CLASSES = System.getProperty("java.class.path");

    /** How a process ended. */
    private record Ended(Duration after, List<String> errors) {}

    private static Ended run(final Map<String, String> environment, final Runnable beforeTheEnd)
            throws Exception {
        return run(CLASSES, environment, beforeTheEnd);
    }

    private static Ended run(
            final String classes,
            final Map<String, String> environment,
            final Runnable beforeTheEnd)
            throws Exception {
        final ProcessBuilder builder =
                new ProcessBuilder(
                        Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-cp",
                        classes,
                        ShortProgram.class.getName());
        builder.environment().keySet().removeIf(each -> each.startsWith("OTEL_"));
        builder.environment().remove(Settings.TRACE);
        builder.environment().putAll(environment);
        final Process process = builder.start();
        try (BufferedReader out = process.inputReader(StandardCharsets.UTF_8)) {
            assertThat(out.readLine()).as("the program's first line").isEqualTo("ready");
            // Past the time in which a collector is looked for.
            Thread.sleep(Watch.ASKING.plusMillis(200));
            beforeTheEnd.run();
            process.getOutputStream().write('\n');
            process.getOutputStream().flush();
            assertThat(out.readLine()).as("the program's last line").isEqualTo("done");
            final long done = System.nanoTime();
            assertThat(process.waitFor(30, TimeUnit.SECONDS)).as("the program ended").isTrue();
            final Duration after = Duration.ofNanos(System.nanoTime() - done);
            assertThat(process.exitValue()).as("its exit code").isZero();
            return new Ended(
                    after,
                    new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8)
                            .lines()
                            .toList());
        } finally {
            process.destroyForcibly();
        }
    }

    @Test
    void itEndsInTimeWithACollectorThatTakesTheConnectionAndNeverAnswers() throws Exception {
        try (Hanging collector = new Hanging()) {
            final Ended ended = run(collector.environment(), () -> {});

            assertThat(collector.asked()).as("the collector was sent something").isTrue();
            assertThat(ended.after()).as("from its last work to its end").isLessThan(LONGEST);
            assertThat(ended.errors()).as("standard error").containsExactly("worked");
        }
    }

    @Test
    void itEndsInTimeWithACollectorThatGoesAwayWhileItRuns() throws Exception {
        try (Collector collector = new Collector()) {
            final Ended ended = run(collector.environment(), collector::close);

            assertThat(ended.after()).as("from its last work to its end").isLessThan(LONGEST);
            assertThat(ended.errors()).as("standard error").containsExactly("worked");
        }
    }

    @Test
    void itSaysOnceThatTheCollectorSetDoesNotAnswer() throws Exception {
        final Ended ended = run(Collector.at(Collector.freePort()), () -> {});

        assertThat(ended.after()).as("from its last work to its end").isLessThan(LONGEST);
        assertThat(ended.errors())
                .as("standard error")
                .containsExactlyInAnyOrder(
                        "worked", "telemetry: no collector answers at the address set");
    }

    @Test
    void aMissingClassOfTheSdkNeverReachesTheProgram() throws Exception {
        final String without =
                Stream.of(CLASSES.split(File.pathSeparator))
                        .filter(each -> !each.contains("opentelemetry"))
                        .collect(Collectors.joining(File.pathSeparator));
        assertThat(without).as("the class path without the SDK").isNotEqualTo(CLASSES);
        final Ended ended = run(without, Map.of(), () -> {});

        assertThat(ended.errors()).as("standard error").containsExactly("worked");
    }
}
