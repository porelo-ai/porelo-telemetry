package org.fuin.porelo.telemetry;

import java.time.Duration;
import java.util.Map;

/** Durations of one kind of work, counted by the attributes they came with. */
@FunctionalInterface
public interface DurationMeasure {

    /**
     * Counts one duration.
     *
     * @param taken How long it took.
     * @param attributes Texts or whole numbers by keys of {@link AttributeKeys}; any other is
     *     dropped, and so is {@code porelo.task}, which no measure carries.
     */
    void record(Duration taken, Map<String, ?> attributes);
}
