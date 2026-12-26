package com.arcana.cloud.plugin.runtime;

import com.arcana.cloud.plugin.api.Plugin;
import com.arcana.cloud.plugin.lifecycle.PluginState;
import com.arcana.cloud.plugin.runtime.PluginException.Reason;
import com.arcana.cloud.plugin.runtime.config.PluginConfiguration;
import com.arcana.cloud.plugin.runtime.security.PluginAuditService;
import com.arcana.cloud.plugin.runtime.security.PluginSecurityConfig;
import com.arcana.cloud.plugin.runtime.security.PluginSignatureVerifier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.support.GenericApplicationContext;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs the manager with a real Felix framework and bundles that contain only a manifest.
 */
class PluginManagerTest {

    @TempDir
    private Path directory;

    private final PluginConfiguration config = new PluginConfiguration();
    private final PluginSecurityConfig security = new PluginSecurityConfig();
    private final GenericApplicationContext context = new GenericApplicationContext();
    private PluginManager manager;

    @BeforeEach
    void setUp() throws Exception {
        config.setEnabled(true);
        config.setPluginsDirectory(directory.resolve("plugins").toString());
        config.setCacheDir(directory.resolve("cache").toString());
        security.setTrustedCertificatesPath(directory.resolve("certs").toString());
        context.refresh();
        security.setAllowedSha256(Set.of(trustedJar("a"), trustedJar("b")));
        manager = newManager();
    }

    private PluginManager newManager() {
        return new PluginManager(config, security, new PluginSignatureVerifier(security),
            new PluginAuditService(security), context,
            new DefaultListableBeanFactory().getBeanProvider(PluginEndpointRegistrar.class));
    }

    @AfterEach
    void stop() {
        manager.stop();
        context.close();
    }

    private Path file(String key) {
        return directory.resolve(key + ".jar");
    }

    /** Builds a plugin and returns its digest. */
    private String trustedJar(String key) throws Exception {
        Manifest manifest = new Manifest();
        Attributes headers = manifest.getMainAttributes();
        headers.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        headers.putValue("Bundle-ManifestVersion", "2");
        headers.putValue("Bundle-SymbolicName", key);
        headers.putValue("Bundle-Version", "1.0.0");
        headers.putValue("Arcana-Plugin-Key", key);
        try (OutputStream out = Files.newOutputStream(file(key));
             JarOutputStream zip = new JarOutputStream(out, manifest)) {
            zip.finish();
        }
        return HexFormat.of().formatHex(
            MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file(key))));
    }

    private void assertRefused(Reason reason, Runnable operation) {
        assertEquals(reason, assertThrows(PluginException.class, operation::run).getReason());
    }

    @Test
    void isOffByDefault() {
        assertFalse(new PluginConfiguration().isEnabled());
        config.setEnabled(false);
        assertFalse(manager.isAutoStartup());
        assertRefused(Reason.UNAVAILABLE, () -> manager.enablePlugin("a", "admin"));
        assertEquals(PluginState.UNINSTALLED, manager.getPluginState("a"));
        assertTrue(manager.getPlugins().isEmpty());
        assertTrue(manager.getExtensions(Plugin.class, "a").isEmpty());
        assertNull(manager.getStartedAt());
    }

    @Test
    void installsStartsStopsAndRemoves() {
        manager.start();
        manager.start();
        assertEquals(PluginState.INSTALLED, manager.installPlugin(file("a"), "admin").state());
        assertEquals(PluginState.ACTIVE, manager.enablePlugin("a", "admin").state());
        assertEquals(PluginState.ACTIVE, manager.enablePlugin("a", "admin").state());
        assertEquals(1, manager.getStatuses().size());
        assertTrue(manager.getEnabledPlugins().isEmpty());
        assertTrue(manager.getPlugin("a").isEmpty());
        assertEquals(PluginState.RESOLVED, manager.disablePlugin("a", "admin").state());
        manager.uninstallPlugin("a", "admin");
        assertFalse(manager.isPluginInstalled("a"));
        assertRefused(Reason.NOT_FOUND, () -> manager.getStatus("a"));
    }

    @Test
    void storedPluginRunsAgainAfterARestart() {
        manager.start();
        manager.installPlugin(file("a"), "admin");
        manager.stop();
        assertFalse(manager.isRunning());
        manager.start();
        assertTrue(manager.isPluginEnabled("a"));
    }

    @Test
    void withoutAnyTrustNothingIsLoaded() throws Exception {
        Files.createDirectories(directory.resolve("plugins"));
        Files.copy(file("a"), directory.resolve("plugins/a.jar"));
        security.setAllowedSha256(Set.of());
        manager = newManager();
        manager.start();
        assertTrue(manager.isRunning());
        assertTrue(manager.getStatuses().isEmpty());
        assertEquals(1, manager.getRefusedAtStartup());
    }

    @Test
    void enforcesTheLimits() throws Exception {
        security.setMaxPluginCount(1);
        manager.start();
        manager.installPlugin(file("a"), "admin");
        assertRefused(Reason.REJECTED, () -> manager.installPlugin(file("b"), "admin"));
        security.setMaxPluginSizeBytes(10);
        assertRefused(Reason.REJECTED, () -> manager.installPlugin(file("b"), "admin"));
        try (Stream<Path> staged = Files.list(directory.resolve("cache/staging"))) {
            assertEquals(0, staged.count());
        }
    }

    @Test
    void anUploadIsCheckedLikeAFileAndLeavesNothingBehind() throws IOException {
        manager.start();
        try (InputStream content = Files.newInputStream(file("a"))) {
            assertEquals(PluginState.INSTALLED, manager.installPlugin(content, "admin").state());
        }
        assertTrue(manager.isPluginInstalled("a"));
        assertRefused(Reason.REJECTED,
            () -> manager.installPlugin(new ByteArrayInputStream(new byte[] {1, 2, 3}), "admin"));
        assertRefused(Reason.FAILED, () -> manager.installPlugin(directory.resolve("missing.jar"), "admin"));
        try (Stream<Path> staged = Files.list(directory.resolve("cache/staging"))) {
            assertEquals(0, staged.count());
        }
    }

    @Test
    void aFrameworkThatCannotStartLeavesTheServerRunning() throws IOException {
        Files.writeString(directory.resolve("cache"), "a file, not a directory");
        manager.start();
        assertFalse(manager.isRunning());
        assertRefused(Reason.UNAVAILABLE, () -> manager.getStatus("a"));
    }
}
