package com.arcana.cloud.security;

import com.arcana.cloud.entity.UserRole;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;

/** Starts the token signer with the configuration files that ship with the application. */
class JwtSecretStartupTest {

    private static final String SECRET = "unit-test-signing-value-0123456789";
    private static final Path DEPLOYMENT = Path.of("deployment");

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(JwtTokenProvider.class);

    private ApplicationContextRunner start(String profile, String secret) {
        return runner.withPropertyValues("spring.profiles.active=" + profile, "JWT_SECRET=" + secret);
    }

    @ParameterizedTest
    @ValueSource(strings = {"default", "prod", "monolithic", "layered", "microservices"})
    void doesNotStartWithoutASecret(String profile) {
        start(profile, "").run(ctx -> assertThat(ctx).hasFailed()
            .getFailure().rootCause().hasMessageContaining("JWT_SECRET is required"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"default", "prod", "dev"})
    void signsWithTheValueOfJwtSecret(String profile) {
        start(profile, SECRET).run(ctx -> assertSignsWithSecret(ctx.getBean(JwtTokenProvider.class)));
    }

    @Test
    void developmentStartsWithoutASecret() {
        start("dev", "").run(ctx -> {
            assertThat(ctx).hasNotFailed();
            JwtTokenProvider provider = ctx.getBean(JwtTokenProvider.class);
            assertThat(provider.validateToken(provider.generateAccessToken(user()))).isTrue();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "monolithic/docker-compose.yml", "monolithic/docker-compose-test.yml",
        "layered/docker-compose.yml", "layered/docker-compose-http.yml", "layered/docker-compose-test.yml"
    })
    void composeFilesRequireTheSecretAndPassItToEveryApplicationContainer(String file) throws IOException {
        Map<String, Object> compose = new Yaml().load(Files.readString(DEPLOYMENT.resolve(file)));
        List<Map<?, ?>> applications = asMap(compose.get("services")).values().stream()
            .<Map<?, ?>>map(service -> asMap(asMap(service).get("environment")))
            .filter(environment -> environment != null && environment.containsKey("DEPLOYMENT_MODE"))
            .toList();

        assertThat(applications).isNotEmpty().allSatisfy(environment -> {
            String value = String.valueOf(environment.get("JWT_SECRET"));
            assertThat(value).startsWith("${JWT_SECRET:?").endsWith("}");
            start("default", value.replaceAll("^\\$\\{JWT_SECRET:\\?.*}$", SECRET))
                .run(ctx -> assertSignsWithSecret(ctx.getBean(JwtTokenProvider.class)));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"secrets.yaml", "config-http.yaml", "java-deployments.yaml", "java-layered-deployments.yaml"})
    void manifestsHoldNoUsableSecret(String file) throws IOException {
        String manifest = Files.readString(DEPLOYMENT.resolve("kubernetes").resolve(file));
        List<Object> values = StreamSupport.stream(new Yaml().loadAll(manifest).spliterator(), false)
            .map(JwtSecretStartupTest::asMap)
            .filter(document -> document != null && "Secret".equals(document.get("kind")))
            .map(document -> asMap(document.get("stringData")))
            .<Object>map(data -> data.containsKey("jwt.secret") ? data.get("jwt.secret") : data.get("JWT_SECRET"))
            .toList();

        assertThat(values).isNotEmpty().containsOnly("${JWT_SECRET}");
    }

    @Test
    void exampleEnvironmentFileLeavesTheSecretEmpty() throws IOException {
        assertThat(Files.readAllLines(Path.of(".env.example"))).contains("JWT_SECRET=");
    }

    private static void assertSignsWithSecret(JwtTokenProvider provider) {
        String token = provider.generateAccessToken(user());
        String subject = Jwts.parser()
            .verifyWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)))
            .build().parseSignedClaims(token).getPayload().getSubject();
        assertThat(subject).isEqualTo("7");
    }

    private static UserPrincipal user() {
        return UserPrincipal.builder().id(7L).username("user").email("user@example.com")
            .role(UserRole.USER).build();
    }

    private static Map<?, ?> asMap(Object value) {
        return (Map<?, ?>) value;
    }
}
