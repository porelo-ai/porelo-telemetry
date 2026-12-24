package org.fuin.porelo.telemetry;

import java.net.http.HttpHeaders;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** Reads from a collector's HTTP answer what became of the batch. */
final class CollectorAnswer {

    /** The longest message kept, in characters. */
    private static final int WORDS = 500;

    private static final Pattern SPACES = Pattern.compile("[\\s\\p{Zl}\\p{Zp}]+");

    /** Control characters, and those that turn the direction of a text or cannot be seen. */
    private static final Pattern CONTROLS = Pattern.compile("[\\p{Cc}\\p{Cf}]");

    private static final Pattern SECONDS = Pattern.compile("[0-9]{1,9}");

    private CollectorAnswer() {}

    /**
     * Reads it.
     *
     * @param body What was read of the body, which may end anywhere.
     */
    static SendAnswer read(final int status, final HttpHeaders headers, final byte[] body) {
        if (status >= 200 && status < 300) {
            // Whatever its body holds, a batch answered so must not be sent again.
            final long refused = refused(body);
            return refused > 0 ? new SendAnswer.TakenInPart(refused) : new SendAnswer.Taken();
        }
        return switch (status) {
            case 429, 503 ->
                    new SendAnswer.NotTaken(status, message(headers, body), retryAfter(headers));
            case 502, 504 -> new SendAnswer.NotTaken(status, message(headers, body), null);
            default -> new SendAnswer.Refused(status, message(headers, body));
        };
    }

    /** The count in the answer's {@code partial_success}, the same field for each signal. */
    private static long refused(final byte[] body) {
        final byte[] partly = Protobuf.bytes(body, 1);
        return partly == null ? 0 : Protobuf.number(partly, 1);
    }

    /** The wait asked for, given in seconds or as a time. */
    private static @Nullable Duration retryAfter(final HttpHeaders headers) {
        final String asked = headers.firstValue("Retry-After").orElse("").strip();
        if (SECONDS.matcher(asked).matches()) {
            return Duration.ofSeconds(Long.parseLong(asked));
        }
        try {
            final Duration left =
                    Duration.between(
                            Instant.now(),
                            ZonedDateTime.parse(asked, DateTimeFormatter.RFC_1123_DATE_TIME));
            return left.isNegative() ? Duration.ZERO : left;
        } catch (final DateTimeParseException ex) {
            return null;
        }
    }

    /** The message of a {@code google.rpc.Status}, or the text of a body that is none. */
    private static String message(final HttpHeaders headers, final byte[] body) {
        byte[] text = body;
        if (headers.firstValue("Content-Type").orElse("").startsWith("application/x-protobuf")) {
            final byte[] words = Protobuf.bytes(text, 2);
            if (words != null) {
                text = words;
            } else if (Protobuf.whole(text)) {
                return "";
            }
        }
        final String line =
                CONTROLS.matcher(
                                SPACES.matcher(new String(text, StandardCharsets.UTF_8))
                                        .replaceAll(" "))
                        .replaceAll("");
        final String cleaned = Passing.cleaned(line).strip();
        if (cleaned.length() <= WORDS) {
            return cleaned;
        }
        final boolean halved = Character.isHighSurrogate(cleaned.charAt(WORDS - 1));
        return cleaned.substring(0, halved ? WORDS - 1 : WORDS);
    }
}
