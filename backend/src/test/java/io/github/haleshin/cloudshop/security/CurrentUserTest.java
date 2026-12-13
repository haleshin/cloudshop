package io.github.haleshin.cloudshop.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class CurrentUserTest {

    private static Jwt.Builder token() {
        return Jwt.withTokenValue("token").header("alg", "RS256").claim("oid", "user-oid");
    }

    @Test
    void takesTheOidAndTheName() {
        Jwt jwt = token().claim("name", "Ada Lovelace").claim("preferred_username", "ada@example.com").build();
        assertThat(CurrentUser.from(jwt)).isEqualTo(new CurrentUser("user-oid", "Ada Lovelace"));
    }

    @Test
    void fallsBackToThePreferredUsername() {
        Jwt jwt = token().claim("preferred_username", "ada@example.com").build();
        assertThat(CurrentUser.from(jwt).name()).isEqualTo("ada@example.com");
    }

    @Test
    void refusesATokenWithoutOid() {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "RS256").claim("sub", "x").build();
        assertThatThrownBy(() -> CurrentUser.from(jwt)).isInstanceOf(IllegalArgumentException.class);
    }
}
