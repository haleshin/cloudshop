package io.github.haleshin.cloudshop.receipts;

import static io.github.haleshin.cloudshop.receipts.Hmac.VECTOR_BODY;
import static io.github.haleshin.cloudshop.receipts.Hmac.VECTOR_ORDER;
import static io.github.haleshin.cloudshop.receipts.Hmac.VECTOR_SIGNATURE;
import static io.github.haleshin.cloudshop.receipts.Hmac.VECTOR_TIMESTAMP;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import io.github.haleshin.cloudshop.CosmosEnabledTestBase;
import io.github.haleshin.cloudshop.orders.OrderDocument;
import io.github.haleshin.cloudshop.orders.OrderStatus;

/** The callback through the full app and its real {@code /internal/**} chain (no bearer tokens there). */
class ReceiptCallbackControllerTest extends CosmosEnabledTestBase {

    static final String PATH = "/internal/orders/" + VECTOR_ORDER + "/receipt-ready";

    static OrderDocument order(OrderStatus status) {
        String key = status == OrderStatus.RECEIPT_READY ? "receipts/" + VECTOR_ORDER + ".pdf" : null;
        return new OrderDocument(VECTOR_ORDER, "user-1", "Ada Lovelace", "2023-11-14T22:10:00.000Z", "USD",
                List.of(), new BigDecimal("9.99"), status, key, null);
    }

    static MockHttpServletRequestBuilder callback(String path, String timestamp, String signature, String body) {
        MockHttpServletRequestBuilder request = post(path).contentType(MediaType.APPLICATION_JSON).content(body);
        if (timestamp != null) {
            request.header("X-Cloudshop-Timestamp", timestamp);
        }
        if (signature != null) {
            request.header("X-Cloudshop-Signature", signature);
        }
        return request;
    }

    private ResultActions send(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request);
    }

    private static void refused(ResultActions result) throws Exception {
        result.andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE))
                .andExpect(content().json("{\"status\":\"error\",\"error\":\"InvalidSignature\","
                        + "\"message\":\"missing, stale or invalid X-Cloudshop-Signature\"}", true));
    }

    @Test
    void theSharedVectorMarksTheReceiptReady() throws Exception {
        when(orders.find(VECTOR_ORDER, "user-1")).thenReturn(Optional.of(order(OrderStatus.RECEIPT_PENDING)));

        send(callback(PATH, VECTOR_TIMESTAMP, VECTOR_SIGNATURE, VECTOR_BODY)).andExpect(status().isNoContent());

        ArgumentCaptor<OrderDocument> saved = ArgumentCaptor.forClass(OrderDocument.class);
        verify(orders).save(saved.capture());
        assertThat(saved.getValue().status()).isEqualTo(OrderStatus.RECEIPT_READY);
        assertThat(saved.getValue().receiptKey()).isEqualTo("receipts/" + VECTOR_ORDER + ".pdf");
        assertThat(saved.getValue().receiptReadyAt()).isEqualTo(NOW_TEXT);
    }

    @Test
    void aWrongSignatureIsRefusedBeforeAnyLookup() throws Exception {
        // The order doesn't exist either, yet the answer is 401, not 404: the signature comes first.
        String wrong = VECTOR_SIGNATURE.replace("8230", "8231");
        refused(send(callback(PATH, VECTOR_TIMESTAMP, wrong, VECTOR_BODY)));
        verifyNoInteractions(orders);
    }

    @Test
    void anOldTimestampIsRefusedEvenWhenCorrectlySigned() throws Exception {
        String old = Long.toString(1_700_000_000L - 301);
        refused(send(callback(PATH, old, Hmac.sign(old, VECTOR_BODY), VECTOR_BODY)));
        verifyNoInteractions(orders);
    }

    @Test
    void missingHeadersAreRefused() throws Exception {
        refused(send(callback(PATH, null, null, VECTOR_BODY)));
        refused(send(callback(PATH, VECTOR_TIMESTAMP, null, VECTOR_BODY)));
        refused(send(callback(PATH, null, VECTOR_SIGNATURE, VECTOR_BODY)));
        verifyNoInteractions(orders);
    }

    @Test
    void aStrayBearerTokenChangesNothing() throws Exception {
        refused(send(callback(PATH, null, null, VECTOR_BODY).header(HttpHeaders.AUTHORIZATION, "Bearer junk")));
    }

    @Test
    void anUnknownOrderIsNotFoundOnceTheSignaturePasses() throws Exception {
        // What the deploy's synthetic order expects: callback=404 proves the HMAC was accepted.
        send(callback(PATH, VECTOR_TIMESTAMP, VECTOR_SIGNATURE, VECTOR_BODY))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("OrderNotFound"));
        verify(orders, never()).save(any());
    }

    @Test
    void aSecondCallbackChangesNothing() throws Exception {
        when(orders.find(VECTOR_ORDER, "user-1")).thenReturn(Optional.of(order(OrderStatus.RECEIPT_READY)));

        send(callback(PATH, VECTOR_TIMESTAMP, VECTOR_SIGNATURE, VECTOR_BODY)).andExpect(status().isNoContent());
        verify(orders, never()).save(any());
    }

    @Test
    void theReceiptKeyMustBeThisOrdersReceipt() throws Exception {
        String body = VECTOR_BODY.replace("00000000-0000-0000-0000-000000000001.pdf", "other.pdf");
        send(callback(PATH, VECTOR_TIMESTAMP, Hmac.sign(VECTOR_TIMESTAMP, body), body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BadCallback"));
        verifyNoInteractions(orders);
    }

    @Test
    void aSignedButMalformedBodyIsABadRequest() throws Exception {
        for (String body : new String[] {"not json", "{\"receiptKey\":\"receipts/" + VECTOR_ORDER + ".pdf\"}", ""}) {
            send(callback(PATH, VECTOR_TIMESTAMP, Hmac.sign(VECTOR_TIMESTAMP, body), body))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(orders);
    }

    @Test
    void theOrderIdMustBeAUuid() throws Exception {
        String body = "{\"userId\":\"user-1\",\"receiptKey\":\"receipts/abc.pdf\"}";
        send(callback("/internal/orders/abc/receipt-ready", VECTOR_TIMESTAMP, Hmac.sign(VECTOR_TIMESTAMP, body), body))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(orders);
    }
}
