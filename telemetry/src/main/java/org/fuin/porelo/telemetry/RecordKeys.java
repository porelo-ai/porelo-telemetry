package org.fuin.porelo.telemetry;

import java.util.Set;

/**
 * The closed lists of what a {@link RecordSender} may send, one for each signal. They are apart
 * from {@link AttributeKeys}, so that a program's own telemetry can never carry them.
 */
public final class RecordKeys {

    /** Every key a log record may carry. */
    public static final Set<String> LOGS =
            Set.of(
                    "gen_ai.usage.input_tokens",
                    "gen_ai.usage.output_tokens",
                    "porelo.project",
                    "porelo.record.kind",
                    "porelo.record.sequence",
                    "porelo.run.duration_seconds",
                    "porelo.run.id",
                    "porelo.run.outcome",
                    "porelo.run.requests",
                    "porelo.run.tool_calls",
                    "porelo.task.id",
                    "process.exit.code");

    /** Every key a span may carry. */
    public static final Set<String> SPANS =
            Set.of(
                    "porelo.project",
                    "porelo.record.sequence",
                    "porelo.run.id",
                    "porelo.run.outcome",
                    "porelo.task.id",
                    "process.exit.code");

    /** Every key a total may carry. */
    public static final Set<String> TOTALS =
            Set.of("gen_ai.token.type", "porelo.project", "porelo.run.outcome");

    /** Every name a total may have. */
    public static final Set<String> TOTAL_NAMES =
            Set.of(
                    "porelo.task.requests",
                    "porelo.task.run.time",
                    "porelo.task.runs",
                    "porelo.task.tokens",
                    "porelo.task.tool_calls");

    private RecordKeys() {}
}
