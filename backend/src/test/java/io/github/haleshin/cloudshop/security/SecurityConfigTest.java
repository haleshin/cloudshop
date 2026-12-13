package io.github.haleshin.cloudshop.security;

import static org.hamcrest.Matchers.startsWith;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import io.github.haleshin.cloudshop.products.CatalogUnavailableException;
import io.github.haleshin.cloudshop.products.Product;
import io.github.haleshin.cloudshop.products.ProductCatalog;

/**
 * The whole app with its real filter chains, and no Entra settings (as on the laptop).
 * {@code jwt()} puts an already-validated token in place, so no test talks to Entra;
 * the catalog is a mock, so none talks to DummyJSON.
 */
@SpringBootTest(properties = "app.cors.allowed-origins=https://shop.example")
@AutoConfigureMockMvc
class SecurityConfigTest {

    static final String OID = "11111111-2222-3333-4444-555555555555";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private ProductCatalog catalog;

    /** A token that passed the decoder, without our scope (jwt()'s default authority is SCOPE_read). */
    private static JwtRequestPostProcessor tokenWithoutScope() {
        return jwt().jwt(j -> j.claim("oid", OID));
    }

    private static JwtRequestPostProcessor tokenWithScope() {
        return jwt().jwt(j -> j.claim("oid", OID).claim("name", "Ada Lovelace"))
                .authorities(new SimpleGrantedAuthority("SCOPE_access_as_user"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/cart", "/api/cart/items/1", "/api/orders", "/api/me"})
    void protectedRoutesNeedAToken(String path) throws Exception {
        mvc.perform(get(path))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, startsWith("Bearer")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/cart", "/api/orders", "/api/me"})
    void aTokenWithoutTheScopeIsForbidden(String path) throws Exception {
        mvc.perform(get(path).with(tokenWithoutScope()))
                .andExpect(status().isForbidden())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, startsWith("Bearer error=\"insufficient_scope\"")));
    }

    @Test
    void aTokenWithTheScopeGetsThrough() throws Exception {
        // No Cosmos here, so no cart controller: a 404 shows Security let the request through.
        mvc.perform(get("/api/cart").with(tokenWithScope())).andExpect(status().isNotFound());
    }

    @Test
    void withoutEntraSettingsEveryRealTokenIsRejected() throws Exception {
        mvc.perform(get("/api/cart").header(HttpHeaders.AUTHORIZATION, "Bearer eyJhbGciOiJSUzI1NiJ9.e30.c2ln"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, startsWith("Bearer error=\"invalid_token\"")));
    }

    @Test
    void meReturnsTheUser() throws Exception {
        mvc.perform(get("/api/me").with(tokenWithScope()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(OID))
                .andExpect(jsonPath("$.name").value("Ada Lovelace"));
    }

    @Test
    void productsArePublic() throws Exception {
        when(catalog.products()).thenReturn(List.of(
                new Product(1, "Essence Mascara", new BigDecimal("9.99"), "https://cdn.example/1.webp")));

        mvc.perform(get("/api/products"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(1))
                .andExpect(jsonPath("$[0].title").value("Essence Mascara"))
                .andExpect(jsonPath("$[0].price").value(9.99))
                .andExpect(jsonPath("$[0].thumbnail").value("https://cdn.example/1.webp"))
                .andExpect(jsonPath("$[0].length()").value(4));
    }

    @Test
    void productsAnswer502WhenTheCatalogNeverLoaded() throws Exception {
        when(catalog.products()).thenThrow(new CatalogUnavailableException(new RuntimeException("DummyJSON down")));

        mvc.perform(get("/api/products"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.status").value("error"))
                .andExpect(jsonPath("$.error").value("CatalogUnavailable"));
    }

    @Test
    void everythingElseIsDenied() throws Exception {
        mvc.perform(get("/api/nope")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/products")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/nope").with(tokenWithScope())).andExpect(status().isForbidden());
    }

    @Test
    void theReceiptCallbackIgnoresBearerTokens() throws Exception {
        // Its own chain has no resource server: a junk token is not a 401. No Cosmos here, so no
        // controller (with Cosmos: ReceiptCallbackControllerTest, the HMAC check's own 401).
        mvc.perform(post("/internal/orders/" + OID + "/receipt-ready")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer junk"))
                .andExpect(status().isNotFound())
                .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE));
        mvc.perform(get("/internal/anything-else")).andExpect(status().isForbidden());
    }

    @Test
    void theTokenMetadataDoesNotClaimCertificateBoundTokens() throws Exception {
        mvc.perform(get("/.well-known/oauth-protected-resource"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tls_client_certificate_bound_access_tokens").value(false))
                .andExpect(jsonPath("$.authorization_servers").doesNotExist());
    }

    @Test
    void aPreflightFromTheShopNeedsNoToken() throws Exception {
        mvc.perform(options("/api/cart/items/1")
                        .header(HttpHeaders.ORIGIN, "https://shop.example")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "DELETE")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization,content-type"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "https://shop.example"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, "GET,PUT,POST,DELETE"));
    }

    @Test
    void aPreflightFromAnotherOriginIsRejected() throws Exception {
        mvc.perform(options("/api/cart")
                        .header(HttpHeaders.ORIGIN, "https://evil.example")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "PUT"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }
}
