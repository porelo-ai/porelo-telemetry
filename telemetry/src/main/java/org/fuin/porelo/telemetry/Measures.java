package org.fuin.porelo.telemetry;

import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.DoubleHistogram;
import io.opentelemetry.api.metrics.LongCounter;
import io.opentelemetry.api.metrics.LongGauge;
import io.opentelemetry.api.metrics.LongHistogram;
import io.opentelemetry.api.metrics.Meter;
import io.opentelemetry.context.Context;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

/** The measures of the collector's list the library gives, each with its unit. */
final class Measures {

    static final String REQUEST_DURATION = "http.client.request.duration";

    static final String CALL_DURATION = "rpc.client.call.duration";

    static final String SERVED_DURATION = "rpc.server.call.duration";

    /** Every histogram of seconds the collector's list names. */
    static final Set<String> DURATIONS =
            Set.of(
                    REQUEST_DURATION,
                    "http.server.request.duration",
                    "mcp.client.operation.duration",
                    "mcp.server.operation.duration",
                    "planner.adapter.call.duration",
                    "planner.call.phase.duration",
                    "planner.poll.duration",
                    "planner.save.duration",
                    "porelo.cache.file.duration",
                    "porelo.cache.refresh.duration",
                    "porelo.command.duration",
                    "porelo.program.duration",
                    "porelo.window.action.duration",
                    "porelo.window.call.duration",
                    CALL_DURATION,
                    SERVED_DURATION,
                    "sluice.judge.duration");

    /** From a short call to a build of some minutes; the SDK's own bounds are milliseconds. */
    private static final List<Double> SECONDS =
            List.of(
                    0.005, 0.01, 0.025, 0.05, 0.075, 0.1, 0.25, 0.5, 0.75, 1.0, 2.5, 5.0, 7.5, 10.0,
                    30.0, 60.0, 300.0);

    private static final List<Long> BYTES =
            List.of(0L, 1L << 10, 1L << 14, 1L << 18, 1L << 20, 1L << 24, 1L << 28);

    private final Meter meter;

    private final BooleanSupplier records;

    private final Map<String, DoubleHistogram> durations = new ConcurrentHashMap<>();

    private final LongHistogram sent;

    private final LongHistogram received;

    private final LongCounter retries;

    private final LongGauge remaining;

    Measures(final Meter meter, final BooleanSupplier records) {
        this.meter = meter;
        this.records = records;
        this.sent = bytes("http.client.request.body.size");
        this.received = bytes("http.client.response.body.size");
        this.retries =
                meter.counterBuilder("porelo.http.client.retries").setUnit("{retry}").build();
        this.remaining =
                meter.gaugeBuilder("porelo.ratelimit.remaining")
                        .ofLongs()
                        .setUnit("{request}")
                        .build();
    }

    private LongHistogram bytes(final String name) {
        return meter.histogramBuilder(name)
                .ofLongs()
                .setUnit("By")
                .setExplicitBucketBoundariesAdvice(BYTES)
                .build();
    }

    /** A measure of the list, or one that counts nothing for any other name. */
    DurationMeasure duration(final String name) {
        if (!DURATIONS.contains(name)) {
            return Unrecorded.NoMeasure.INSTANCE;
        }
        final DoubleHistogram histogram =
                durations.computeIfAbsent(
                        name,
                        each ->
                                meter.histogramBuilder(each)
                                        .setUnit("s")
                                        .setExplicitBucketBoundariesAdvice(SECONDS)
                                        .build());
        return (taken, attributes) ->
                Quiet.run(
                        () -> {
                            if (records.getAsBoolean()) {
                                histogram.record(
                                        taken.toNanos() / 1e9,
                                        Passing.measured(attributes),
                                        Context.root());
                            }
                        });
    }

    void sent(final long bytes, final Attributes attributes) {
        sent.record(bytes, attributes, Context.root());
    }

    void received(final long bytes, final Attributes attributes) {
        received.record(bytes, attributes, Context.root());
    }

    void retried(final Attributes attributes) {
        retries.add(1, attributes, Context.root());
    }

    void remaining(final long requests, final Attributes attributes) {
        remaining.set(requests, attributes, Context.root());
    }
}
