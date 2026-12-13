package io.github.haleshin.cloudshop;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import io.github.haleshin.cloudshop.cart.CartRepository;
import io.github.haleshin.cloudshop.files.S3FileStore;
import io.github.haleshin.cloudshop.orders.OrderRepository;
import io.github.haleshin.cloudshop.products.Product;
import io.github.haleshin.cloudshop.products.ProductCatalog;

/**
 * The whole app, real Security chains, with Cosmos switched on as in the cloud. The endpoint is
 * {@code cosmos.invalid}, and the client is built only on first use, so nothing ever connects:
 * the repositories, S3 and the catalog are mocks. The clock is pinned to the HMAC test vector's time.
 */
@SpringBootTest(properties = {
        "app.cosmos.endpoint=https://cosmos.invalid:443/",
        "app.azure.client-id=66666666-7777-8888-9999-000000000000",
        "app.receipt.callback-secret=test-secret"})
@AutoConfigureMockMvc
public abstract class CosmosEnabledTestBase {

    public static final String OID = "11111111-2222-3333-4444-555555555555";
    public static final String OTHER_OID = "99999999-8888-7777-6666-555555555555";
    public static final Instant NOW = Instant.ofEpochSecond(1_700_000_000L);
    /** {@code NOW} as the app stores it. */
    public static final String NOW_TEXT = "2023-11-14T22:13:20.000Z";

    public static final Product MASCARA = new Product(1, "Essence Mascara", new BigDecimal("9.99"), "https://cdn.example/1.webp");
    public static final Product PALETTE = new Product(2, "Eyeshadow Palette", new BigDecimal("19.99"), "https://cdn.example/2.webp");

    @Autowired
    protected MockMvc mvc;

    @MockitoBean
    protected ProductCatalog catalog;

    @MockitoBean
    protected CartRepository carts;

    @MockitoBean
    protected OrderRepository orders;

    @MockitoBean
    protected S3FileStore files;

    @TestBean
    protected Clock clock;

    static Clock clock() {
        return Clock.fixed(NOW, ZoneOffset.UTC);
    }

    @BeforeEach
    void twoProducts() {
        when(catalog.find(1L)).thenReturn(Optional.of(MASCARA));
        when(catalog.find(2L)).thenReturn(Optional.of(PALETTE));
    }

    protected static JwtRequestPostProcessor user() {
        return jwt().jwt(j -> j.claim("oid", OID).claim("name", "Ada Lovelace"))
                .authorities(new SimpleGrantedAuthority("SCOPE_access_as_user"));
    }
}
