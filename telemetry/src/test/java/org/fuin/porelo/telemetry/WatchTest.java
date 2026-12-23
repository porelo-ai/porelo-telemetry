package org.fuin.porelo.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Harm: a collector that runs is taken for silent, because the machine was slow to ask it. */
class WatchTest {

    @Test
    void aLookThatStartsLateStillHasTimeToConnect() {
        assertThat(Watch.left(Duration.ZERO)).as("at once").isEqualTo(Watch.ASKING);
        assertThat(Watch.left(Duration.ofMillis(60))).as("late").isEqualTo(Duration.ofMillis(140));
        assertThat(Watch.left(Duration.ofMillis(199)))
                .as("almost too late")
                .isEqualTo(Duration.ofMillis(50));
        assertThat(Watch.left(Duration.ofSeconds(1)))
                .as("too late")
                .isEqualTo(Duration.ofMillis(50));
    }
}
