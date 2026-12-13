package io.github.haleshin.cloudshop.receipt;

import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

/** Reads orders and writes receipts with the Lambda role (s3:GetObject on orders/*, s3:PutObject on receipts/*). */
final class S3ReceiptStore implements ReceiptStore {

    private final S3Client s3;

    S3ReceiptStore(S3Client s3) {
        this.s3 = s3;
    }

    @Override
    public byte[] getOrder(String bucket, String key) {
        return s3.getObjectAsBytes(r -> r.bucket(bucket).key(key)).asByteArray();
    }

    @Override
    public void putReceipt(String bucket, String key, byte[] pdf) {
        s3.putObject(r -> r.bucket(bucket).key(key).contentType("application/pdf"), RequestBody.fromBytes(pdf));
    }
}
