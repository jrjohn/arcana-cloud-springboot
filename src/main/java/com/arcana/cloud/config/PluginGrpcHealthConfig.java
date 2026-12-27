package com.arcana.cloud.config;

import com.arcana.cloud.dto.response.PluginHealthResponse;
import com.arcana.cloud.service.PluginService;
import com.arcana.cloud.service.grpc.GrpcHealthService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;

/**
 * Reports the plugin state to the gRPC health service, which answers NOT_SERVING until it is told.
 */
@Configuration
public class PluginGrpcHealthConfig {

    private final PluginService pluginService;
    private final ObjectProvider<GrpcHealthService> grpcHealthService;

    public PluginGrpcHealthConfig(PluginService pluginService, ObjectProvider<GrpcHealthService> grpcHealthService) {
        this.pluginService = pluginService;
        this.grpcHealthService = grpcHealthService;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void reportPlugins() {
        PluginHealthResponse health = pluginService.health();
        grpcHealthService.ifAvailable(grpc -> grpc.setPluginsReady(health.ready()));
    }
}
