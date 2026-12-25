package com.arcana.cloud.dto.response;

import java.time.Instant;

/**
 * State of the plugin system.
 *
 * @param enabled            whether it is switched on in the configuration
 * @param initialized        whether it is running
 * @param refusedAtStartup   files of the plugins directory that were refused or failed at startup
 * @param initializationTime when it started, or null
 */
public record PluginHealthResponse(boolean enabled, boolean initialized, int totalPlugins, int activePlugins,
                                   int refusedAtStartup, Instant initializationTime) {

    /** Without plugins the server is complete; with plugins they have to be running. */
    public boolean ready() {
        return !enabled || initialized;
    }
}
