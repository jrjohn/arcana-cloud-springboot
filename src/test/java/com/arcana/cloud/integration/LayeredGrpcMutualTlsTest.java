package com.arcana.cloud.integration;

import com.arcana.cloud.ArcanaCloudApplication;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.grpc.server.lifecycle.GrpcServerLifecycle;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Starts the three layers as whole applications with the mutual TLS settings of
 * docs/deployment/layered-grpc-guide.md and signs a user up through all of them.
 */
@Timeout(value = 5, unit = TimeUnit.MINUTES) // starts whole applications
class LayeredGrpcMutualTlsTest {

    private static final String TLS = "src/test/resources/tls/";
    private static final Deque<ConfigurableApplicationContext> LAYERS = new ArrayDeque<>();
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final String ACCOUNT = """
        {"username": "%1$s", "email": "%1$s@example.com", "password": "Passw0rd!x", "confirmPassword": "Passw0rd!x",
         "usernameOrEmail": "%1$s"}""";

    @BeforeAll
    static void startLayers() {
        int repository = grpcPort(start("repository"));
        int service = grpcPort(start("service", "--repository.mode=grpc", "--repository.grpc.url=localhost:" + repository));
        start("controller", "--service.grpc.url=localhost:" + service);
    }

    @AfterAll
    static void stopLayers() {
        LAYERS.forEach(ConfigurableApplicationContext::close);
    }

    @Test
    void signsUpAndLogsInThroughAllLayers() throws Exception {
        assertThat(post("register", "alice").statusCode()).isEqualTo(201);
        HttpResponse<String> login = post("login", "alice");

        assertThat(login.statusCode()).isEqualTo(200);
        assertThat(login.body()).contains("accessToken");
    }

    @Test
    void refusesAnUnknownUserThroughAllLayers() throws Exception {
        assertThat(post("login", "nobody").statusCode()).isBetween(400, 503);
    }

    private static HttpResponse<String> post(String action, String user) throws Exception {
        String port = LAYERS.getFirst().getEnvironment().getRequiredProperty("local.server.port");
        return HTTP.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/" + action))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(ACCOUNT.formatted(user)))
            .build(), HttpResponse.BodyHandlers.ofString());
    }

    private static int grpcPort(ConfigurableApplicationContext layer) {
        return layer.getBean(GrpcServerLifecycle.class).getPort();
    }

    private static ConfigurableApplicationContext start(String layer, String... settings) {
        // The service layer keeps the tokens itself and reads users from the repository layer: one database, as deployed
        ConfigurableApplicationContext context = new SpringApplicationBuilder(ArcanaCloudApplication.class)
            .profiles("test")
            .run(Stream.concat(Stream.of(settings), Stream.of("--deployment.mode=layered", "--deployment.layer=" + layer, "--communication.protocol=grpc",
                "--server.port=0", "--spring.grpc.server.port=0",
                "--spring.datasource.url=jdbc:h2:mem:layered_mtls;DB_CLOSE_DELAY=-1;MODE=MYSQL",
                "--spring.jpa.hibernate.ddl-auto=update",
                "--spring.grpc.server.enabled=" + !"controller".equals(layer),
                "--spring.ssl.bundle.pem.grpc.keystore.certificate=file:" + TLS + "layers.pem",
                "--spring.ssl.bundle.pem.grpc.keystore.private-key=file:" + TLS + "layers.key",
                "--spring.ssl.bundle.pem.grpc.truststore.certificate=file:" + TLS + "layers-ca.pem",
                "--spring.grpc.server.ssl.bundle=grpc",
                "--spring.grpc.server.ssl.client-auth=require",
                "--grpc.client.tls.enabled=true",
                "--grpc.client.tls.trust-cert-path=" + TLS + "layers-ca.pem",
                "--grpc.client.tls.client-cert-path=" + TLS + "layers.pem",
                "--grpc.client.tls.client-key-path=" + TLS + "layers.key")).toArray(String[]::new));
        LAYERS.addFirst(context);
        return context;
    }
}
