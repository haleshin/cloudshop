package io.github.haleshin.cloudshop.azure;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The API's user-assigned managed identity ({@code id-cloudshop-api}).
 * It is not AWS config: the AWS federation and the Cosmos DB client both sign in with it
 * (through the one {@code TokenCredential} in {@link AzureConfig}).
 *
 * @param clientId the identity's client ID, from the env var {@code AZURE_CLIENT_ID}
 */
@ConfigurationProperties("app.azure")
public record AzureProperties(String clientId) {
}
