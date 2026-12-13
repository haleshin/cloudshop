package io.github.haleshin.cloudshop.products;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import com.sun.net.httpserver.HttpServer;

import io.github.haleshin.cloudshop.products.ProductCatalogTest.MutableClock;

/**
 * The real HTTP client against a local server that stalls: the read timeout must cut the call short,
 * and the catalog must fall back to its last good copy.
 */
class ProductCatalogTimeoutTest {

    private final CountDownLatch release = new CountDownLatch(1);
    private HttpServer server;

    @AfterEach
    void stop() {
        release.countDown();
        server.stop(0);
    }

    @Test
    void aSlowRefreshServesTheStaleList() throws IOException {
        AtomicInteger calls = new AtomicInteger();
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/products", exchange -> {
            if (calls.incrementAndGet() > 1) {
                try {
                    release.await(10, TimeUnit.SECONDS); // stall far past the read timeout
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] body = ProductCatalogTest.PAGE.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        String baseUrl = "http://localhost:" + server.getAddress().getPort();
        ProductsProperties props = new ProductsProperties(baseUrl, Duration.ofSeconds(2), Duration.ofMillis(200));
        RestClient client = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(ProductsConfig.requestFactory(props))
                .build();
        MutableClock clock = new MutableClock(Instant.parse("2026-12-13T10:00:00Z"));
        ProductCatalog catalog = new ProductCatalog(client, clock);

        List<Product> first = catalog.products();
        clock.advance(Duration.ofHours(2));

        long start = System.nanoTime();
        assertThat(catalog.products()).isEqualTo(first);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
        assertThat(calls).hasValue(2);
    }
}
