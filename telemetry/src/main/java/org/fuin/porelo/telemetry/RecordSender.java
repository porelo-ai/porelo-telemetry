package org.fuin.porelo.telemetry;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.SpanId;
import io.opentelemetry.api.trace.TraceId;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.logs.data.LogRecordData;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.metrics.export.AggregationTemporalitySelector;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * Sends named log records, finished spans and totals to a collector and tells what became of each
 * batch.
 *
 * <p>Each call sends one batch of one signal and answers within the time its caller gives. Nothing
 * is queued, sent again or looked for beforehand, and no connection is kept between two calls, so
 * there is nothing to close. It may be used from several threads at once. It asks no setting of
 * {@link Telemetry}.
 *
 * <p>What {@link RecordKeys} does not list for a signal is dropped without a word, as is a value
 * that is neither a text nor a whole number. A batch of which nothing is left counts as taken and
 * is not sent. A caller whose thread is interrupted is answered at once, with {@link
 * SendAnswer.NotTaken} unless the collector has answered, and stays interrupted.
 */
public final class RecordSender {

    /**
     * A log record.
     *
     * @param time When it happened.
     * @param body Fixed words that say what it is.
     * @param traceId The trace it belongs to, 32 lower-case hex digits, or null for none.
     * @param attributes Its attributes, under the keys of {@link RecordKeys#LOGS}.
     */
    public record LogRecord(
            Instant time, String body, @Nullable String traceId, Map<String, ?> attributes) {

        /** Refuses a trace id that is none. */
        public LogRecord {
            if (traceId != null) {
                checkTrace(traceId);
            }
            attributes = Map.copyOf(attributes);
        }
    }

    /**
     * A span whose work is over.
     *
     * @param name Fixed words of the program.
     * @param traceId The id of its trace, 32 lower-case hex digits.
     * @param spanId Its own id, 16 lower-case hex digits.
     * @param start When its work began.
     * @param end When its work ended.
     * @param failed Whether its work failed.
     * @param attributes Its attributes, under the keys of {@link RecordKeys#SPANS}.
     */
    public record FinishedSpan(
            String name,
            String traceId,
            String spanId,
            Instant start,
            Instant end,
            boolean failed,
            Map<String, ?> attributes) {

        /** Refuses an id that is none. */
        public FinishedSpan {
            checkTrace(traceId);
            if (!SpanId.isValid(spanId)) {
                throw new IllegalArgumentException(
                        "A span id is 16 lower-case hex digits, not all zero");
            }
            attributes = Map.copyOf(attributes);
        }
    }

    /**
     * A sum that only grows.
     *
     * @param name A name of {@link RecordKeys#TOTAL_NAMES}.
     * @param unit Its unit, such as {@code s} or {@code {run}}.
     * @param value All that was counted since the start, never less than zero.
     * @param since The time it is counted from.
     * @param attributes Its attributes, under the keys of {@link RecordKeys#TOTALS}.
     */
    public record Total(
            String name, String unit, long value, Instant since, Map<String, ?> attributes) {

        /** Refuses a sum below zero. */
        public Total {
            if (value < 0) {
                throw new IllegalArgumentException("A total is never less than zero");
            }
            attributes = Map.copyOf(attributes);
        }
    }

    private final URI collector;

    private final Resource resource;

    /**
     * Prepares to send for one service; nothing is asked or sent yet.
     *
     * @param collector The collector's address, as {@link Telemetry#address} accepts it.
     * @param service The service's name.
     * @param version The program's version.
     * @param instance The id of the service's instance, the caller's own.
     */
    public RecordSender(
            final URI collector,
            final String service,
            final String version,
            final String instance) {
        final URI usable = Settings.address(collector.toString());
        if (usable == null) {
            // Not repeated, since it may hold a secret.
            throw new IllegalArgumentException(
                    "The collector's address is no http or https address without a user, query and"
                            + " fragment");
        }
        this.collector = usable;
        this.resource =
                Resource.getDefault()
                        .merge(
                                Resource.create(
                                        Recording.resource(service, version)
                                                .put(
                                                        AttributeKey.stringKey(
                                                                "service.instance.id"),
                                                        instance)
                                                .build()));
    }

    /**
     * Sends log records.
     *
     * @param records The records.
     * @param within The longest this call may take.
     * @return What became of them.
     */
    public SendAnswer logs(final List<LogRecord> records, final Duration within) {
        final long begun = System.nanoTime();
        final List<LogRecordData> given = GivenData.logs(resource, records);
        return sent(given, begun, within, to -> to.lines().export(given));
    }

    /**
     * Sends finished spans.
     *
     * @param spans The spans.
     * @param within The longest this call may take.
     * @return What became of them.
     */
    public SendAnswer spans(final List<FinishedSpan> spans, final Duration within) {
        final long begun = System.nanoTime();
        final List<SpanData> given = GivenData.spans(resource, spans);
        return sent(given, begun, within, to -> to.spans().export(given));
    }

    /**
     * Sends totals, each with the time of sending as the time it holds for.
     *
     * @param totals The totals.
     * @param within The longest this call may take.
     * @return What became of them.
     * @throws IllegalArgumentException When one name has two units in the batch.
     */
    public SendAnswer totals(final List<Total> totals, final Duration within) {
        final long begun = System.nanoTime();
        final List<MetricData> given = GivenData.totals(resource, totals, Instant.now());
        return sent(given, begun, within, to -> to.measures().export(given));
    }

    private SendAnswer sent(
            final List<?> given,
            final long begun,
            final Duration within,
            final Function<Exporters, CompletableResultCode> export) {
        if (given.isEmpty()) {
            return new SendAnswer.Taken();
        }
        final AtomicReference<@Nullable HttpRequest> written = new AtomicReference<>();
        final CompletableResultCode result =
                export.apply(
                        Exporters.otlp(
                                collector,
                                AggregationTemporalitySelector.alwaysCumulative(),
                                new WrittenRequests(written::set)));
        final HttpRequest request = written.get();
        if (request == null) {
            throw new IllegalStateException(
                    "The batch could not be written", result.getFailureThrowable());
        }
        return Posting.send(request, begun, within);
    }

    private static void checkTrace(final String id) {
        if (!TraceId.isValid(id)) {
            throw new IllegalArgumentException(
                    "A trace id is 32 lower-case hex digits, not all zero");
        }
    }
}
