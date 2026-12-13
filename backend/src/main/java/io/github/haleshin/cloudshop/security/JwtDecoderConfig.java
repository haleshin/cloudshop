package io.github.haleshin.cloudshop.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtAudienceValidator;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * How a bearer token is checked. A token is accepted only if:
 * <ul>
 *   <li>its signature matches one of the tenant's published Entra signing keys (the JWKS);</li>
 *   <li>{@code iss} is this tenant's v2 issuer;</li>
 *   <li>{@code aud} is the client ID of {@code cloudshop-api};</li>
 *   <li>it has not expired (and is already valid: {@code nbf});</li>
 *   <li>it carries an {@code oid}, the user's ID, which the cart and orders are keyed by.</li>
 * </ul>
 * The scope ({@code access_as_user}) is checked per route in {@link SecurityConfig}.
 */
@Configuration(proxyBeanMethods = false)
public class JwtDecoderConfig {

    private static final Logger log = LoggerFactory.getLogger(JwtDecoderConfig.class);

    private static final String LOGIN = "https://login.microsoftonline.com/";

    static String issuer(String tenantId) {
        return LOGIN + tenantId + "/v2.0";
    }

    static String jwkSetUri(String tenantId) {
        return LOGIN + tenantId + "/discovery/v2.0/keys";
    }

    static OAuth2TokenValidator<Jwt> tokenValidator(String tenantId, String audience) {
        return new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer(tenantId)), // exp/nbf, iss
                new JwtAudienceValidator(audience),
                new JwtClaimValidator<String>("oid", oid -> oid != null && !oid.isBlank()));
    }

    /**
     * Lazy: the signing keys are downloaded on the first token, not at startup, and then cached.
     * Without Entra settings (laptop, tests) every token is rejected, so the protected routes answer 401.
     */
    @Bean
    public JwtDecoder jwtDecoder(EntraProperties entra) {
        if (!entra.configured()) {
            log.warn("APP_ENTRA_TENANT_ID and APP_ENTRA_API_CLIENT_ID are not set: every bearer token gets 401");
            return token -> {
                throw new BadJwtException("sign-in is not configured on this server");
            };
        }
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri(entra.tenantId())).build();
        decoder.setJwtValidator(tokenValidator(entra.tenantId(), entra.apiClientId()));
        return decoder;
    }
}
