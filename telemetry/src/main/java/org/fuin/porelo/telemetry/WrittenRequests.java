package org.fuin.porelo.telemetry;

import io.opentelemetry.common.ComponentLoader;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.common.export.HttpResponse;
import io.opentelemetry.sdk.common.export.HttpSender;
import io.opentelemetry.sdk.common.export.HttpSenderConfig;
import io.opentelemetry.sdk.common.export.HttpSenderProvider;
import io.opentelemetry.sdk.common.export.MessageWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.util.List;
import java.util.function.Consumer;

/**
 * Stands below the exporters in place of their HTTP sender and hands on each request they write
 * instead of sending it. An answer given back to an exporter loses its headers, and with them how
 * long to wait, and the exporter drops the body of a good one.
 *
 * @param to Gets each request, on the thread that exports.
 */
record WrittenRequests(Consumer<HttpRequest> to) implements ComponentLoader {

    @Override
    public <T> Iterable<T> load(final Class<T> type) {
        if (type != HttpSenderProvider.class) {
            return List.of();
        }
        final HttpSenderProvider provider = config -> new Writer(config, to);
        return List.of(type.cast(provider));
    }

    private record Writer(HttpSenderConfig config, Consumer<HttpRequest> to) implements HttpSender {

        @Override
        public void send(
                final MessageWriter message,
                final Consumer<HttpResponse> answered,
                final Consumer<Throwable> failed) {
            final ByteArrayOutputStream body = new ByteArrayOutputStream();
            try {
                message.writeMessage(body);
            } catch (final IOException ex) {
                failed.accept(ex);
                return;
            }
            final HttpRequest.Builder request =
                    HttpRequest.newBuilder(config.getEndpoint())
                            .header("Content-Type", config.getContentType())
                            .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()));
            config.getHeadersSupplier()
                    .get()
                    .forEach(
                            (name, values) -> values.forEach(value -> request.header(name, value)));
            to.accept(request.build());
            answered.accept(Written.INSTANCE);
        }

        @Override
        public CompletableResultCode shutdown() {
            return CompletableResultCode.ofSuccess();
        }
    }

    /** Ends the exporter's part, which would log anything else. */
    private enum Written implements HttpResponse {
        INSTANCE;

        @Override
        public int getStatusCode() {
            return 200;
        }

        @Override
        public String getStatusMessage() {
            return "";
        }

        @Override
        public byte[] getResponseBody() {
            return new byte[0];
        }
    }
}
