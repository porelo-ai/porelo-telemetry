package org.fuin.porelo.telemetry;

import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.common.AttributesBuilder;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Decides what may leave the process: listed keys, names, and texts without addresses. */
final class Passing {

    static final String ERROR_TYPE = "error.type";

    /** One value for each task would make one series for each, so no measure carries it. */
    private static final String TASK = "porelo.task";

    /** What stands for a name that is none. */
    static final String OTHER = "_OTHER";

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_.$-]{1,128}");

    /**
     * An address. It is looked for only where a word begins; tried at each letter of a long word,
     * it would hold up its caller for long.
     */
    private static final Pattern ADDRESS =
            Pattern.compile("(?<![A-Za-z0-9+.-])([A-Za-z0-9+.-]+)://([^\\s/?#]*)(\\S*)");

    private static final Pattern WORD = Pattern.compile("[A-Za-z]{1,64}");

    private Passing() {}

    static boolean key(final String key) {
        return AttributeKeys.ALL.contains(key);
    }

    /** An error's name as it is; a sentence, such as an error's message, becomes another word. */
    static String errorName(final String name) {
        return NAME.matcher(name).matches() ? name : OTHER;
    }

    /** An error's name the other side of a call chose, which may be anything. */
    static String othersErrorName(final String name) {
        return WORD.matcher(name).matches() ? name : OTHER;
    }

    /** The name of a failure's class, never its message. */
    static String errorName(final Throwable failure) {
        final String name = failure.getClass().getName();
        return errorName(name.substring(name.lastIndexOf('.') + 1));
    }

    /** Leaves of each address its scheme, host and port. */
    static String cleaned(final String text) {
        if (!text.contains("://")) {
            return text;
        }
        return ADDRESS.matcher(text)
                .replaceAll(
                        match -> {
                            final String authority = match.group(2);
                            // A user's password may hold a slash, which then looks like the path.
                            final String host =
                                    match.group(3).contains("@")
                                            ? "[address]"
                                            : authority.substring(authority.lastIndexOf('@') + 1);
                            return Matcher.quoteReplacement(match.group(1) + "://" + host);
                        });
    }

    /** The attributes under the keys of a closed list. */
    static Attributes listed(final Set<String> keys, final Map<String, ?> given) {
        final AttributesBuilder kept = Attributes.builder();
        given.forEach((key, value) -> keep(kept, keys, key, value));
        return kept.build();
    }

    /** The attributes of a span's event. */
    static Attributes attributes(final Map<String, ?> given) {
        return listed(AttributeKeys.ALL, given);
    }

    /** The attributes of a measure. */
    static Attributes measured(final Map<String, ?> given) {
        final AttributesBuilder kept = Attributes.builder();
        given.forEach(
                (key, value) -> {
                    if (!TASK.equals(key)) {
                        keep(kept, AttributeKeys.ALL, key, value);
                    }
                });
        return kept.build();
    }

    private static void keep(
            final AttributesBuilder kept,
            final Set<String> keys,
            final String key,
            final Object value) {
        if (!keys.contains(key)) {
            return;
        }
        switch (value) {
            case String text -> kept.put(key, text(key, text));
            case Long number -> kept.put(key, number);
            case Integer number -> kept.put(key, number.longValue());
            default -> {
                // Any other type may hold more than its caller meant to say.
            }
        }
    }

    /** A value as it may leave under its key. */
    static String text(final String key, final String value) {
        return ERROR_TYPE.equals(key) ? errorName(value) : cleaned(value);
    }
}
