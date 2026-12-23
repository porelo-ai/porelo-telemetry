package org.fuin.porelo.telemetry;

import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * Runs the library's own work so that no failure of it, a missing class included, reaches the
 * program it serves.
 */
final class Quiet {

    private Quiet() {}

    /** Runs it; what it throws is dropped, since telemetry has nobody to tell. */
    static void run(final Runnable work) {
        try {
            work.run();
        } catch (final Throwable ignored) {
            // The program's own work goes on without this record.
        }
    }

    /** Asks for something; on a failure the other is given. */
    static <T> T ask(final Supplier<? extends T> question, final T otherwise) {
        try {
            return question.get();
        } catch (final Throwable ignored) {
            return otherwise;
        }
    }

    /** Asks for something that may be missing; on a failure it is. */
    static <T> @Nullable T orNull(final Supplier<? extends @Nullable T> question) {
        try {
            return question.get();
        } catch (final Throwable ignored) {
            return null;
        }
    }

    /** Starts a thread that never keeps the process alive. */
    static Thread thread(final String name, final Runnable work) {
        return Thread.ofPlatform().daemon().name("porelo-telemetry-" + name).start(work);
    }
}
