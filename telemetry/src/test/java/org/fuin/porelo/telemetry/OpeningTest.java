package org.fuin.porelo.telemetry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.opentelemetry.proto.metrics.v1.AggregationTemporality;
import io.opentelemetry.proto.metrics.v1.ResourceMetrics;
import io.opentelemetry.sdk.metrics.export.AggregationTemporalitySelector;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Harm: telemetry that is sent though it is off, or lost though a collector runs. */
class OpeningTest {

    private final ByteArrayOutputStream printed = new ByteArrayOutputStream();

    private final PrintStream lines = new PrintStream(printed, true, StandardCharsets.UTF_8);

    private List<String> printed() {
        return printed.toString(StandardCharsets.UTF_8).lines().toList();
    }

    private static boolean records(final Telemetry telemetry, final String name) {
        try (Span span = telemetry.span(name).start()) {
            return span.trace() != null;
        }
    }

    @Test
    @Timeout(30)
    void aCollectorStartedLaterIsFoundAndTheSilentOneWasSaidOnce() throws Exception {
        final int port = Collector.freePort();
        final Telemetry telemetry =
                Recording.service("s", "1", Collector.at(port), lines, Duration.ofMillis(50));
        while (records(telemetry, "early")) {
            Thread.sleep(10);
        }
        Thread.sleep(200);
        assertThat(printed())
                .as("said while no collector answers, though it was asked again")
                .containsExactly("telemetry: no collector answers at the address set");

        try (Collector collector = new Collector(port)) {
            while (!records(telemetry, "late")) {
                Thread.sleep(10);
            }
            Collector.sent(telemetry);
            telemetry.close();
            assertThat(new Exported(collector).spans)
                    .as("the spans sent once the collector answered")
                    .extracting(io.opentelemetry.proto.trace.v1.Span::getName)
                    .contains("late");
        }
        assertThat(printed()).as("the lines in the end").hasSize(1);
    }

    @Test
    void whatIsSwitchedOffAsksNobodyAndSaysNothing() throws Exception {
        try (Collector collector = new Collector()) {
            final Map<String, String> off = new HashMap<>(collector.environment());
            off.put(Settings.DISABLED, "true");
            try (Telemetry telemetry = Telemetry.service("s", "1", off, lines)) {
                assertThat(telemetry).as("telemetry that is off").isInstanceOf(Unrecorded.class);
                assertThat(records(telemetry, "work")).as("whether it records").isFalse();
            }
            assertThat(collector.requests()).as("what was sent").isEmpty();
        }
        assertThat(printed()).as("what was said").isEmpty();
    }

    @Test
    void anAddressWithAUserIsRefusedWithoutRepeatingIt() {
        final Map<String, String> environment =
                Map.of(Settings.ENDPOINT, "http://marker-value@127.0.0.1:4318");
        Telemetry.process("p", "1", environment, lines).close();
        assertThat(printed())
                .as("what was said")
                .hasSize(1)
                .allMatch(each -> each.contains(Settings.ENDPOINT))
                .noneMatch(each -> each.contains("marker-value"));
    }

    @Test
    void nothingConfiguredMeansTheCollectorOfThisMachineAndNoWordAboutIt() {
        final Settings settings = Settings.of(Map.of());
        assertThat(settings.collector()).as("the collector").hasToString("http://127.0.0.1:4318");
        assertThat(settings.on()).as("whether a silent collector is said").isFalse();
        assertThat(settings.off()).as("whether it is off").isFalse();
    }

    @Test
    void aSilentCollectorNobodySetIsNotMentioned() {
        final URI nobody = URI.create("http://127.0.0.1:" + Collector.freePort());
        final Telemetry telemetry =
                Recording.open(
                        new Settings(false, false, nobody),
                        lines,
                        null,
                        Recording.resource("p", "1").build(),
                        AggregationTemporalitySelector.deltaPreferred(),
                        null);
        records(telemetry, "work");
        telemetry.close();
        assertThat(printed()).as("what was said").isEmpty();
    }

