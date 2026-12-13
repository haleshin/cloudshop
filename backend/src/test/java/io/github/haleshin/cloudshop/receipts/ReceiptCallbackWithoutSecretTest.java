package io.github.haleshin.cloudshop.receipts;

import static io.github.haleshin.cloudshop.receipts.Hmac.VECTOR_BODY;
import static io.github.haleshin.cloudshop.receipts.Hmac.VECTOR_SIGNATURE;
import static io.github.haleshin.cloudshop.receipts.Hmac.VECTOR_TIMESTAMP;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import io.github.haleshin.cloudshop.CosmosEnabledTestBase;

/** No secret configured: even a correctly signed callback is refused, and the app still starts. */
@TestPropertySource(properties = "app.receipt.callback-secret=")
class ReceiptCallbackWithoutSecretTest extends CosmosEnabledTestBase {

    @Test
    void everyCallbackIsRefused() throws Exception {
        mvc.perform(ReceiptCallbackControllerTest.callback(ReceiptCallbackControllerTest.PATH,
                        VECTOR_TIMESTAMP, VECTOR_SIGNATURE, VECTOR_BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("InvalidSignature"));
        verifyNoInteractions(orders);
    }
}
