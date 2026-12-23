package org.fuin.porelo.telemetry;

import java.io.PrintStream;
import java.time.Duration;
import java.util.Map;
import org.fuin.porelo.contracts.http.ClientCall;
import org.fuin.porelo.contracts.http.ClientTracer;
import org.fuin.porelo.contracts.http.ContractRoutes;
import org.fuin.porelo.contracts.http.TraceContext;
import org.fuin.porelo.forge.http.HttpObserver;
import org.jspecify.annotations.Nullable;

/** Records nothing and starts no thread; only its log lines are printed. */
final class Unrecorded implements Telemetry {

    private final Log log;

    Unrecorded(final PrintStream lines) {
        this.log = new Printed(lines);
    }

    @Override
    public SpanStart span(final String name) {
        return NoStart.INSTANCE;
    }

    @Override
    public Span current() {
        return NoSpan.INSTANCE;
    }

    @Override
    public Runnable carried(final Runnable work) {
        return work;
    }

    @Override
    public HttpObserver observer() {
        return HttpObserver.NONE;
    }

    @Override
    public ClientTracer tracer() {
        return operation -> NoCall.INSTANCE;
    }

    @Override
    public ContractRoutes served(final ContractRoutes routes, final boolean trusted) {
        return routes;
    }

    @Override
    public DurationMeasure duration(final String name) {
        return NoMeasure.INSTANCE;
    }

    @Override
    public Log logger(final String name) {
        return log;
    }

    @Override
    public void close() {}

    /** Prepares nothing. */
    enum NoStart implements SpanStart {
        INSTANCE;

        @Override
        public SpanStart server() {
            return this;
        }

        @Override
        public SpanStart client() {
            return this;
        }

        @Override
        public SpanStart parent(final @Nullable String trace) {
            return this;
        }

        @Override
        public SpanStart root() {
            return this;
        }

        @Override
        public SpanStart link(final @Nullable String trace) {
            return this;
        }

        @Override
        public Span start() {
            return NoSpan.INSTANCE;
        }
    }

    /** A span nobody sees. */
    enum NoSpan implements Span {
        INSTANCE;

        @Override
        public Span put(final String key, final String value) {
            return this;
        }

        @Override
        public Span put(final String key, final long value) {
            return this;
        }

        @Override
        public Span event(final String name, final Map<String, ?> attributes) {
            return this;
        }

        @Override
        public Span failed(final String errorType) {
            return this;
        }

        @Override
        public @Nullable String trace() {
            return null;
        }

        @Override
        public void close() {}
    }

    /** Counts nothing. */
    enum NoMeasure implements DurationMeasure {
        INSTANCE;

        @Override
        public void record(final Duration taken, final Map<String, ?> attributes) {}
    }

    /** A call of a contract that is sent without a trace. */
    enum NoCall implements ClientCall {
        INSTANCE;

        @Override
        public @Nullable TraceContext trace() {
            return null;
        }

        @Override
        public void ended(final @Nullable String error) {}
    }

    /** Prints its lines and exports none. */
    record Printed(PrintStream lines) implements Log {

        @Override
        public void line(final String text) {
            lines.println(text);
        }

        @Override
        public void line(final String printed, final String exported) {
            lines.println(printed);
        }

        @Override
        public Log under(final @Nullable String trace) {
            return this;
        }
    }
}
