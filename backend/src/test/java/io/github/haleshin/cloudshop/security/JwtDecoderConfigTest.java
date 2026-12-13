package io.github.haleshin.cloudshop.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/** What makes a token acceptable, checked on built {@link Jwt}s: no keys, no Entra. */
class JwtDecoderConfigTest {

    static final String TENANT = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee";
    static final String API_CLIENT_ID = "11111111-2222-3333-4444-555555555555";

    private final OAuth2TokenValidator<Jwt> validator = JwtDecoderConfig.tokenValidator(TENANT, API_CLIENT_ID);

    /** A token as Entra would issue it for cloudshop-api, then changed by {@code change}. */
    private static Jwt token(Consumer<Jwt.Builder> change) {
        Instant now = Instant.now();
        Jwt.Builder builder = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .header("typ", "JWT")
                .issuer("https://login.microsoftonline.com/" + TENANT + "/v2.0")
                .audience(List.of(API_CLIENT_ID))
                .issuedAt(now.minusSeconds(60))
                .notBefore(now.minusSeconds(60))
                .expiresAt(now.plusSeconds(3600))
                .claim("oid", "99999999-8888-7777-6666-555555555555")
                .claim("scp", "access_as_user");
        change.accept(builder);
        return builder.build();
    }

    @Test
    void acceptsAGoodToken() {
        assertThat(validator.validate(token(t -> { })).hasErrors()).isFalse();
    }

    @Test
    void rejectsAnotherIssuer() {
        Jwt jwt = token(t -> t.issuer("https://login.microsoftonline.com/another-tenant/v2.0"));
        assertThat(validator.validate(jwt).hasErrors()).isTrue();
    }

    @Test
    void rejectsTheV1Issuer() {
        Jwt jwt = token(t -> t.issuer("https://sts.windows.net/" + TENANT + "/"));
        assertThat(validator.validate(jwt).hasErrors()).isTrue();
    }

    @Test
    void rejectsAnotherAudience() {
        // e.g. a Microsoft Graph token from the same tenant
        Jwt jwt = token(t -> t.audience(List.of("00000003-0000-0000-c000-000000000000")));
        assertThat(validator.validate(jwt).hasErrors()).isTrue();
    }

    @Test
    void rejectsATokenWithoutOid() {
        Jwt jwt = token(t -> t.claims(c -> c.remove("oid")));
        assertThat(validator.validate(jwt).hasErrors()).isTrue();
    }

    @Test
    void rejectsAnExpiredToken() {
        Instant past = Instant.now().minusSeconds(7200);
        Jwt jwt = token(t -> t.issuedAt(past).notBefore(past).expiresAt(past.plusSeconds(3600)));
        assertThat(validator.validate(jwt).hasErrors()).isTrue();
    }

    @Test
    void usesTheTenantsV2Endpoints() {
        assertThat(JwtDecoderConfig.issuer(TENANT))
                .isEqualTo("https://login.microsoftonline.com/" + TENANT + "/v2.0");
        assertThat(JwtDecoderConfig.jwkSetUri(TENANT))
                .isEqualTo("https://login.microsoftonline.com/" + TENANT + "/discovery/v2.0/keys");
    }

    // --- the bean ---

    @Configuration
    @EnableConfigurationProperties(EntraProperties.class)
    static class Properties {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Properties.class, JwtDecoderConfig.class);

    @Test
    void buildsTheEntraDecoderWithoutANetworkCall() {
        runner.withPropertyValues("app.entra.tenant-id=" + TENANT, "app.entra.api-client-id=" + API_CLIENT_ID)
                .run(context -> assertThat(context).hasNotFailed()
                        .getBean(JwtDecoder.class).isInstanceOf(NimbusJwtDecoder.class));
    }

    @Test
    void withoutSettingsStartsWithADecoderThatRejectsAll() {
        runner.run(context -> assertThat(context).hasNotFailed()
                .getBean(JwtDecoder.class).isNotInstanceOf(NimbusJwtDecoder.class));
    }

    @Test
    void failsAtStartupWhenOnlyTheTenantIsSet() {
        runner.withPropertyValues("app.entra.tenant-id=" + TENANT)
                .run(context -> assertThat(context).getFailure()
                        .rootCause().hasMessageContaining("APP_ENTRA_API_CLIENT_ID"));
    }
}
