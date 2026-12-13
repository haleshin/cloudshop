package io.github.haleshin.cloudshop.receipts;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** The Lambda's side of the signature, written separately here so the tests don't trust the app's code. */
final class Hmac {

    static final String SECRET = "test-secret";
    static final String VECTOR_TIMESTAMP = "1700000000";
    static final String VECTOR_ORDER = "00000000-0000-0000-0000-000000000001";
    static final String VECTOR_BODY =
            "{\"userId\":\"user-1\",\"receiptKey\":\"receipts/00000000-0000-0000-0000-000000000001.pdf\"}";
    static final String VECTOR_SIGNATURE = "sha256=8230691965d769825ee12300d5c1080a9c804f57c4530b73a724c4ab099e8997";

    private Hmac() {
    }

    static String sign(String timestamp, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal((timestamp + "." + body).getBytes(StandardCharsets.UTF_8));
            return "sha256=" + HexFormat.of().formatHex(digest);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
