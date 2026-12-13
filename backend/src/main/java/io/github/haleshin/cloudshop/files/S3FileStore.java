package io.github.haleshin.cloudshop.files;

import org.springframework.stereotype.Service;

import io.github.haleshin.cloudshop.aws.AwsProperties;
import io.github.haleshin.cloudshop.aws.ConditionalOnAwsRole;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/** The API's files in the bucket {@code cloudshop-app-files-<acct>}. Step 4 adds presigned receipt links. */
@Service
@ConditionalOnAwsRole
public class S3FileStore {

    private final S3Client s3;
    private final String bucket;

    public S3FileStore(S3Client s3, AwsProperties aws) {
        this.s3 = s3;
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
}
