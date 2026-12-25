package com.arcana.cloud.service.impl;

import com.arcana.cloud.dto.response.PluginHealthResponse;
import com.arcana.cloud.dto.response.PluginResponse;
import com.arcana.cloud.plugin.lifecycle.PluginState;
import com.arcana.cloud.plugin.runtime.PluginManager;
import com.arcana.cloud.plugin.runtime.PluginManager.PluginStatus;
import com.arcana.cloud.service.PluginService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

@Service
@RequiredArgsConstructor
public class PluginServiceImpl implements PluginService {

    private final PluginManager pluginManager;

    @Override
    public List<PluginResponse> list() {
        return pluginManager.getStatuses().stream().map(PluginServiceImpl::toResponse).toList();
    }

    @Override
    public PluginResponse get(String key) {
        return toResponse(pluginManager.getStatus(key));
    }

    @Override
    public PluginResponse install(InputStream content) throws IOException {
        Path upload = Files.createTempFile("plugin-upload", ".jar");
        try {
            Files.copy(content, upload, StandardCopyOption.REPLACE_EXISTING);
            return toResponse(pluginManager.installPlugin(upload, currentUser()));
        } finally {
            Files.deleteIfExists(upload);
        }
    }

    @Override
    public PluginResponse enable(String key) {
        return toResponse(pluginManager.enablePlugin(key, currentUser()));
    }

    @Override
    public PluginResponse disable(String key) {
        return toResponse(pluginManager.disablePlugin(key, currentUser()));
    }

    @Override
    public void uninstall(String key) {
        pluginManager.uninstallPlugin(key, currentUser());
    }

    @Override
    public PluginHealthResponse health() {
        List<PluginStatus> plugins = pluginManager.getStatuses();
        int active = (int) plugins.stream().filter(plugin -> plugin.state() == PluginState.ACTIVE).count();
        return new PluginHealthResponse(pluginManager.isEnabled(), pluginManager.isRunning(),
            plugins.size(), active, pluginManager.getRefusedAtStartup(), pluginManager.getStartedAt());
    }

    private static PluginResponse toResponse(PluginStatus plugin) {
        return new PluginResponse(plugin.key(), plugin.name(), plugin.version(),
            plugin.state().name(), plugin.installedAt());
    }

    /** The user name for the audit log. */
    private static String currentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication == null ? "unknown" : authentication.getName();
    }
}
