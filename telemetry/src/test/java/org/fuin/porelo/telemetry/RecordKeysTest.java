package org.fuin.porelo.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Holds what a record sender may send to the agreed lists. Harm: a key outside them carries what
 * must not leave the process, and one missing from them is lost.
 */
class RecordKeysTest {

    private static final String LIST = "record-keys.txt";

    @Test
    void theLibraryHoldsExactlyTheAgreedKeysAndNamesOfEachSignal() throws IOException {
        final List<String> held =
                Stream.of(
                                RecordKeys.LOGS.stream().map(each -> "log " + each),
                                RecordKeys.SPANS.stream().map(each -> "span " + each),
                                RecordKeys.TOTALS.stream().map(each -> "total " + each),
                                RecordKeys.TOTAL_NAMES.stream().map(each -> "name " + each))
                        .flatMap(each -> each)
                        .toList();
        assertThat(held)
                .as("what the library holds, against %s", LIST)
                .containsExactlyInAnyOrderElementsOf(agreed());
    }

    private static List<String> agreed() throws IOException {
        try (InputStream in = RecordKeysTest.class.getResourceAsStream(LIST)) {
            assertThat(in).as("the agreed list %s in the test resources", LIST).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }
    }
}
