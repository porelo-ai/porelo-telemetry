package org.fuin.porelo.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Holds the library's keys to the agreed list. Harm: a key outside it carries what must not leave
 * the process, and one missing from it is lost.
 */
class AttributeKeysTest {

    private static final String LIST = "attribute-keys.txt";

    @Test
    void theLibraryHoldsNoKeyOutsideTheAgreedList() throws IOException {
        assertThat(without(AttributeKeys.ALL, agreed()))
                .as("keys the library holds and %s does not", LIST)
                .isEmpty();
    }

    @Test
    void theLibraryHoldsEveryKeyOfTheAgreedList() throws IOException {
        assertThat(without(agreed(), AttributeKeys.ALL))
                .as("keys %s holds and the library does not", LIST)
                .isEmpty();
    }

    private static Set<String> without(final Set<String> keys, final Set<String> known) {
        final Set<String> rest = new TreeSet<>(keys);
        rest.removeAll(known);
        return rest;
    }

    private static Set<String> agreed() throws IOException {
        try (InputStream in = AttributeKeysTest.class.getResourceAsStream(LIST)) {
            assertThat(in).as("the agreed list %s in the test resources", LIST).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8)
                    .lines()
                    .collect(Collectors.toCollection(TreeSet::new));
        }
    }
}
