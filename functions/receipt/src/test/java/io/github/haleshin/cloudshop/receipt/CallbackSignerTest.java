package io.github.haleshin.cloudshop.receipt;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

class CallbackSignerTest {

    // The shared test vector: the same values as backend/src/test/.../receipts/Hmac.java, so the
    // Lambda's signature and the API's check provably agree.
    static final String SECRET = "test-secret";
    static final String VECTOR_TIMESTAMP = "1700000000";
    static final String VECTOR_ORDER = "00000000-0000-0000-0000-000000000001";
    static final String VECTOR_BODY =
            "{\"userId\":\"user-1\",\"receiptKey\":\"receipts/00000000-0000-0000-0000-000000000001.pdf\"}";
    static final String VECTOR_SIGNATURE = "sha256=8230691965d769825ee12300d5c1080a9c804f57c4530b73a724c4ab099e8997";

    @Test
    void theSharedTestVector() {
        byte[] body = VECTOR_BODY.getBytes(StandardCharsets.UTF_8);
        assertEquals(VECTOR_SIGNATURE, CallbackSigner.sign(SECRET, VECTOR_TIMESTAMP, body));
    }

    @Test
    void theBodyWeSendIsExactlyTheVectorsBody() {
        // The bytes Jackson builds for the vector's order are the bytes the API's test signs.
        byte[] body = HttpReceiptCallback.body("user-1", OrderKey.receiptKey(VECTOR_ORDER));
        assertArrayEquals(VECTOR_BODY.getBytes(StandardCharsets.UTF_8), body);
    }

    @Test
    void theTimestampAndBodyAreBothSigned() {
        byte[] body = VECTOR_BODY.getBytes(StandardCharsets.UTF_8);
        assertNotEquals(VECTOR_SIGNATURE, CallbackSigner.sign(SECRET, "1700000001", body));
        assertNotEquals(VECTOR_SIGNATURE, CallbackSigner.sign(SECRET, VECTOR_TIMESTAMP,
                VECTOR_BODY.replace("user-1", "user-2").getBytes(StandardCharsets.UTF_8)));
        assertNotEquals(VECTOR_SIGNATURE, CallbackSigner.sign("other-secret", VECTOR_TIMESTAMP, body));
    }
}