    @Test
    void aProcessSendsItsFirstSpanInTheTraceOfItsEnvironment() throws Exception {
        try (Collector collector = new Collector()) {
            final Map<String, String> environment = new HashMap<>(collector.environment());
            environment.put(
                    Settings.TRACE, "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01");
            try (Telemetry telemetry = Telemetry.process("p", "1", environment, lines)) {
                records(telemetry, "first");
                Collector.sent(telemetry);
            }
            final HexFormat hex = HexFormat.of();
            assertThat(new Exported(collector).spans)
                    .as("the trace and the parent sent")
                    .extracting(
                            each -> hex.formatHex(each.getTraceId().toByteArray()),
                            each -> hex.formatHex(each.getParentSpanId().toByteArray()))
                    .containsExactly(tuple("0af7651916cd43dd8448eb211c80319c", "b7ad6b7169203331"));
        }
    }

    @Test
    void aServiceAsksAgainEachMinuteAndAProcessOnlyOnce() {
        final Map<String, String> nobody = Collector.at(Collector.freePort());
        try (Telemetry service = Telemetry.service("s", "1", nobody, lines);
                Telemetry process = Telemetry.process("p", "1", nobody, lines)) {
            assertThat(((Recording) service).watch().again())
                    .as("how long a service waits")
                    .isEqualTo(Duration.ofSeconds(60));
            assertThat(((Recording) process).watch().again()).as("a process").isNull();
        }
    }

    @Test
    void twoServicesGiveTwoSeriesOfRunningTotals() throws Exception {
        final List<ResourceMetrics> measures =
                measured(2, environment -> Telemetry.service("porelod", "1", environment, lines));
        final Set<String> instances =
                measures.stream()
                        .map(each -> Exported.value(each.getResource(), "service.instance.id"))
                        .collect(Collectors.toSet());
        assertThat(instances).as("the instance of each").hasSize(2).doesNotContain("");
        assertThat(measures)
                .extracting(each -> Exported.only(each).getHistogram().getAggregationTemporality())
                .as("how they are counted")
                .containsOnly(AggregationTemporality.AGGREGATION_TEMPORALITY_CUMULATIVE);
    }

    @Test
    void threeShortProcessesSendWhatEachAdded() throws Exception {
        final List<ResourceMetrics> measures =
                measured(3, environment -> Telemetry.process("porelo", "1", environment, lines));
        assertThat(measures)
                .extracting(each -> Exported.value(each.getResource(), "service.instance.id"))
                .as("the instance of each")
                .containsOnly("");
        assertThat(measures)
                .extracting(each -> Exported.only(each).getHistogram().getAggregationTemporality())
                .as("how they are counted")
                .containsOnly(AggregationTemporality.AGGREGATION_TEMPORALITY_DELTA);
        assertThat(measures)
                .extracting(each -> Exported.only(each).getHistogram().getDataPoints(0).getCount())
                .as("what each added")
                .containsExactly(1L, 1L, 1L);
    }

    private static List<ResourceMetrics> measured(
            final int times, final Function<Map<String, String>, Telemetry> opening)
            throws Exception {
        try (Collector collector = new Collector()) {
            for (int i = 0; i < times; i++) {
                try (Telemetry telemetry = opening.apply(collector.environment())) {
                    telemetry
                            .duration("porelo.command.duration")
                            .record(Duration.ofMillis(1), Map.of());
                    Collector.sent(telemetry);
                }
            }
            final List<ResourceMetrics> measures = new Exported(collector).measures;
            assertThat(measures).as("what was measured").hasSizeGreaterThanOrEqualTo(times);
            return measures;
        }
    }

    @Test
    void theCollectorToldIsTheOneSentToAndNoneWhenOffOrRefused() {
        assertThat(Telemetry.collector(Map.of())).hasToString("http://127.0.0.1:4318");
        assertThat(Telemetry.collector(Map.of(Settings.ENDPOINT, " https://example.org:4318/ ")))
                .hasToString("https://example.org:4318");
        assertThat(Telemetry.collector(Map.of(Settings.DISABLED, "true"))).as("off").isNull();
        assertThat(
                        java.util.stream.Stream.of(
                                        "http://marker-value@example.org",
                                        "http://example.org?key=marker-value",
                                        "http://example.org#marker-value",
                                        "ftp://example.org",
                                        "example.org:4318",
                                        "http://example.org:0",
                                        "http://example.org:70000")
                                .filter(
                                        address ->
                                                Telemetry.collector(
                                                                Map.of(Settings.ENDPOINT, address))
                                                        != null))
                .as("addresses told that no telemetry is sent to")
                .isEmpty();
    }
}
