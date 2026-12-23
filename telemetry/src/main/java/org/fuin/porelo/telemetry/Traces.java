package org.fuin.porelo.telemetry;

import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** Reads and writes a trace as the text of a {@code traceparent}, never a {@code tracestate}. */
final class Traces {

    private static final Pattern PARENT =
            Pattern.compile("00-(?!0{32})[0-9a-f]{32}-(?!0{16})[0-9a-f]{16}-[0-9a-f]{2}");

    private Traces() {}

    /** The trace, or null when the text is none. */
    static @Nullable SpanContext read(final @Nullable String text) {
        if (text == null || !PARENT.matcher(text).matches()) {
            return null;
        }
        return SpanContext.createFromRemoteParent(
                text.substring(3, 35),
                text.substring(36, 52),
                TraceFlags.fromHex(text, 53),
                TraceState.getDefault());
    }

    static String write(final SpanContext span) {
        return "00-"
                + span.getTraceId()
                + "-"
                + span.getSpanId()
                + "-"
                + span.getTraceFlags().asHex();
    }
}
