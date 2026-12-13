package io.github.haleshin.cloudshop.receipt;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signs a callback the way the API checks it ({@code CallbackSignature} in the backend):
 * {@code sha256=<lowercase hex of HMAC-SHA256(secret, "<timestamp>.<body bytes>")>}.
 * The timestamp is inside the signature, so an old request can't be replayed with a new time.
 */
final class CallbackSigner {

    static final String TIMESTAMP_HEADER = "X-Cloudshop-Timestamp";
    static final String SIGNATURE_HEADER = "X-Cloudshop-Signature";

    private CallbackSigner() {
    }

    static String sign(String secret, String timestamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update(timestamp.getBytes(StandardCharsets.US_ASCII));
            mac.update((byte) '.');
            mac.update(body);
            return "sha256=" + HexFormat.of().formatHex(mac.doFinal());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }
}
