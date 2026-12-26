package com.arcana.cloud.plugin.runtime.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Configuration properties for the plugin system.
 */
@Component
@ConfigurationProperties(prefix = "arcana.plugin")
public class PluginConfiguration {

    /**
     * Whether the plugin system is enabled. Plugins run in the server process without a sandbox.
     */
    private boolean enabled = false;

    /**
     * Directory containing plugin bundles.
     */
    private String pluginsDirectory = "plugins";

    /**
     * Directory for Felix framework cache.
     */
    private String cacheDir = "plugins/.cache";

    /**
     * Platform version string.
     */
    private String platformVersion = "1.0.0";

    /**
     * Whether to install the files of the plugins directory at startup.
     */
    private boolean autoInstall = true;

    /**
     * Whether to start the plugins installed at startup.
     */
    private boolean autoStart = true;

    /**
     * Maximum time to wait for plugin operations.
     */
    private long operationTimeout = 30000;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getPluginsDirectory() {
        return pluginsDirectory;
    }

    public void setPluginsDirectory(String pluginsDirectory) {
        this.pluginsDirectory = pluginsDirectory;
    }

    /** Returns the plugins directory as an absolute path. */
    public Path pluginsPath() {
        return Paths.get(pluginsDirectory).toAbsolutePath();
    }

    public String getCacheDir() {
        return cacheDir;
    }

    public void setCacheDir(String cacheDir) {
        this.cacheDir = cacheDir;
    }

    /** Returns the cache directory as an absolute path. */
    public Path cachePath() {
        return Paths.get(cacheDir).toAbsolutePath();
    }

    public String getPlatformVersion() {
        return platformVersion;
    }

    public void setPlatformVersion(String platformVersion) {
        this.platformVersion = platformVersion;
    }

    public boolean isAutoInstall() {
        return autoInstall;
    }

    public void setAutoInstall(boolean autoInstall) {
        this.autoInstall = autoInstall;
    }

    public boolean isAutoStart() {
        return autoStart;
    }

    public void setAutoStart(boolean autoStart) {
        this.autoStart = autoStart;
    }

    public long getOperationTimeout() {
        return operationTimeout;
    }

    public void setOperationTimeout(long operationTimeout) {
        this.operationTimeout = operationTimeout;
    }

    /**
     * Ensures required directories exist.
     */
    public void ensureDirectoriesExist() throws IOException {
        Files.createDirectories(pluginsPath());
        Files.createDirectories(cachePath());
    }
}
