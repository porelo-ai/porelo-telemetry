package org.fuin.porelo.telemetry;

import org.jspecify.annotations.Nullable;

/**
 * A span before it starts. A span that is neither server nor client is one of the program's own.
 */
public interface SpanStart {

    /**
     * Says that the span answers a call.
     *
     * @return This.
     */
    SpanStart server();

    /**
     * Says that the span makes a call.
     *
     * @return This.
     */
    SpanStart client();

    /**
     * Puts the span under a given trace instead of the current one.
     *
     * @param trace The text of a {@code traceparent}; one that is none, or null, counts as not
     *     given.
     * @return This.
     */
    SpanStart parent(@Nullable String trace);

    /**
     * Opens a trace of its own.
     *
     * @return This.
     */
    SpanStart root();

    /**
     * Links another trace, beside a parent or without one, as often as needed. A link carries
     * nothing but the trace.
     *
     * @param trace The text of a {@code traceparent}; one that is none, or null, links nothing.
     * @return This.
     */
    SpanStart link(@Nullable String trace);

    /**
     * Starts the span and makes it this thread's current one until it is closed.
     *
     * @return The span.
     */
    Span start();
}
