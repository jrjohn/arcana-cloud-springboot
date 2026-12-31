# Arcana Cloud Spring Boot - Enterprise Java Microservices Platform

[![Java](.github/badges/java-25-ed8b00-svg-478acb0f.svg)](https://openjdk.org/)
[![Spring Boot](.github/badges/spring-boot-4-1-2-6db33f-66eb84c4.svg)](https://spring.io/projects/spring-boot)
[![gRPC](.github/badges/grpc-1-77-1-00add8-06643c3a.svg)](https://grpc.io/)
[![License](.github/badges/license-mit-blue-svg-cd905e0a.svg)](#license)

<!-- agent-managed badges START -->
<p align="center">
  <a href="https://arcana.boo/sonarqube/dashboard?id=springboot-app"><img src=".github/badges/quality-gate-ok-brightgreen-7365c32e.svg" alt="Quality Gate"></a>
  <a href="https://arcana.boo/jenkins/job/springboot-app-pipeline-mb/job/main/"><img src=".github/badges/build-passing-brightgreen-f2a434e1.svg" alt="Build"></a>
</p>
<!-- agent-managed badges END -->
<!-- arch-rank START -->
<p align="center">
  <img src=".github/badges/arch-qube-100-100-blue-2f391344.svg" alt="arch-qube">
  <img src=".github/badges/grade-a-brightgreen-1f1e6c73.svg" alt="Grade">
  <img src=".github/badges/arch-gate-pass-brightgreen-887cab17.svg" alt="Architecture Gate">
</p>
<!-- arch-rank END -->

Enterprise-grade Spring Boot platform with a **five-layer clean architecture** (Controller → Service → Repository → DAO → DB), **dual protocol** between tiers (gRPC or HTTP REST), **three interchangeable ORMs** (JPA / MyBatis / MongoDB) and **five deployment modes** from a single JAR to Kubernetes. Layered gRPC clients are protected by **Resilience4j circuit breakers**.

> **Still Experimental:** plugin sync between Kubernetes pods, and the plugin extension points other than REST endpoints. See [Plugin System](#plugin-system-osgi).

## Start here

| Task | Command / rule |
|---|---|
| AI coding agents (Claude Code, Codex, Cursor, Copilot, Gemini) | Read [`AGENTS.md`](AGENTS.md) first — it is the single source of the layering rules. A task is not done until `tools/arch-check.sh` exits 0. |
| New product | `tools/new-app.sh <app-name> <dest-dir> [base-package]` — copies the full layered skeleton + `AGENTS.md` + checks and installs the git hooks. Do **not** copy individual folders into a new project: the rules and checks would not come along. |
| New feature | `tools/new-feature.sh <FeatureName>` |
| Fresh clone of this repo | Run `tools/install-hooks.sh` once (git does not install hooks on clone). |
| Architecture check | `tools/arch-check.sh` — needs Docker only; pulls the pinned arch-qube image (version in `tools/arch-qube.version`, kept current by Renovate) from public ghcr.io, no login. No Docker: use the `pipx` command in `AGENTS.md`. |
| No CI server needed | Run `tools/arch-check.sh` before every commit/PR (AI agents must run it before reporting done). If you do have CI, wire the same script in. |

## Architecture

```mermaid
flowchart TB
    subgraph Client["Client Layer"]
        WEB[Web Client - React/Angular]
        MOB[Mobile Client]
        API[API Consumer]
    end

    subgraph Gateway["API Gateway"]
        REST[REST API :8080]
        GRPC[gRPC Server :9090]
    end

    subgraph Plugins["Plugin System - OSGi"]
        PM[Plugin Manager]
        PB[Plugin Bundles]
        EXT[Extension Registry]
    end

    subgraph Controller["Controller Layer"]
        AUTH[AuthController]
        USER[UserController]
        PLUG[PluginController]
    end

    subgraph Service["Service Layer"]
        AS[AuthService]
        US[UserService]
        JWT[JwtTokenProvider]
        CB[Circuit Breaker]
    end

    subgraph Repository["Repository + DAO Layer"]
        UR[UserRepository]
        TR[TokenRepository]
        UD[UserDao]
        TD[TokenDao]
    end

    subgraph Data["Data Layer"]
        MYSQL[(MySQL 26.10)]
        PGSQL[(PostgreSQL)]
        MONGO[(MongoDB)]
        REDIS[(Redis 8.10)]
    end

    WEB --> REST
    MOB --> REST
    API --> GRPC

    REST --> AUTH
    REST --> USER
    REST --> PLUG
    GRPC --> AUTH
    GRPC --> USER

    PLUG --> PM
    PM --> PB
    PM --> EXT

    AUTH --> AS
    USER --> US

    AS --> CB
    US --> CB
    CB --> UR
    CB --> TR
    JWT --> TR

    UR --> UD
    TR --> TD
    UD --> MYSQL
    UD --> PGSQL
    UD --> MONGO
    TD --> REDIS

    style Client fill:#e0f2fe
    style Gateway fill:#fef3c7
    style Plugins fill:#fce7f3
    style Controller fill:#d1fae5
    style Service fill:#e0e7ff
    style Repository fill:#fef9c3
    style Data fill:#f3f4f6
```

## Data Access Layer (DAO Pattern)

The platform implements a **multi-ORM DAO pattern** with startup-time selection (by configuration) between JPA, MyBatis, and MongoDB:

```mermaid
flowchart TB
    subgraph Service["Service Layer"]
        US[UserService]
    end

    subgraph Repository["Repository Layer"]
        UR["UserRepository (Interface)"]
        URI[UserRepositoryImpl]
    end

    subgraph DAO["DAO Layer"]
        UD["UserDao (Interface)"]
    end

    subgraph Impl["DAO Implementations - Conditional Beans"]
        JPA["UserDaoJpaImpl
        orm=jpa"]
        MYB["UserDaoMybatisImpl
        orm=mybatis (default)"]
        MON["UserDaoMongodbImpl
        type=mongodb"]
    end

    subgraph DB["Databases"]
        MYSQL[(MySQL)]
        PG[(PostgreSQL)]
        MONGO[(MongoDB)]
    end

    US --> UR
    UR --> URI
    URI --> UD
    UD -.->|jpa| JPA
    UD -.->|mybatis| MYB
    UD -.->|mongodb| MON
    JPA --> MYSQL
    JPA --> PG
    MYB --> MYSQL
    MYB --> PG
    MON --> MONGO

    style Service fill:#e0e7ff
    style Repository fill:#fef9c3
    style DAO fill:#d1fae5
    style Impl fill:#fce7f3
    style DB fill:#f3f4f6
```

### ORM Selection Matrix

| `database.type` | `database.orm` | Active DAO | Use Case |
|-----------------|----------------|------------|----------|
| `mysql` | `mybatis` (default) | `UserDaoMybatisImpl` | Complex queries, full SQL control |
| `mysql` | `jpa` | `UserDaoJpaImpl` | Rapid development, derived queries |
| `postgresql` | `mybatis` | `UserDaoMybatisImpl` | Complex queries, PostgreSQL features |
| `postgresql` | `jpa` | `UserDaoJpaImpl` | Rapid development, JPA ecosystem |
| `mongodb` | N/A | `UserDaoMongodbImpl` | Document storage, schema flexibility |

### DAO Layer Benefits

Status as of 2026-12-25. Every item below is checked by arch-qube rule `readme-claims` against [`docs/readme-claims.yaml`](docs/readme-claims.yaml).

**Architecture**
- Five-Layer Clean Architecture (Controller → Service → Repository → DAO → DB)
- Dual Protocol Support gRPC/REST between tiers
- Five Deployment Modes (monolithic, layered HTTP, layered gRPC, K8s HTTP, K8s gRPC)

**DAO Layer**
- Multi-ORM Support: JPA Hibernate, MyBatis SQL Mapper, MongoDB Documents
- ORM selected at startup by configuration (`database.orm`), no code changes

**Security**
- OAuth2 + JWT authentication
- Role-Based Access with `@PreAuthorize`
- Token Refresh
- TLS/mTLS gRPC between all layers, off by default (see [gRPC with TLS](#grpc-with-tls))

**Resilience**
- Resilience4j Circuit Breaker on the gRPC clients of the controller layer, with configurable thresholds (`circuit-breaker.*`)

**Configuration**
- Spring Cloud Config client (optional, disabled by default): values are loaded from a config server at start-up, and the server starts with its own values if the config server cannot be reached. `POST /actuator/refresh` (admin only, not exposed by default) applies changed `cors.*` values without a restart; every other setting needs a restart.

**Plugins**
- OSGi Plugin System (Apache Felix), off by default: loads trusted bundles from a directory, publishes their REST endpoints under `/api/v1/ext/{pluginKey}`, and lets administrators install, start, stop and remove them. **Plugins run in the server process without a sandbox**; see [Plugin System](#plugin-system-osgi).
- Plugin API Versioning: a plugin whose `@RequiresApiVersion` or `Arcana-Min-Platform-Version` does not fit the host is refused with the reason. `@Since` and the deprecation annotations are documentation only.

**Experimental**
- Plugin sync between pods (Redis or HTTP registry) — Experimental: classes and unit tests with mocks exist in `arcana-plugin-runtime`, but the app does not use them
- Plugin extension points for services, event listeners, scheduled jobs and server-side rendered views — Experimental: the annotations exist, but the host ignores them

## Deployment Modes

The platform supports five deployment configurations (plugin sync is Experimental and not active in any mode, see [Plugin System](#plugin-system-osgi)):

```mermaid
flowchart TB
    subgraph Monolithic["1. Monolithic"]
        M_ALL[All Layers<br/>REST + gRPC<br/>Plugins Local]
    end

    subgraph LayeredHTTP["2. Layered + HTTP"]
        LH_C[Controller<br/>:8090] -->|HTTP| LH_S[Service + Repository<br/>:8091]
    end

    subgraph LayeredGRPC["3. Layered + gRPC"]
        LG_C[Controller<br/>:8080] -->|gRPC :9090| LG_S[Service<br/>:8081]
        LG_S -->|gRPC :9091| LG_R[Repository<br/>:8082]
    end

    subgraph K8sHTTP["4. K8s + HTTP"]
        KH_C[Controller Pods] -->|HTTP| KH_S[Service Pods]
    end

    subgraph K8sGRPC["5. K8s + gRPC"]
        KG_C[Controller Pods] -->|gRPC, TLS optional| KG_S[Service Pods]
    end

    style Monolithic fill:#d1fae5
    style LayeredHTTP fill:#fef3c7
    style LayeredGRPC fill:#dbeafe
    style K8sHTTP fill:#fce7f3
    style K8sGRPC fill:#e0e7ff
```

### Deployment Mode Comparison

| Mode | Protocol | Use Case |
|------|----------|----------|
| **Monolithic** | N/A | Development, small deployments |
| **Layered + HTTP** | HTTP REST | Simple two-tier (controller, service with database access) |
| **Layered + gRPC** | gRPC | High-performance multi-tier |
| **K8s + HTTP** | HTTP REST | Cloud-native, HTTP only |
| **K8s + gRPC** | gRPC (TLS off in the supplied manifests) | Production, maximum performance |

Each server process loads its own plugins directory. In the layered and K8s modes, install a plugin on every process that has to run it, and restart or manage each one separately.

## Plugin System (OSGi)

Plugins are OSGi bundles (JAR files) that run in Apache Felix inside the server process. The plugin system is **off by default**. When it is on:

- **No sandbox.** A plugin runs in the server process with the rights of the server: it can read files, open connections and use up memory. Load only code you would also build into the server.
- **Only trusted files are loaded.** The SHA-256 of the file must be on the allow list, or every entry of the JAR must be signed by a certificate you trust. With neither configured, nothing is loaded. There is no switch that turns the check off.
- **Order.** Plugins start before the server accepts requests and stop after it has finished the running ones.
- **Failures stay local.** A file that is refused, does not start, or takes longer than `arcana.plugin.operation-timeout` is logged and left out; the server starts without it. An error in a plugin endpoint answers 500. An endpoint that never returns keeps its request thread busy; there is no time limit for calls.
- **Core security comes first.** Plugin endpoints exist only below `/api/v1/ext/{pluginKey}`, always need a login, and cannot replace a core route. `requiresPermission` on the extension asks for a role in addition.
- **Bean whitelist.** The host publishes only whitelisted bean types (`DataSource`, `PasswordEncoder` and beans marked `@ExportToOSGi` whose type is whitelisted) to plugins. This decides what is offered as a service; it is not a sandbox. The `DataSource` gives full access to the database.
- **Audit log.** Installing, starting, stopping, removing, signature checks and bean access are logged with the user name.
- **No hot reload.** The directory is read at start-up only. Later changes go through the management API.

```properties
arcana.plugin.enabled=true
arcana.plugin.plugins-directory=plugins
# sha256sum my-plugin.jar
arcana.plugin.security.allowed-sha256=<digest>,<digest>
# or: a directory with trusted publisher certificates (*.crt, *.pem, *.cer)
arcana.plugin.security.trusted-certificates-path=config/plugin-certs
```

```mermaid
flowchart LR
    subgraph Host["Host Application"]
        SM[Spring Context]
        BR[Spring-OSGi Bridge]
        PM[Plugin Manager]
    end

    subgraph Felix["Apache Felix OSGi"]
        FW[Framework]
        SR[Service Registry]
        BL[Bundle Lifecycle]
    end

    subgraph Plugins["Plugin Bundles"]
        P1[Audit Plugin]
        P2[Custom Plugin]
    end

    SM <--> BR
    BR <--> SR
    PM --> FW
    FW --> BL
    BL --> P1
    BL --> P2
    P1 --> SR
    P2 --> SR

    style Host fill:#d1fae5
    style Felix fill:#fef3c7
    style Plugins fill:#dbeafe
```

### Plugin Lifecycle

```mermaid
sequenceDiagram
    participant Admin as Administrator
    participant PM as Plugin Manager
    participant Felix as Apache Felix
    participant Bundle as Plugin Bundle
    participant MVC as Spring MVC

    Admin->>PM: POST /api/v1/plugins/install
    PM->>PM: Copy, check digest or signature, check versions
    PM->>Felix: installBundle
    Felix-->>Admin: INSTALLED

    Admin->>PM: POST /api/v1/plugins/{key}/enable
    PM->>Felix: start bundle (with time limit)
    Felix->>Bundle: Activator.start()
    Bundle->>Felix: register REST extension
    PM->>MVC: publish routes under /api/v1/ext/{key}
    PM-->>Admin: ACTIVE
```

### Plugin Extension Points

| Extension | Description | Status |
|-----------|-------------|--------|
| `@RestEndpointExtension` | REST endpoints, for example `/api/v1/ext/com.arcana.plugin.audit/entries` | Works |
| `@ServiceExtension`, `@EventListenerExtension`, `@ScheduledJobExtension`, `@SSRViewExtension` | Services, platform events, scheduled tasks, views | Experimental: ignored by the host, with a warning in the log |

### Creating a Plugin

```java
// Bundle-Activator in the manifest
public class Activator implements BundleActivator {
    @Override
    public void start(BundleContext context) {
        Hashtable<String, Object> properties = new Hashtable<>();
        properties.put("extension.type", "rest-extension");
        context.registerService(Object.class, new HelloController(), properties);
    }

    @Override
    public void stop(BundleContext context) {
    }
}

@RestEndpointExtension(key = "hello", path = "")
@RequiresApiVersion(minimum = "1.0.0")
@RestController
public class HelloController {
    @GetMapping("/hello") // GET /api/v1/ext/com.example.hello/hello
    public String hello() {
        return "Hello from plugin!";
    }
}
```

See the [Plugin Development Guide](docs/plugin-development-guide.md) and the sample in `plugins/arcana-audit-plugin`.

## Quick Start

### Prerequisites

- Java 25 (OpenJDK 25.0.1 recommended)
- Gradle 9.9.3+
- Docker & Docker Compose
- Node.js 20+ (for web apps)
- MySQL 26.10+ / Redis 8.10+

### IDE Setup (Eclipse)

For Eclipse IDE users, install the following:

1. **Eclipse IDE for Enterprise Java and Web Developers** (2025-12 or later)
   - Download: https://www.eclipse.org/downloads/packages/

2. **Lombok Plugin** - Required for annotation processing
   - Install via Eclipse Marketplace or add update site:
   - Update Site: `https://projectlombok.org/p2`
   - Go to: Help → Install New Software → Add → paste URL

3. **Spring Tools 4 (aka Spring Tool Suite)** - Spring Boot development support
   - Version: 5.0.1.RELEASE or later
   - Install via Eclipse Marketplace: Help → Eclipse Marketplace → Search "Spring Tools"
   - Or add update site: `https://cdn.spring.io/spring-tools/release/TOOLS/sts4/update/latest`

### 1. Clone and Setup

```bash
git clone https://github.com/jrjohn/arcana-cloud-springboot.git
cd arcana-cloud-springboot
cp .env.example .env
# Set JWT_SECRET in .env; it has no default: openssl rand -hex 32
```

### 2. Build the Project

```bash
# Build all Java modules
./gradlew build
```

The optional React and Angular apps in `arcana-web/` do not build at the moment: their dependencies were
updated to versions that do not fit together and that the code does not support yet. The Java build and the
Docker setups below do not need them.

### 3. Run with Docker

The images contain the JAR built in step 2.

```bash
# Monolithic mode (default)
./scripts/start-docker-monolithic.sh

# Stop it before you start the layered mode with gRPC: same ports and container names
docker compose -p monolithic down

# Layered mode with HTTP (controller on port 8090)
COMMUNICATION_PROTOCOL=http ./scripts/start-layered.sh

# Layered mode with gRPC
COMMUNICATION_PROTOCOL=grpc ./scripts/start-layered.sh
```

### 4. Access the Application

| Service | URL |
|---------|-----|
| REST API | http://localhost:8080 |
| Swagger UI | http://localhost:8080/swagger-ui.html |
| gRPC Server | localhost:9090 |
| Plugin Health | http://localhost:8080/api/v1/plugins/health |

## API Endpoints

### Authentication

| Method | Endpoint | Description |
|--------|----------|-------------|
| `POST` | `/api/v1/auth/register` | Register new user |
| `POST` | `/api/v1/auth/login` | Login |
| `POST` | `/api/v1/auth/refresh` | Refresh token |
| `POST` | `/api/v1/auth/logout` | Logout |

### Plugins

Management endpoints need the `ADMIN` role; the health endpoint needs a login. With plugins off, the list is empty and changes answer 503.

| Method | Endpoint | Description |
|--------|----------|-------------|
| `GET` | `/api/v1/plugins` | List installed plugins |
| `GET` | `/api/v1/plugins/{key}` | Get one plugin |
| `POST` | `/api/v1/plugins/install` | Upload a trusted plugin JAR (multipart `file`); it is stored, not started |
| `POST` | `/api/v1/plugins/{key}/enable` | Start a plugin and publish its endpoints |
| `POST` | `/api/v1/plugins/{key}/disable` | Remove the endpoints and stop the plugin |
| `DELETE` | `/api/v1/plugins/{key}` | Stop a plugin and delete its file |
| `GET` | `/api/v1/plugins/health` | State of the plugin system |
| any | `/api/v1/ext/{key}/**` | Endpoints of a running plugin |

Uploads are limited by `spring.servlet.multipart.max-file-size` (Spring default: 1 MB). After a restart, all stored plugins are started.

## Performance Benchmarks

No measured benchmark results are published. Earlier versions of this README listed latency/throughput tables that came from a simulation (`DeploymentModeBenchmarkTest` computes numbers from protocol assumptions, it does not send requests), so they were removed on 2026-12-10. To measure your own setup, build `Dockerfile.benchmark` and run it against the deployment mode you use.

## Configuration

### Spring Cloud Config (Optional)

Off by default. When on, the server loads values from a config server at start-up:

```properties
spring.cloud.config.enabled=true
spring.cloud.config.uri=http://config-server:8888
# optional: apply changed cors.* values with POST /actuator/refresh (needs the ADMIN role)
management.endpoints.web.exposure.include=health,info,refresh
```

If the config server cannot be reached, the server logs it and starts with its own values. Set `spring.cloud.config.fail-fast=true` if it should not start instead.

See [Spring Cloud Config Guide](docs/deployment/spring-cloud-config-guide.md) for detailed setup.

### Environment Variables

Key environment variables:

| Variable | Description | Default |
|----------|-------------|---------|
| `DEPLOYMENT_MODE` | `monolithic` or `layered` | `monolithic` |
| `DEPLOYMENT_LAYER` | `controller`, `service`, `repository` | - |
| `COMMUNICATION_PROTOCOL` | `http` or `grpc` | `grpc` |
| `DATABASE_URL` | MySQL connection URL | `jdbc:mysql://localhost:3306/arcana_cloud` |
| `REDIS_HOST` | Redis host | `localhost` |
| `JWT_SECRET` | JWT signing secret. Required, at least 32 characters; the application does not start without it or with an example value (`openssl rand -hex 32`). With the `dev` profile it is optional: a random secret is used and sessions end at restart | - |
| `GRPC_CLIENT_TLS_ENABLED` | Encrypt every gRPC call to the next layer; the called layer needs a certificate too, see below | `false` |

See `application.properties` for full configuration options.

### gRPC with TLS

Set this on the calling layers (controller, and service with `REPOSITORY_MODE=grpc`):

```bash
GRPC_CLIENT_TLS_ENABLED=true
GRPC_CLIENT_TLS_TRUST_CERT_PATH=/certs/ca.crt        # empty: the trust store of the JVM
GRPC_CLIENT_TLS_CLIENT_CERT_PATH=/certs/client.crt   # mTLS only
GRPC_CLIENT_TLS_CLIENT_KEY_PATH=/certs/client.key    # mTLS only
```

and this on the called layers (service, repository):

```bash
SPRING_SSL_BUNDLE_PEM_GRPC_KEYSTORE_CERTIFICATE=file:/certs/server.crt
SPRING_SSL_BUNDLE_PEM_GRPC_KEYSTORE_PRIVATEKEY=file:/certs/server.key
SPRING_SSL_BUNDLE_PEM_GRPC_TRUSTSTORE_CERTIFICATE=file:/certs/ca.crt
SPRING_GRPC_SERVER_SSL_BUNDLE=grpc
SPRING_GRPC_SERVER_SSL_CLIENTAUTH=require            # mTLS only
```

With TLS on, a caller refuses a plaintext server, a certificate of an unknown CA and a certificate for another
host name, and it does not start when a configured file is missing. It never falls back to plaintext.
The certificates are read at start-up; restart the layer after renewing them.

These settings do not affect `COMMUNICATION_PROTOCOL=http`: HTTP calls between the layers are encrypted only
when `SERVICE_HTTP_URL` is an `https://` address whose certificate the JVM trusts.

## Project Structure

```
arcana-cloud-springboot/
├── src/main/java/                   # Main application
│   └── com/arcana/cloud/
│       ├── controller/              # REST controllers
│       ├── service/                 # Business logic
│       │   ├── impl/                # Service implementations
│       │   ├── grpc/                # gRPC server implementations
│       │   └── client/              # gRPC/HTTP clients
│       ├── repository/              # Repository layer
│       │   ├── interfaces/          # Repository interfaces
│       │   └── impl/                # Repository implementations
│       ├── dao/                     # Data Access Objects
│       │   ├── interfaces/          # DAO interfaces
│       │   └── impl/
│       │       ├── jpa/             # JPA implementations
│       │       ├── mybatis/         # MyBatis implementations
│       │       └── mongodb/         # MongoDB implementations
│       ├── entity/                  # JPA entities
│       ├── document/                # MongoDB documents
│       ├── dto/                     # Data Transfer Objects
│       ├── mapper/                  # Object mappers
│       ├── config/                  # Configuration classes
│       └── security/                # Security components
│
├── arcana-plugin-api/               # Plugin SDK
├── arcana-plugin-runtime/           # OSGi runtime (off by default)
├── plugins/                         # Plugin bundles
│   └── arcana-audit-plugin/         # Sample plugin
├── arcana-web/                      # Web applications
│   ├── react-app/                   # Next.js
│   └── angular-app/                 # Angular Universal
├── deployment/                      # Docker & K8s configs
└── docs/                            # Documentation
```

## Testing

The main module has 1,285 `@Test` methods in `src/test` (counted 2026-12-10). Pass/fail and coverage for the current `main` are published by CI (see the Build and Quality Gate badges above) rather than copied here, because hand-written numbers go stale.

### Running Tests

```bash
# Run all tests
./gradlew test

# Run with coverage
./gradlew test jacocoTestReport

# View reports
open build/reports/tests/test/index.html
open build/reports/jacoco/test/html/index.html
```

## Documentation

### Deployment Guides

- [Monolithic Deployment](docs/deployment/monolithic-guide.md) - Single JAR deployment
- [Layered HTTP Deployment](docs/deployment/layered-http-guide.md) - REST-based microservices
- [Layered gRPC Deployment](docs/deployment/layered-grpc-guide.md) - High-performance gRPC
- [Kubernetes Deployment](docs/deployment/kubernetes-guide.md) - K8s with HPA & auto-scaling
- [Spring Cloud Config Guide](docs/deployment/spring-cloud-config-guide.md) - Centralized configuration

### Development Guides

- [Plugin Development Guide](docs/plugin-development-guide.md) - Create custom plugins
- [Plugin Versioning Guide](docs/plugin-versioning-guide.md) - API versioning and compatibility
- [Testing Guide](docs/TESTING.md) - Detailed testing documentation

## Architecture Quality

Architecture is checked on every CI build by [arch-qube](https://github.com/jrjohn/arcana-arch-qube) (`tools/arch-check.sh`), including rule `readme-claims`, which verifies that each feature listed in this README is wired and tested. The previous hand-written 9.30/10 self-rating was removed on 2026-12-10: several of its points (plugin hot-deployment, SSR, JAR signature verification, 2.5x gRPC speedup) were not true of the running application.

## License

MIT License.

---

<div align="center">

**Built with Spring Boot 4.1 | Java 25 | Spring Cloud 2025.1 | Gradle 9.9.3 | Apache Felix 8.1.0 | gRPC**

[View Test Report](docs/test-report/index.html)

</div>
