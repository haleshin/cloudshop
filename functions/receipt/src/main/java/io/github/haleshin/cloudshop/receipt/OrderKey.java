package io.github.haleshin.cloudshop.receipt;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which S3 keys are real orders: exactly {@code orders/<lowercase UUID>.json}, as the API writes them.
 * Everything else is skipped, including the old Step 3 probe {@code orders/federation-probe.json},
 * which stays in the bucket until the 90-day lifecycle removes it.
 */
final class OrderKey {

    private static final Pattern ORDER_KEY = Pattern.compile(
            "orders/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\\.json");

    private OrderKey() {
    }

    /** The order ID if the key is an order file, else empty. */
    static Optional<String> orderId(String key) {
        if (key == null) {
            return Optional.empty();
        }
        Matcher m = ORDER_KEY.matcher(key);
        return m.matches() ? Optional.of(m.group(1)) : Optional.empty();
    }

    /** Where the receipt for an order goes. The API accepts only this key in the callback. */
    static String receiptKey(String orderId) {
        return "receipts/" + orderId + ".pdf";
    }
}
