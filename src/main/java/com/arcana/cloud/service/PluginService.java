package com.arcana.cloud.service;

import com.arcana.cloud.dto.response.PluginHealthResponse;
import com.arcana.cloud.dto.response.PluginResponse;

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
     */
    PluginResponse install(InputStream content);

    PluginResponse enable(String key);

    PluginResponse disable(String key);

    void uninstall(String key);

    PluginHealthResponse health();
}
