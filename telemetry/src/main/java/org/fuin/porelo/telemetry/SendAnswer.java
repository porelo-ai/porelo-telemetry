package org.fuin.porelo.telemetry;

import java.time.Duration;
import org.jspecify.annotations.Nullable;

/** What became of one batch a {@link RecordSender} sent. */
public sealed interface SendAnswer {

    /** The collector took all of it. */
    record Taken() implements SendAnswer {}

    /**
     * The collector took it but for some, and the batch must not be sent again.
     *
     * @param refused How many log records, spans or totals it refused.
     */
    record TakenInPart(long refused) implements SendAnswer {}

    /**
     * The collector could not be reached, gave no answer in time or cannot take anything now. The
     * same batch may be sent again.
     *
     * @param status The HTTP status, or 0 when the collector did not answer.
     * @param message The collector's own words, as {@link Refused} holds them; without an answer
     *     what stood in its way.
     * @param retryAfter How long the collector asks to wait before that, or null when it asks for
     *     none.
     */
    record NotTaken(int status, String message, @Nullable Duration retryAfter)
            implements SendAnswer {}

    /**
     * The collector answered that it does not take the batch.
     *
     * @param status The HTTP status.
     * @param message The collector's own words, without control characters and cut to a fixed
     *     length; empty when it gave none.
     */
    record Refused(int status, String message) implements SendAnswer {}
}
