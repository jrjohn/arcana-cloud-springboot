package com.arcana.cloud.security;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InternalServiceTokenTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withUserConfiguration(InternalServiceToken.class)
        .withPropertyValues("communication.protocol=http");

    @Test
    void startupFailsWhenTokenMissingOnServiceLayer() {
        runner.withPropertyValues("deployment.layer=service")
            .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void startupFailsWhenTokenTooShortOnControllerLayer() {
        runner.withPropertyValues("deployment.layer=controller", "internal.service.token=short")
            .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void startupSucceedsWithLongToken() {
        runner.withPropertyValues("deployment.layer=service",
                "internal.service.token=" + "a".repeat(32))
            .run(ctx -> assertThat(ctx).hasNotFailed().hasSingleBean(InternalServiceToken.class));
    }

    @Test
    void notRequiredInMonolithicMode() {
        runner.run(ctx -> assertThat(ctx).hasNotFailed().doesNotHaveBean(InternalServiceToken.class));
    }

    @Test
    void matchesIsExact() {
        InternalServiceToken t = new InternalServiceToken("b".repeat(32));
        assertTrue(t.matches("b".repeat(32)));
        assertFalse(t.matches("b".repeat(31)));
        assertFalse(t.matches(null));
        assertThrows(IllegalStateException.class, () -> new InternalServiceToken(null));
        assertThat(t.toString()).doesNotContain("bbbb");
    }
}
