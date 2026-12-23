package org.fuin.porelo.telemetry;

import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.logs.data.LogRecordData;
import io.opentelemetry.sdk.logs.export.LogRecordExporter;
import io.opentelemetry.sdk.metrics.InstrumentType;
import io.opentelemetry.sdk.metrics.data.AggregationTemporality;
import io.opentelemetry.sdk.metrics.data.HistogramPointData;
import io.opentelemetry.sdk.metrics.data.LongPointData;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.metrics.data.PointData;
import io.opentelemetry.sdk.metrics.export.AggregationTemporalitySelector;
import io.opentelemetry.sdk.metrics.export.MetricExporter;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.io.PrintStream;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.fuin.porelo.contracts.http.ClientTracer;
import org.fuin.porelo.contracts.http.ContractRoutes;
import org.fuin.porelo.forge.http.HttpObserver;
import org.jspecify.annotations.Nullable;

/**
 * The telemetry of a test: it records as the real one does and keeps what would be sent. It asks no
 * collector and sends nothing.
 */
public final class TelemetryInMemory implements Telemetry {

    /** Longer than the real end: a test on a busy machine must not lose what it reads. */
    private static final Duration READING = Duration.ofSeconds(10);

    /** What kind of work a span stands for. */
    public enum Kind {
        /** It answers a call. */
        SERVER,
        /** It makes a call. */
        CLIENT,
        /** It is the program's own. */
        INTERNAL
    }

    /**
     * Something that happened during a span.
     *
     * @param name Its name.
     * @param attributes Its attributes.
     */
    public record Happened(String name, Map<String, Object> attributes) {}

    /**
     * A span that was closed.
     *
     * @param name Its name.
     * @param kind Its kind.
     * @param traceId The id of its trace.
     * @param spanId Its own id.
     * @param parentId The id of the span above it, or null for the first of a trace.
     * @param links The traces it links, each as the text of a {@code traceparent}.
     * @param attributes Its attributes.
     * @param events What happened during it.
     * @param failed Whether its work failed.
     * @param begun When the work began.
     * @param ended When the work ended.
     */
    public record FinishedSpan(
            String name,
            Kind kind,
            String traceId,
            String spanId,
            @Nullable String parentId,
            List<String> links,
            Map<String, Object> attributes,
            List<Happened> events,
            boolean failed,
            Instant begun,
            Instant ended) {}

    /**
     * What a measure holds for one set of attributes.
     *
     * @param name Its name.
     * @param unit Its unit.
     * @param attributes What it is counted by.
     * @param count How many values came in; 1 for a counter or a gauge.
     * @param value The sum of the values, or a gauge's last one.
     */
    public record Measured(
            String name, String unit, Map<String, Object> attributes, long count, double value) {}

    /**
     * A log line as it would be sent.
     *
     * @param logger The logger's name.
     * @param text The exported part.
     * @param traceId The id of its trace, or null for none.
     * @param spanId The id of its span, or null for none.
     */
    public record ExportedLine(
            String logger, String text, @Nullable String traceId, @Nullable String spanId) {}

    private final Kept kept;

    private final @Nullable Recording recording;

    private final Telemetry telemetry;

    private TelemetryInMemory(
            final Map<String, String> environment,
            final PrintStream lines,
            final Attributes resource,
            final AggregationTemporalitySelector temporality,
            final @Nullable SpanContext started) {
        this.kept = new Kept(temporality);
        if (Settings.of(environment).off()) {
            this.recording = null;
            this.telemetry = new Unrecorded(lines);
        } else {
            this.recording =
                    new Recording(
                            Resource.getDefault().merge(Resource.create(resource)),
                            new Exporters(kept.spans(), kept.measures(), kept.lines()),
                            Watch.always(),
                            started,
                            lines);
            this.telemetry = recording;
        }
    }

