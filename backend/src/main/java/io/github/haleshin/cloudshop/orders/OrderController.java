package io.github.haleshin.cloudshop.orders;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import io.github.haleshin.cloudshop.cosmos.ConditionalOnCosmos;
import io.github.haleshin.cloudshop.files.PresignedLink;
import io.github.haleshin.cloudshop.security.CurrentUser;

/** Checkout, "My orders" and receipt links, for the signed-in user (a token with the scope). */
@RestController
@ConditionalOnCosmos
public class OrderController {

    private final OrderService orders;

    public OrderController(OrderService orders) {
        this.orders = orders;
    }

    @PostMapping("/api/orders")
    @ResponseStatus(HttpStatus.CREATED)
    public OrderViews.Order checkout(@AuthenticationPrincipal Jwt jwt) {
        return orders.checkout(CurrentUser.from(jwt));
    }

    @GetMapping("/api/orders")
    public List<OrderViews.Summary> list(@AuthenticationPrincipal Jwt jwt) {
        return orders.list(CurrentUser.from(jwt));
    }

    @GetMapping("/api/orders/{id}/receipt")
    public PresignedLink receipt(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
        return orders.receipt(CurrentUser.from(jwt), id);
    }
}
