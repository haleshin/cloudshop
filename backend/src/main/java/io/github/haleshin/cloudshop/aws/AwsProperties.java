package io.github.haleshin.cloudshop.aws;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where and as whom the API works in AWS. Env vars start with {@code APP_AWS_}, never {@code AWS_}:
 * {@code AWS_ROLE_ARN} would switch on the SDK's own web-identity provider, which wants a token file.
 *
 * @param region        AWS region ({@code eu-central-1} in application.yaml)
 * @param roleArn       role to assume, {@code arn:aws:iam::<acct>:role/cloudshop-app-api}; empty means "no AWS"
 * @param bucket        {@code cloudshop-app-files-<acct>}
 * @param tokenAudience identifier URI of the Entra app {@code cloudshop-aws-federation}, {@code api://<client ID>}
 */
@ConfigurationProperties("app.aws")
public record AwsProperties(String region, String roleArn, String bucket, String tokenAudience) {
}
