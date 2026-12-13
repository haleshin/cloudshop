package io.github.haleshin.cloudshop.receipt;

/** The bucket, as the handler needs it. S3 in the cloud ({@link S3ReceiptStore}), a map in tests. */
interface ReceiptStore {

    byte[] getOrder(String bucket, String key);

    /** Writes the PDF with {@code Content-Type: application/pdf}. */
    void putReceipt(String bucket, String key, byte[] pdf);
}
