package com.arcana.cloud.plugin.runtime.osgi;

import com.arcana.cloud.plugin.lifecycle.PluginState;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.BundleException;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Installs, starts and stops the bundles behind the plugins.
 *
 * <p>Plugin code runs on its own thread while a bundle starts or stops, so an activator that never returns
 * costs the caller at most the configured timeout.</p>
 */
public class OSGiPluginManager {

    private static final Logger log = LoggerFactory.getLogger(OSGiPluginManager.class);

    private final BundleContext bundleContext;
    private final long timeoutMillis;
    private final Map<String, Bundle> pluginBundles = new ConcurrentHashMap<>();

    /**
     * Creates the manager.
     *
     * @param bundleContext the system bundle context
     * @param timeoutMillis how long one plugin may take to start or stop
     */
    public OSGiPluginManager(BundleContext bundleContext, long timeoutMillis) {
        this.bundleContext = bundleContext;
        this.timeoutMillis = timeoutMillis;
    }

    /**
     * Installs a bundle without starting it.
     */
    public void installPlugin(String pluginKey, InputStream content) throws BundleException {
        pluginBundles.put(pluginKey, bundleContext.installBundle("plugin:" + pluginKey, content));
    }

    /**
     * Starts a plugin.
     *
     * @throws BundleException if it cannot be resolved, its activator fails, or it takes too long
     */
    public void startPlugin(String pluginKey) throws BundleException {
        Bundle bundle = pluginBundles.get(pluginKey);
        AtomicBoolean abandoned = new AtomicBoolean();
        runWithTimeout("start", pluginKey, () -> {
            bundle.start();
            if (abandoned.get()) {
                log.warn("Plugin {} started after its time limit; stopping it", pluginKey);
                bundle.stop();
            }
            return null;
        }, abandoned);
    }

    /**
     * Stops a plugin.
     */
    public void stopPlugin(String pluginKey) throws BundleException {
        Bundle bundle = pluginBundles.get(pluginKey);
        runWithTimeout("stop", pluginKey, () -> {
            bundle.stop();
            return null;
        }, new AtomicBoolean());
    }

    /**
     * Stops a plugin if needed and removes it.
     */
    public void uninstallPlugin(String pluginKey) throws BundleException {
        Bundle bundle = pluginBundles.get(pluginKey);
        runWithTimeout("uninstall", pluginKey, () -> {
            bundle.uninstall();
            return null;
        }, new AtomicBoolean());
        pluginBundles.remove(pluginKey);
    }

    private void runWithTimeout(String action, String pluginKey, Callable<Void> work, AtomicBoolean abandoned)
            throws BundleException {
        FutureTask<Void> task = new FutureTask<>(work);
        Thread thread = new Thread(task, "plugin-" + action + "-" + pluginKey);
        thread.setDaemon(true);
        thread.start();
        try {
            task.get(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            abandoned.set(true);
            task.cancel(true);
            throw new BundleException("did not " + action + " within " + timeoutMillis + " ms", e);
        } catch (InterruptedException e) {
            abandoned.set(true);
            task.cancel(true);
            Thread.currentThread().interrupt();
            throw new BundleException("interrupted", e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof BundleException failure) {
                throw failure;
            }
            throw new BundleException("could not " + action, e.getCause());
        }
    }

    /**
     * Gets the state of a plugin; {@code UNINSTALLED} if there is none with this key.
     */
    public PluginState getPluginState(String pluginKey) {
        Bundle bundle = pluginBundles.get(pluginKey);
        return bundle == null ? PluginState.UNINSTALLED : PluginState.fromOsgiState(bundle.getState());
    }

    /**
     * Gets the keys of all installed plugins.
     */
    public Set<String> getPluginKeys() {
        return Set.copyOf(pluginBundles.keySet());
    }

    /**
     * Gets the extension objects a started plugin has registered.
     */
    public List<Extension> getExtensions(String pluginKey) {
        List<Extension> extensions = new ArrayList<>();
        ServiceReference<?>[] references = pluginBundles.get(pluginKey).getRegisteredServices();
        if (references != null) {
            for (ServiceReference<?> reference : references) {
                Object service = bundleContext.getService(reference);
                if (reference.getProperty("extension.type") instanceof String type && service != null) {
                    extensions.add(new Extension(type, service));
                }
            }
        }
        return extensions;
    }

    /**
     * An object a plugin contributes to the platform.
     *
     * @param type    the {@code extension.type} service property
     * @param service the contributed object
     */
    public record Extension(String type, Object service) {
    }
}
