package io.github.haleshin.cloudshop.cart;

import java.util.List;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import io.github.haleshin.cloudshop.cosmos.ConditionalOnCosmos;
import io.github.haleshin.cloudshop.security.CurrentUser;

/** {@code GET} and {@code PUT /api/cart}: the signed-in user's cart (a token with the scope). */
@RestController
@ConditionalOnCosmos
public class CartController {

    /** {@code {"items":[{"productId":1,"quantity":2}]}}. Anything else in it (a price, say) is ignored. */
    public record CartRequest(List<CartLine> items) {
    }

    private final CartService cart;

    public CartController(CartService cart) {
        this.cart = cart;
    }

    @GetMapping("/api/cart")
    public PricedCart get(@AuthenticationPrincipal Jwt jwt) {
        return cart.get(CurrentUser.from(jwt).id());
    }

    @PutMapping("/api/cart")
    public PricedCart put(@AuthenticationPrincipal Jwt jwt, @RequestBody CartRequest request) {
        return cart.replace(CurrentUser.from(jwt).id(), request.items());
    }
}
