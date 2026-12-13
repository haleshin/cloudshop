package io.github.haleshin.cloudshop.security;

import static org.springframework.security.config.Customizer.withDefaults;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.OAuth2ProtectedResourceMetadata;
import org.springframework.security.web.SecurityFilterChain;

import jakarta.servlet.DispatcherType;

/**
 * Who may call what. Stateless: no sessions and no cookies, the browser sends a bearer token on each
 * call, so there is nothing for CSRF to protect and it is off.
 * <p>
 * Two filter chains:
 * <ol>
 *   <li>{@code /internal/**}: the receipt Lambda's callback. No bearer tokens at all: the callback
 *       proves itself with its HMAC signature (Slice 4), so even a stray {@code Authorization} header
 *       can't make Security answer before that check does.</li>
 *   <li>Everything else: Entra bearer tokens ({@link JwtDecoderConfig}), CORS for the SPA
 *       ({@code CorsConfig}), and a short allow-list. Anything not listed is denied (apart from the
 *       token metadata document, see {@link #describe}).</li>
 * </ol>
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    static final String SCOPE = "SCOPE_access_as_user";

    @Bean
    @Order(1)
    public SecurityFilterChain internalChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/internal/**")
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, "/internal/orders/*/receipt-ready").permitAll()
                        .anyRequest().denyAll());
        return stateless(http).build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain apiChain(HttpSecurity http, EntraProperties entra) throws Exception {
        http.cors(withDefaults())
                .authorizeHttpRequests(auth -> auth
                        // Spring Boot renders errors (e.g. a 404) on /error; let that through,
                        // or every error on an allowed route would turn into a 401.
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/health", "/api/products").permitAll()
                        .requestMatchers("/api/me", "/api/cart/**", "/api/orders/**").hasAuthority(SCOPE)
                        .anyRequest().denyAll())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(withDefaults())
                        .protectedResourceMetadata(m -> m.protectedResourceMetadataCustomizer(
                                metadata -> describe(metadata, entra))));
        return stateless(http).build();
    }

    /**
     * Spring Security 7 always publishes {@code /.well-known/oauth-protected-resource} (RFC 9728) and
     * points to it from every 401. It can't be switched off, so it says the truth: tokens come from
     * our Entra tenant, with our scope, and are not bound to a client certificate.
     */
    private static void describe(OAuth2ProtectedResourceMetadata.Builder metadata, EntraProperties entra) {
        metadata.tlsClientCertificateBoundAccessTokens(false);
        if (entra.configured()) {
            metadata.authorizationServer(JwtDecoderConfig.issuer(entra.tenantId()))
                    .scope("api://" + entra.apiClientId() + "/access_as_user");
        }
    }

    private static HttpSecurity stateless(HttpSecurity http) throws Exception {
        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable());
    }
}
