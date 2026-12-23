package org.fuin.porelo.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Type;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Harm: a user that has to name an OpenTelemetry type, and breaks when its version moves. */
class PublicTypesTest {

    private static final String FOREIGN = "io.opentelemetry";

    /** Breaks the rule on purpose. */
    public interface Planted {
        List<io.opentelemetry.api.trace.Span> spans();
    }

    @Test
    void noTypeOfOpenTelemetryStandsInAPublicSignature() {
        final List<Class<?>> types =
                new ClassFileImporter()
                                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                                .importPackages("org.fuin.porelo.telemetry")
                                .stream()
                                .<Class<?>>map(each -> each.reflect())
                                .filter(PublicTypesTest::seen)
                                .toList();
        assertThat(types)
                .as("the public types found")
                .contains(Telemetry.class, TelemetryInMemory.FinishedSpan.class);
        assertThat(types.stream().flatMap(PublicTypesTest::signatures))
                .as("public signatures with a type of OpenTelemetry")
                .filteredOn(each -> each.contains(FOREIGN))
                .isEmpty();
    }

    @Test
    void aPlantedSignatureIsFound() {
        assertThat(signatures(Planted.class))
                .as("the signatures of a planted type")
                .anyMatch(each -> each.contains(FOREIGN));
    }

    private static boolean seen(final Class<?> type) {
        return Modifier.isPublic(type.getModifiers())
                && (type.getDeclaringClass() == null || seen(type.getDeclaringClass()));
    }

    private static Stream<String> signatures(final Class<?> type) {
        return Stream.of(
                        Stream.of(type.getDeclaredMethods())
                                .filter(each -> reachable(each.getModifiers()))
                                .map(Method::toGenericString),
                        Stream.of(type.getDeclaredConstructors())
                                .filter(each -> reachable(each.getModifiers()))
                                .map(Constructor::toGenericString),
                        Stream.of(type.getDeclaredFields())
                                .filter(each -> reachable(each.getModifiers()))
                                .map(Field::toGenericString),
                        Stream.of(type.getGenericInterfaces()).map(Type::getTypeName))
                .flatMap(each -> each);
    }

    private static boolean reachable(final int modifiers) {
        return Modifier.isPublic(modifiers) || Modifier.isProtected(modifiers);
    }
}
