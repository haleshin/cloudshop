package io.github.haleshin.cloudshop.aws;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.azure.core.credential.TokenCredential;
import com.azure.identity.ManagedIdentityCredentialBuilder;

import io.github.haleshin.cloudshop.azure.AzureProperties;
import software.amazon.awssdk.auth.credentials.AnonymousCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.auth.StsAssumeRoleWithWebIdentityCredentialsProvider;

/**
 * Azure to AWS federation, without any stored key:
 * the managed identity gets an Entra token, STS swaps it for 1-hour credentials of the role
 * {@code cloudshop-app-api}, and the S3 and STS clients use those. The SDK renews them by itself
 * shortly before they expire. Nothing calls Azure or AWS at startup; the first call happens on
 * the first request that needs AWS.
 */
@Configuration(proxyBeanMethods = true)
@ConditionalOnAwsRole
public class AwsConfig {

    private final AwsProperties aws;
    private final AzureProperties azure;
    private final Region region;

    public AwsConfig(AwsProperties aws, AzureProperties azure) {
        // Fail at startup, not on the first request, if the cloud wiring is incomplete.
        require(aws.region(), "app.aws.region");
        require(aws.bucket(), "app.aws.bucket (APP_AWS_BUCKET)");
        require(aws.tokenAudience(), "app.aws.token-audience (APP_AWS_TOKEN_AUDIENCE)");
        require(azure.clientId(), "app.azure.client-id (AZURE_CLIENT_ID)");
        this.aws = aws;
        this.azure = azure;
        this.region = Region.of(aws.region());
    }

    /** The user-assigned identity id-cloudshop-api, through the Container Apps identity endpoint. */
    @Bean
    public TokenCredential managedIdentityCredential() {
        return new ManagedIdentityCredentialBuilder().clientId(azure.clientId()).build();
    }

    /**
     * Calls AssumeRoleWithWebIdentity, which is not signed: the Entra token is the proof.
     * Not autowirable, so other beans only ever get the federated {@link #stsClient()}.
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
                .build();
    }

    @Bean
    public S3Client s3Client(StsAssumeRoleWithWebIdentityCredentialsProvider awsCredentials) {
        return S3Client.builder().region(region).credentialsProvider(awsCredentials).build();
    }

    /** STS with the federated credentials (GetCallerIdentity: "who am I in AWS?"). */
    @Bean
    public StsClient stsClient(StsAssumeRoleWithWebIdentityCredentialsProvider awsCredentials) {
        return StsClient.builder().region(region).credentialsProvider(awsCredentials).build();
    }

    private static void require(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " must be set when app.aws.role-arn is set");
        }
    }
}
