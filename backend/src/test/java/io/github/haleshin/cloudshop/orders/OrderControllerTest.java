package io.github.haleshin.cloudshop.orders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;

import io.github.haleshin.cloudshop.CosmosEnabledTestBase;
import io.github.haleshin.cloudshop.cart.CartDocument;
import io.github.haleshin.cloudshop.cart.CartLine;
import io.github.haleshin.cloudshop.files.PresignedLink;
import software.amazon.awssdk.core.exception.SdkClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class OrderControllerTest extends CosmosEnabledTestBase {

    static final String ORDER_ID = "0f8fad5b-d9cb-469f-a165-70867728950e";
    static final String UUID_REGEX = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    @Autowired
    private JsonMapper json;

    @BeforeEach
    void aCartWithTwoLines() {
        // 2 x 9.99 + 1 x 19.99 = 39.97
        when(carts.find(OID)).thenReturn(Optional.of(new CartDocument(OID, OID,
                List.of(new CartLine(1L, 2), new CartLine(2L, 1)), NOW_TEXT)));
    }

    private static OrderDocument order(String userId, OrderStatus status) {
        List<OrderLine> lines = List.of(
                new OrderLine(1, "Essence Mascara", new BigDecimal("9.99"), 2, new BigDecimal("19.98")),
                new OrderLine(2, "Eyeshadow Palette", new BigDecimal("19.99"), 1, new BigDecimal("19.99")));
        String key = status == OrderStatus.RECEIPT_READY ? "receipts/" + ORDER_ID + ".pdf" : null;
        return new OrderDocument(ORDER_ID, userId, "Ada Lovelace", NOW_TEXT, "USD", lines,
                new BigDecimal("39.97"), status, key, null);
    }

    @Test
    void checkoutPricesFromTheCatalogWritesTheOrderFileAndEmptiesTheCart() throws Exception {
        mvc.perform(post("/api/orders").with(user()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(org.hamcrest.Matchers.matchesPattern(UUID_REGEX)))
                .andExpect(jsonPath("$.status").value("RECEIPT_PENDING"))
                .andExpect(jsonPath("$.customerName").value("Ada Lovelace"))
                .andExpect(jsonPath("$.currency").value("USD"))
                .andExpect(jsonPath("$.total").value(39.97))
                .andExpect(jsonPath("$.items[0].lineTotal").value(19.98))
                .andExpect(jsonPath("$.userId").doesNotExist());

        ArgumentCaptor<OrderDocument> saved = ArgumentCaptor.forClass(OrderDocument.class);
        verify(orders).save(saved.capture());
        OrderDocument order = saved.getValue();
        assertThat(order.status()).isEqualTo(OrderStatus.RECEIPT_PENDING);
        assertThat(order.userId()).isEqualTo(OID);
        assertThat(order.total()).isEqualByComparingTo("39.97");

        // The file the Lambda reads: exactly these fields.
        ArgumentCaptor<byte[]> body = ArgumentCaptor.forClass(byte[].class);
        verify(files).putJson(eq("orders/" + order.id() + ".json"), body.capture());
        JsonNode file = json.readTree(body.getValue());
        assertThat(file.propertyNames()).containsExactly(
                "orderId", "userId", "customerName", "createdAt", "currency", "items", "total");
        assertThat(file.get("orderId").asString()).isEqualTo(order.id());
        assertThat(file.get("userId").asString()).isEqualTo(OID);
        assertThat(file.get("customerName").asString()).isEqualTo("Ada Lovelace");
        assertThat(file.get("createdAt").asString()).isEqualTo(NOW_TEXT);
        assertThat(file.get("currency").asString()).isEqualTo("USD");
        assertThat(file.get("total").decimalValue()).isEqualByComparingTo("39.97");
        assertThat(file.get("items").get(0).propertyNames())
                .containsExactly("productId", "title", "price", "quantity", "lineTotal");
        assertThat(file.get("items").get(1).get("price").decimalValue()).isEqualByComparingTo("19.99");

        verify(carts).save(new CartDocument(OID, OID, List.of(), NOW_TEXT));
    }

    @Test
    void anUploadFailureMarksTheOrderFailedAndKeepsTheCart() throws Exception {
        when(files.putJson(anyString(), any())).thenThrow(SdkClientException.create("S3 unreachable"));

        mvc.perform(post("/api/orders").with(user()))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error").value("OrderUploadFailed"));

        ArgumentCaptor<OrderDocument> saved = ArgumentCaptor.forClass(OrderDocument.class);
        verify(orders, times(2)).save(saved.capture());
        assertThat(saved.getAllValues()).extracting(OrderDocument::status)
                .containsExactly(OrderStatus.RECEIPT_PENDING, OrderStatus.FAILED);
        assertThat(saved.getAllValues().get(1).id()).isEqualTo(saved.getAllValues().get(0).id());
        verify(carts, never()).save(any());
    }

    // Once orders/<id>.json is in S3 the receipt is on its way: an error answer here would make
    // the user check out the same cart again, as a second order.
    @Test
    void anOrderIsPlacedEvenIfTheCartCannotBeEmptied() throws Exception {
        doThrow(new IllegalStateException("Cosmos unavailable")).when(carts).save(any());

        mvc.perform(post("/api/orders").with(user()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("RECEIPT_PENDING"));

        ArgumentCaptor<OrderDocument> saved = ArgumentCaptor.forClass(OrderDocument.class);
        verify(orders).save(saved.capture());
        assertThat(saved.getValue().status()).isEqualTo(OrderStatus.RECEIPT_PENDING);
        verify(files, times(1)).putJson(eq("orders/" + saved.getValue().id() + ".json"), any());
        verify(carts).save(any());
    }

    @Test
    void anEmptyCartCannotBeOrdered() throws Exception {
        when(carts.find(OID)).thenReturn(Optional.empty());

        mvc.perform(post("/api/orders").with(user()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("EmptyCart"));
        verify(orders, never()).save(any());
        verify(files, never()).putJson(anyString(), any());
    }

    @Test
    void theListIsTheLatestTwentyAsSummaries() throws Exception {
        when(orders.latest(OID, 20)).thenReturn(List.of(order(OID, OrderStatus.RECEIPT_READY)));

        mvc.perform(get("/api/orders").with(user()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].length()").value(5))
                .andExpect(jsonPath("$[0].id").value(ORDER_ID))
                .andExpect(jsonPath("$[0].createdAt").value(NOW_TEXT))
                .andExpect(jsonPath("$[0].total").value(39.97))
                .andExpect(jsonPath("$[0].status").value("RECEIPT_READY"))
                .andExpect(jsonPath("$[0].itemCount").value(3));
    }

    @Test
    void aReadyReceiptGetsAFiveMinuteLink() throws Exception {
        when(orders.find(ORDER_ID, OID)).thenReturn(Optional.of(order(OID, OrderStatus.RECEIPT_READY)));
        when(files.presignGet("receipts/" + ORDER_ID + ".pdf", Duration.ofMinutes(5), "receipt-" + ORDER_ID + ".pdf"))
                .thenReturn(new PresignedLink("https://s3.example/receipt", NOW.plusSeconds(300)));

        mvc.perform(get("/api/orders/" + ORDER_ID + "/receipt").with(user()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.url").value("https://s3.example/receipt"))
                .andExpect(jsonPath("$.expiresAt").value("2023-11-14T22:18:20Z"));
    }

    @Test
    void aPendingReceiptIsAConflict() throws Exception {
        when(orders.find(ORDER_ID, OID)).thenReturn(Optional.of(order(OID, OrderStatus.RECEIPT_PENDING)));

        mvc.perform(get("/api/orders/" + ORDER_ID + "/receipt").with(user()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("ReceiptNotReady"));
        verify(files, never()).presignGet(anyString(), any(), anyString());
    }

    @Test
    void someoneElsesOrderIsNotFound() throws Exception {
        // The order exists, in the other user's partition only: the point read with our oid misses it.
        when(orders.find(ORDER_ID, OTHER_OID)).thenReturn(Optional.of(order(OTHER_OID, OrderStatus.RECEIPT_READY)));

        mvc.perform(get("/api/orders/" + ORDER_ID + "/receipt").with(user()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("OrderNotFound"));
        verify(orders).find(ORDER_ID, OID);
        verify(files, never()).presignGet(anyString(), any(), anyString());
    }
}
