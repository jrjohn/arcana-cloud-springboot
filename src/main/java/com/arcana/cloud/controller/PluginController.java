package com.arcana.cloud.controller;

import com.arcana.cloud.dto.response.ApiResponse;
import com.arcana.cloud.dto.response.PluginHealthResponse;
import com.arcana.cloud.dto.response.PluginResponse;
import com.arcana.cloud.exception.ValidationException;
import com.arcana.cloud.service.PluginService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;

/**
 * Management of the plugins of this server process, for administrators.
 *
 * <p>The endpoints that plugins contribute are not here but under {@code /api/v1/ext/{pluginKey}}.</p>
 */
@RestController
@RequestMapping("/api/v1/plugins")
@Tag(name = "Plugins", description = "Plugin management APIs")
@ConditionalOnExpression("'${deployment.layer:}' == '' or '${deployment.layer:}' == 'controller' or '${deployment.layer:}' == 'service'")
@RequiredArgsConstructor
public class PluginController {

    private final PluginService pluginService;

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "List all plugins")
    public ResponseEntity<ApiResponse<List<PluginResponse>>> listPlugins() {
        return ResponseEntity.ok(ApiResponse.success(pluginService.list(), "Plugins retrieved successfully"));
    }

    @GetMapping("/{key}")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Get plugin details")
    public ResponseEntity<ApiResponse<PluginResponse>> getPlugin(@PathVariable String key) {
        return ResponseEntity.ok(ApiResponse.success(pluginService.get(key), "Plugin retrieved successfully"));
    }

    @PostMapping("/install")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Install a trusted plugin JAR without starting it")
    public ResponseEntity<ApiResponse<PluginResponse>> installPlugin(@RequestParam("file") MultipartFile file)
            throws IOException {
        String filename = file.getOriginalFilename();
        if (file.isEmpty()) {
            throw new ValidationException("No file provided");
        }
        if (filename == null || !filename.endsWith(".jar")) {
            throw new ValidationException("File must be a JAR file");
        }
        try (InputStream content = file.getInputStream()) {
            return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(pluginService.install(content), "Plugin installed successfully"));
        }
    }

    @PostMapping("/{key}/enable")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Start a plugin")
    public ResponseEntity<ApiResponse<PluginResponse>> enablePlugin(@PathVariable String key) {
        return ResponseEntity.ok(ApiResponse.success(pluginService.enable(key), "Plugin enabled successfully"));
    }

    @PostMapping("/{key}/disable")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Stop a plugin")
    public ResponseEntity<ApiResponse<PluginResponse>> disablePlugin(@PathVariable String key) {
        return ResponseEntity.ok(ApiResponse.success(pluginService.disable(key), "Plugin disabled successfully"));
    }

    @DeleteMapping("/{key}")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Stop a plugin and delete its file")
    public ResponseEntity<ApiResponse<Void>> uninstallPlugin(@PathVariable String key) {
        pluginService.uninstall(key);
        return ResponseEntity.ok(ApiResponse.success(null, "Plugin uninstalled successfully"));
    }

    @GetMapping("/health")
    @Operation(summary = "Plugin system health check")
    public ResponseEntity<ApiResponse<PluginHealthResponse>> getHealth() {
        PluginHealthResponse health = pluginService.health();
        String message = health.enabled() ? "Plugin system enabled" : "Plugin system disabled";
        return ResponseEntity.status(statusOf(health)).body(ApiResponse.success(health, message));
    }

    @GetMapping("/health/ready")
    @Operation(summary = "Plugin readiness check")
    public ResponseEntity<Map<String, Object>> getReadiness() {
        PluginHealthResponse health = pluginService.health();
        return ResponseEntity.status(statusOf(health)).body(Map.of(
            "status", health.ready() ? "UP" : "DOWN",
            "pluginSystemEnabled", health.enabled(),
            "pluginsInitialized", health.initialized(),
            "pluginCount", health.totalPlugins()));
    }

    @GetMapping("/health/live")
    @Operation(summary = "Plugin liveness check")
    public ResponseEntity<Map<String, Object>> getLiveness() {
        return ResponseEntity.ok(Map.of("status", "UP", "pluginSystemEnabled", pluginService.health().enabled()));
    }

    private static HttpStatus statusOf(PluginHealthResponse health) {
        return health.ready() ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE;
    }
}
