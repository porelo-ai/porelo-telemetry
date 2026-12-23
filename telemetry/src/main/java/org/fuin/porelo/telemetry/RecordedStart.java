package org.fuin.porelo.telemetry;

import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanKind;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Gathers what a span starts with; used by one thread. */
final class RecordedStart implements SpanStart {

    private final Recording recording;

    private final String name;

    private final List<SpanContext> links = new ArrayList<>();

    private SpanKind kind = SpanKind.INTERNAL;

    private @Nullable SpanContext parent;

    private boolean root;

    RecordedStart(final Recording recording, final String name) {
        this.recording = recording;
        this.name = name;
    }

    @Override
    public SpanStart server() {
        kind = SpanKind.SERVER;
        return this;
    }

    @Override
    public SpanStart client() {
        kind = SpanKind.CLIENT;
        return this;
    }

    @Override
    public SpanStart parent(final @Nullable String trace) {
        parent = Quiet.orNull(() -> Traces.read(trace));
        return this;
    }

    @Override
    public SpanStart root() {
        root = true;
        return this;
    }

    @Override
    public SpanStart link(final @Nullable String trace) {
        Quiet.run(
                () -> {
                    final SpanContext linked = Traces.read(trace);
                    if (linked != null) {
                        links.add(linked);
                    }
                });
        return this;
    }

    @Override
    public Span start() {
        return Quiet.ask(
                () -> {
                    final RecordedSpan span = recording.begin(name, kind, above(), links);
                    recording.enter(span);
                    return span;
                },
                Unrecorded.NoSpan.INSTANCE);
    }

    private @Nullable SpanContext above() {
        if (parent != null) {
            return parent;
        }
        return root ? null : recording.trace();
    }
}
