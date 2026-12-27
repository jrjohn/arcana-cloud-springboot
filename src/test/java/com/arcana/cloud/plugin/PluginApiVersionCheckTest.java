package com.arcana.cloud.plugin;

import com.arcana.cloud.plugin.runtime.PluginException;
import com.arcana.cloud.plugin.runtime.scanner.PluginManifest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PluginApiVersionCheckTest {

    @TempDir
    private Path directory;

    private PluginJar requiring(String annotation) {
        return PluginJar.plugin("versioned").source("Main",
            "@com.arcana.cloud.plugin.version.RequiresApiVersion(" + annotation + ") public class Main { }");
    }

    private String refusal(PluginJar jar) throws IOException {
        Path file = jar.build(directory);
        PluginException refused = assertThrows(PluginException.class,
            () -> PluginManifest.readCompatible(file, "1.2.0"));
        assertEquals(PluginException.Reason.REJECTED, refused.getReason());
        return refused.getMessage();
    }

    @Test
    void readsACompatiblePlugin() throws IOException {
        Path file = requiring("minimum = \"1.0.0\", maximum = \"1.5.0\"")
            .header("Arcana-Min-Platform-Version", "1.1.0").build(directory);
        PluginManifest manifest = PluginManifest.readCompatible(file, "1.2.0");
        assertEquals("versioned", manifest.key());
        assertEquals("1.0.0", manifest.version());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "minimum = \"1.1.0\"                     | needs plugin API 1.1.0 but the host provides 1.0.0",
        "minimum = \"1.0.1\"                     | needs plugin API 1.0.1 but the host provides 1.0.0",
        "minimum = \"2.0.0\"                     | needs plugin API 2.0.0 but the host provides 1.0.0",
        "minimum = \"0.9.0\"                     | needs plugin API 0.9.0 but the host provides 1.0.0",
        "minimum = \"1.0.0\", maximum = \"0.9\"  | supports plugin API up to 0.9 but the host provides 1.0.0",
        "minimum = \"latest\"                    | unreadable plugin API version"})
    void refusesAnotherApiVersion(String annotation, String reason) throws IOException {
        String message = refusal(requiring(annotation));
        assertTrue(message.contains("sample.Main") && message.contains(reason), message);
    }

    @ParameterizedTest
    @CsvSource({"1.3.0,needs platform 1.3.0", "new,unreadable platform version"})
    void refusesAnotherPlatformVersion(String minimum, String reason) throws IOException {
        String message = refusal(PluginJar.plugin("p").header("Arcana-Min-Platform-Version", minimum));
        assertTrue(message.contains(reason), message);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "../evil", "a/b", "{key}", ".hidden"})
    void refusesAKeyThatIsNoPlainName(String key) throws IOException {
        assertTrue(refusal(PluginJar.plugin("p").header("Arcana-Plugin-Key", key)).contains("Arcana-Plugin-Key"));
    }

    @Test
    void refusesAVersionThatIsNoPlainName() throws IOException {
        assertTrue(refusal(PluginJar.plugin("p").header("Bundle-Version", "1/../..")).contains("Bundle-Version"));
    }
}
