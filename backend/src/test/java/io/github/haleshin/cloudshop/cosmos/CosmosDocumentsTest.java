package io.github.haleshin.cloudshop.cosmos;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.azure.cosmos.CosmosItemSerializer;

import io.github.haleshin.cloudshop.cart.CartDocument;
import io.github.haleshin.cloudshop.cart.CartLine;
import io.github.haleshin.cloudshop.orders.OrderDocument;
import io.github.haleshin.cloudshop.orders.OrderLine;
import io.github.haleshin.cloudshop.orders.OrderStatus;

/**
 * The documents through the Cosmos SDK's own serializer (its Jackson 2 mapper, not Spring's Jackson 3),
 * offline: the stored fields are exactly ours, and what Cosmos adds on read is ignored.
 */
class CosmosDocumentsTest {

    private static final CosmosItemSerializer COSMOS = CosmosItemSerializer.DEFAULT_SERIALIZER;

    private static <T> T readBack(Map<String, Object> stored, Class<T> type) {
        Map<String, Object> fromCosmos = new HashMap<>(stored);
        fromCosmos.put("_rid", "abc==");
        fromCosmos.put("_etag", "\"0000\"");
        fromCosmos.put("_ts", 1700000000);
        return COSMOS.deserialize(fromCosmos, type);
    }

    @Test
    void cartRoundTrip() {
        CartDocument cart = new CartDocument("oid", "oid", List.of(new CartLine(1L, 2)), "2023-11-14T22:13:20.000Z");
        Map<String, Object> stored = COSMOS.serialize(cart);
        assertThat(stored).containsOnlyKeys("id", "userId", "items", "updatedAt");
        assertThat(readBack(stored, CartDocument.class)).isEqualTo(cart);
    }

    @Test
    void orderRoundTrip() {
        OrderDocument order = new OrderDocument("0f8fad5b-d9cb-469f-a165-70867728950e", "oid", "Ada", "2023-11-14T22:13:20.000Z",
                "USD", List.of(new OrderLine(1, "Essence Mascara", new BigDecimal("9.99"), 2, new BigDecimal("19.98"))),
                new BigDecimal("19.98"), OrderStatus.RECEIPT_PENDING, null, null);
        Map<String, Object> stored = COSMOS.serialize(order);
        assertThat(stored).containsOnlyKeys("id", "userId", "customerName", "createdAt", "currency", "items", "total",
                "status", "receiptKey", "receiptReadyAt");
        assertThat(stored.get("status")).isEqualTo("RECEIPT_PENDING");

        OrderDocument back = readBack(stored, OrderDocument.class);
        assertThat(back.total()).isEqualByComparingTo("19.98");
        assertThat(back.items().get(0).price()).isEqualByComparingTo("9.99");
        assertThat(back.status()).isEqualTo(OrderStatus.RECEIPT_PENDING);
        assertThat(back.itemCount()).isEqualTo(2);
    }

    @Test
    void timestampsSortAsText() {
        String whole = Timestamps.format(Instant.parse("2026-12-13T10:15:30Z"));
        String later = Timestamps.format(Instant.parse("2026-12-13T10:15:30.5Z"));
        assertThat(whole).isEqualTo("2026-12-13T10:15:30.000Z");
        assertThat(later).isEqualTo("2026-12-13T10:15:30.500Z");
        assertThat(whole).isLessThan(later);
    }
}
