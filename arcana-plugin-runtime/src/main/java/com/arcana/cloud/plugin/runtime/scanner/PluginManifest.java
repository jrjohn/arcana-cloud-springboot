package com.arcana.cloud.plugin.runtime.scanner;

import com.arcana.cloud.plugin.runtime.PluginException;
import com.arcana.cloud.plugin.runtime.PluginException.Reason;
import com.arcana.cloud.plugin.version.PluginApiVersion;
import com.arcana.cloud.plugin.version.RequiresApiVersion;
import org.springframework.core.annotation.MergedAnnotation;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.type.classreading.MetadataReaderFactory;
import org.springframework.core.type.classreading.SimpleMetadataReaderFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.regex.Pattern;

/**
 * What a plugin file says about itself, read without running any of its code.
 *
 * @param key                the plugin key ({@code Arcana-Plugin-Key})
 * @param name               the display name
 * @param version            the bundle version
 * @param minPlatformVersion the lowest platform version, or null if not declared
 */
public record PluginManifest(String key, String name, String version, String minPlatformVersion) {

    /** The key becomes part of a URL and of a file name. */
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,99}");
    private static final Pattern VERSION = Pattern.compile("[0-9A-Za-z][0-9A-Za-z._-]{0,49}");

    /**
     * Reads a plugin file and refuses it if it is not a plugin or does not fit this host.
     *
     * @param jar             the plugin file
     * @param platformVersion the platform version of this host
     * @return the description of the plugin
     * @throws PluginException if the file is not a usable plugin or is incompatible
     */
    public static PluginManifest readCompatible(Path jar, String platformVersion) {
        try (JarFile file = new JarFile(jar.toFile())) {
            PluginManifest manifest = read(file.getManifest());
            manifest.checkPlatform(platformVersion);
            checkApiVersion(file);
            return manifest;
        } catch (IOException e) {
            throw new PluginException(Reason.REJECTED, "Not a readable JAR file", e);
        }
    }

    private static PluginManifest read(Manifest manifest) {
        Attributes attributes = manifest == null ? new Attributes() : manifest.getMainAttributes();
        String key = attributes.getValue("Arcana-Plugin-Key");
        if (key == null || !KEY.matcher(key).matches()) {
            throw new PluginException(Reason.REJECTED, "Not a plugin: Arcana-Plugin-Key is missing or invalid");
        }
        String version = attributes.getValue("Bundle-Version");
        if (version == null || !VERSION.matcher(version).matches()) {
            throw new PluginException(Reason.REJECTED, "Plugin " + key + " has a missing or invalid Bundle-Version");
        }
        String name = attributes.getValue("Arcana-Plugin-Name");
        return new PluginManifest(key, name == null ? key : name, version,
            attributes.getValue("Arcana-Min-Platform-Version"));
    }

    private void checkPlatform(String platformVersion) {
        if (minPlatformVersion == null) {
            return;
        }
        try {
            if (PluginApiVersion.isAtLeast(platformVersion, minPlatformVersion)) {
                return;
            }
        } catch (IllegalArgumentException e) {
            throw new PluginException(Reason.REJECTED,
                "Plugin " + key + " declares an unreadable platform version: " + minPlatformVersion, e);
        }
        throw new PluginException(Reason.REJECTED, "Plugin " + key + " needs platform "
            + minPlatformVersion + " but this is " + platformVersion);
    }

    /** Checks {@code @RequiresApiVersion} on every class of the file. */
    private static void checkApiVersion(JarFile file) throws IOException {
        MetadataReaderFactory readers = new SimpleMetadataReaderFactory(PluginManifest.class.getClassLoader());
        List<JarEntry> entries = Collections.list(file.entries());
        for (JarEntry entry : entries) {
            if (!entry.getName().endsWith(".class") || entry.getName().endsWith("module-info.class")) {
                continue;
            }
            MergedAnnotation<RequiresApiVersion> required = requirement(file, entry, readers);
            if (required.isPresent()) {
                PluginApiVersion.incompatibility(required.getString("minimum"), required.getString("maximum"))
                    .ifPresent(reason -> {
                        throw new PluginException(Reason.REJECTED, "Incompatible plugin: "
                            + entry.getName().replace('/', '.').replace(".class", "") + " " + reason);
                    });
            }
        }
    }

    private static MergedAnnotation<RequiresApiVersion> requirement(
            JarFile file, JarEntry entry, MetadataReaderFactory readers) throws IOException {
        try (InputStream content = file.getInputStream(entry)) {
            return readers.getMetadataReader(new ByteArrayResource(content.readAllBytes()))
                .getAnnotationMetadata().getAnnotations().get(RequiresApiVersion.class);
        } catch (RuntimeException | IOException e) {
            throw new PluginException(Reason.REJECTED, "Unreadable class in plugin: " + entry.getName(), e);
        }
    }
}
