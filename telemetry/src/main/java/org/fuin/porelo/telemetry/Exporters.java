package org.fuin.porelo.telemetry;

import io.opentelemetry.api.metrics.MeterProvider;
import io.opentelemetry.common.ComponentLoader;
import io.opentelemetry.exporter.otlp.http.logs.OtlpHttpLogRecordExporter;
import io.opentelemetry.exporter.otlp.http.metrics.OtlpHttpMetricExporter;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.common.export.MemoryMode;
import io.opentelemetry.sdk.common.export.ProxyOptions;
import io.opentelemetry.sdk.logs.data.LogRecordData;
import io.opentelemetry.sdk.logs.export.LogRecordExporter;
import io.opentelemetry.sdk.metrics.Aggregation;
import io.opentelemetry.sdk.metrics.InstrumentType;
import io.opentelemetry.sdk.metrics.data.AggregationTemporality;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.metrics.export.AggregationTemporalitySelector;
import io.opentelemetry.sdk.metrics.export.MetricExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Collection;
import java.util.function.Supplier;

/** Where spans, measures and log lines go. */
record Exporters(SpanExporter spans, MetricExporter measures, LogRecordExporter lines) {

    private static final Duration CONNECTING = Duration.ofSeconds(1);

    private static final Duration SENDING = Duration.ofSeconds(5);

    /** Sends to a collector over OTLP, HTTP with protobuf. */
    static Exporters otlp(final URI collector, final AggregationTemporalitySelector temporality) {
        return otlp(
                collector,
                temporality,
                ComponentLoader.forClassLoader(OtlpHttpSpanExporter.class.getClassLoader()));
    }

    /**
     * The same, with another HTTP sender below the exporters.
     *
     * @param senders Gives the sender.
     */
    static Exporters otlp(
            final URI collector,
            final AggregationTemporalitySelector temporality,
            final ComponentLoader senders) {
        // A proxy named by a system property would be sent what is meant for the collector.
        final ProxyOptions direct = ProxyOptions.create(HttpClient.Builder.NO_PROXY);
        return new Exporters(
                OtlpHttpSpanExporter.builder()
                        .setEndpoint(collector + "/v1/traces")
                        .setConnectTimeout(CONNECTING)
                        .setTimeout(SENDING)
                        .setRetryPolicy(null)
                        .setProxy(direct)
                        .setMeterProvider(MeterProvider.noop())
                        .setComponentLoader(senders)
                        .build(),
                OtlpHttpMetricExporter.builder()
                        .setEndpoint(collector + "/v1/metrics")
                        .setConnectTimeout(CONNECTING)
                        .setTimeout(SENDING)
                        .setRetryPolicy(null)
                        .setProxyOptions(direct)
                        .setMeterProvider(MeterProvider.noop())
                        .setComponentLoader(senders)
                        .setAggregationTemporalitySelector(temporality)
                        .build(),
                OtlpHttpLogRecordExporter.builder()
                        .setEndpoint(collector + "/v1/logs")
                        .setConnectTimeout(CONNECTING)
                        .setTimeout(SENDING)
                        .setRetryPolicy(null)
                        .setProxyOptions(direct)
                        .setMeterProvider(MeterProvider.noop())
                        .setComponentLoader(senders)
                        .build());
    }

    /** The same, but what is recorded while no collector answers is dropped, never sent. */
    Exporters onlyWhile(final Watch watch) {
        return new Exporters(
                new Spans(spans, watch), new Measures(measures, watch), new Lines(lines, watch));
    }

    private static CompletableResultCode sent(
            final Watch watch, final Supplier<CompletableResultCode> sending) {
        return watch.answers() ? sending.get() : CompletableResultCode.ofSuccess();
    }

    private record Spans(SpanExporter to, Watch watch) implements SpanExporter {

        @Override
        public CompletableResultCode export(final Collection<SpanData> spans) {
            return sent(watch, () -> to.export(spans));
        }

        @Override
        public CompletableResultCode flush() {
            return to.flush();
        }

        @Override
        public CompletableResultCode shutdown() {
            return to.shutdown();
        }
    }

    private record Measures(MetricExporter to, Watch watch) implements MetricExporter {

        @Override
        public CompletableResultCode export(final Collection<MetricData> metrics) {
            return sent(watch, () -> to.export(metrics));
        }

        @Override
        public CompletableResultCode flush() {
            return to.flush();
        }

        @Override
        public CompletableResultCode shutdown() {
            return to.shutdown();
        }

        @Override
        public AggregationTemporality getAggregationTemporality(final InstrumentType type) {
            return to.getAggregationTemporality(type);
        }

        @Override
        public Aggregation getDefaultAggregation(final InstrumentType type) {
            return to.getDefaultAggregation(type);
        }

        @Override
        public MemoryMode getMemoryMode() {
            return to.getMemoryMode();
        }
    }

    private record Lines(LogRecordExporter to, Watch watch) implements LogRecordExporter {

        @Override
        public CompletableResultCode export(final Collection<LogRecordData> logs) {
            return sent(watch, () -> to.export(logs));
        }

        @Override
        public CompletableResultCode flush() {
            return to.flush();
        }

        @Override
        public CompletableResultCode shutdown() {
            return to.shutdown();
        }
    }
}
