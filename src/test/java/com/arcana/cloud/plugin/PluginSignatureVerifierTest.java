package com.arcana.cloud.plugin;

import com.arcana.cloud.plugin.runtime.security.PluginSecurityConfig;
import com.arcana.cloud.plugin.runtime.security.PluginSignatureVerifier;
import com.arcana.cloud.plugin.runtime.security.PluginSignatureVerifier.VerificationResult;
import jdk.security.jarsigner.JarSigner;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.net.URI;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PluginSignatureVerifierTest {

    private static final String PASSWORD = "test-only";

    @TempDir
    static Path root;
    private static Path plugin;
    private static Path signed;

    @BeforeAll
    static void createKeysAndPlugin() throws Exception {
        keytool("-genkeypair", "-alias", "publisher", "-dname", "CN=Publisher", "-keyalg", "EC");
        keytool("-genkeypair", "-alias", "stranger", "-dname", "CN=Stranger", "-keyalg", "EC");
        keytool("-genkeypair", "-alias", "ca", "-dname", "CN=CA", "-keyalg", "EC", "-ext", "bc:c");
        issue("ca", "issued");
        issue("publisher", "forged");
        plugin = PluginJar.plugin("signed.plugin").source("Thing", "public class Thing { }").build(root);
        signed = sign("publisher");
    }

    private static void keytool(String... arguments) throws Exception {
        List<String> command = new ArrayList<>(List.of(
            Path.of(System.getProperty("java.home"), "bin", "keytool").toString()));
        command.addAll(List.of(arguments));
        command.addAll(List.of("-keystore", root.resolve("keys.p12").toString(), "-storepass", PASSWORD));
        Process process = new ProcessBuilder(command).redirectErrorStream(true)
            .redirectOutput(root.resolve("keytool.log").toFile()).start();
        assertEquals(0, process.waitFor(), () -> "keytool failed: " + command.get(1));
    }

    /** Creates a key whose certificate is issued by another key. */
    private static void issue(String issuer, String alias) throws Exception {
        String request = root.resolve(alias + ".csr").toString();
        String certificate = root.resolve(alias + ".issued").toString();
        keytool("-genkeypair", "-alias", alias, "-dname", "CN=" + alias, "-keyalg", "EC");
        keytool("-certreq", "-alias", alias, "-file", request);
        keytool("-gencert", "-alias", issuer, "-infile", request, "-outfile", certificate);
        keytool("-importcert", "-noprompt", "-alias", alias, "-file", certificate);
    }

    private static KeyStore keys() throws Exception {
        return KeyStore.getInstance(root.resolve("keys.p12").toFile(), PASSWORD.toCharArray());
    }

    private static Path sign(String alias) throws Exception {
        Path result = root.resolve(alias + "-signed.jar");
        KeyStore.PrivateKeyEntry key = (KeyStore.PrivateKeyEntry)
            keys().getEntry(alias, new KeyStore.PasswordProtection(PASSWORD.toCharArray()));
        try (ZipFile in = new ZipFile(plugin.toFile()); OutputStream out = Files.newOutputStream(result)) {
            new JarSigner.Builder(key).build().sign(in, out);
        }
        return result;
    }

    private static VerificationResult verify(Path jar, Set<String> digests, String... trusted) throws Exception {
        Path certificates = Files.createTempDirectory(root, "certs");
        for (String alias : trusted) {
            Files.write(certificates.resolve(alias + ".cer"), keys().getCertificate(alias).getEncoded());
        }
        PluginSecurityConfig config = new PluginSecurityConfig();
        config.setAllowedSha256(digests);
        config.setTrustedCertificatesPath(certificates.toString());
        PluginSignatureVerifier verifier = new PluginSignatureVerifier(config);
        assertEquals(!digests.isEmpty() || trusted.length > 0, verifier.canTrustAnything());
        return verifier.verify(jar);
    }

    private static Path changed(String entry) throws Exception {
        Path copy = Files.copy(signed, Files.createTempDirectory(root, "changed").resolve("changed.jar"));
        try (FileSystem zip = FileSystems.newFileSystem(URI.create("jar:" + copy.toUri()), Map.of())) {
            Files.writeString(zip.getPath(entry), "changed");
        }
        return copy;
    }

    @Test
    void acceptsAFileSignedByATrustedCertificate() throws Exception {
        VerificationResult result = verify(signed, Set.of(), "publisher");
        assertTrue(result.verified(), result.message());
        assertTrue(result.message().contains("CN=Publisher"));
    }

    @Test
    void acceptsAnUnsignedFileOnTheDigestList() throws Exception {
        assertTrue(verify(plugin, Set.of(PluginJar.sha256(plugin).toUpperCase())).verified());
    }

    @Test
    void refusesEverythingWhenNothingIsConfigured() throws Exception {
        assertFalse(verify(plugin, Set.of()).verified());
        assertFalse(verify(signed, Set.of()).verified());
    }

    @Test
    void refusesAnUnsignedFile() throws Exception {
        assertFalse(verify(plugin, Set.of("00"), "publisher").verified());
    }

    @Test
    void refusesAChangedEntry() throws Exception {
        VerificationResult result = verify(changed("sample/Thing.class"), Set.of(), "publisher");
        assertFalse(result.verified());
        assertTrue(result.message().startsWith("Signature does not match"), result.message());
    }

    @Test
    void refusesAnEntryAddedAfterSigning() throws Exception {
        assertFalse(verify(changed("sample/Extra.class"), Set.of(), "publisher").verified());
        assertFalse(verify(changed("META-INF/services"), Set.of(), "publisher").verified());
    }

    @Test
    void refusesAChangedManifestHeader() throws Exception {
        Path copy = Files.copy(signed, root.resolve("header.jar"));
        try (FileSystem zip = FileSystems.newFileSystem(URI.create("jar:" + copy.toUri()), Map.of())) {
            Path manifest = zip.getPath("META-INF/MANIFEST.MF");
            Files.writeString(manifest, Files.readString(manifest)
                .replace("Bundle-Version: 1.0.0", "Bundle-Version: 1.0.1"));
        }
        assertFalse(verify(copy, Set.of(), "publisher").verified());
    }

    @Test
    void refusesAnotherSigner() throws Exception {
        assertFalse(verify(sign("stranger"), Set.of(), "publisher").verified());
    }

    @Test
    void acceptsACertificateIssuedByATrustedCaOnly() throws Exception {
        assertTrue(verify(sign("issued"), Set.of(), "ca").verified());
        assertFalse(verify(sign("forged"), Set.of(), "publisher").verified());
    }

    @Test
    void refusesAFileThatIsNoJar() throws Exception {
        Path text = Files.writeString(root.resolve("text.jar"), "no jar");
        assertFalse(verify(text, Set.of(), "publisher").verified());
    }
}
