package org.fuin.porelo.telemetry;

import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.common.Value;
import io.opentelemetry.api.logs.Severity;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanId;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.sdk.common.InstrumentationScopeInfo;
import io.opentelemetry.sdk.logs.data.LogRecordData;
import io.opentelemetry.sdk.metrics.data.AggregationTemporality;
import io.opentelemetry.sdk.metrics.data.Data;
import io.opentelemetry.sdk.metrics.data.LongPointData;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.metrics.data.MetricDataType;
import io.opentelemetry.sdk.metrics.data.SumData;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.data.EventData;
import io.opentelemetry.sdk.trace.data.LinkData;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.data.StatusData;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;

/** Makes what a caller hands in the data the exporters write, with the listed keys alone. */
final class GivenData {

    private static final InstrumentationScopeInfo SCOPE =
            InstrumentationScopeInfo.create(Recording.SCOPE);

    private GivenData() {}

    static List<LogRecordData> logs(
            final Resource resource, final List<RecordSender.LogRecord> records) {
        return records.stream().<LogRecordData>map(each -> line(resource, each)).toList();
    }

    static List<SpanData> spans(
            final Resource resource, final List<RecordSender.FinishedSpan> spans) {
        return spans.stream().<SpanData>map(each -> span(resource, each)).toList();
    }

    /** One measure for each name, since a collector may refuse a name given twice. */
    static List<MetricData> totals(
            final Resource resource, final List<RecordSender.Total> totals, final Instant now) {
        final Map<String, String> units = new LinkedHashMap<>();
        final Map<String, List<LongPointData>> points = new HashMap<>();
        for (final RecordSender.Total each : totals) {
            if (!RecordKeys.TOTAL_NAMES.contains(each.name())) {
                continue;
            }
            final String unit = Passing.cleaned(each.unit());
            if (!unit.equals(units.computeIfAbsent(each.name(), name -> unit))) {
                throw new IllegalArgumentException(
                        "The total " + each.name() + " has two units in one batch");
            }
            points.computeIfAbsent(each.name(), name -> new ArrayList<>())
                    .add(
                            LongPointData.create(
                                    nanos(each.since()),
                                    nanos(now),
                                    Passing.listed(RecordKeys.TOTALS, each.attributes()),
                                    each.value()));
        }
        final List<MetricData> sums = new ArrayList<>();
        units.forEach(
                (name, unit) ->
                        sums.add(
                                new Sum(
                                        resource,
                                        name,
                                        unit,
                                        SumData.createLongSumData(
                                                true,
                                                AggregationTemporality.CUMULATIVE,
                                                points.getOrDefault(name, List.of())))));
        return sums;
    }

    private static Line line(final Resource resource, final RecordSender.LogRecord given) {
        final String trace = given.traceId();
        return new Line(
                resource,
                nanos(given.time()),
                trace == null ? SpanContext.getInvalid() : new TraceAlone(trace),
                Value.of(Passing.cleaned(given.body())),
                Passing.listed(RecordKeys.LOGS, given.attributes()));
    }

    private static Finished span(final Resource resource, final RecordSender.FinishedSpan given) {
        return new Finished(
                resource,
                Passing.cleaned(given.name()),
                SpanContext.create(
                        given.traceId(),
                        given.spanId(),
                        TraceFlags.getSampled(),
                        TraceState.getDefault()),
                nanos(given.start()),
                nanos(given.end()),
                given.failed() ? StatusData.error() : StatusData.unset(),
                Passing.listed(RecordKeys.SPANS, given.attributes()));
    }

    private static long nanos(final Instant time) {
        return TimeUnit.SECONDS.toNanos(time.getEpochSecond()) + time.getNano();
    }

    /** A trace without one of its spans; the SDK's own context drops the trace then too. */
    private record TraceAlone(String getTraceId) implements SpanContext {

        @Override
        public String getSpanId() {
            return SpanId.getInvalid();
        }

        @Override
        public TraceFlags getTraceFlags() {
            return TraceFlags.getDefault();
        }

        @Override
        public TraceState getTraceState() {
            return TraceState.getDefault();
        }

        @Override
        public boolean isRemote() {
            return false;
        }
    }

    private record Line(
            Resource getResource,
            long getTimestampEpochNanos,
            SpanContext getSpanContext,
            Value<?> getBodyValue,
            Attributes getAttributes)
            implements LogRecordData {

        @Override
        public InstrumentationScopeInfo getInstrumentationScopeInfo() {
            return SCOPE;
        }

        /** The same time: one of its own would make two sends of a record differ. */
        @Override
        public long getObservedTimestampEpochNanos() {
            return getTimestampEpochNanos;
        }

        @Override
        public Severity getSeverity() {
            return Severity.UNDEFINED_SEVERITY_NUMBER;
        }

        @Override
        public @Nullable String getSeverityText() {
            return null;
        }

        @Override
        @SuppressWarnings("deprecation")
        public io.opentelemetry.sdk.logs.data.Body getBody() {
            return io.opentelemetry.sdk.logs.data.Body.string(getBodyValue.asString());
        }

        @Override
        public int getTotalAttributeCount() {
            return getAttributes.size();
        }
    }

    private record Finished(
            Resource getResource,
            String getName,
            SpanContext getSpanContext,
            long getStartEpochNanos,
            long getEndEpochNanos,
            StatusData getStatus,
            Attributes getAttributes)
            implements SpanData {

        @Override
        public SpanKind getKind() {
            return SpanKind.INTERNAL;
        }

        @Override
        public SpanContext getParentSpanContext() {
            return SpanContext.getInvalid();
        }

        @Override
        public List<EventData> getEvents() {
            return List.of();
        }

        @Override
        public List<LinkData> getLinks() {
            return List.of();
        }

        @Override
        public boolean hasEnded() {
            return true;
        }

        @Override
        public int getTotalRecordedEvents() {
            return 0;
        }

        @Override
        public int getTotalRecordedLinks() {
            return 0;
        }

        @Override
        public int getTotalAttributeCount() {
            return getAttributes.size();
        }

        @Override
        @SuppressWarnings("deprecation")
        public io.opentelemetry.sdk.common.InstrumentationLibraryInfo
                getInstrumentationLibraryInfo() {
            return io.opentelemetry.sdk.common.InstrumentationLibraryInfo.create(
                    Recording.SCOPE, null);
        }

        @Override
        public InstrumentationScopeInfo getInstrumentationScopeInfo() {
            return SCOPE;
        }
    }

    private record Sum(
            Resource getResource, String getName, String getUnit, SumData<LongPointData> sum)
            implements MetricData {

        @Override
        public InstrumentationScopeInfo getInstrumentationScopeInfo() {
            return SCOPE;
        }

        @Override
        public String getDescription() {
            return "";
        }

        @Override
        public MetricDataType getType() {
            return MetricDataType.LONG_SUM;
        }

        @Override
        public Data<?> getData() {
            return sum;
        }
    }
}
