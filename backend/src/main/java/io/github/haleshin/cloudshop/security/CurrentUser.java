package io.github.haleshin.cloudshop.security;

import org.springframework.security.oauth2.jwt.Jwt;

/**
 * The signed-in user, taken from their access token.
 *
 * @param id   the {@code oid} claim: the user's object ID in the tenant. Stable and unique, so the cart
 *             and orders are keyed by it. ({@code sub} would differ per app.)
 * @param name the {@code name} claim, else {@code preferred_username} (usually the sign-in e-mail)
 */
public record CurrentUser(String id, String name) {

    public static CurrentUser from(Jwt jwt) {
        String oid = jwt.getClaimAsString("oid");
        if (oid == null || oid.isBlank()) {
            // The decoder already rejects such tokens; this only guards against misuse.
            throw new IllegalArgumentException("token has no oid");
        }
        String name = jwt.getClaimAsString("name");
        if (name == null || name.isBlank()) {
            name = jwt.getClaimAsString("preferred_username");
        }
        return new CurrentUser(oid, name);
    }
}
