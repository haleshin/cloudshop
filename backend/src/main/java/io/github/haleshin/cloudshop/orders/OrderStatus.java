package io.github.haleshin.cloudshop.orders;

/**
 * <ul>
 *   <li>{@code RECEIPT_PENDING}: saved and {@code orders/<id>.json} written; the Lambda is building the PDF.</li>
 *   <li>{@code RECEIPT_READY}: the Lambda's signed callback arrived; the receipt can be downloaded.</li>
 *   <li>{@code FAILED}: writing the order file to S3 failed, so no receipt will come.</li>
 * </ul>
 */
public enum OrderStatus {
    RECEIPT_PENDING,
    RECEIPT_READY,
    FAILED
}
