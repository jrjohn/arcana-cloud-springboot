package com.arcana.cloud.security;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.UnsupportedJwtException;
import io.jsonwebtoken.security.Keys;
import io.jsonwebtoken.security.SignatureException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * jjwt up to 0.13.0 puts no limit on the size of a decompressed encrypted token (GHSA-j78m-9g88-c867).
 * This service only verifies signed tokens. These tests are the reason for the exemption in
 * .safe-qube-ignore.yaml: if one fails, the exemption is no longer true.
 */
@DisplayName("Compressed tokens are rejected before anything is decompressed")
class JwtTokenProviderCompressedTokenTest {

    /** 32 characters, so that it is also a valid key for A256GCM. */
    private static final String SECRET = "unit-test-signing-value-01234567";
    private static final int LARGE = 5_000_000;

    private final SecretKey key = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
    private JwtTokenProvider tokenProvider;

    @BeforeEach
    void setUp() {
        tokenProvider = new JwtTokenProvider();
        ReflectionTestUtils.setField(tokenProvider, "jwtSecret", SECRET);
    }

    /** A small token that becomes large, encrypted with the right key: the best case for an attacker. */
    private String encryptedToken() {
        SecretKey aes = new SecretKeySpec(key.getEncoded(), "AES");
        return Jwts.builder()
            .subject("1")
            .claim("filler", "0".repeat(LARGE))
            .compressWith(Jwts.ZIP.DEF)
            .encryptWith(aes, Jwts.ENC.A256GCM)
            .compact();
    }

    @Test
    @DisplayName("an encrypted token has no key here, so it is never decrypted or decompressed")
    void encryptedTokenIsRejected() {
        String token = encryptedToken();

        assertTrue(token.length() < LARGE / 100, "the token itself is small");
        assertFalse(tokenProvider.validateToken(token));
        UnsupportedJwtException error = assertThrows(UnsupportedJwtException.class,
            () -> tokenProvider.getUserIdFromToken(token));
        assertTrue(error.getMessage().contains("unable to locate key"), error.getMessage());
        assertThrows(UnsupportedJwtException.class, () -> tokenProvider.getUsernameFromToken(token));
        assertThrows(UnsupportedJwtException.class, () -> tokenProvider.getRoleFromToken(token));
    }

    @Test
    @DisplayName("control: a parser that has the key does decompress the same token")
    void sameTokenIsReadableWithTheKey() {
        SecretKey aes = new SecretKeySpec(key.getEncoded(), "AES");

        String filler = Jwts.parser().decryptWith(aes).build()
            .parseEncryptedClaims(encryptedToken()).getPayload().get("filler", String.class);

        assertEquals(LARGE, filler.length());
    }

    @Test
    @DisplayName("a signed token is decompressed only after its signature was verified")
    void signatureIsCheckedBeforeDecompression() {
        Base64.Encoder base64 = Base64.getUrlEncoder().withoutPadding();
        String header = base64.encodeToString(
            "{\"alg\":\"HS256\",\"zip\":\"DEF\"}".getBytes(StandardCharsets.UTF_8));
        // Cannot be decompressed: decompressing first would end in a CompressionException.
        String payload = base64.encodeToString("not deflate data".getBytes(StandardCharsets.UTF_8));
        String token = header + "." + payload + "." + base64.encodeToString(new byte[32]);

        assertFalse(tokenProvider.validateToken(token));
        assertThrows(SignatureException.class, () -> tokenProvider.getUserIdFromToken(token));
    }
}
