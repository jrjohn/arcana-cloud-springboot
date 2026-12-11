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

> **Experimental — not wired into the application yet:** the OSGi plugin runtime (`arcana-plugin-runtime`), the GraalJS SSR engine (`arcana-ssr-engine`) and plugin API version checks are separate modules with their own unit tests, but the Spring Boot app does not load them (the plugin runtime is a `testImplementation` dependency only). See [Plugin System](#plugin-system-osgi) and [SSR](#server-side-rendering-ssr).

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
        SSR[SSR Engine]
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

    WEB --> SSR
    WEB --> REST
    MOB --> REST
    API --> GRPC

    SSR --> REST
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

Status as of 2026-12-10. Every item below is checked by arch-qube rule `readme-claims` against [`docs/readme-claims.yaml`](docs/readme-claims.yaml).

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
- TLS/mTLS gRPC

**Resilience**
- Resilience4j Circuit Breaker on the layered gRPC clients, with configurable thresholds (`circuit-breaker.*`)

**Configuration**
- Spring Cloud Config client (optional, disabled by default) — Experimental: the client starter is on the classpath, but loading values from a config server is not tested, and runtime refresh (`@RefreshScope`) is not implemented.

**Experimental (modules exist, not loaded by the app)**
- OSGi Plugin System (Apache Felix, hot deployment, extension points, Spring-OSGi bridge, bean whitelisting, JAR signature verification, plugin audit logging) — Experimental, not wired into the host
- SSR Engine (GraalJS, React / Angular renderers, render cache) — Experimental, no controller or dependency in the app
- Plugin API Versioning (`@Since`, `@RequiresApiVersion`, deprecation) — Experimental, annotations only; the host does not check them

## Deployment Modes

The platform supports five deployment configurations (plugin sync in the K8s modes is Experimental, see [Plugin System](#plugin-system-osgi)):

```mermaid
flowchart TB
    subgraph Monolithic["1. Monolithic"]
        M_ALL[All Layers<br/>REST + gRPC<br/>Plugins Local]
    end

    subgraph LayeredHTTP["2. Layered + HTTP"]
        LH_C[Controller<br/>:8080] -->|HTTP| LH_S[Service<br/>:8081]
        LH_S -->|HTTP| LH_R[Repository<br/>:8082]
    end

    subgraph LayeredGRPC["3. Layered + gRPC"]
        LG_C[Controller<br/>:8080] -->|gRPC :9090| LG_S[Service<br/>:8081]
        LG_S -->|gRPC :9091| LG_R[Repository<br/>:8082]
    end

    subgraph K8sHTTP["4. K8s + HTTP"]
        KH_C[Controller Pods] -->|HTTP| KH_S[Service Pods]
        KH_S -->|Redis| KH_REDIS[(Plugin Sync)]
        KH_S -->|PVC| KH_PVC[(Shared Plugins)]
    end

    subgraph K8sGRPC["5. K8s + gRPC"]
        KG_C[Controller Pods] -->|gRPC + TLS| KG_S[Service Pods]
        KG_S -->|Redis| KG_REDIS[(Plugin Sync)]
        KG_S -->|PVC| KG_PVC[(Shared Plugins)]
    end

    style Monolithic fill:#d1fae5
    style LayeredHTTP fill:#fef3c7
    style LayeredGRPC fill:#dbeafe
    style K8sHTTP fill:#fce7f3
    style K8sGRPC fill:#e0e7ff
```

### Deployment Mode Comparison

| Mode | Protocol | Plugin Location | Plugin Sync | Use Case |
|------|----------|-----------------|-------------|----------|
| **Monolithic** | N/A | Local filesystem | N/A | Development, small deployments |
| **Layered + HTTP** | HTTP REST | Service Layer | HTTP Proxy | Simple multi-tier |
| **Layered + gRPC** | gRPC | Service Layer | gRPC | High-performance multi-tier |
| **K8s + HTTP** | HTTP REST | Shared PVC | Redis + HTTP | Cloud-native, HTTP only |
| **K8s + gRPC** | gRPC + TLS | Shared PVC | Redis + gRPC | Production, maximum performance |

## Plugin System (OSGi)

> **Experimental.** This section describes the design of `arcana-plugin-runtime`. The module is unit-tested on its own, but the application does not start the Felix framework or call `PluginManager`; `PluginController` only stores and lists JAR files. The plugin sync columns in the deployment table above describe the same unwired design.

The intended design is a JIRA-style plugin architecture using Apache Felix OSGi:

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
        P3[SSR Views]
    end

    SM <--> BR
    BR <--> SR
    PM --> FW
    FW --> BL
    BL --> P1
    BL --> P2
    BL --> P3
    P1 --> SR
    P2 --> SR
    P3 --> SR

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
    participant Bridge as Spring-OSGi Bridge
    participant Spring as Spring Context

    Admin->>PM: installPlugin(jarFile)
    PM->>PM: Validate plugin descriptor
    PM->>Felix: installBundle(jar)
    Felix->>Bundle: Create bundle instance
    Felix-->>PM: Bundle installed (INSTALLED)

    Admin->>PM: enablePlugin(key)
    PM->>Felix: startBundle(bundleId)
    Felix->>Bundle: Activator.start()
    Bundle-->>Felix: Started (ACTIVE)

    Felix->>Bridge: onBundleStarted(bundle)
    Bridge->>Spring: registerBean(pluginServices)
    Bridge-->>PM: Plugin fully activated
    PM-->>Admin: Plugin enabled successfully
```

### Plugin Extension Points

| Extension | Description | Example |
|-----------|-------------|---------|
| `@RestEndpointExtension` | Add REST endpoints | `/api/v1/plugins/audit/entries` |
| `@ServiceExtension` | Register services | `AuditService` |
| `@EventListenerExtension` | Handle platform events | `UserEventListener` |
| `@ScheduledJobExtension` | Scheduled tasks | `AuditCleanupJob` |
| `@SSRViewExtension` | SSR-rendered views | Plugin dashboards |

### Creating a Plugin

```java
// Plugin main class
@ArcanaPlugin(
    key = "com.example.myplugin",
    name = "My Plugin",
    version = "1.0.0"
)
public class MyPlugin implements Plugin {
    @Override
    public void onEnable() {
        // Plugin enabled
    }

    @Override
    public void onDisable() {
        // Plugin disabled
    }
}

// REST extension
@RestEndpointExtension(
    key = "my-api",
    path = "/api/v1/plugins/myplugin"
)
@RestController
public class MyPluginController {
    @GetMapping("/hello")
    public String hello() {
        return "Hello from plugin!";
    }
}
```

## Server-Side Rendering (SSR)

> **Experimental.** `arcana-ssr-engine` is a standalone module; the application has no dependency on it and no SSR endpoint. The diagram shows the intended design.

The intended SSR flow for React (Next.js) and Angular Universal:

```mermaid
sequenceDiagram
    participant C as Browser
    participant S as Spring Boot
    participant E as SSR Engine
    participant G as GraalJS
    participant R as React/Angular

    C->>S: GET /dashboard
    S->>E: render(path, props)
    E->>E: Check Cache
    alt Cache Hit
        E-->>S: Cached HTML
    else Cache Miss
        E->>G: Execute JS
        G->>R: renderToString()
        R-->>G: HTML
        G-->>E: HTML
        E->>E: Cache Result
        E-->>S: Fresh HTML
    end
    S-->>C: HTML + Hydration Script
```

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
```

### 2. Build the Project

```bash
# Build all Java modules
./gradlew build

# Build React app (optional)
cd arcana-web/react-app && npm install && npm run build

# Build Angular app (optional)
cd arcana-web/angular-app && npm install && npm run build:ssr
```

### 3. Run with Docker

```bash
# Monolithic mode (default)
./scripts/start-docker-monolithic.sh

# Layered mode with HTTP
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

### Plugins (Experimental)

`PluginController` stores and lists uploaded JAR files; it does not load them into OSGi (see [Plugin System](#plugin-system-osgi)).

| Method | Endpoint | Description |
|--------|----------|-------------|
| `GET` | `/api/v1/plugins` | List plugin records |
| `GET` | `/api/v1/plugins/{key}` | Get plugin record |
| `POST` | `/api/v1/plugins/{key}/enable` | Mark plugin enabled |
| `POST` | `/api/v1/plugins/{key}/disable` | Mark plugin disabled |
| `POST` | `/api/v1/plugins/install` | Upload plugin JAR (multipart) |
| `DELETE` | `/api/v1/plugins/{key}` | Remove plugin record |
| `GET` | `/api/v1/plugins/health` | Plugin endpoint health |

## Performance Benchmarks

No measured benchmark results are published. Earlier versions of this README listed latency/throughput tables that came from a simulation (`DeploymentModeBenchmarkTest` computes numbers from protocol assumptions, it does not send requests), so they were removed on 2026-12-10. To measure your own setup, build `Dockerfile.benchmark` and run it against the deployment mode you use.

## Configuration

### Spring Cloud Config (Optional)

For centralized configuration management, enable Spring Cloud Config (values are loaded at startup; there is no runtime refresh):

```properties
# Enable config server
spring.cloud.config.enabled=true
spring.cloud.config.uri=http://config-server:8888
spring.config.import=configserver:
```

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
| `JWT_SECRET` | JWT signing secret | - |
| `GRPC_CLIENT_TLS_ENABLED` | Enable TLS for gRPC | `false` |

See `application.properties` for full configuration options.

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
├── arcana-plugin-api/               # Plugin SDK (Experimental)
├── arcana-plugin-runtime/           # OSGi Runtime (Experimental, not loaded by the app)
├── arcana-ssr-engine/               # SSR Engine (Experimental, not loaded by the app)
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

**Built with Spring Boot 4.1 | Java 25 | Spring Cloud 2025.1 | Gradle 9.9.3 | Apache Felix OSGi 8.0.0 | gRPC | GraalJS**

[View Test Report](docs/test-report/index.html)

</div>
