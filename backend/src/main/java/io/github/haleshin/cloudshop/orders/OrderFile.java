package io.github.haleshin.cloudshop.orders;

import java.math.BigDecimal;
import java.util.List;

/**
 * The contract with the receipt Lambda: the body of {@code orders/<orderId>.json} in S3.
 * Money is JSON numbers; the Lambda reads them as BigDecimal. {@code userId} comes back to the API in
 * the callback, so it can find the order with a point read.
 */
public record OrderFile(
        String orderId,
        String userId,
        String customerName,
        String createdAt,
        String currency,
        List<OrderLine> items,
        BigDecimal total) {

    static OrderFile of(OrderDocument order) {
        return new OrderFile(order.id(), order.userId(), order.customerName(), order.createdAt(),
                order.currency(), order.items(), order.total());
    }
}
