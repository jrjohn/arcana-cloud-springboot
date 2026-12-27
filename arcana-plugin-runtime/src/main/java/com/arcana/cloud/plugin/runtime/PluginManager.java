package com.arcana.cloud.plugin.runtime;

import com.arcana.cloud.plugin.api.Plugin;
import com.arcana.cloud.plugin.api.PluginAccessor;
import com.arcana.cloud.plugin.lifecycle.PluginState;
import com.arcana.cloud.plugin.runtime.PluginException.Reason;
import com.arcana.cloud.plugin.runtime.bridge.SpringOSGiBridge;
import com.arcana.cloud.plugin.runtime.config.PluginConfiguration;
import com.arcana.cloud.plugin.runtime.osgi.FelixFrameworkFactory;
import com.arcana.cloud.plugin.runtime.osgi.OSGiPluginManager;
import com.arcana.cloud.plugin.runtime.scanner.PluginManifest;
import com.arcana.cloud.plugin.runtime.security.PluginAuditService;
import com.arcana.cloud.plugin.runtime.security.PluginSecurityConfig;
import com.arcana.cloud.plugin.runtime.security.PluginSignatureVerifier;
import com.arcana.cloud.plugin.runtime.security.PluginSignatureVerifier.VerificationResult;
import org.osgi.framework.BundleException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationContext;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * Runs the plugins of this server: starts the OSGi framework, loads the trusted files of the plugins directory
 * and carries out the operations of the management API.
 *
 * <p>It starts before the web server accepts requests and stops after that has drained. A plugin that is
 * refused or fails is logged and left out; it does not stop the server.</p>
 */
