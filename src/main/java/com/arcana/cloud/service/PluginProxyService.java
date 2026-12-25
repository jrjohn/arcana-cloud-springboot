package com.arcana.cloud.service;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

/**
 * Forwards plugin requests from the Controller Layer to the Service Layer.
 */
public interface PluginProxyService {

    /**
     * Forwards one request and returns the answer of the Service Layer, or 502 if it cannot be reached.
     */
    ResponseEntity<String> forward(PluginRequest request);

    /**
     * A request for a plugin endpoint.
     *
     * @param pluginKey the plugin
     * @param path      the path below the plugin, empty or starting with a slash
     * @param query     the raw query string, or null
     * @param method    the HTTP method
     * @param headers   the headers to send; hop-by-hop headers are dropped
     * @param body      the body, or null
     */
    record PluginRequest(String pluginKey, String path, String query,
                         HttpMethod method, HttpHeaders headers, String body) {
    }
}
