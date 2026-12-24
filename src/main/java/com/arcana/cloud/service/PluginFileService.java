package com.arcana.cloud.service;

import java.io.IOException;
import java.io.InputStream;

/**
 * Stores uploaded plugin files.
 */
public interface PluginFileService {

    /**
     * Stores a plugin JAR in the plugins directory, replacing a file with the same name.
     *
     * @param filename the name sent by the client; it must be a plain {@code *.jar} file name
     * @param content  the file content
     * @return the plugin key: the file name without version and extension
     * @throws IllegalArgumentException if the name is not a plain JAR file name
     * @throws IOException              if the file cannot be written
     */
    String store(String filename, InputStream content) throws IOException;
}
