package org.fuin.porelo.telemetry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Harm: a long line holds up the thread that writes it, or an address keeps its user. */
class PassingTest {

    private static final String LONG = "a".repeat(200_000);

    private static void isCleanedAtOnce(final String text, final String cleaned) {
        final String result =
                assertTimeoutPreemptively(Duration.ofSeconds(1), () -> Passing.cleaned(text));
        assertThat(result.equals(cleaned)).as("cleaned as expected").isTrue();
    }

    @Test
    void aLongTextWithoutAnAddressIsCleanedAtOnce() {
        isCleanedAtOnce(LONG, LONG);
    }

    @Test
    void aLongTextThatEndsLikeAnAddressIsCleanedAtOnce() {
        isCleanedAtOnce(LONG + "://", LONG + "://");
    }

    @Test
    void aLongTextBeforeAnAddressIsCleanedAtOnce() {
        isCleanedAtOnce(LONG + " https://example.org/path", LONG + " https://example.org");
    }

    @Test
    void anAddressRightBehindADigitOrASignIsCleanedToo() {
        assertThat(Passing.cleaned("9https://marker-value@example.org/x -http://example.org/y"))
                .as("what is left")
                .isEqualTo("9https://example.org -http://example.org");
    }
}
