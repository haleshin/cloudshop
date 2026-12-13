package io.github.haleshin.cloudshop.files;

import java.time.Duration;

import org.springframework.stereotype.Service;

import io.github.haleshin.cloudshop.aws.AwsProperties;
import io.github.haleshin.cloudshop.aws.ConditionalOnAwsRole;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;

/**
 * The API's files in the bucket {@code cloudshop-app-files-<acct>}: it writes order files
 * ({@code orders/<id>.json}, which start the receipt Lambda) and hands out short download links to
 * the receipts the Lambda writes.
 */
@Service
@ConditionalOnAwsRole
public class S3FileStore {

    private final S3Client s3;
    private final S3Presigner presigner;
    private final String bucket;

    public S3FileStore(S3Client s3, S3Presigner presigner, AwsProperties aws) {
        this.s3 = s3;
        this.presigner = presigner;
        this.bucket = aws.bucket();
    }

    public String bucket() {
        return bucket;
    }

    /** Writes (or overwrites) {@code key} as JSON. Returns the object's ETag. */
    public String putJson(String key, byte[] bytes) {
        PutObjectRequest request = PutObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .contentType("application/json")
                .build();
        return s3.putObject(request, RequestBody.fromBytes(bytes)).eTag();
    }

    /**
     * A presigned GET for {@code key}, valid for {@code validFor}. Signed locally with the role's
     * current credentials (no call to AWS); the browser then downloads straight from S3, saved as
     * {@code filename}. The role's own rights still apply: the link can't reach more than the API can.
     */
    public PresignedLink presignGet(String key, Duration validFor, String filename) {
        GetObjectRequest get = GetObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .responseContentDisposition("attachment; filename=\"" + filename + "\"")
                .build();
        PresignedGetObjectRequest presigned = presigner.presignGetObject(GetObjectPresignRequest.builder()
                .signatureDuration(validFor)
                .getObjectRequest(get)
                .build());
        return new PresignedLink(presigned.url().toString(), presigned.expiration());
    }
}
