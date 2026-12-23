package org.fuin.porelo.telemetry;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * What the environment says of telemetry. This is the one place that chooses the collector.
 *
 * @param off Whether telemetry is switched off.
 * @param on Whether it is switched on, so that a collector that does not answer is said.
 * @param collector The collector's address, or null when the one given cannot be used.
 */
record Settings(boolean off, boolean on, @Nullable URI collector) {

    static final String ENDPOINT = "OTEL_EXPORTER_OTLP_ENDPOINT";

    static final String DISABLED = "OTEL_SDK_DISABLED";

    static final String TRACE = "TRACEPARENT";

    private static final URI LOCAL = URI.create("http://127.0.0.1:4318");

    static Settings of(final Map<String, String> environment) {
        final String address = environment.getOrDefault(ENDPOINT, "").strip();
        final String disabled = environment.getOrDefault(DISABLED, "").strip();
        return new Settings(
                "true".equalsIgnoreCase(disabled),
                !address.isEmpty() || "false".equalsIgnoreCase(disabled),
                address.isEmpty() ? LOCAL : address(address));
    }

    /** The port the collector listens on, the scheme's own when the address names none. */
    static int port(final URI collector) {
        if (collector.getPort() >= 0) {
            return collector.getPort();
        }
        return "https".equalsIgnoreCase(collector.getScheme()) ? 443 : 80;
    }

    /** Refuses an address with a user, a query or a fragment, which may hold a secret. */
    private static @Nullable URI address(final String text) {
        final URI uri;
        try {
            uri = new URI(text.replaceAll("/+$", ""));
        } catch (final URISyntaxException ex) {
            return null;
        }
        final boolean usable =
                uri.getScheme() != null
                        && Set.of("http", "https").contains(uri.getScheme())
                        && uri.getHost() != null
                        && uri.getPort() != 0
                        && uri.getPort() <= 65535
                        && uri.getRawUserInfo() == null
                        && uri.getRawQuery() == null
                        && uri.getRawFragment() == null;
        return usable ? uri : null;
    }
}
