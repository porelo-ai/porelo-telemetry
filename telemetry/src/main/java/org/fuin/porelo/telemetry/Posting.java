package org.fuin.porelo.telemetry;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;

/** Sends one request to a collector and reads its answer, all within a limit. */
final class Posting {

    /** Far more than a collector says, so that an endless answer cannot fill the memory. */
    private static final int LONGEST = 64 * 1024;

    private static final String LATE = "no answer in time";

    private Posting() {}

    /**
     * Sends it.
     *
     * @param begun When the caller's call began, as {@link System#nanoTime} gives it.
     * @param within The longest the whole call may take.
     */
    static SendAnswer send(final HttpRequest request, final long begun, final Duration within) {
        final Arriving arriving = new Arriving();
        // A client of its own leaves no thread and no connection behind between two batches.
        final HttpClient client =
                HttpClient.newBuilder()
                        .version(HttpClient.Version.HTTP_1_1)
                        .followRedirects(HttpClient.Redirect.NEVER)
                        // A proxy of a system property would be sent what is meant for the
                        // collector.
                        .proxy(HttpClient.Builder.NO_PROXY)
                        .build();
        try {
            if (left(begun, within) <= 0) {
                return new SendAnswer.NotTaken(0, LATE, null);
            }
            final Future<HttpResponse<Void>> answer = client.sendAsync(request, arriving);
            try {
                // The client's own time limit ends with the head, so the body is waited for here.
                answer.get(Math.max(0, left(begun, within)), TimeUnit.NANOSECONDS);
                return arriving.answer("no answer");
            } finally {
                answer.cancel(true);
            }
        } catch (final TimeoutException ex) {
            return arriving.answer(LATE);
        } catch (final InterruptedException ex) {
            Thread.currentThread().interrupt();
            return arriving.answer("interrupted");
        } catch (final ExecutionException ex) {
            if (ex.getCause() instanceof IOException) {
                // The exception's own words can name the address, so they are not passed on.
                return arriving.answer("no connection");
            }
            throw new IllegalStateException("The request could not be sent", ex.getCause());
        } finally {
            client.shutdownNow();
        }
    }

    /** The nanoseconds left of the time given. */
    private static long left(final long begun, final Duration within) {
        return TimeUnit.NANOSECONDS.convert(within) - (System.nanoTime() - begun);
    }

    /**
     * Keeps an answer as it comes in, the start of its body alone. Its head decides, so what is
     * there counts even when the rest never comes.
     */
    private static final class Arriving
            implements HttpResponse.BodyHandler<Void>, HttpResponse.BodySubscriber<Void> {

        private final CompletableFuture<Void> over = new CompletableFuture<>();

        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        private volatile HttpResponse.@Nullable ResponseInfo head;

        private Flow.@Nullable Subscription body;

        /** What became of the batch; without a head, not taken for the reason given. */
        SendAnswer answer(final String otherwise) {
            final HttpResponse.ResponseInfo now = head;
            return now == null
                    ? new SendAnswer.NotTaken(0, otherwise, null)
                    : CollectorAnswer.read(now.statusCode(), now.headers(), bytes.toByteArray());
        }

        @Override
        public HttpResponse.BodySubscriber<Void> apply(final HttpResponse.ResponseInfo info) {
            head = info;
            return this;
        }

        @Override
        public CompletionStage<Void> getBody() {
            return over;
        }

        @Override
        public void onSubscribe(final Flow.Subscription subscription) {
            body = subscription;
            subscription.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(final List<ByteBuffer> buffers) {
            for (final ByteBuffer each : buffers) {
                final byte[] part = new byte[Math.min(each.remaining(), LONGEST - bytes.size())];
                each.get(part);
                bytes.writeBytes(part);
            }
            if (bytes.size() == LONGEST) {
                over.complete(null);
                if (body != null) {
                    body.cancel();
                }
            }
        }

        @Override
        public void onError(final Throwable failure) {
            over.completeExceptionally(failure);
        }

        @Override
        public void onComplete() {
            over.complete(null);
        }
    }
}
