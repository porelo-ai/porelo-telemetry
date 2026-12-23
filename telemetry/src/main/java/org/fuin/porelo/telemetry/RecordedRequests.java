package org.fuin.porelo.telemetry;

import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.SpanKind;
import java.net.http.HttpHeaders;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.fuin.porelo.forge.http.Before;
import org.fuin.porelo.forge.http.HttpObserver;
import org.fuin.porelo.forge.http.Observed;
import org.fuin.porelo.forge.http.RateLimit;
import org.fuin.porelo.forge.http.Route;

/** Makes a client span and its measures of each HTTP request. */
record RecordedRequests(Recording recording) implements HttpObserver {

    private static final String METHOD = "http.request.method";

    private static final String TARGET = "porelo.target";

    private static final String HOST = "server.address";

    /** Any other method is a word its sender chose. */
    private static final Set<String> METHODS =
            Set.of(
                    "GET", "HEAD", "POST", "PUT", "DELETE", "CONNECT", "OPTIONS", "TRACE", "PATCH",
                    "QUERY");

    @Override
    public Observed begin(final Route route, final String host, final int port) {
        final Observed none = NONE.begin(route, host, port);
        return Quiet.ask(() -> recording.records() ? request(route, host, port) : none, none);
    }

    private Observed request(final Route route, final String host, final int port) {
        final String method = METHODS.contains(route.method()) ? route.method() : Passing.OTHER;
        final Request request =
                new Request(
                        recording.measures(),
                        recording.begin(
                                method + " " + route.template(),
                                SpanKind.CLIENT,
                                recording.trace(),
                                List.of()));
        request.known(METHOD, method);
        request.known("url.template", route.template());
        request.known(TARGET, route.target());
        request.known(HOST, host);
        if (port >= 0) {
            request.known("server.port", port);
        }
        return request;
    }

    @Override
    public Runnable carried(final Runnable work) {
        return recording.carried(work);
    }

    /** One request; its calls come one at a time. */
    private static final class Request implements Observed {

        private final Measures measures;

        private final RecordedSpan span;

        /** What the measures are counted by; never a detail, which may have many values. */
        private final Map<String, Object> by = new HashMap<>();

        private long sent;

        private long received = -1;

        private Request(final Measures measures, final RecordedSpan span) {
            this.measures = measures;
            this.span = span;
        }

        private void known(final String key, final String value) {
            by.put(key, value);
            span.put(key, value);
        }

        private void known(final String key, final long value) {
            by.put(key, value);
            span.put(key, value);
        }

        @Override
        public Map<String, String> headers() {
            return Map.of("traceparent", span.trace());
        }

        @Override
        public void before(final Before before) {
            Quiet.run(
                    () -> {
                        span.put("porelo.http.tries", before.attempt());
                        span.seconds("porelo.http.queued_seconds", before.queued());
                        span.seconds("porelo.http.held_seconds", before.held());
                        if (before.attempt() > 1) {
                            span.put("http.request.resend_count", before.attempt() - 1L);
                            measures.retried(Passing.measured(by));
                        }
                    });
        }

        @Override
        public void answered(final int status, final HttpHeaders headers) {
            Quiet.run(
                    () -> {
                        known("http.response.status_code", status);
                        if (status >= 400) {
                            failed(String.valueOf(status), false);
                        }
                        final RateLimit limit = RateLimit.read(headers, Instant.now());
                        if (limit != null) {
                            limited(limit);
                        }
                    });
        }

        private void limited(final RateLimit limit) {
            final Duration wait = limit.retryAfter();
            if (wait != null) {
                span.seconds("porelo.http.retry_after_seconds", wait);
            }
            final Long remaining = limit.remaining();
            if (remaining != null) {
                span.put("porelo.ratelimit.remaining", remaining);
                final Map<String, Object> whose = new HashMap<>(by);
                whose.keySet().retainAll(Set.of(TARGET, HOST));
                measures.remaining(remaining, Passing.measured(whose));
            }
        }

        @Override
        public void sent(final long bytes) {
            sent = bytes;
            span.put("http.request.body.size", bytes);
        }

        @Override
        public void ended(final long bytes) {
            span.over();
            received = bytes;
            span.put("http.response.body.size", bytes);
        }

        @Override
        public void failed(final String errorType) {
            failed(errorType, true);
        }

        private void failed(final String errorType, final boolean over) {
            if (over) {
                span.over();
            }
            by.put(Passing.ERROR_TYPE, errorType);
            span.failed(errorType);
        }

        @Override
        public void detail(final String key, final String value) {
            span.put(key, value);
        }

        @Override
        public void detail(final String key, final long value) {
            span.put(key, value);
        }

        @Override
        public void close() {
            span.close();
            measures.duration(Measures.REQUEST_DURATION).record(span.taken(), by);
            Quiet.run(
                    () -> {
                        final Attributes counted = Passing.measured(by);
                        measures.sent(sent, counted);
                        if (received >= 0) {
                            measures.received(received, counted);
                        }
                    });
        }
    }
}
