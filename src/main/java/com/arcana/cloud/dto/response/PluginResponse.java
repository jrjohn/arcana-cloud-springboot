package com.arcana.cloud.dto.response;

import java.time.Instant;

/**
 * An installed plugin.
 *
 * @param state the OSGi state, for example {@code INSTALLED}, {@code ACTIVE} or {@code RESOLVED} (stopped)
 */
public record PluginResponse(String key, String name, String version, String state, Instant installedAt) {
}