    /**
     * Opens it as {@link Telemetry#service(String, String, Map, PrintStream)} does.
     *
     * @param name The service's name.
     * @param version The program's version.
     * @param environment The settings; the process's own environment is not read.
     * @param lines Where the log lines are printed.
     * @return The telemetry.
     */
    public static TelemetryInMemory service(
            final String name,
            final String version,
            final Map<String, String> environment,
            final PrintStream lines) {
        return new TelemetryInMemory(
                environment,
                lines,
                Recording.serviceResource(name, version),
                AggregationTemporalitySelector.alwaysCumulative(),
                null);
    }

    /**
     * Opens it as {@link Telemetry#process(String, String, Map, PrintStream)} does.
     *
     * @param name The service's name.
     * @param version The program's version.
     * @param environment The settings and the trace; the process's own environment is not read.
     * @param lines Where the log lines are printed.
     * @return The telemetry.
     */
    public static TelemetryInMemory process(
            final String name,
            final String version,
            final Map<String, String> environment,
            final PrintStream lines) {
        return new TelemetryInMemory(
                environment,
                lines,
                Recording.resource(name, version).build(),
                AggregationTemporalitySelector.deltaPreferred(),
                Traces.read(environment.get(Settings.TRACE)));
    }

    /**
     * Gives the spans closed so far.
     *
     * @return The spans, in the order they were closed.
     */
    public List<FinishedSpan> spans() {
        flush();
        return List.copyOf(kept.spans);
    }

    /**
     * Gives what was measured so far.
     *
     * @return One entry for each measure and set of attributes.
     */
    public List<Measured> measures() {
        flush();
        synchronized (kept.measured) {
            return List.copyOf(kept.measured.values());
        }
    }

    /**
     * Gives the log lines written so far, each with its exported part alone.
     *
     * @return The lines, in the order they were written.
     */
    public List<ExportedLine> lines() {
        flush();
        return List.copyOf(kept.lines);
    }

    private void flush() {
        if (recording != null) {
            recording.flush(READING);
        }
    }

    @Override
    public SpanStart span(final String name) {
        return telemetry.span(name);
    }

    @Override
    public Span current() {
        return telemetry.current();
    }

    @Override
    public Runnable carried(final Runnable work) {
        return telemetry.carried(work);
    }

    @Override
    public HttpObserver observer() {
        return telemetry.observer();
    }

    @Override
    public ClientTracer tracer() {
        return telemetry.tracer();
    }

    @Override
    public ContractRoutes served(final ContractRoutes routes, final boolean trusted) {
        return telemetry.served(routes, trusted);
    }

    @Override
    public DurationMeasure duration(final String name) {
        return telemetry.duration(name);
    }

    @Override
    public Log logger(final String name) {
        return telemetry.logger(name);
    }

    /** Ends it; what was recorded can still be read. */
    @Override
    public void close() {
        flush();
        telemetry.close();
    }

    /** Keeps what the exporters are given. */
    private static final class Kept {

        /** A measure and what it is counted by. */
        private record Series(String name, Map<String, Object> attributes) {}

        private final AggregationTemporalitySelector temporality;

        private final List<FinishedSpan> spans = new CopyOnWriteArrayList<>();

        private final List<ExportedLine> lines = new CopyOnWriteArrayList<>();

        private final Map<Series, Measured> measured = new LinkedHashMap<>();

        private Kept(final AggregationTemporalitySelector temporality) {
            this.temporality = temporality;
        }

        private SpanExporter spans() {
            return new SpanExporter() {
                @Override
                public CompletableResultCode export(final Collection<SpanData> given) {
                    given.forEach(each -> spans.add(span(each)));
                    return CompletableResultCode.ofSuccess();
                }

                @Override
                public CompletableResultCode flush() {
                    return CompletableResultCode.ofSuccess();
                }

                @Override
                public CompletableResultCode shutdown() {
                    return CompletableResultCode.ofSuccess();
                }
            };
        }

