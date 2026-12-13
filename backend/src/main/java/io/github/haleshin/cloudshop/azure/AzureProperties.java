package io.github.haleshin.cloudshop.azure;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The API's user-assigned managed identity ({@code id-cloudshop-api}).
 * It is not AWS config: the AWS federation uses it now, Step 4's Cosmos DB client will too
 * (both through the one {@code TokenCredential} in {@link AzureConfig}).
 *
 * @param clientId the identity's client ID, from the env var {@code AZURE_CLIENT_ID}
 */
@ConfigurationProperties("app.azure")
public record AzureProperties(String clientId) {
}