@Component
public class PluginManager implements PluginAccessor, SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(PluginManager.class);

    private static final String SYSTEM = "system";
    private static final String REST_EXTENSION = "rest-extension";

    private final PluginConfiguration config;
    private final PluginSecurityConfig securityConfig;
    private final PluginSignatureVerifier verifier;
    private final PluginAuditService audit;
    private final ApplicationContext applicationContext;
    private final ObjectProvider<PluginEndpointRegistrar> endpointRegistrar;

    private final Map<String, InstalledPlugin> plugins = new ConcurrentHashMap<>();
    private FelixFrameworkFactory frameworkFactory;
    private OSGiPluginManager bundles;
    private SpringOSGiBridge bridge;
    private ExtensionRegistry extensionRegistry;
    private volatile int refusedAtStartup;
    private volatile Instant startedAt;
    private volatile boolean running;

    public PluginManager(PluginConfiguration config,
                         PluginSecurityConfig securityConfig,
                         PluginSignatureVerifier verifier,
                         PluginAuditService audit,
                         ApplicationContext applicationContext,
                         ObjectProvider<PluginEndpointRegistrar> endpointRegistrar) {
        this.config = config;
        this.securityConfig = securityConfig;
        this.verifier = verifier;
        this.audit = audit;
        this.applicationContext = applicationContext;
        this.endpointRegistrar = endpointRegistrar;
    }

    private record InstalledPlugin(PluginManifest manifest, Path file, Instant installedAt) {
    }

    /**
     * An installed plugin as shown to administrators.
     */
    public record PluginStatus(String key, String name, String version, PluginState state, Instant installedAt) {
    }

    // Lifecycle

    @Override
    public boolean isAutoStartup() {
        return config.isEnabled();
    }

    /** Lower than the web server: started before it, stopped after it. */
    @Override
    public int getPhase() {
        return 0;
    }

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        log.info("Starting the plugin system; plugins run in this process without a sandbox. Directory: {}",
            config.pluginsPath());
        if (!verifier.canTrustAnything()) {
            log.warn("No plugin will be loaded: set arcana.plugin.security.allowed-sha256 or trusted-certificates-path");
        }
        try {
            config.ensureDirectoriesExist();
            frameworkFactory = new FelixFrameworkFactory(
                config.cachePath().resolve("felix"), config.pluginsPath(), config.getPlatformVersion());
            frameworkFactory.createAndStart();
            bundles = new OSGiPluginManager(frameworkFactory.getSystemBundleContext(), config.getOperationTimeout());
            bridge = new SpringOSGiBridge(
                applicationContext, frameworkFactory.getSystemBundleContext(), securityConfig, audit);
            bridge.exportPlatformServices();
            extensionRegistry = new ExtensionRegistry(frameworkFactory.getSystemBundleContext());
        } catch (BundleException | IOException | RuntimeException e) {
            log.error("The plugin system could not start; the server runs without plugins", e);
            if (frameworkFactory != null) {
                frameworkFactory.stop(config.getOperationTimeout());
            }
            return;
        }
        running = true;
        startedAt = Instant.now();
        if (config.isAutoInstall()) {
            loadPluginsDirectory();
        }
        log.info("Plugin system started with {} plugins; {} files were refused or failed",
            plugins.size(), refusedAtStartup);
    }

    private void loadPluginsDirectory() {
        refusedAtStartup = 0;
        for (Path file : pluginFiles()) {
            try {
                String key = installFile(file, file, SYSTEM).key();
                if (config.isAutoStart()) {
                    enablePlugin(key, SYSTEM);
                }
            } catch (PluginException e) {
                refusedAtStartup++;
                log.error("Plugin file {} is not running: {}", file.getFileName(), e.getMessage(), e.getCause());
            }
        }
    }

    private List<Path> pluginFiles() {
        try (Stream<Path> files = Files.list(config.pluginsPath())) {
            return files.filter(file -> file.getFileName().toString().endsWith(".jar") && Files.isRegularFile(file))
                .sorted().toList();
        } catch (IOException e) {
            log.error("Cannot read the plugins directory", e);
            return List.of();
        }
    }

    @Override
    public synchronized void stop() {
        if (!running) {
            return;
        }
        running = false;
        plugins.keySet().forEach(this::withdrawEndpoints);
        bridge.destroy();
        frameworkFactory.stop(config.getOperationTimeout());
        plugins.clear();
        log.info("Plugin system stopped");
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    // Management

    /**
     * Installs an uploaded plugin and keeps its file in the plugins directory. It is not started.
     *
     * @param upload the plugin file
     * @param actor  who asked for it, for the audit log
     * @return the installed plugin
     */
    public synchronized PluginStatus installPlugin(Path upload, String actor) {
        ensureRunning();
        return installFile(upload, null, actor);
    }

    /**
     * Installs an uploaded plugin. The content goes straight into the private staging directory, never through
     * the shared temporary directory of the machine.
     *
     * @param upload the content of the plugin file; the caller closes it
     * @param actor  who asked for it, for the audit log
     * @return the installed plugin
     */
    public synchronized PluginStatus installPlugin(InputStream upload, String actor) {
        ensureRunning();
        return install(upload, "upload", null, actor);
    }

    private PluginStatus installFile(Path file, Path stored, String actor) {
        String name = file.getFileName().toString();
        try (InputStream content = Files.newInputStream(file)) {
            return install(content, name, stored, actor);
        } catch (IOException e) {
            audit.logInstall(name, null, actor, false, e.getMessage());
            throw new PluginException(Reason.FAILED, "Plugin " + name + " could not be read", e);
        }
    }

    /** Installs from a private copy, so that the bytes checked are the bytes loaded. */
    private PluginStatus install(InputStream source, String name, Path stored, String actor) {
        Path copy = null;
        String key = name;
        Path target = stored;
        try {
            copy = privateCopy(source);
            requireTrusted(copy, key);
            PluginManifest manifest = PluginManifest.readCompatible(copy, config.getPlatformVersion());
            key = manifest.key();
            requireFree(key);
            try (InputStream content = Files.newInputStream(copy)) {
                bundles.installPlugin(key, content);
            }
            if (target == null) {
                target = config.pluginsPath().resolve(key + "-" + manifest.version() + ".jar");
                store(copy, target, key);
            }
            plugins.put(key, new InstalledPlugin(manifest, target, Instant.now()));
            audit.logInstall(key, manifest.version(), actor, true, "installed");
            return status(key);
        } catch (PluginException e) {
            audit.logInstall(key, null, actor, false, e.getMessage());
            throw e;
        } catch (BundleException | IOException e) {
            audit.logInstall(key, null, actor, false, e.getMessage());
            throw new PluginException(Reason.FAILED, "Plugin " + key + " could not be installed", e);
        } finally {
            deleteQuietly(copy);
        }
    }

    private Path privateCopy(InputStream in) throws IOException {
        Path staging = Files.createDirectories(config.cachePath().resolve("staging"));
        Path copy = Files.createTempFile(staging, "plugin", ".jar");
        long limit = securityConfig.getMaxPluginSizeBytes();
        try (var out = Files.newOutputStream(copy)) {
            byte[] buffer = new byte[8192];
            long total = 0;
            for (int read = in.read(buffer); read >= 0; read = in.read(buffer)) {
                total += read;
                if (total > limit) {
                    throw new PluginException(Reason.REJECTED, "The file is larger than " + limit + " bytes");
                }
                out.write(buffer, 0, read);
            }
            return copy;
        } catch (IOException | PluginException e) {
            deleteQuietly(copy);
            throw e;
        }
    }

    private void requireTrusted(Path copy, String fileName) {
        VerificationResult result = verifier.verify(copy);
        audit.logSignatureVerification(fileName, result.verified(), result.message());
        if (!result.verified()) {
            throw new PluginException(Reason.REJECTED, "The file is not trusted: " + result.message());
        }
    }

    private void requireFree(String key) {
        if (plugins.containsKey(key)) {
            throw new PluginException(Reason.ALREADY_INSTALLED,
                "Plugin " + key + " is already installed; uninstall it first");
        }
        if (plugins.size() >= securityConfig.getMaxPluginCount()) {
            throw new PluginException(Reason.REJECTED,
                "The limit of " + securityConfig.getMaxPluginCount() + " plugins is reached");
        }
    }

    private void store(Path copy, Path target, String key) throws IOException, BundleException {
        try {
            Files.copy(copy, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            bundles.uninstallPlugin(key);
            throw e;
        }
    }

    private static void deleteQuietly(Path file) {
        try {
            if (file != null) {
                Files.deleteIfExists(file);
            }
        } catch (IOException e) {
            log.warn("Could not delete {}", file, e);
        }
    }

    /**
     * Starts a plugin and publishes its REST endpoints.
     */
    public synchronized PluginStatus enablePlugin(String key, String actor) {
        requireInstalled(key);
        if (isPluginEnabled(key)) {
            return status(key);
        }
        try {
            bundles.startPlugin(key);
            publishEndpoints(key);
        } catch (BundleException | RuntimeException e) {
            withdrawEndpoints(key);
            stopAfterFailure(key);
            audit.logEnable(key, actor, false, e.getMessage());
            throw new PluginException(Reason.FAILED, "Plugin " + key + " did not start: " + e.getMessage(), e);
        }
        audit.logEnable(key, actor, true, "started");
        log.info("Plugin {} started", key);
        return status(key);
    }

    private void publishEndpoints(String key) {
        for (OSGiPluginManager.Extension extension : bundles.getExtensions(key)) {
            if (REST_EXTENSION.equals(extension.type())) {
                endpointRegistrar.ifAvailable(registrar -> registrar.register(key, extension.service()));
            } else {
                log.warn("Plugin {} registered an extension of type {}, which the host does not support",
                    key, extension.type());
            }
        }
    }

    private void withdrawEndpoints(String key) {
        endpointRegistrar.ifAvailable(registrar -> registrar.unregister(key));
    }

    private void stopAfterFailure(String key) {
        if (!isPluginEnabled(key)) {
            return;
        }
        try {
            bundles.stopPlugin(key);
        } catch (BundleException e) {
            log.error("Plugin {} could not be stopped after it failed", key, e);
        }
    }

    /**
     * Removes the REST endpoints of a plugin and stops it. It stays installed.
     */
    public synchronized PluginStatus disablePlugin(String key, String actor) {
        requireInstalled(key);
        withdrawEndpoints(key);
        try {
            bundles.stopPlugin(key);
        } catch (BundleException e) {
            audit.logDisable(key, actor, false, e.getMessage());
            throw new PluginException(Reason.FAILED, "Plugin " + key + " did not stop: " + e.getMessage(), e);
        }
        audit.logDisable(key, actor, true, "stopped");
        return status(key);
    }

    /**
     * Stops a plugin, removes it and deletes its file from the plugins directory.
     */
    public synchronized void uninstallPlugin(String key, String actor) {
        InstalledPlugin plugin = requireInstalled(key);
        withdrawEndpoints(key);
        try {
            bundles.uninstallPlugin(key);
            Files.deleteIfExists(plugin.file());
        } catch (BundleException | IOException e) {
            audit.logUninstall(key, actor, false, e.getMessage());
            throw new PluginException(Reason.FAILED, "Plugin " + key + " could not be removed: " + e.getMessage(), e);
        } finally {
            if (bundles.getPluginState(key) == PluginState.UNINSTALLED) {
                plugins.remove(key);
            }
        }
        audit.logUninstall(key, actor, true, "removed");
    }

    private InstalledPlugin requireInstalled(String key) {
        ensureRunning();
        InstalledPlugin plugin = plugins.get(key);
        if (plugin == null) {
            throw new PluginException(Reason.NOT_FOUND, "Plugin not found: " + key);
        }
        return plugin;
    }

    private void ensureRunning() {
        if (!running) {
            throw new PluginException(Reason.UNAVAILABLE,
                config.isEnabled() ? "The plugin system is not running" : "Plugin system is disabled");
        }
    }

    // Queries

    public boolean isEnabled() {
        return config.isEnabled();
    }

    /** Returns when the plugin system started, or null if it is not running. */
    public Instant getStartedAt() {
        return running ? startedAt : null;
    }

    /** Returns how many files of the plugins directory were refused or failed at startup. */
    public int getRefusedAtStartup() {
        return refusedAtStartup;
    }

    /** Returns the installed plugins, sorted by key. */
    public List<PluginStatus> getStatuses() {
        return plugins.keySet().stream().sorted().map(this::status).toList();
    }

    /** Returns one installed plugin. */
    public PluginStatus getStatus(String key) {
        requireInstalled(key);
        return status(key);
    }

    private PluginStatus status(String key) {
        InstalledPlugin plugin = plugins.get(key);
        return new PluginStatus(key, plugin.manifest().name(), plugin.manifest().version(),
            bundles.getPluginState(key), plugin.installedAt());
    }

    /** Returns the state of a plugin; {@code UNINSTALLED} if there is none with this key. */
    public PluginState getPluginState(String key) {
        return running ? bundles.getPluginState(key) : PluginState.UNINSTALLED;
    }

    @Override
    public List<Plugin> getPlugins() {
        return getExtensions(Plugin.class);
    }

    @Override
    public List<Plugin> getEnabledPlugins() {
        return getPlugins();
    }

    @Override
    public Optional<Plugin> getPlugin(String key) {
        return getPlugins().stream().filter(plugin -> key.equals(plugin.getDescriptor().getKey())).findFirst();
    }

    @Override
    public boolean isPluginInstalled(String key) {
        return plugins.containsKey(key);
    }

    @Override
    public boolean isPluginEnabled(String key) {
        return getPluginState(key) == PluginState.ACTIVE;
    }

    @Override
    public <T> List<T> getExtensions(Class<T> extensionType) {
        return running ? extensionRegistry.getExtensions(extensionType) : List.of();
    }

    @Override
    public <T> List<T> getExtensions(Class<T> extensionType, String key) {
        return running ? extensionRegistry.getExtensions(extensionType, key) : List.of();
    }

    @Override
    public String getPlatformVersion() {
        return config.getPlatformVersion();
    }

    @Override
    public String getPluginsDirectory() {
        return config.pluginsPath().toString();
    }
}
