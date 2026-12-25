package com.arcana.cloud.service;

import com.arcana.cloud.service.impl.PluginFileServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PluginFileServiceImplTest {

    @TempDir
    private Path root;
    private Path plugins;
    private PluginFileService service;

    @BeforeEach
    void setUp() {
        plugins = root.resolve("data/plugins");
        service = new PluginFileServiceImpl(plugins.toString());
    }

    private static InputStream content(String text) {
        return new ByteArrayInputStream(text.getBytes());
    }

    @Test
    void storesTheFileAndReturnsTheKeyWithoutVersion() throws IOException {
        assertEquals("audit-plugin", service.store("audit-plugin-1.2.3-SNAPSHOT.jar", content("one")));
        assertEquals("one", Files.readString(plugins.resolve("audit-plugin-1.2.3-SNAPSHOT.jar")));
    }

    @Test
    void replacesAFileWithTheSameName() throws IOException {
        service.store("audit.jar", content("one"));
        assertEquals("audit", service.store("audit.jar", content("two")));
        assertEquals("two", Files.readString(plugins.resolve("audit.jar")));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", ".jar", "notes.txt", "../evil.jar", "../../evil.jar", "/tmp/evil.jar",
        "a/evil.jar", "..\\evil.jar", ".hidden.jar", "evil.jar\n", "evil.jar\u0000.jar"})
    void refusesAnythingButAPlainJarName(String filename) throws IOException {
        assertThrows(IllegalArgumentException.class, () -> service.store(filename, content("x")));
        try (Stream<Path> files = Files.walk(root)) {
            assertEquals(0, files.filter(Files::isRegularFile).count());
        }
    }
}
