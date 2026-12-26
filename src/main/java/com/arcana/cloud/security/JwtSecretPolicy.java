package com.arcana.cloud.security;

import lombok.extern.slf4j.Slf4j;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * Decides which value may sign tokens. A missing, short or example value is refused, so the
 * application does not start with a signing key that is printed in this repository.
 * The value is never logged and never part of an error message.
 */
@Slf4j
final class JwtSecretPolicy {

    /** HS256 key size (256 bits), the same minimum as {@link InternalServiceToken}. */
    static final int MIN_LENGTH = 32;

    private static final String HINT = " (generate one with: openssl rand -hex 32)";

    /** Parts of the example values that this repository has published. */
    private static final List<String> EXAMPLE_MARKERS = List.of(
        "${", "change-this", "change-in-production", "change-me", "changeme", "secret-key");

    private static final SecureRandom RANDOM = new SecureRandom();

    private JwtSecretPolicy() {
    }

    /**
     * Returns the signing secret to use.
     *
     * @param configured the value of {@code jwt.secret}
     * @param generateIfMissing development only: use a random secret when none is configured
     * @throws IllegalStateException if the value must not sign tokens
     */
    static String resolve(String configured, boolean generateIfMissing) {
        if (configured == null || configured.isBlank()) {
            if (generateIfMissing) {
                log.warn("JWT_SECRET is not set: using a random signing secret for this process. "
                    + "Sessions end when the application restarts.");
                return randomSecret();
            }
            throw new IllegalStateException("JWT_SECRET is required" + HINT);
        }
        String lower = configured.toLowerCase(Locale.ROOT);
        if (EXAMPLE_MARKERS.stream().anyMatch(lower::contains)) {
            throw new IllegalStateException("JWT_SECRET is an example value: set a random one" + HINT);
        }
        if (configured.length() < MIN_LENGTH) {
            throw new IllegalStateException(
                "JWT_SECRET is too short: use at least " + MIN_LENGTH + " characters" + HINT);
        }
        return configured;
    }

    private static String randomSecret() {
        byte[] bytes = new byte[MIN_LENGTH];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
