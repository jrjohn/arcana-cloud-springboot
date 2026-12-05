package com.arcana.cloud.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Shared secret for service-to-service calls on {@code /internal/**}.
 *
 * <p>Active whenever a layer serves or calls the internal HTTP endpoints
 * (layered deployment with HTTP protocol). Startup fails if the token
 * (env {@code INTERNAL_SERVICE_TOKEN}) is missing or shorter than
 * {@value #MIN_LENGTH} characters. The value is never logged.</p>
 */
@Component
@ConditionalOnExpression(
    "'${communication.protocol:grpc}' == 'http'"
        + " and ('${deployment.layer:}' == 'controller' or '${deployment.layer:}' == 'service')"
)
public class InternalServiceToken {

    public static final String HEADER = "X-Internal-Token";
    static final int MIN_LENGTH = 32;

    private final byte[] token;

    public InternalServiceToken(@Value("${internal.service.token:}") String token) {
        if (token == null || token.isBlank() || token.length() < MIN_LENGTH) {
            throw new IllegalStateException(
                "INTERNAL_SERVICE_TOKEN must be set (>= " + MIN_LENGTH
                    + " chars) for layered HTTP deployments");
        }
        this.token = token.getBytes(StandardCharsets.UTF_8);
    }

    /** Constant-time comparison against the configured token. */
    public boolean matches(String candidate) {
        if (candidate == null) {
            return false;
        }
        return MessageDigest.isEqual(token, candidate.getBytes(StandardCharsets.UTF_8));
    }

    /** Header value for outbound internal calls. */
    public String value() {
        return new String(token, StandardCharsets.UTF_8);
    }

    @Override
    public String toString() {
        return "InternalServiceToken[REDACTED]";
    }
}
