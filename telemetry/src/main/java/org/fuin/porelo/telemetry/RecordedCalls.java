package org.fuin.porelo.telemetry;

import io.opentelemetry.api.trace.SpanKind;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.fuin.porelo.contracts.http.Call;
import org.fuin.porelo.contracts.http.ClientCall;
import org.fuin.porelo.contracts.http.ClientTracer;
import org.fuin.porelo.contracts.http.ContractException;
import org.fuin.porelo.contracts.http.ContractOperation;
import org.fuin.porelo.contracts.http.ContractRoutes;
import org.fuin.porelo.contracts.http.Handler;
import org.fuin.porelo.contracts.http.TraceContext;
import org.jspecify.annotations.Nullable;

/** Makes the spans and measures of the calls between Porelo's parts, made and served. */
final class RecordedCalls {

    private static final String OUTCOME = "porelo.call.outcome";

    private static final String OK = "ok";

    private RecordedCalls() {}

    static ClientTracer tracer(final Recording recording) {
        return operation ->
                Quiet.<ClientCall>ask(
                        () ->
                                recording.records()
                                        ? new Made(recording, operation)
                                        : Unrecorded.NoCall.INSTANCE,
                        Unrecorded.NoCall.INSTANCE);
    }

    static ContractRoutes served(
            final Recording recording, final ContractRoutes routes, final boolean trusted) {
        return routes.wrapped(
                (route, handler) -> handler(recording, route.operation(), handler, trusted));
    }

    private static Handler handler(
            final Recording recording,
            final ContractOperation operation,
            final Handler handler,
            final boolean trusted) {
        return (call, answers) -> {
            final Span span =
                    Quiet.ask(
                            () -> started(recording, operation, call, trusted),
                            Unrecorded.NoSpan.INSTANCE);
            String error = null;
            try {
                handler.handle(call, answers);
            } catch (final ContractException refused) {
                error = refused.error();
                throw refused;
            } catch (final Throwable failure) {
                error = Passing.errorName(failure);
                throw failure;
            } finally {
                final String outcome = error;
                Quiet.run(
                        () -> ended(recording, span, Measures.SERVED_DURATION, operation, outcome));
            }
        };
    }

    private static Span started(
            final Recording recording,
            final ContractOperation operation,
            final Call<?> call,
            final boolean trusted) {
        final TraceContext sent = call.trace();
        final String trace = sent == null ? null : sent.traceparent();
        final SpanStart start = recording.span(name(operation)).server();
        final Span span = (trusted ? start.parent(trace) : start.root().link(trace)).start();
        describe(span, operation);
        return span;
    }

    private static String name(final ContractOperation operation) {
        return operation.contract() + "/" + operation.call();
    }

    private static Map<String, Object> attributes(final ContractOperation operation) {
        return Map.of(
                "rpc.system", "porelo",
                "rpc.service", operation.contract(),
                "rpc.method", operation.call());
    }

    private static void describe(final Span span, final ContractOperation operation) {
        attributes(operation).forEach((key, value) -> span.put(key, value.toString()));
    }

    private static void ended(
            final Recording recording,
            final Span span,
            final String measure,
            final ContractOperation operation,
            final @Nullable String error) {
        final Map<String, Object> by = new HashMap<>(attributes(operation));
        final String outcome = error == null ? OK : Passing.errorName(error);
        by.put(OUTCOME, outcome);
        span.put(OUTCOME, outcome);
        if (error != null) {
            by.put(Passing.ERROR_TYPE, outcome);
            span.failed(outcome);
        }
        span.close();
        if (span instanceof final RecordedSpan recorded) {
            recording.measures().duration(measure).record(recorded.taken(), by);
        }
    }

    /** A call this process makes. */
    private static final class Made implements ClientCall {

        private final Recording recording;

        private final ContractOperation operation;

        private final RecordedSpan span;

        private Made(final Recording recording, final ContractOperation operation) {
            this.recording = recording;
            this.operation = operation;
            this.span =
                    recording.begin(name(operation), SpanKind.CLIENT, recording.trace(), List.of());
            describe(span, operation);
        }

        @Override
        public @Nullable TraceContext trace() {
            return Quiet.orNull(() -> new TraceContext(span.trace(), null));
        }

        @Override
        public void ended(final @Nullable String error) {
            Quiet.run(
                    () ->
                            RecordedCalls.ended(
                                    recording,
                                    span,
                                    Measures.CALL_DURATION,
                                    operation,
                                    error == null ? null : Passing.othersErrorName(error)));
        }
    }
}
