package com.arcana.cloud.plugin;

import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.io.OutputStream;
import java.io.StringWriter;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Stream;

/**
 * Builds plugin JAR files from source code, so that no binary has to be committed.
 */
final class PluginJar {

    private final Manifest manifest = new Manifest();
    private final List<JavaFileObject> sources = new ArrayList<>();
    private final String key;

    private PluginJar(String key) {
        this.key = key;
        header(Attributes.Name.MANIFEST_VERSION.toString(), "1.0");
        header("Bundle-ManifestVersion", "2");
        header("Bundle-SymbolicName", key);
        header("Bundle-Version", "1.0.0");
        header("Arcana-Plugin-Key", key);
        header("Arcana-Plugin-Name", "Plugin " + key);
        header("Import-Package", "org.osgi.framework,com.arcana.cloud.plugin.extension,"
            + "com.arcana.cloud.plugin.version,org.springframework.web.bind.annotation");
    }

    static PluginJar plugin(String key) {
        return new PluginJar(key);
    }

    /** A plugin whose activator runs {@code start} and {@code stop} and registers {@code new Api(context)}. */
    static PluginJar withApi(String key, String apiBody) {
        return plugin(key).activator("""
            java.util.Hashtable<String, Object> properties = new java.util.Hashtable<>();
            properties.put("extension.type", "rest-extension");
            context.registerService(Object.class, new Api(context), properties);
            """, "").source("Api", """
            @com.arcana.cloud.plugin.extension.RestEndpointExtension(key = "api", path = "")
            @RestController
            public class Api {
                private final BundleContext context;
                public Api(BundleContext context) { this.context = context; }
                %s
            }
            """.formatted(apiBody));
    }

    PluginJar activator(String start, String stop) {
        header("Bundle-Activator", "sample.Activator");
        return source("Activator", """
            public class Activator implements BundleActivator {
                public void start(BundleContext context) throws Exception { %s }
                public void stop(BundleContext context) throws Exception { %s }
            }
            """.formatted(start, stop));
    }

    PluginJar header(String name, String value) {
        manifest.getMainAttributes().putValue(name, value);
        return this;
    }

    PluginJar source(String className, String code) {
        String text = """
            package sample;
            import org.osgi.framework.*;
            import org.springframework.web.bind.annotation.*;
            """ + code;
        sources.add(new SimpleJavaFileObject(
                URI.create("string:///sample/" + className + ".java"), JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return text;
            }
        });
        return this;
    }

    Path build(Path directory) throws IOException {
        Path classes = Files.createTempDirectory("plugin-classes");
        if (!sources.isEmpty()) {
            JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
            StringWriter errors = new StringWriter();
            boolean compiled = compiler.getTask(errors, null, null, List.of("-parameters", "-proc:none",
                "-classpath", System.getProperty("java.class.path"), "-d", classes.toString()), null, sources).call();
            if (!compiled) {
                throw new IllegalStateException(errors.toString());
            }
        }
        Path jar = Files.createDirectories(directory).resolve(key + ".jar");
        try (OutputStream out = Files.newOutputStream(jar);
             JarOutputStream zip = new JarOutputStream(out, manifest);
             Stream<Path> files = Files.walk(classes)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                zip.putNextEntry(new JarEntry(classes.relativize(file).toString().replace('\\', '/')));
                Files.copy(file, zip);
                zip.closeEntry();
            }
        }
        return jar;
    }

    static String sha256(Path file) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
    }
}
