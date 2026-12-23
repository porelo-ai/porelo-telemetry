package org.fuin.porelo.telemetry;

import org.jspecify.annotations.Nullable;

/** Prints lines and exports them with their trace, addresses cleaned. */
public interface Log {

    /**
     * Prints a line and exports it.
     *
     * @param text The line, in the program's own words.
     */
    void line(String text);

    /**
     * Prints a line whole and exports a part of it, where the rest repeats another's words.
     *
     * @param printed What is printed.
     * @param exported The part that is the program's own.
     */
    void line(String printed, String exported);

    /**
     * Gives this logger with every line under a given trace instead of the current one, such as for
     * a line written after its span has ended.
     *
     * @param trace The text of {@link Span#trace}; one that is none, or null, counts as no trace.
     * @return The logger.
     */
    Log under(@Nullable String trace);
}
