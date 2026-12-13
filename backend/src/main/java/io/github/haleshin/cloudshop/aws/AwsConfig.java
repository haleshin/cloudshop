package io.github.haleshin.cloudshop.aws;

import java.time.Duration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.azure.core.credential.TokenCredential;

import io.github.haleshin.cloudshop.azure.AzureProperties;
import software.amazon.awssdk.auth.credentials.AnonymousCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.auth.StsAssumeRoleWithWebIdentityCredentialsProvider;

/**
 * Azure to AWS federation, without any stored key:
 * the managed identity ({@code AzureConfig}) gets an Entra token, STS swaps it for 1-hour credentials
 * of the role {@code cloudshop-app-api}, and the S3 client and the S3 presigner use those. The SDK
 * renews them by itself before they expire. Nothing calls Azure or AWS at startup; the first call
 * happens on the first request that needs AWS.
 */
@Configuration(proxyBeanMethods = true)
@ConditionalOnAwsRole
public class AwsConfig {

    /**
     * A presigned URL dies when the credentials that signed it expire. Renewing 10 minutes ahead,
     * and never signing with less than 6 minutes left, keeps a 5-minute receipt link alive for its
     * full 5 minutes (the SDK defaults, 5 and 1 minutes, could cut it to 1).
     */
    static final Duration STALE_TIME = Duration.ofMinutes(6);
    static final Duration PREFETCH_TIME = Duration.ofMinutes(10);

    private final AwsProperties aws;
    private final Region region;

    public AwsConfig(AwsProperties aws, AzureProperties azure) {
        // Fail at startup, not on the first request, if the cloud wiring is incomplete.
        require(aws.region(), "app.aws.region");
        require(aws.bucket(), "app.aws.bucket (APP_AWS_BUCKET)");
        require(aws.tokenAudience(), "app.aws.token-audience (APP_AWS_TOKEN_AUDIENCE)");
        require(azure.clientId(), "app.azure.client-id (AZURE_CLIENT_ID)");
        this.aws = aws;
        this.region = Region.of(aws.region());
    }

    /**
     * Calls AssumeRoleWithWebIdentity, which is not signed: the Entra token is the proof.
     * Only the credentials provider below uses it, so it is not injectable elsewhere.
     */
    @Bean(autowireCandidate = false)
    public StsClient webIdentityStsClient() {
        return StsClient.builder()
                .region(region)
                .credentialsProvider(AnonymousCredentialsProvider.create())
                .overrideConfiguration(c -> c.addExecutionInterceptor(new CredentialsRefreshLogger()))
                .build();
    }

    /** AWS credentials for the role, refreshed with a fresh Entra token each time. */
    @Bean
    public StsAssumeRoleWithWebIdentityCredentialsProvider awsCredentials(TokenCredential managedIdentityCredential) {
        WebIdentityRequestSupplier request =
                new WebIdentityRequestSupplier(managedIdentityCredential, aws.roleArn(), aws.tokenAudience());
        return StsAssumeRoleWithWebIdentityCredentialsProvider.builder()
                .stsClient(webIdentityStsClient())
                .refreshRequest(request)
                .staleTime(STALE_TIME)
                .prefetchTime(PREFETCH_TIME)
                .build();
    }

    @Bean
    public S3Client s3Client(StsAssumeRoleWithWebIdentityCredentialsProvider awsCredentials) {
        return S3Client.builder().region(region).credentialsProvider(awsCredentials).build();
    }

    /** Signs short-lived download links locally; it makes no call to AWS. */
    @Bean
    public S3Presigner s3Presigner(StsAssumeRoleWithWebIdentityCredentialsProvider awsCredentials) {
        return S3Presigner.builder().region(region).credentialsProvider(awsCredentials).build();
    }

    private static void require(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " must be set when app.aws.role-arn is set");
        }
    }
}
