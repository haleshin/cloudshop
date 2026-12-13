package io.github.haleshin.cloudshop.files;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import io.github.haleshin.cloudshop.aws.AwsProperties;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/** Presigning is local maths: a real presigner with dummy credentials, no call to AWS. */
class S3FileStoreTest {

    @Test
    void presignsAFiveMinuteDownload() {
        S3Presigner presigner = S3Presigner.builder()
                .region(Region.EU_CENTRAL_1)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
                .build();
        S3FileStore store = new S3FileStore(mock(S3Client.class), presigner,
                new AwsProperties("eu-central-1", "arn:aws:iam::123456789012:role/cloudshop-app-api",
                        "cloudshop-app-files-123456789012", "api://x"));

        Instant before = Instant.now();
        PresignedLink link = store.presignGet("receipts/abc.pdf", Duration.ofMinutes(5), "receipt-abc.pdf");

        assertThat(link.url())
                .startsWith("https://cloudshop-app-files-123456789012.s3.eu-central-1.amazonaws.com/receipts/abc.pdf?")
                .contains("X-Amz-Expires=300")
                .contains("response-content-disposition=attachment%3B%20filename%3D%22receipt-abc.pdf%22");
        assertThat(link.expiresAt()).isBetween(before.plusSeconds(299), Instant.now().plusSeconds(301));
    }
}
