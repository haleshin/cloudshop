package io.github.haleshin.cloudshop.cosmos;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where the carts and orders live.
 *
 * @param endpoint the account endpoint, {@code https://cosmos-cloudshop-<suffix>.documents.azure.com:443/},
 *                 from {@code APP_COSMOS_ENDPOINT}; empty means "no Cosmos" (laptop, tests)
 * @param database {@code cloudshop}; Terraform creates it and its containers {@code carts} and {@code orders}
 */
@ConfigurationProperties("app.cosmos")
public record CosmosProperties(String endpoint, String database) {
}
