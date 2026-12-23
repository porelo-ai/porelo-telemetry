package org.fuin.porelo.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.metrics.InstrumentType;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.metrics.data.AggregationTemporality;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.metrics.export.MetricExporter;
import io.opentelemetry.sdk.resources.Resource;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Harm: a measure the dashboards do not read, or read in another unit. */
class MeasureNamesTest {

    @Test
    void everyMeasureOfTheLibraryStandsInTheAgreedListWithItsUnitAndKind() throws IOException {
        final Set<String> found = new TreeSet<>();
        final SdkMeterProvider meters = Recording.meters(Resource.empty(), new Names(found));
        final Measures measures = new Measures(meters.get("test"), () -> true);
        Measures.DURATIONS.forEach(
                each -> measures.duration(each).record(Duration.ofMillis(1), Map.of()));
        measures.sent(1, Attributes.empty());
        measures.received(1, Attributes.empty());
        measures.retried(Attributes.empty());
        measures.remaining(1, Attributes.empty());
        meters.forceFlush().join(10, TimeUnit.SECONDS);
        meters.close();

        assertThat(found)
                .as("the measures the library gave")
                .hasSize(Measures.DURATIONS.size() + 4);
        assertThat(agreed()).as("the agreed list").containsAll(found);
        assertThat(found)
                .as("every agreed histogram of seconds")
                .containsAll(
                        agreed().stream().filter(each -> each.endsWith(" s histogram")).toList());
    }

    private static List<String> agreed() throws IOException {
        try (InputStream in = MeasureNamesTest.class.getResourceAsStream("metric-names.txt")) {
            assertThat(in).as("the agreed list in the test resources").isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }
    }

    private record Names(Set<String> found) implements MetricExporter {

        @Override
        public CompletableResultCode export(final Collection<MetricData> metrics) {
            metrics.forEach(
                    each -> found.add(each.getName() + " " + each.getUnit() + " " + kind(each)));
            return CompletableResultCode.ofSuccess();
        }

        private static String kind(final MetricData metric) {
            return switch (metric.getType()) {
                case HISTOGRAM -> "histogram";
                case LONG_GAUGE -> "gauge";
                case LONG_SUM -> "counter";
                default -> "unknown";
            };
        }

        @Override
        public CompletableResultCode flush() {
            return CompletableResultCode.ofSuccess();
        }

        @Override
        public CompletableResultCode shutdown() {
            return CompletableResultCode.ofSuccess();
        }

        @Override
        public AggregationTemporality getAggregationTemporality(final InstrumentType type) {
            return AggregationTemporality.CUMULATIVE;
        }
    }
}
