package com.arcana.cloud.controller;

import com.arcana.cloud.service.PluginProxyService;
import com.arcana.cloud.service.PluginProxyService.PluginRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Collections;

/**
 * Proxy controller for plugin REST endpoints in layered/K8s HTTP mode.
 *
 * <p>When running in layered mode with HTTP protocol, plugins are hosted
 * on the Service Layer. This controller proxies plugin requests from the
 * Controller Layer to the Service Layer.</p>
 *
 * <p>URL pattern: /api/v1/plugins/{pluginKey}/** → Service Layer</p>
 */
@RestController
@RequestMapping(PluginProxyController.BASE_PATH)
@RequiredArgsConstructor
@Tag(name = "Plugin Proxy", description = "Proxy for plugin endpoints in layered mode")
@ConditionalOnProperty(name = "communication.protocol", havingValue = "http")
@ConditionalOnExpression("'${deployment.layer:}' == 'controller'")
public class PluginProxyController {

    static final String BASE_PATH = "/api/v1/proxy/plugins";

    private final PluginProxyService pluginProxyService;

    /**
     * Proxies GET requests to plugin endpoints.
     */
    @GetMapping("/{pluginKey}/**")
    @Operation(summary = "Proxy GET request to plugin")
    public ResponseEntity<String> proxyGet(
            @PathVariable String pluginKey,
            HttpServletRequest request) {
        return proxyRequest(pluginKey, request, HttpMethod.GET, null);
    }

    /**
     * Proxies POST requests to plugin endpoints.
     */
    @PostMapping("/{pluginKey}/**")
    @Operation(summary = "Proxy POST request to plugin")
    public ResponseEntity<String> proxyPost(
            @PathVariable String pluginKey,
            @RequestBody(required = false) String body,
            HttpServletRequest request) {
        return proxyRequest(pluginKey, request, HttpMethod.POST, body);
    }

    /**
     * Proxies PUT requests to plugin endpoints.
     */
    @PutMapping("/{pluginKey}/**")
    @Operation(summary = "Proxy PUT request to plugin")
    public ResponseEntity<String> proxyPut(
            @PathVariable String pluginKey,
            @RequestBody(required = false) String body,
            HttpServletRequest request) {
        return proxyRequest(pluginKey, request, HttpMethod.PUT, body);
    }

    /**
     * Proxies PATCH requests to plugin endpoints.
     */
    @PatchMapping("/{pluginKey}/**")
    @Operation(summary = "Proxy PATCH request to plugin")
    public ResponseEntity<String> proxyPatch(
            @PathVariable String pluginKey,
            @RequestBody(required = false) String body,
            HttpServletRequest request) {
        return proxyRequest(pluginKey, request, HttpMethod.PATCH, body);
    }

    /**
     * Proxies DELETE requests to plugin endpoints.
     */
    @DeleteMapping("/{pluginKey}/**")
    @Operation(summary = "Proxy DELETE request to plugin")
    public ResponseEntity<String> proxyDelete(
            @PathVariable String pluginKey,
            HttpServletRequest request) {
        return proxyRequest(pluginKey, request, HttpMethod.DELETE, null);
    }

    private ResponseEntity<String> proxyRequest(
            String pluginKey,
            HttpServletRequest request,
            HttpMethod method,
            String body) {
        return pluginProxyService.forward(new PluginRequest(
            pluginKey,
            pluginPath(request.getRequestURI(), pluginKey),
            request.getQueryString(),
            method,
            forwardedHeaders(request),
            body));
    }

    /**
     * Returns the part of the URI below the plugin key, or an empty string.
     */
    private static String pluginPath(String requestUri, String pluginKey) {
        String prefix = BASE_PATH + "/" + pluginKey;
        return requestUri.startsWith(prefix) ? requestUri.substring(prefix.length()) : "";
    }

    /**
     * Copies the request headers and adds the forwarding headers.
     */
    private static HttpHeaders forwardedHeaders(HttpServletRequest request) {
        HttpHeaders headers = new HttpHeaders();
        Collections.list(request.getHeaderNames()).forEach(name ->
            headers.addAll(name, Collections.list(request.getHeaders(name))));
        headers.set("X-Forwarded-For", request.getRemoteAddr());
        headers.set("X-Forwarded-Proto", request.getScheme());
        headers.set("X-Forwarded-Host", request.getServerName());
        return headers;
    }
}
