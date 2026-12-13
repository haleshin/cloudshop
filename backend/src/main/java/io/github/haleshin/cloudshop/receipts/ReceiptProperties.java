package io.github.haleshin.cloudshop.receipts;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param callbackSecret the HMAC key shared with the receipt Lambda, from {@code APP_RECEIPT_CALLBACK_SECRET}
 *                       (a Key Vault reference in the Container App). Empty means every callback is refused.
 */
@ConfigurationProperties("app.receipt")
public record ReceiptProperties(String callbackSecret) {

    /** Never print the secret, even by accident in a log line or an error message. */
    @Override
    public String toString() {
        return "ReceiptProperties[callbackSecret=" + (callbackSecret == null || callbackSecret.isEmpty() ? "<unset>" : "<set>") + "]";
    }
}
