package com.arcana.cloud.service.impl;

import com.arcana.cloud.service.PluginFileService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.regex.Pattern;

@Service
public class PluginFileServiceImpl implements PluginFileService {

    /** Letters, digits, dot, dash, underscore and plus; no separators and no leading dot. */
    private static final Pattern JAR_NAME = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9._+-]{0,200}\\.jar");
    private static final Pattern VERSION_SUFFIX = Pattern.compile("-\\d+\\.\\d+\\.\\d+.*");

    private final Path pluginsDirectory;

    public PluginFileServiceImpl(@Value("${arcana.plugin.plugins-directory:plugins}") String pluginsDirectory) {
        this.pluginsDirectory = Path.of(pluginsDirectory);
    }

    @Override
    public String store(String filename, InputStream content) throws IOException {
        if (filename == null || !JAR_NAME.matcher(filename).matches()) {
            throw new IllegalArgumentException("File must be a JAR file");
        }
        Files.createDirectories(pluginsDirectory);
        Files.copy(content, pluginsDirectory.resolve(filename), StandardCopyOption.REPLACE_EXISTING);

        String baseName = filename.substring(0, filename.length() - ".jar".length());
        return VERSION_SUFFIX.matcher(baseName).replaceFirst("");
    }
}
