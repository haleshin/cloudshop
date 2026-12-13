package io.github.haleshin.cloudshop.config;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * Lets the SPA (a different origin) call the API from the browser.
 * Origins come from {@code app.cors.allowed-origins}, set in the cloud by the
 * env var {@code APP_CORS_ALLOWED_ORIGINS} (comma-separated).
 * <p>
 * Spring Security applies this before it checks tokens, so a preflight ({@code OPTIONS}) needs
 * no token: the browser never sends one with it.
 */
@Configuration(proxyBeanMethods = false)
public class CorsConfig {

    @Bean
    public CorsConfigurationSource corsConfigurationSource(
            @Value("${app.cors.allowed-origins}") List<String> allowedOrigins) {
        List<String> origins = allowedOrigins.stream().map(String::strip).toList();

        CorsConfiguration health = new CorsConfiguration();
        health.setAllowedOrigins(origins);
        health.setAllowedMethods(List.of("GET"));

        CorsConfiguration api = new CorsConfiguration();
        api.setAllowedOrigins(origins);
        api.setAllowedMethods(List.of("GET", "PUT", "POST", "DELETE"));
        api.setAllowedHeaders(List.of(HttpHeaders.AUTHORIZATION, HttpHeaders.CONTENT_TYPE));

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/health", health);
        source.registerCorsConfiguration("/api/**", api);
        return source;
    }
}
