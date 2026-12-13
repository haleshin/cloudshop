package io.github.haleshin.cloudshop.cart;

import java.math.BigDecimal;
import java.util.List;

/**
 * A cart with prices, as the API answers it. Every price comes from the product catalog.
 *
 * @param items the lines, in the order the user added them
 * @param total the sum of the line totals
 */
public record PricedCart(List<Line> items, BigDecimal total) {

    public record Line(long productId, String title, BigDecimal price, int quantity, BigDecimal lineTotal) {
    }
}
