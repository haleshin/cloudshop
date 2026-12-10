package io.github.haleshin.cloudshop.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Lets the SPA (a different origin) call the API from the browser.
 * Origins come from {@code app.cors.allowed-origins}, set in the cloud by the
 * env var {@code APP_CORS_ALLOWED_ORIGINS} (comma-separated).
 */
@Configuration
public class CorsConfig implements WebMvcConfigurer {

    private final String[] allowedOrigins;

    public CorsConfig(@Value("${app.cors.allowed-origins}") String[] allowedOrigins) {
        this.allowedOrigins = allowedOrigins;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/health")
                .allowedOrigins(allowedOrigins)
                .allowedMethods("GET");
    }
}
