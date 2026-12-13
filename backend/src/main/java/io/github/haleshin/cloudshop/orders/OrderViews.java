package io.github.haleshin.cloudshop.orders;

import java.math.BigDecimal;
import java.util.List;

/** What the browser sees of orders. Never the S3 key or any other internal field. */
public final class OrderViews {

    private OrderViews() {
    }

    /** The answer to a checkout. */
    public record Order(String id, String customerName, String createdAt, String currency, List<OrderLine> items,
            BigDecimal total, OrderStatus status) {

        static Order of(OrderDocument d) {
            return new Order(d.id(), d.customerName(), d.createdAt(), d.currency(), d.items(), d.total(), d.status());
        }
    }

    /** One row of "My orders". */
    public record Summary(String id, String createdAt, BigDecimal total, OrderStatus status, int itemCount) {

        static Summary of(OrderDocument d) {
            return new Summary(d.id(), d.createdAt(), d.total(), d.status(), d.itemCount());
        }
    }
}
