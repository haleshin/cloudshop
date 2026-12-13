package io.github.haleshin.cloudshop.products;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** The catalog against a mocked DummyJSON: nothing leaves the JVM. */
class ProductCatalogTest {

    static final String URL = "https://dummyjson.com/products?limit=12&select=title,price,thumbnail";

    // Shaped like DummyJSON's real answer, including the fields we ignore.
    static final String PAGE = """
            {"products":[
              {"id":1,"title":"Essence Mascara","price":9.99,"thumbnail":"https://cdn.example/1.webp"},
              {"id":2,"title":"Eyeshadow Palette","price":19.99,"thumbnail":"https://cdn.example/2.webp"}
            ],"total":194,"skip":0,"limit":2}""";

    static final String OTHER_PAGE = """
            {"products":[{"id":3,"title":"Powder Canister","price":14.99,"thumbnail":"https://cdn.example/3.webp"}]}""";

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-13T10:00:00Z"));
    private MockRestServiceServer server;
    private ProductCatalog catalog;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://dummyjson.com");
        server = MockRestServiceServer.bindTo(builder).build();
        catalog = new ProductCatalog(builder.build(), clock);
    }

    @Test
    void loadsAndMapsTheProducts() {
        server.expect(once(), requestTo(URL)).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(PAGE, MediaType.APPLICATION_JSON));

        assertThat(catalog.products()).containsExactly(
                new Product(1, "Essence Mascara", new BigDecimal("9.99"), "https://cdn.example/1.webp"),
                new Product(2, "Eyeshadow Palette", new BigDecimal("19.99"), "https://cdn.example/2.webp"));
        server.verify();
    }

    @Test
    void keepsTheListForAnHour() {
        server.expect(once(), requestTo(URL)).andRespond(withSuccess(PAGE, MediaType.APPLICATION_JSON));

        catalog.products();
        clock.advance(Duration.ofMinutes(59));
        assertThat(catalog.products()).hasSize(2);
        server.verify(); // exactly one request
    }

    @Test
    void refetchesAfterAnHour() {
        server.expect(once(), requestTo(URL)).andRespond(withSuccess(PAGE, MediaType.APPLICATION_JSON));
        server.expect(once(), requestTo(URL)).andRespond(withSuccess(OTHER_PAGE, MediaType.APPLICATION_JSON));

        catalog.products();
        clock.advance(Duration.ofMinutes(61));
        assertThat(catalog.products()).extracting(Product::id).containsExactly(3L);
        server.verify();
    }

    @Test
    void servesTheStaleListWhenARefreshFails() {
        server.expect(once(), requestTo(URL)).andRespond(withSuccess(PAGE, MediaType.APPLICATION_JSON));
        server.expect(once(), requestTo(URL)).andRespond(withServerError());

        List<Product> first = catalog.products();
        clock.advance(Duration.ofHours(2));
        assertThat(catalog.products()).isEqualTo(first);
        server.verify();
    }

    @Test
    void afterAFailedRefreshWaitsAMinuteBeforeTheNextTry() {
        server.expect(once(), requestTo(URL)).andRespond(withSuccess(PAGE, MediaType.APPLICATION_JSON));
        server.expect(once(), requestTo(URL)).andRespond(withServerError());
        server.expect(once(), requestTo(URL)).andRespond(withSuccess(OTHER_PAGE, MediaType.APPLICATION_JSON));

        List<Product> first = catalog.products();
        clock.advance(Duration.ofHours(2));
        assertThat(catalog.products()).isEqualTo(first); // the failed refresh
        // A cart PUT calls find() once per line: none of these may wait on DummyJSON again.
        for (int i = 0; i < 10; i++) {
            assertThat(catalog.find(1)).isPresent();
        }
        clock.advance(Duration.ofSeconds(59));
        assertThat(catalog.products()).isEqualTo(first);

        clock.advance(Duration.ofSeconds(1)); // one minute after the failure: one new try
        assertThat(catalog.products()).isNotEqualTo(first);
        server.verify();
    }

    @Test
    void failsOnlyWhenItNeverLoaded() {
        server.expect(once(), requestTo(URL)).andRespond(withServerError());
        server.expect(once(), requestTo(URL)).andRespond(withSuccess(PAGE, MediaType.APPLICATION_JSON));

        assertThatThrownBy(catalog::products).isInstanceOf(CatalogUnavailableException.class);
        // A failure is not cached: the next call tries again.
        assertThat(catalog.products()).hasSize(2);
        server.verify();
    }

    @Test
    void findsAProductById() {
        server.expect(once(), requestTo(URL)).andRespond(withSuccess(PAGE, MediaType.APPLICATION_JSON));

        assertThat(catalog.find(2)).map(Product::price).contains(new BigDecimal("19.99"));
        assertThat(catalog.find(99)).isEmpty();
        server.verify();
    }

    /** A clock the test moves by hand. */
    static final class MutableClock extends java.time.Clock {
        private Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public java.time.Clock withZone(java.time.ZoneId zone) {
            throw new UnsupportedOperationException();
        }
    }
}
