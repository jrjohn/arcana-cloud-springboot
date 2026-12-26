plugins {
    java
    eclipse
    id("biz.aQute.bnd.builder") version "7.5.0"
}

group = "com.arcana.plugin"
version = "1.0.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
    maven { url = uri("https://repo.spring.io/milestone") }
}

dependencies {
    // Plugin API (compile-only since host provides it)
    compileOnly(project(":arcana-plugin-api"))

    // OSGi API
    compileOnly("org.osgi:osgi.core:8.0.0")
    compileOnly("org.osgi:org.osgi.service.component.annotations:1.5.1")

    // Jakarta APIs (provided by host)
    compileOnly("jakarta.persistence:jakarta.persistence-api:3.2.0")
    compileOnly("jakarta.validation:jakarta.validation-api:3.1.1")

    // Spring (provided by host)
    compileOnly("org.springframework:spring-web:7.1.1")
    compileOnly("org.springframework:spring-context:7.1.1")
    compileOnly("org.springframework.data:spring-data-jpa:4.2.1")

    // Logging
    compileOnly("org.slf4j:slf4j-api:2.0.20")
}

// Spring reads the names of request parameters from the class files
tasks.withType<JavaCompile> {
    options.compilerArgs.add("-parameters")
}

tasks.jar {
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE

    manifest {
        attributes(
            "Bundle-ManifestVersion" to "2",
            "Bundle-SymbolicName" to "com.arcana.plugin.audit",
            "Bundle-Version" to project.version,
            "Bundle-Name" to "Arcana Audit Plugin",
            "Bundle-Description" to "Comprehensive audit logging for Arcana Cloud",
            "Bundle-Vendor" to "Arcana Cloud",
            "Bundle-Activator" to "com.arcana.plugin.audit.Activator",
            "Arcana-Plugin-Key" to "com.arcana.plugin.audit",
            "Arcana-Plugin-Name" to "Audit Log Plugin",
            "Arcana-Min-Platform-Version" to "1.0.0",
            "Import-Package" to listOf(
                "com.arcana.cloud.plugin.api;version=\"[1.0,2.0)\"",
                "com.arcana.cloud.plugin.extension;version=\"[1.0,2.0)\"",
                "com.arcana.cloud.plugin.event;version=\"[1.0,2.0)\"",
                "com.arcana.cloud.plugin.lifecycle;version=\"[1.0,2.0)\"",
                "org.osgi.framework;version=\"[1.8,2.0)\"",
                "javax.sql",
                "org.slf4j;version=\"[2.0,3.0)\"",
                "org.springframework.web.bind.annotation;version=\"[7.0,8.0)\"",
                "org.springframework.http;version=\"[7.0,8.0)\""
            ).joinToString(","),
            "Export-Package" to "com.arcana.plugin.audit.api;version=\"1.0.0\""
        )
    }
}

// Create bundle task for OSGi
tasks.register<Copy>("bundle") {
    dependsOn(tasks.jar)
    from(tasks.jar.get().archiveFile)
    into("${rootProject.projectDir}/plugins")
}

// Create a resolvable configuration for Eclipse that includes compileOnly dependencies
val eclipseCompileOnly by configurations.creating {
    extendsFrom(configurations.compileOnly.get())
    isCanBeResolved = true
    isCanBeConsumed = false
}

// Eclipse configuration - make compileOnly dependencies visible and fix JRE
eclipse {
    classpath {
        plusConfigurations.add(eclipseCompileOnly)
        file {
            whenMerged {
                val cp = this as org.gradle.plugins.ide.eclipse.model.Classpath
                // Fix JRE container to use JavaSE-17
                cp.entries.filterIsInstance<org.gradle.plugins.ide.eclipse.model.Container>()
                    .filter { it.path.contains("JRE_CONTAINER") }
                    .forEach { container ->
                        container.path = "org.eclipse.jdt.launching.JRE_CONTAINER/org.eclipse.jdt.internal.debug.ui.launcher.StandardVMType/JavaSE-17"
                    }
            }
        }
    }
    jdt {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
