package org.fuin.porelo.telemetry;

import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * One piece of work in a trace. It may be used and closed from any thread; once closed, every call
 * does nothing.
 */
public interface Span extends AutoCloseable {

    /**
     * Sets an attribute.
     *
     * @param key A key of {@link AttributeKeys}; any other is dropped.
     * @param value The value.
     * @return This.
     */
    Span put(String key, String value);

    /**
     * Sets an attribute.
     *
     * @param key A key of {@link AttributeKeys}; any other is dropped.
     * @param value The value.
     * @return This.
     */
    Span put(String key, long value);

    /**
     * Notes that something happened now.
     *
     * @param name Fixed words of the program.
     * @param attributes Texts or whole numbers by keys of {@link AttributeKeys}; any other is
     *     dropped.
     * @return This.
     */
    Span event(String name, Map<String, ?> attributes);

    /**
     * Says that the work failed.
     *
     * @param errorType The error's name, never its message.
     * @return This.
     */
    Span failed(String errorType);

    /**
     * Gives this span's trace, to be sent with a plain request or to a started program.
     *
     * @return The text of a {@code traceparent}, or null when nothing is recorded.
     */
    @Nullable String trace();

    /** Ends it and makes the earlier span current again on the thread that started it. */
    @Override
    void close();
}
