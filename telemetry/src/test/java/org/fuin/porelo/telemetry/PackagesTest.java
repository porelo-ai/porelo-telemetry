package org.fuin.porelo.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

class PackagesTest {

    @Test
    void everyPackageWithMainCodeIsNullMarked() throws Exception {
        final Set<String> packages = packagesOfMainCode();

        assertThat(packages).as("the packages found in the main code").isNotEmpty();
        for (final String name : packages) {
            final Class<?> info = Class.forName(name + ".package-info");
            assertThat(info.isAnnotationPresent(NullMarked.class))
                    .as("package %s carries @NullMarked", name)
                    .isTrue();
        }
    }

    private static Set<String> packagesOfMainCode() throws IOException, URISyntaxException {
        final Path location =
                Path.of(
                        AttributeKeys.class
                                .getProtectionDomain()
                                .getCodeSource()
                                .getLocation()
                                .toURI());
        if (Files.isDirectory(location)) {
            return scan(location);
        }
        try (FileSystem jar = FileSystems.newFileSystem(location)) {
            return scan(jar.getPath("/"));
        }
    }

    private static Set<String> scan(final Path root) throws IOException {
        final Set<String> packages = new TreeSet<>();
        try (Stream<Path> files = Files.walk(root)) {
            files.filter(file -> file.getFileName().toString().endsWith(".class"))
                    .filter(file -> !file.getFileName().toString().equals("module-info.class"))
                    .forEach(
                            file -> {
                                final Path parent = root.relativize(file).getParent();
                                if (parent != null) {
                                    packages.add(
                                            parent.toString()
                                                    .replace(
                                                            file.getFileSystem().getSeparator(),
                                                            "."));
                                }
                            });
        }
        return packages;
    }
}
