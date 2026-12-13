package io.github.haleshin.cloudshop.orders;

import java.math.BigDecimal;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * An order in the Cosmos container {@code orders} (partition key {@code /userId}).
 * Reading one needs both its id and the user's {@code oid}: someone else's order is simply not found.
 *
 * @param receiptKey     {@code receipts/<id>.pdf}, set by the callback
 * @param receiptReadyAt when the callback arrived
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record OrderDocument(
        String id,
        String userId,
        String customerName,
        String createdAt,
        String currency,
        List<OrderLine> items,
        BigDecimal total,
        OrderStatus status,
        String receiptKey,
        String receiptReadyAt) {

    public OrderDocument withStatus(OrderStatus newStatus) {
        return new OrderDocument(id, userId, customerName, createdAt, currency, items, total, newStatus,
                receiptKey, receiptReadyAt);
    }

    public OrderDocument receiptReady(String key, String at) {
        return new OrderDocument(id, userId, customerName, createdAt, currency, items, total,
                OrderStatus.RECEIPT_READY, key, at);
    }

    /** How many items in all (2 of one product and 1 of another are 3). */
    public int itemCount() {
        return items == null ? 0 : items.stream().mapToInt(OrderLine::quantity).sum();
    }
}
