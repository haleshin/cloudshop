package io.github.haleshin.cloudshop.receipt;

import com.amazonaws.services.lambda.runtime.LambdaLogger;

/** Tells the API that a receipt is ready. {@link HttpReceiptCallback} in the cloud, a recorder in tests. */
interface ReceiptCallback {

    /**
     * Sends the callback and logs one line for the order. Returns the HTTP status for 2xx and 4xx;
     * throws {@link CallbackFailedException} for 5xx, a timeout or an I/O error, so Lambda retries.
     */
    int send(String orderId, String userId, String receiptKey, LambdaLogger log);
}
