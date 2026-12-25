package com.arcana.cloud.plugin.runtime;

/**
 * Publishes the REST endpoints of plugins. The host application implements it on top of its web layer.
 */
public interface PluginEndpointRegistrar {

    /**
     * Makes the request mappings of an endpoint object callable.
     *
     * @param pluginKey the plugin the endpoint belongs to
     * @param endpoint  an object whose class has {@code @RestEndpointExtension} and Spring request mappings
     * @throws IllegalArgumentException if the object has no usable mapping
     */
    void register(String pluginKey, Object endpoint);

    /**
     * Removes every endpoint of a plugin. Does nothing if it has none.
     *
     * @param pluginKey the plugin key
     */
    void unregister(String pluginKey);
}