        private LogRecordExporter lines() {
            return new LogRecordExporter() {
                @Override
                public CompletableResultCode export(final Collection<LogRecordData> given) {
                    given.forEach(each -> lines.add(line(each)));
                    return CompletableResultCode.ofSuccess();
                }

                @Override
                public CompletableResultCode flush() {
                    return CompletableResultCode.ofSuccess();
                }

                @Override
                public CompletableResultCode shutdown() {
                    return CompletableResultCode.ofSuccess();
                }
            };
        }

        private MetricExporter measures() {
            return new MetricExporter() {
                @Override
                public CompletableResultCode export(final Collection<MetricData> given) {
                    synchronized (measured) {
                        given.forEach(Kept.this::keep);
                    }
                    return CompletableResultCode.ofSuccess();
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
                    return temporality.getAggregationTemporality(type);
                }
            };
        }

        /** Replaces a running total, and adds up added amounts, so both read the same. */
        private void keep(final MetricData metric) {
            final boolean added =
                    switch (metric.getType()) {
                        case HISTOGRAM ->
                                metric.getHistogramData().getAggregationTemporality()
                                        == AggregationTemporality.DELTA;
                        case LONG_SUM ->
                                metric.getLongSumData().getAggregationTemporality()
                                        == AggregationTemporality.DELTA;
                        default -> false;
                    };
            for (final PointData point : metric.getData().getPoints()) {
                final Map<String, Object> by = map(point.getAttributes());
                final Measured now =
                        switch (point) {
                            case HistogramPointData all ->
                                    new Measured(
                                            metric.getName(),
                                            metric.getUnit(),
                                            by,
                                            all.getCount(),
                                            all.getSum());
                            case LongPointData one ->
                                    new Measured(
                                            metric.getName(),
                                            metric.getUnit(),
                                            by,
                                            1,
                                            one.getValue());
                            default ->
                                    throw new IllegalStateException(
                                            "No measure of the library has such a point");
                        };
                measured.merge(
                        new Series(metric.getName(), by),
                        now,
                        (before, next) -> added ? sum(before, next) : next);
            }
        }

        private static Measured sum(final Measured before, final Measured next) {
            final boolean counter = !next.unit().equals("s") && !next.unit().equals("By");
            return new Measured(
                    next.name(),
                    next.unit(),
                    next.attributes(),
                    counter ? 1 : before.count() + next.count(),
                    before.value() + next.value());
        }

        private static FinishedSpan span(final SpanData span) {
            final SpanContext parent = span.getParentSpanContext();
            return new FinishedSpan(
                    span.getName(),
                    Kind.valueOf(span.getKind().name().toUpperCase(Locale.ROOT)),
                    span.getTraceId(),
                    span.getSpanId(),
                    parent.isValid() ? parent.getSpanId() : null,
                    span.getLinks().stream()
                            .map(each -> Traces.write(each.getSpanContext()))
                            .toList(),
                    map(span.getAttributes()),
                    span.getEvents().stream()
                            .map(each -> new Happened(each.getName(), map(each.getAttributes())))
                            .toList(),
                    span.getStatus().getStatusCode() == StatusCode.ERROR,
                    Instant.ofEpochSecond(0, span.getStartEpochNanos()),
                    Instant.ofEpochSecond(0, span.getEndEpochNanos()));
        }

        private static ExportedLine line(final LogRecordData line) {
            final SpanContext under = line.getSpanContext();
            final var body = line.getBodyValue();
            return new ExportedLine(
                    line.getInstrumentationScopeInfo().getName(),
                    body == null ? "" : body.asString(),
                    under.isValid() ? under.getTraceId() : null,
                    under.isValid() ? under.getSpanId() : null);
        }

        private static Map<String, Object> map(final Attributes attributes) {
            final Map<String, Object> map = new TreeMap<>();
            attributes.forEach((key, value) -> map.put(key.getKey(), value));
            return Map.copyOf(map);
        }
    }
}
