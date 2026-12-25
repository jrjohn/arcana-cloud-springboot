package com.arcana.cloud.plugin.runtime.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSigner;
import java.security.DigestInputStream;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Decides whether a plugin file may be loaded.
 *
 * <p>Plugins run inside the server process without a sandbox, so a file is accepted only if its SHA-256 digest
 * is listed in {@code arcana.plugin.security.allowed-sha256}, or if every entry is signed by a certificate from
 * {@code arcana.plugin.security.trusted-certificates-path}. With neither configured, nothing is accepted.</p>
 */
@Component
public class PluginSignatureVerifier {

    private static final Logger log = LoggerFactory.getLogger(PluginSignatureVerifier.class);

    /** The files that carry the signature itself; everything else in the JAR must be signed. */
    private static final Pattern SIGNATURE_FILE =
        Pattern.compile("META-INF/(MANIFEST\\.MF|[^/]+\\.(SF|RSA|DSA|EC))", Pattern.CASE_INSENSITIVE);

    private final Set<String> allowedDigests = new HashSet<>();
    private final Set<X509Certificate> trustedCertificates = new HashSet<>();

    public PluginSignatureVerifier(PluginSecurityConfig securityConfig) {
        securityConfig.getAllowedSha256().forEach(digest ->
            allowedDigests.add(digest.trim().toLowerCase(Locale.ROOT)));
        loadTrustedCertificates(securityConfig.getTrustedCertificatesPath());
    }

    /**
     * The decision about one file.
     *
     * @param verified whether the file may be loaded
     * @param message  how it was trusted, or why it was refused
     */
    public record VerificationResult(boolean verified, String message) {
    }

    /**
     * Returns whether any digest or certificate is configured. If not, every plugin is refused.
     */
    public boolean canTrustAnything() {
        return !allowedDigests.isEmpty() || !trustedCertificates.isEmpty();
    }

    /**
     * Checks a plugin file. The caller must load exactly the bytes that were checked.
     *
     * @param jar the plugin file
     * @return the decision
     */
    public VerificationResult verify(Path jar) {
        try {
            String digest = sha256(jar);
            if (allowedDigests.contains(digest)) {
                return new VerificationResult(true, "SHA-256 " + digest + " is on the allow list");
            }
            return verifySignature(jar, digest);
        } catch (SecurityException e) {
            return new VerificationResult(false, "Signature does not match the content: " + e.getMessage());
        } catch (IOException e) {
            return new VerificationResult(false, "Not a readable JAR file: " + e.getMessage());
        }
    }

    private VerificationResult verifySignature(Path jar, String digest) throws IOException {
        Set<String> names = new HashSet<>();
        X509Certificate signer = null;
        try (JarFile file = new JarFile(jar.toFile(), true)) {
            List<JarEntry> entries = file.stream().toList();
            for (JarEntry entry : entries) {
                if (!names.add(entry.getName())) {
                    return new VerificationResult(false, "Duplicate entry " + entry.getName());
                }
                if (entry.isDirectory() || SIGNATURE_FILE.matcher(entry.getName()).matches()) {
                    continue;
                }
                readFully(file, entry);
                signer = trustedSigner(entry.getCodeSigners());
                if (signer == null) {
                    return new VerificationResult(false, "SHA-256 " + digest + " is not on the allow list and "
                        + entry.getName() + " is not signed by a trusted certificate");
                }
            }
        }
        return signer == null
            ? new VerificationResult(false, "The JAR file has no content")
            : new VerificationResult(true, "Signed by " + signer.getSubjectX500Principal().getName());
    }

    /** Signers of an entry are only known, and a changed entry only detected, after reading all of it. */
    private static void readFully(JarFile file, JarEntry entry) throws IOException {
        try (InputStream content = file.getInputStream(entry)) {
            content.transferTo(java.io.OutputStream.nullOutputStream());
        }
    }

    private X509Certificate trustedSigner(CodeSigner[] signers) {
        if (signers == null) {
            return null;
        }
        for (CodeSigner signer : signers) {
            if (signer.getSignerCertPath().getCertificates().getFirst() instanceof X509Certificate certificate
                    && isTrusted(certificate)) {
                return certificate;
            }
        }
        return null;
    }

    private boolean isTrusted(X509Certificate certificate) {
        try {
            certificate.checkValidity();
        } catch (GeneralSecurityException e) {
            return false;
        }
        return trustedCertificates.contains(certificate)
            || trustedCertificates.stream().anyMatch(authority -> issued(authority, certificate));
    }

    /** Only a certificate marked as a CA can vouch for another one. */
    private static boolean issued(X509Certificate authority, X509Certificate certificate) {
        if (authority.getBasicConstraints() < 0
                || !authority.getSubjectX500Principal().equals(certificate.getIssuerX500Principal())) {
            return false;
        }
        try {
            authority.checkValidity();
            certificate.verify(authority.getPublicKey());
            return true;
        } catch (GeneralSecurityException e) {
            return false;
        }
    }

    private static String sha256(Path file) throws IOException {
        try (DigestInputStream in = new DigestInputStream(
                Files.newInputStream(file), MessageDigest.getInstance("SHA-256"))) {
            in.transferTo(java.io.OutputStream.nullOutputStream());
            return HexFormat.of().formatHex(in.getMessageDigest().digest());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private void loadTrustedCertificates(String location) {
        if (location == null || location.isBlank() || !Files.exists(Path.of(location))) {
            return;
        }
        for (Path file : certificateFiles(Path.of(location))) {
            try (InputStream content = Files.newInputStream(file)) {
                trustedCertificates.add((X509Certificate)
                    CertificateFactory.getInstance("X.509").generateCertificate(content));
            } catch (IOException | GeneralSecurityException e) {
                log.error("Ignoring unreadable plugin certificate {}", file, e);
            }
        }
        log.info("Loaded {} trusted plugin certificates", trustedCertificates.size());
    }

    private static List<Path> certificateFiles(Path location) {
        if (!Files.isDirectory(location)) {
            return List.of(location);
        }
        try (Stream<Path> files = Files.list(location)) {
            return new ArrayList<>(files
                .filter(file -> file.getFileName().toString().toLowerCase(Locale.ROOT)
                    .matches(".*\\.(crt|pem|cer)"))
                .toList());
        } catch (IOException e) {
            log.error("Cannot read the plugin certificate directory {}", location, e);
            return List.of();
        }
    }
}
