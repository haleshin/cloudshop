package io.github.haleshin.cloudshop.receipts;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Component;

/**
 * Checks the receipt Lambda's signature on a callback:
 * <ul>
 *   <li>{@code X-Cloudshop-Timestamp}: Unix seconds, within 5 minutes of our clock (so a captured
 *       request can't be replayed later);</li>
 *   <li>{@code X-Cloudshop-Signature: sha256=<hex>}: HMAC-SHA256 with the shared secret over
 *       {@code "<timestamp>.<raw body>"}, so neither the time nor the body can be changed.</li>
 * </ul>
 * Compared in constant time ({@link MessageDigest#isEqual}), so the answer time gives nothing away.
 * Never logs the secret or a signature.
 */
@Component
public class CallbackSignature {

    public static final String TIMESTAMP_HEADER = "X-Cloudshop-Timestamp";
    public static final String SIGNATURE_HEADER = "X-Cloudshop-Signature";
    static final Duration MAX_SKEW = Duration.ofSeconds(300);

    private static final Pattern SIGNATURE = Pattern.compile("sha256=([0-9a-f]{64})");
    private static final Pattern TIMESTAMP = Pattern.compile("[0-9]{1,12}");

    private final byte[] secret;
    private final Clock clock;

    public CallbackSignature(ReceiptProperties receipt, Clock clock) {
        String s = receipt.callbackSecret();
        this.secret = s == null ? new byte[0] : s.getBytes(StandardCharsets.UTF_8);
        this.clock = clock;
    }

    /** True only if the secret is configured and the timestamp and signature both check out. */
    public boolean verify(String timestamp, String signature, byte[] body) {
        if (secret.length == 0 || timestamp == null || signature == null) {
            return false;
        }
        if (!TIMESTAMP.matcher(timestamp).matches()) {
            return false;
        }
        long sent = Long.parseLong(timestamp);
        long now = clock.instant().getEpochSecond();
        if (Math.abs(now - sent) > MAX_SKEW.toSeconds()) {
            return false;
        }
        Matcher m = SIGNATURE.matcher(signature);
        if (!m.matches()) {
            return false;
        }
        byte[] given = HexFormat.of().parseHex(m.group(1));
        return MessageDigest.isEqual(hmac(timestamp, body == null ? new byte[0] : body), given);
    }

    private byte[] hmac(String timestamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            mac.update(timestamp.getBytes(StandardCharsets.US_ASCII));
            mac.update((byte) '.');
            mac.update(body);
            return mac.doFinal();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }
}
