package com.arcana.cloud.config;

import com.arcana.cloud.ArcanaCloudApplication;
import com.arcana.cloud.entity.User;
import com.arcana.cloud.entity.UserRole;
import com.arcana.cloud.repository.UserRepository;
import com.arcana.cloud.security.JwtTokenProvider;
import com.arcana.cloud.security.UserPrincipal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.cloud.config.server.EnableConfigServer;
import org.springframework.context.ConfigurableApplicationContext;

import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs the application against a real config server that reads files from a directory.
 */
@Timeout(value = 5, unit = TimeUnit.MINUTES) // starts whole applications inside the tests
class SpringCloudConfigTest {

    private static final String ORIGIN = "Origin";

    @TempDir
    private Path files;
    private final HttpClient http = HttpClient.newHttpClient();

    /** Deliberately no {@code @Configuration}: the component scan of the application must not find it. */
    @EnableConfigServer
    @EnableAutoConfiguration
    static class ConfigServer {
    }

    private static ConfigurableApplicationContext configServer(Path directory) {
        return new SpringApplicationBuilder(ConfigServer.class).profiles("native").run(
            "--server.port=0", "--spring.config.location=optional:classpath:/no-application-config/",
            "--spring.cloud.config.server.native.search-locations=" + directory.toUri(),
            "--spring.grpc.server.enabled=false",
            "--spring.autoconfigure.exclude=" + String.join(",", excluded()));
    }

    /** The test classpath is that of the application; the config server needs only its web server. */
    private static List<String> excluded() {
        return List.of(
            "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
            "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration",
            "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration",
            "org.springframework.boot.quartz.autoconfigure.QuartzAutoConfiguration",
            "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration",
            "org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterAutoConfiguration",
            "org.springframework.boot.security.autoconfigure.actuate.web.servlet.ManagementWebSecurityAutoConfiguration",
            "org.springframework.boot.mongodb.autoconfigure.MongoAutoConfiguration",
            "org.springframework.boot.data.mongodb.autoconfigure.DataMongoAutoConfiguration");
    }

    private static ConfigurableApplicationContext application(int configPort, String... more) {
        List<String> arguments = new ArrayList<>(List.of("--server.port=0",
            "--spring.cloud.config.enabled=true", "--spring.cloud.config.uri=http://localhost:" + configPort,
            "--management.endpoints.web.exposure.include=health,info,refresh"));
        arguments.addAll(List.of(more));
        return new SpringApplicationBuilder(ArcanaCloudApplication.class).profiles("test")
            .run(arguments.toArray(String[]::new));
    }

    private static int port(ConfigurableApplicationContext context) {
        return Integer.parseInt(context.getEnvironment().getRequiredProperty("local.server.port"));
    }

    private void allowOrigin(String origin) throws Exception {
        Files.writeString(files.resolve("arcana-cloud-java.yml"), "cors:\n  allowed-origins: " + origin + "\n");
    }

    private HttpResponse<String> send(ConfigurableApplicationContext app, String method, String path,
                                      String header, String value) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port(app) + path))
            .method(method, HttpRequest.BodyPublishers.noBody());
        if (header != null) {
            request.header(header, value);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private int statusFor(ConfigurableApplicationContext app, String origin) throws Exception {
        return send(app, "GET", "/actuator/health/liveness", ORIGIN, origin).statusCode();
    }

    private int refresh(ConfigurableApplicationContext app, UserRole role) throws Exception {
        User user = app.getBean(UserRepository.class).save(User.builder()
            .username("config" + role).email("config" + role + "@example.com").password("unused")
            .role(role).isActive(true).isVerified(true).build());
        String token = app.getBean(JwtTokenProvider.class).generateAccessToken(UserPrincipal.create(user));
        return send(app, "POST", "/actuator/refresh", "Authorization", "Bearer " + token).statusCode();
    }

    @Test
    void valueIsLoadedAtStartUpAndChangedByAnAdministratorsRefresh() throws Exception {
        allowOrigin("https://one.example");
        try (ConfigurableApplicationContext server = configServer(files);
             ConfigurableApplicationContext app = application(port(server),
                 "--spring.datasource.url=jdbc:h2:mem:config;MODE=MYSQL")) {
            assertEquals(200, statusFor(app, "https://one.example"));
            assertEquals(403, statusFor(app, "https://two.example"));

            allowOrigin("https://two.example");
            assertEquals(403, send(app, "POST", "/actuator/refresh", null, null).statusCode());
            assertEquals(403, refresh(app, UserRole.USER));
            assertEquals(403, statusFor(app, "https://two.example"));

            assertEquals(200, refresh(app, UserRole.ADMIN));
            assertEquals(200, statusFor(app, "https://two.example"));
            assertEquals(403, statusFor(app, "https://one.example"));
        }
    }

    @Test
    void startsWithItsOwnValuesWhenTheServerIsUnavailable() throws Exception {
        int unused;
        try (ServerSocket socket = new ServerSocket(0)) {
            unused = socket.getLocalPort();
        }
        try (ConfigurableApplicationContext app = application(unused,
                "--spring.datasource.url=jdbc:h2:mem:noconfig;MODE=MYSQL")) {
            assertEquals(200, statusFor(app, "https://any.example"));
        }
    }

    @Test
    void shippedConfigFilesAreServedForThisApplication() throws Exception {
        try (ConfigurableApplicationContext server = configServer(Path.of("config/config-server").toAbsolutePath())) {
            for (String profile : List.of("default", "production")) {
                HttpResponse<String> answer = send(server, "GET", "/arcana-cloud-java/" + profile, null, null);
                assertEquals(200, answer.statusCode(), answer.body());
                assertTrue(answer.body().contains("circuit-breaker.failure-rate-threshold"), answer.body());
            }
        }
    }
}
