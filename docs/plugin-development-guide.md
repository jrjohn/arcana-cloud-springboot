# Plugin Development Guide

A plugin is an OSGi bundle (a JAR file) that adds REST endpoints to a running server. The plugin system is off by default.

> **Plugins run in the server process without a sandbox.** A plugin can do everything the server can do. Install only plugins whose source you trust.

The working sample is `plugins/arcana-audit-plugin`. Build it with `gradle :plugins:arcana-audit-plugin:jar`.

## What the host supports

| Part | Status |
|------|--------|
| REST endpoints (`@RestEndpointExtension`) | Works |
| `DataSource` and `PasswordEncoder` as OSGi services | Works |
| Version checks (`@RequiresApiVersion`, `Arcana-Min-Platform-Version`) | Works, see the [versioning guide](plugin-versioning-guide.md) |
| `@ServiceExtension`, `@EventListenerExtension`, `@ScheduledJobExtension`, `@SSRViewExtension`, `@WebFragmentExtension` | Experimental: ignored, with a warning in the log |
| `Plugin` lifecycle methods (`onInstall`, `onEnable`, ...), `arcana-plugin.xml`, plugin database migrations | Experimental: not read or called by the host. Use the bundle activator |
| Sync of plugins between server processes | Experimental: not active |

## Manifest

| Header | Meaning |
|--------|---------|
| `Bundle-SymbolicName`, `Bundle-Version` | Required OSGi headers |
| `Bundle-Activator` | Class that is called when the plugin starts and stops |
| `Import-Package` | Packages the plugin takes from the host, see below |
| `Arcana-Plugin-Key` | Name of the plugin in the API: letters, digits, `.`, `_` and `-` |
| `Arcana-Plugin-Name` | Optional display name |
| `Arcana-Min-Platform-Version` | Optional oldest platform version |

Packages the host exports are listed in `FelixFrameworkFactory`: the plugin API, OSGi, SLF4J, the Jakarta servlet, validation and persistence APIs, and the Spring packages for controllers. Packages of the JDK such as `javax.sql` are available too. Any other library has to be inside the bundle. Importing a package the host does not export makes the plugin fail to start.

## REST endpoints

Register the controller object as an OSGi service with `extension.type=rest-extension`:

```java
public class Activator implements BundleActivator {
    @Override
    public void start(BundleContext context) {
        Hashtable<String, Object> properties = new Hashtable<>();
        properties.put("extension.type", "rest-extension");
        context.registerService(Object.class, new HelloController(), properties);
    }

    @Override
    public void stop(BundleContext context) {
        // stop threads and close connections the plugin opened
    }
}

@RestEndpointExtension(key = "hello", path = "", requiresPermission = "ADMIN")
@RequiresApiVersion(minimum = "1.0.0")
@RestController
public class HelloController {
    @GetMapping("/hello/{name}")
    public Map<String, String> hello(@PathVariable String name) {
        return Map.of("greeting", "Hello " + name);
    }
}
```

- The route is `/api/v1/ext/{pluginKey}` + `path` + the mapping of the method. The host adds the prefix.
- Every route needs a login. `requiresPermission` asks for a role or authority in addition.
- Compile with `-parameters`, or name each `@PathVariable` and `@RequestParam`.
- An exception answers 500 without details. A call that never returns keeps a request thread of the server busy.
- The activator must return within `arcana.plugin.operation-timeout` (30 seconds by default); otherwise the plugin counts as failed.

## Host services

```java
ServiceReference<DataSource> reference = context.getServiceReference(DataSource.class);
DataSource dataSource = context.getService(reference);
```

The host offers only whitelisted bean types. To offer another bean, annotate it with `@ExportToOSGi` and add its type to `arcana.plugin.security.whitelisted-bean-types`. A refused type is recorded in the audit log. The `DataSource` is the one of the server, with the same database rights.

## Trust

A file is loaded only if one of these is true:

1. Its SHA-256 is in `arcana.plugin.security.allowed-sha256`:

   ```bash
   sha256sum build/libs/my-plugin-1.0.0.jar
   ```

2. Every entry is signed by a certificate in `arcana.plugin.security.trusted-certificates-path`, or by one that a trusted CA certificate in that directory issued:

   ```bash
   jarsigner -keystore publisher.p12 build/libs/my-plugin-1.0.0.jar publisher
   ```

An unsigned or changed file, a file with entries added after signing, and another signer are refused. Certificate revocation is not checked: to withdraw trust, remove the certificate and restart.

## Install

Copy the file into `arcana.plugin.plugins-directory` before start-up, or use the management API as an administrator:

```bash
curl -H "Authorization: Bearer $TOKEN" -F file=@my-plugin-1.0.0.jar http://localhost:8080/api/v1/plugins/install
curl -H "Authorization: Bearer $TOKEN" -X POST http://localhost:8080/api/v1/plugins/com.example.hello/enable
```

An installed plugin is started again at the next start of the server. To replace a version, remove the old one first.

| Answer | Meaning |
|--------|---------|
| 409 | A plugin with this key is installed |
| 422 | Refused: not trusted, wrong version, invalid manifest or too large |
| 500 | The plugin failed to start or stop; the message has the reason |
| 503 | The plugin system is off or did not start |

## Tests

`PluginSystemIntegrationTest` compiles small plugins from source and calls them over HTTP; use it as an example for your own.
