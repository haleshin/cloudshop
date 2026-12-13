package io.github.haleshin.cloudshop;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import com.azure.core.credential.TokenCredential;

import io.github.haleshin.cloudshop.files.S3FileStore;
import io.github.haleshin.cloudshop.probe.AwsProbeController;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sts.StsClient;

/** Laptop and CI: no app.aws.role-arn, so the whole app starts without touching Azure or AWS. */
@SpringBootTest
class CloudshopApplicationTests {

    @Autowired
    private ApplicationContext context;

    @Test
    void startsWithoutAnyAwsBeans() {
        for (Class<?> type : new Class<?>[] {TokenCredential.class, AwsCredentialsProvider.class,
                StsClient.class, S3Client.class, S3FileStore.class, AwsProbeController.class}) {
            assertThat(context.getBeanNamesForType(type)).as(type.getSimpleName()).isEmpty();
        }
    }
}
