package com.arcana.cloud.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtSecretPolicyTest {

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "                                        "})
    void missingValueIsRefused(String value) {
        assertThatThrownBy(() -> JwtSecretPolicy.resolve(value, false))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("JWT_SECRET is required");
    }

    /** Every example value this repository has ever shipped in configuration, manifests or guides. */
    @ParameterizedTest
    @ValueSource(strings = {
        "your-256-bit-secret-key-change-this-in-production-must-be-at-least-32-characters",
        "your-production-secret-key-must-be-very-secure",
        "your-super-secret-jwt-key-change-in-production-must-be-at-least-32-characters",
        "your-super-secret-jwt-key-change-in-production-must-be-32-chars",
        "your-super-secret-jwt-key-change-in-production",
        "your-256-bit-secret-key-change-in-production",
        "your-256-bit-secret-key-must-be-at-least-32-characters",
        "your-256-bit-secret-key",
        "ci-test-secret-key-32-chars-long-ok",
        "test-secret-key-for-testing-only-must-be-32-chars",
        "YOUR-PRODUCTION-SECRET-KEY-MUST-BE-VERY-SECURE",
        "${JWT_SECRET}"
    })
    void exampleValueIsRefusedInEveryMode(String value) {
        for (boolean development : new boolean[] {false, true}) {
            assertThatThrownBy(() -> JwtSecretPolicy.resolve(value, development))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("example value")
                .hasMessageNotContaining(value);
        }
    }

    @Test
    void lengthLimitIs32Characters() {
        String tooShort = "a".repeat(31);
        assertThatThrownBy(() -> JwtSecretPolicy.resolve(tooShort, true))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("too short")
            .hasMessageNotContaining(tooShort);
        assertThat(JwtSecretPolicy.resolve("a".repeat(32), false)).isEqualTo("a".repeat(32));
    }

    @Test
    void developmentGetsADifferentRandomSecretEachTime() {
        String first = JwtSecretPolicy.resolve("", true);
        assertThat(first).hasSize(64).isNotEqualTo(JwtSecretPolicy.resolve("", true));
        assertThat(JwtSecretPolicy.resolve(first, false)).isEqualTo(first);
    }
}
