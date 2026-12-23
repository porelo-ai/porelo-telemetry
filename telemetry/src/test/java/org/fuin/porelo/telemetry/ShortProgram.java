package org.fuin.porelo.telemetry;

import java.time.Duration;
import java.util.Map;

/** A short process as a test starts it: it works, says so and ends. */
final class ShortProgram {

    private ShortProgram() {}

    public static void main(final String[] args) throws Exception {
        final Telemetry telemetry = Telemetry.process("short", "1", System.getenv());
        try (Span span = telemetry.span("work").start()) {
            telemetry.logger("log").line("worked");
            telemetry
                    .duration("porelo.command.duration")
                    .record(Duration.ofMillis(1), Map.of("porelo.command", "work"));
            System.out.println("ready");
            // The test says when the work is over, such as after it stopped the collector.
            span.put("process.exit.code", System.in.read());
        }
        System.out.println("done");
        telemetry.close();
    }
}
