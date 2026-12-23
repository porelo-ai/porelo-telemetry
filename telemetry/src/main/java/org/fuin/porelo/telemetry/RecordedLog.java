package org.fuin.porelo.telemetry;

import io.opentelemetry.api.logs.Logger;
import io.opentelemetry.api.trace.SpanContext;
import java.time.Instant;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/** Prints each line first, then exports it, so that no failure of the export costs the line. */
final class RecordedLog implements Log {

    private final Recording recording;

    private final Logger logger;

    private final Log printed;

    private final Supplier<@Nullable SpanContext> trace;

    RecordedLog(final Recording recording, final Logger logger, final Log printed) {
        this(recording, logger, printed, recording::trace);
    }

    private RecordedLog(
            final Recording recording,
            final Logger logger,
            final Log printed,
            final Supplier<@Nullable SpanContext> trace) {
        this.recording = recording;
        this.logger = logger;
        this.printed = printed;
        this.trace = trace;
    }

    @Override
    public void line(final String text) {
        line(text, text);
    }

    @Override
    public void line(final String whole, final String exported) {
        printed.line(whole);
        Quiet.run(
                () -> {
                    if (recording.records()) {
                        logger.logRecordBuilder()
                                .setContext(Recording.under(trace.get()))
                                .setTimestamp(Instant.now())
                                .setBody(Passing.cleaned(exported))
                                .emit();
                    }
                });
    }

    @Override
    public Log under(final @Nullable String given) {
        return Quiet.<Log>ask(
                () -> {
                    final SpanContext under = Traces.read(given);
                    return new RecordedLog(recording, logger, printed, () -> under);
                },
                this);
    }
}
