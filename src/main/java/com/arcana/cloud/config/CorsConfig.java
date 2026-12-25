package com.arcana.cloud.config;

import java.util.Arrays;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * Which web pages of other origins may call the API ({@code cors.*}).
 */
@Configuration
public class CorsConfig {

    /**
     * Refresh scoped: a changed {@code cors.*} value from the config server applies after
     * {@code POST /actuator/refresh}, without a restart.
     */
    @Bean
    @RefreshScope
    public CorsConfigurationSource corsConfigurationSource(
            @Value("${cors.allowed-origins:*}") String allowedOrigins,
            @Value("${cors.allowed-methods:GET,POST,PUT,DELETE,OPTIONS}") String allowedMethods,
            @Value("${cors.allowed-headers:Authorization,Content-Type,X-Requested-With}") String allowedHeaders,
            @Value("${cors.exposed-headers:Authorization}") String exposedHeaders,
            @Value("${cors.max-age-seconds:3600}") long maxAgeSeconds) {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(Arrays.asList(allowedOrigins.split(",")));
        configuration.setAllowedMethods(Arrays.asList(allowedMethods.split(",")));
        configuration.setAllowedHeaders(Arrays.asList(allowedHeaders.split(",")));
        configuration.setExposedHeaders(Arrays.asList(exposedHeaders.split(",")));
        configuration.setMaxAge(maxAgeSeconds);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
