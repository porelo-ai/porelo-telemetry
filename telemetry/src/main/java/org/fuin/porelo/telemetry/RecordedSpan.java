package org.fuin.porelo.telemetry;

import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.StatusCode;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** A span of the SDK, which is safe for several threads. */
final class RecordedSpan implements Span {

    /** The times of one span: its start by the wall clock, the rest by what passed since. */
    static final class Clock {

        private final long wall;

        private final long nanos = System.nanoTime();

        Clock() {
            final Instant now = Instant.now();
            wall = TimeUnit.SECONDS.toNanos(now.getEpochSecond()) + now.getNano();
        }

        long begun() {
            return wall;
        }

        long passed() {
            return System.nanoTime() - nanos;
        }
    }

    /** What stands for a time not set. */
    private static final long OPEN = -1;

    private final io.opentelemetry.api.trace.Span span;

    private final Clock clock;

    private final AtomicBoolean closed = new AtomicBoolean();

    /** How long the work took, once its time is over. */
    private volatile long taken = OPEN;

    RecordedSpan(final io.opentelemetry.api.trace.Span span, final Clock clock) {
        this.span = span;
        this.clock = clock;
    }

    SpanContext context() {
        return span.getSpanContext();
    }

    boolean closed() {
        return closed.get();
    }

    /** Ends the time of the work; the span stays open for what is learned after it. */
    void over() {
        if (taken == OPEN) {
            taken = clock.passed();
        }
    }

    /** How long the work took, up to now if its time is not over. */
    Duration taken() {
        return Duration.ofNanos(taken == OPEN ? clock.passed() : taken);
    }

    @Override
    public Span put(final String key, final String value) {
        Quiet.run(
                () -> {
                    if (Passing.key(key)) {
                        span.setAttribute(key, Passing.text(key, value));
                    }
                });
        return this;
    }

    @Override
    public Span put(final String key, final long value) {
        Quiet.run(
                () -> {
                    if (Passing.key(key)) {
                        span.setAttribute(key, value);
                    }
                });
        return this;
    }

    /** Sets a time in seconds, which may be less than one. */
    void seconds(final String key, final Duration value) {
        if (Passing.key(key)) {
            span.setAttribute(key, value.toNanos() / 1e9);
        }
    }

    @Override
    public Span event(final String name, final Map<String, ?> attributes) {
        Quiet.run(
                () ->
                        span.addEvent(
                                Passing.cleaned(name),
                                Passing.attributes(attributes),
                                clock.begun() + clock.passed(),
                                TimeUnit.NANOSECONDS));
        return this;
    }

    @Override
    public Span failed(final String errorType) {
        put(Passing.ERROR_TYPE, errorType);
        // Without a description: the collector could not take a secret out of one.
        Quiet.run(() -> span.setStatus(StatusCode.ERROR));
        return this;
    }

    @Override
    public String trace() {
        return Traces.write(context());
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            over();
            Quiet.run(() -> span.end(clock.begun() + taken, TimeUnit.NANOSECONDS));
        }
    }
}
