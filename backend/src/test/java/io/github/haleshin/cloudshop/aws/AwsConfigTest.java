package io.github.haleshin.cloudshop.aws;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import com.azure.core.credential.TokenCredential;

import io.github.haleshin.cloudshop.azure.AzureConfig;
import io.github.haleshin.cloudshop.azure.AzureProperties;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.auth.StsAssumeRoleWithWebIdentityCredentialsProvider;

/** The cloud wiring, with dummy values: building the clients makes no Azure or AWS call. */
class AwsConfigTest {

    @Configuration
    @EnableConfigurationProperties({AwsProperties.class, AzureProperties.class})
    static class Properties {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Properties.class, AzureConfig.class, AwsConfig.class)
            .withPropertyValues(
                    "app.aws.region=eu-central-1",
                    "app.aws.bucket=cloudshop-app-files-123456789012",
                    "app.aws.token-audience=api://11111111-2222-3333-4444-555555555555",
                    "app.azure.client-id=66666666-7777-8888-9999-000000000000");

    @Test
    void createsTheFederatedClientsWhenARoleIsSet() {
        runner.withPropertyValues("app.aws.role-arn=arn:aws:iam::123456789012:role/cloudshop-app-api")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(TokenCredential.class);
                    assertThat(context).hasSingleBean(StsAssumeRoleWithWebIdentityCredentialsProvider.class);
                    assertThat(context).hasSingleBean(S3Client.class);
                    assertThat(context).hasSingleBean(S3Presigner.class);
                    // Only the swap client exists, and it is not offered for injection.
                    assertThat(context.getBeanNamesForType(StsClient.class)).containsExactly("webIdentityStsClient");
                    assertThat(context.getBeanFactory().getBeanDefinition("webIdentityStsClient")
                            .isAutowireCandidate()).isFalse();
                });
    }

    @Test
    void renewsCredentialsEarlyEnoughForFiveMinuteLinks() {
        runner.withPropertyValues("app.aws.role-arn=arn:aws:iam::123456789012:role/cloudshop-app-api")
                .run(context -> {
                    var credentials = context.getBean(StsAssumeRoleWithWebIdentityCredentialsProvider.class);
                    assertThat(credentials.staleTime()).isEqualTo(Duration.ofMinutes(6));
                    assertThat(credentials.prefetchTime()).isEqualTo(Duration.ofMinutes(10));
                });
    }

    @Test
    void createsNothingWithABlankRole() {
        runner.withPropertyValues("app.aws.role-arn= ")
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(AwsConfig.class));
    }

    @Test
    void failsAtStartupWhenTheBucketIsMissing() {
        runner.withPropertyValues("app.aws.role-arn=arn:aws:iam::123456789012:role/cloudshop-app-api",
                        "app.aws.bucket=")
                .run(context -> assertThat(context).getFailure()
                        .rootCause().hasMessageContaining("app.aws.bucket"));
    }

    @Test
    void failsAtStartupWhenTheIdentityIsMissing() {
        runner.withPropertyValues("app.aws.role-arn=arn:aws:iam::123456789012:role/cloudshop-app-api",
                        "app.azure.client-id=")
                .run(context -> assertThat(context).getFailure()
                        .rootCause().hasMessageContaining("AZURE_CLIENT_ID"));
    }

    @Test
    void noAzureCredentialWithoutAClientId() {
        new ApplicationContextRunner()
                .withUserConfiguration(Properties.class, AzureConfig.class)
                .withPropertyValues("app.azure.client-id= ")
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(TokenCredential.class));
    }
}
