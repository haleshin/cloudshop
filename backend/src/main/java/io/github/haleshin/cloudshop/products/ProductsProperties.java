package io.github.haleshin.cloudshop.products;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where the product catalog comes from (values in application.yaml).
 *
 * @param baseUrl        DummyJSON, {@code https://dummyjson.com}
 * @param connectTimeout how long to wait for the TCP/TLS connection (2 s)
 * @param readTimeout    how long to wait for the answer (5 s)
 */
@ConfigurationProperties("app.products")
public record ProductsProperties(String baseUrl, Duration connectTimeout, Duration readTimeout) {
}
