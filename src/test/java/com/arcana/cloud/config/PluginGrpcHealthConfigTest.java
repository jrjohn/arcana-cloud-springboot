package com.arcana.cloud.config;

import com.arcana.cloud.service.PluginService;
import com.arcana.cloud.service.grpc.GrpcHealthService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * With plugins off (the default) the server is complete, so its gRPC health check answers SERVING.
 */
@SpringBootTest(properties = "communication.protocol=grpc")
@ActiveProfiles("test")
class PluginGrpcHealthConfigTest {

    @Autowired
    private GrpcHealthService grpcHealthService;
    @Autowired
    private PluginService pluginService;

    @Test
    void serverWithoutPluginsIsHealthy() {
        assertFalse(pluginService.health().enabled());
        assertFalse(pluginService.health().initialized());
        assertTrue(grpcHealthService.isPluginsReady());
    }
}
