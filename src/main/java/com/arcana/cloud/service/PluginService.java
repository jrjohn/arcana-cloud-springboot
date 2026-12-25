package com.arcana.cloud.service;

import com.arcana.cloud.dto.response.PluginHealthResponse;
import com.arcana.cloud.dto.response.PluginResponse;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/**
 * Manages the plugins that run in this server process.
 */
public interface PluginService {

    /** Returns the installed plugins; empty if the plugin system is off. */
    List<PluginResponse> list();

    PluginResponse get(String key);

    /**
     * Installs an uploaded plugin without starting it.
     *
     * @param content the plugin JAR file
     * @throws IOException if the upload cannot be read
     */
    PluginResponse install(InputStream content) throws IOException;

    PluginResponse enable(String key);

    PluginResponse disable(String key);

    void uninstall(String key);

    PluginHealthResponse health();
}
