package com.arcana.cloud.service.client;

import com.arcana.cloud.config.CircuitBreakerConfig;
import com.arcana.cloud.dto.request.LoginRequest;
import com.arcana.cloud.exception.ServiceUnavailableException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * README claim "Circuit Breaker Pattern": the controller tier's gRPC client to the
 * service tier must trip its Resilience4j circuit when the remote tier is down, and
 * then fail fast without calling the network.
 *
 * <p>Uses the real {@link CircuitBreakerConfig} beans and a real gRPC channel to a
 * port nothing listens on, so the path is the one used in layered deployments.
 */
class GrpcAuthServiceClientCircuitBreakerTest {

    private GrpcAuthServiceClient client;
    private CircuitBreaker breaker;
    private ManagedChannel channel;

    @BeforeEach
    void setUp() {
        CircuitBreakerConfig config = new CircuitBreakerConfig();
        ReflectionTestUtils.setField(config, "failureRateThreshold", 50f);
        ReflectionTestUtils.setField(config, "slowCallRateThreshold", 100f);
        ReflectionTestUtils.setField(config, "slowCallDurationThresholdMs", 60_000L);
        ReflectionTestUtils.setField(config, "waitDurationInOpenStateMs", 60_000L);
        ReflectionTestUtils.setField(config, "permittedCallsInHalfOpenState", 1);
        ReflectionTestUtils.setField(config, "slidingWindowSize", 4);
        ReflectionTestUtils.setField(config, "minimumNumberOfCalls", 4);
        CircuitBreakerRegistry registry = config.circuitBreakerRegistry();
        breaker = config.authServiceCircuitBreaker(registry);

        channel = ManagedChannelBuilder.forTarget("localhost:1").usePlaintext().build();
        client = new GrpcAuthServiceClient(channel);
        ReflectionTestUtils.setField(client, "authServiceCircuitBreaker", breaker);
    }

    @AfterEach
    void tearDown() {
        channel.shutdownNow();
    }

    @Test
    void unreachableServiceTierOpensCircuitThenFailsFast() {
        LoginRequest request = new LoginRequest("alice", "secret");

        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> client.login(request))
                .isInstanceOf(ServiceUnavailableException.class)
                .hasMessageStartingWith("Auth service unavailable:");
        }
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);

        assertThatThrownBy(() -> client.login(request))
            .isInstanceOf(ServiceUnavailableException.class)
            .hasMessage("Auth service is unavailable");
        assertThat(breaker.getMetrics().getNumberOfNotPermittedCalls()).isEqualTo(1);
    }
}
