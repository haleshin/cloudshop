package io.github.haleshin.cloudshop.receipt;

import java.math.BigDecimal;
import java.util.List;

import tools.jackson.databind.json.JsonMapper;

/**
 * The order file {@code orders/<orderId>.json}, as the API writes it ({@code OrderFile} in the backend).
 * Money is JSON numbers, read as BigDecimal, so no cent is lost to floating point.
 * Unknown fields are ignored (Jackson 3's default), so the API may add fields later.
 */
record Order(
        String orderId,
        String userId,
        String customerName,
        String createdAt,
        String currency,
        List<Item> items,
        BigDecimal total) {

    /** One line of the order, priced by the API at checkout. */
    record Item(long productId, String title, BigDecimal price, int quantity, BigDecimal lineTotal) {
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    Order {
        items = items == null ? List.of() : List.copyOf(items);
    }

    static Order parse(byte[] json) {
        return JSON.readValue(json, Order.class);
    }
}
