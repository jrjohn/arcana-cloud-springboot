package com.arcana.cloud.plugin;

import com.arcana.cloud.entity.User;
import com.arcana.cloud.entity.UserRole;
import com.arcana.cloud.plugin.lifecycle.PluginState;
import com.arcana.cloud.plugin.runtime.PluginManager;
import com.arcana.cloud.plugin.runtime.bridge.ExportToOSGi;
import com.arcana.cloud.plugin.runtime.security.PluginAuditService;
import com.arcana.cloud.plugin.runtime.security.PluginAuditService.AuditAction;
import com.arcana.cloud.plugin.runtime.security.PluginAuditService.AuditStatus;
import com.arcana.cloud.repository.UserRepository;
import com.arcana.cloud.security.JwtTokenProvider;
import com.arcana.cloud.security.UserPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs the application with plugins switched on and calls it over HTTP. The plugins are compiled from source here.
 */
@Timeout(value = 5, unit = TimeUnit.MINUTES) // starts whole applications inside the tests
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class PluginSystemIntegrationTest {

    private static final String HELLO = """
        @GetMapping("/hello/{name}")
        public java.util.Map<String, String> hello(@PathVariable String name) {
            return java.util.Map.of("greeting", "Hello " + name);
        }
        @GetMapping("/fails")
        public String fails() { throw new IllegalStateException("secret detail"); }
        @GetMapping("/breaks")
        public String breaks() { throw new NoClassDefFoundError("secret detail"); }
        @GetMapping("/sees")
        public boolean sees(@RequestParam String type) { return context.getServiceReference(type) != null; }
        """;
    private static final String SLOW = """
        @GetMapping("/slow")
        public String slow() throws Exception {
            System.setProperty("slow.plugin", "busy");
            Thread.sleep(1500);
            return "plugin was " + System.getProperty("slow.plugin");
        }
        """;

    @TempDir
    static Path root;
    private static Path upload;
    private static Path notStarted;
    private static Path incompatible;
    private static Path unlisted;

    @LocalServerPort
    private int port;
    @Autowired
    private PluginManager pluginManager;
    @Autowired
    private PluginAuditService audit;
    @Autowired
    private UserRepository users;
    @Autowired
    private JwtTokenProvider tokens;
    @Autowired
    private HostBeans hostBeans;

    private final HttpClient http = HttpClient.newHttpClient();
    private String admin;
    private String user;

    /** What the host offers to plugins in this test; Secret is not on the whitelist. */
    @TestConfiguration
    static class HostBeans {
        private Boolean pluginsRanBeforeServer;

        interface Secret {
        }

        @ExportToOSGi(serviceInterface = Secret.class)
        static class SecretBean implements Secret {
        }

        @Bean
        SecretBean secretBean() {
            return new SecretBean();
        }

        @EventListener
        void serverStarted(WebServerInitializedEvent event) {
            pluginsRanBeforeServer = event.getApplicationContext().getBean(PluginManager.class).isRunning();
        }
    }

    @DynamicPropertySource
    static void plugins(DynamicPropertyRegistry registry) throws Exception {
        Path plugins = root.resolve("plugins");
        List<Path> trusted = new ArrayList<>();
        trusted.add(PluginJar.withApi("hello", HELLO).build(plugins));
        trusted.add(PluginJar.plugin("broken").activator("if (true) throw new Error(\"broken\");", "").build(plugins));
        trusted.add(PluginJar.plugin("hanging").activator("Thread.sleep(600000);", "").build(plugins));
        trusted.add(PluginJar.plugin("unresolved").header("Import-Package", "does.not.exist").build(plugins));
        trusted.add(Files.writeString(plugins.resolve("text.jar"), "not a jar"));
        PluginJar.withApi("refused", HELLO).build(plugins);
        trusted.add(Files.copy(Path.of(System.getProperty("test.audit-plugin")), plugins.resolve("audit.jar")));

        Path uploads = root.resolve("uploads");
        upload = PluginJar.withApi("uploaded", HELLO).build(uploads);
        notStarted = PluginJar.withApi("no-routes", "").build(uploads);
        incompatible = PluginJar.plugin("incompatible").source("Main",
            "@com.arcana.cloud.plugin.version.RequiresApiVersion(minimum = \"9.0.0\") public class Main { }")
            .build(uploads);
        unlisted = PluginJar.withApi("unlisted", HELLO).build(uploads);
        trusted.addAll(List.of(upload, notStarted, incompatible));

        enablePlugins(plugins, trusted).forEach(property -> {
            String[] pair = property.split("=", 2);
            registry.add(pair[0], () -> pair[1]);
        });
    }

    private static List<String> enablePlugins(Path plugins, List<Path> trusted) throws Exception {
        List<String> digests = new ArrayList<>();
        for (Path file : trusted) {
            digests.add(PluginJar.sha256(file));
        }
        return List.of("arcana.plugin.enabled=true",
            "arcana.plugin.plugins-directory=" + plugins,
            "arcana.plugin.cache-dir=" + plugins.resolve(".cache"),
            "arcana.plugin.operation-timeout=3000",
            "arcana.plugin.security.allowed-sha256=" + String.join(",", digests));
    }

    @BeforeEach
    void signIn() {
        admin = token(users, tokens, UserRole.ADMIN);
        user = token(users, tokens, UserRole.USER);
    }

    private static String token(UserRepository users, JwtTokenProvider tokens, UserRole role) {
        String name = "plugin" + role.name().toLowerCase();
        User found = users.findByUsername(name).orElseGet(() -> users.save(User.builder()
            .username(name).email(name + "@example.com").password("unused").role(role)
            .isActive(true).isVerified(true).build()));
        return tokens.generateAccessToken(UserPrincipal.create(found));
    }

    private HttpResponse<String> call(String method, String path, String token) throws Exception {
        return http.send(request(port, method, path, token), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpRequest request(int port, String method, String path, String token) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method, BodyPublishers.noBody());
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return request.build();
    }

    private HttpResponse<String> install(Path file, String token) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + "/api/v1/plugins/install"))
            .header("Authorization", "Bearer " + token)
            .header("Content-Type", "multipart/form-data; boundary=part")
            .POST(BodyPublishers.concat(
                BodyPublishers.ofString("--part\r\nContent-Disposition: form-data; name=\"file\"; "
                    + "filename=\"../../any.jar\"\r\n\r\n"),
                BodyPublishers.ofFile(file),
                BodyPublishers.ofString("\r\n--part--\r\n")))
            .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void startsTrustedPluginsBeforeTheServerAndLeavesTheOthersOut() {
        assertTrue(hostBeans.pluginsRanBeforeServer);
        assertEquals(PluginState.ACTIVE, pluginManager.getPluginState("hello"));
        assertFalse(pluginManager.isPluginInstalled("refused"));
        assertFalse(pluginManager.isPluginEnabled("broken"));
        assertFalse(pluginManager.isPluginEnabled("hanging"));
        assertFalse(pluginManager.isPluginEnabled("unresolved"));
        assertEquals(5, pluginManager.getRefusedAtStartup());
    }

    @Test
    void pluginEndpointAnswersSignedInUsersOnly() throws Exception {
        assertEquals(403, call("GET", "/api/v1/ext/hello/hello/Ada", null).statusCode());
        assertEquals(403, call("GET", "/api/v1/ext/hello/hello/Ada", "forged").statusCode());
        HttpResponse<String> answer = call("GET", "/api/v1/ext/hello/hello/Ada", user);
        assertEquals(200, answer.statusCode());
        assertEquals("{\"greeting\":\"Hello Ada\"}", answer.body());
    }

    @Test
    void failingPluginEndpointAnswersAnErrorWithoutDetails() throws Exception {
        for (String path : List.of("fails", "breaks")) {
            HttpResponse<String> answer = call("GET", "/api/v1/ext/hello/" + path, user);
            assertEquals(500, answer.statusCode());
            assertFalse(answer.body().contains("secret detail"));
        }
        assertEquals(200, call("GET", "/api/v1/ext/hello/hello/Ada", user).statusCode());
    }

    @Test
    void sampleAuditPluginRunsAndItsPermissionIsEnforced() throws Exception {
        String path = "/api/v1/ext/com.arcana.plugin.audit/entries/1";
        assertEquals(403, call("GET", path, user).statusCode());
        assertEquals(404, call("GET", path, admin).statusCode());
        assertEquals(PluginState.ACTIVE, pluginManager.getPluginState("com.arcana.plugin.audit"));
        assertEquals(200, call("GET", "/api/v1/ext/com.arcana.plugin.audit/entries?limit=5", admin).statusCode());
    }

    @Test
    void onlyWhitelistedBeansAreVisibleToPlugins() throws Exception {
        String sees = "/api/v1/ext/hello/sees?type=";
        assertEquals("true", call("GET", sees
            + "org.springframework.security.crypto.password.PasswordEncoder", user).body());
        assertEquals("false", call("GET", sees + HostBeans.Secret.class.getName().replace("$", "%24"), user).body());
        assertTrue(audit.getEntriesByAction(AuditAction.BEAN_ACCESS_DENIED, 10).stream()
            .anyMatch(entry -> entry.details().contains(HostBeans.Secret.class.getName())));
    }

    @Test
    void administratorInstallsStartsStopsAndRemovesAPlugin() throws Exception {
        String route = "/api/v1/ext/uploaded/hello/Ada";
        Path stored = root.resolve("plugins/uploaded-1.0.0.jar");

        HttpResponse<String> installed = install(upload, admin);
        assertEquals(201, installed.statusCode(), installed.body());
        assertTrue(installed.body().contains("\"state\":\"INSTALLED\""), installed.body());
        assertTrue(Files.exists(stored));
        assertEquals(409, install(upload, admin).statusCode());
        assertEquals(404, call("GET", route, user).statusCode());

        assertTrue(call("POST", "/api/v1/plugins/uploaded/enable", admin).body().contains("\"state\":\"ACTIVE\""));
        assertEquals(200, call("GET", route, user).statusCode());
        assertEquals(200, call("GET", "/v3/api-docs", null).statusCode());

        assertTrue(call("POST", "/api/v1/plugins/uploaded/disable", admin).body().contains("\"state\":\"RESOLVED\""));
        assertEquals(404, call("GET", route, user).statusCode());

        assertEquals(200, call("POST", "/api/v1/plugins/uploaded/enable", admin).statusCode());
        assertEquals(200, call("GET", route, user).statusCode());
        assertEquals(200, call("DELETE", "/api/v1/plugins/uploaded", admin).statusCode());
        assertEquals(404, call("GET", route, user).statusCode());
        assertEquals(404, call("GET", "/api/v1/plugins/uploaded", admin).statusCode());
        assertFalse(Files.exists(stored));

        List<AuditAction> actions = audit.getEntriesForPlugin("uploaded").stream()
            .filter(entry -> entry.status() == AuditStatus.SUCCESS && "pluginadmin".equals(entry.userId()))
            .map(PluginAuditService.AuditEntry::action).toList();
        assertEquals(List.of(AuditAction.PLUGIN_INSTALL, AuditAction.PLUGIN_ENABLE, AuditAction.PLUGIN_DISABLE,
            AuditAction.PLUGIN_ENABLE, AuditAction.PLUGIN_UNINSTALL), actions);
    }

    @Test
    void refusesUntrustedAndIncompatibleUploads() throws Exception {
        HttpResponse<String> untrusted = install(unlisted, admin);
        assertEquals(422, untrusted.statusCode());
        assertTrue(untrusted.body().contains("not trusted"), untrusted.body());

        HttpResponse<String> newer = install(incompatible, admin);
        assertEquals(422, newer.statusCode());
        assertTrue(newer.body().contains("needs plugin API 9.0.0 but the host provides 1.0.0"), newer.body());
        assertFalse(pluginManager.isPluginInstalled("incompatible"));
    }

    @Test
    void pluginWithoutRoutesIsStoppedAgain() throws Exception {
        assertEquals(201, install(notStarted, admin).statusCode());
        HttpResponse<String> answer = call("POST", "/api/v1/plugins/no-routes/enable", admin);
        assertEquals(500, answer.statusCode());
        assertTrue(answer.body().contains("no request mapping"), answer.body());
        assertFalse(pluginManager.isPluginEnabled("no-routes"));
        assertEquals(200, call("DELETE", "/api/v1/plugins/no-routes", admin).statusCode());
    }

    @Test
    void managementNeedsTheAdminRole() throws Exception {
        assertEquals(403, install(upload, user).statusCode());
        for (String endpoint : List.of("GET /api/v1/plugins", "GET /api/v1/plugins/hello",
                "POST /api/v1/plugins/hello/enable", "POST /api/v1/plugins/hello/disable",
                "DELETE /api/v1/plugins/hello")) {
            String[] parts = endpoint.split(" ");
            assertEquals(403, call(parts[0], parts[1], user).statusCode(), endpoint);
            assertEquals(403, call(parts[0], parts[1], null).statusCode(), endpoint);
        }
        assertTrue(call("GET", "/api/v1/plugins", admin).body().contains("\"key\":\"hello\""));
        assertTrue(call("GET", "/api/v1/plugins/health", user).body().contains("\"initialized\":true"));
    }

    @Test
    void probesNeedNoLogin() throws Exception {
        assertEquals(200, call("GET", "/actuator/health/liveness", null).statusCode());
        assertEquals(200, call("GET", "/actuator/health/readiness", null).statusCode());
    }

    @Test
    void pluginsStopAfterTheServerHasDrained() throws Exception {
        Path plugins = root.resolve("slow-plugins");
        Path slow = PluginJar.withApi("slow", SLOW).source("Stopper", """
            public class Stopper implements BundleActivator {
                private final Activator api = new Activator();
                public void start(BundleContext context) throws Exception { api.start(context); }
                public void stop(BundleContext context) { System.setProperty("slow.plugin", "stopped"); }
            }
            """).header("Bundle-Activator", "sample.Stopper").build(plugins);
        List<String> arguments = new ArrayList<>(enablePlugins(plugins, List.of(slow)));
        arguments.addAll(List.of("server.port=0", "spring.datasource.url=jdbc:h2:mem:slow;MODE=MYSQL"));

        ConfigurableApplicationContext context = new SpringApplicationBuilder(
            com.arcana.cloud.ArcanaCloudApplication.class).profiles("test")
            .run(arguments.stream().map(argument -> "--" + argument).toArray(String[]::new));
        String token = token(context.getBean(UserRepository.class), context.getBean(JwtTokenProvider.class),
            UserRole.USER);
        int slowPort = Integer.parseInt(context.getEnvironment().getProperty("local.server.port", "0"));
        CompletableFuture<HttpResponse<String>> running = http.sendAsync(
            request(slowPort, "GET", "/api/v1/ext/slow/slow", token), HttpResponse.BodyHandlers.ofString());
        for (int i = 0; i < 100 && System.getProperty("slow.plugin") == null && !running.isDone(); i++) {
            Thread.sleep(50);
        }
        context.close();

        HttpResponse<String> answer = running.get(10, TimeUnit.SECONDS);
        assertNotNull(answer);
        assertEquals("200 plugin was busy", answer.statusCode() + " " + answer.body());
        assertEquals("stopped", System.getProperty("slow.plugin"));
    }
}
