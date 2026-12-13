package io.github.haleshin.cloudshop.cosmos;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.azure.core.credential.TokenCredential;
import com.azure.cosmos.CosmosClientBuilder;

/**
 * Cosmos DB for NoSQL, signed in as the API's managed identity ({@code AzureConfig}). No keys:
 * the account has local auth off, and the identity has the data-plane role Data Contributor.
 * Gateway mode: everything over HTTPS on port 443 (direct mode would open TCP to many replicas).
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnCosmos
public class CosmosConfig {

    @Bean
    public CosmosContainers cosmosContainers(CosmosProperties cosmos, ObjectProvider<TokenCredential> credential) {
        // Fail at startup, not on the first request, if the cloud wiring is incomplete.
        TokenCredential identity = credential.getIfAvailable();
        if (identity == null) {
            throw new IllegalStateException("app.azure.client-id (AZURE_CLIENT_ID) must be set when app.cosmos.endpoint is set");
        }
        String database = cosmos.database();
        if (database == null || database.isBlank()) {
            throw new IllegalStateException("app.cosmos.database must be set when app.cosmos.endpoint is set");
        }
        return new CosmosContainers(() -> new CosmosClientBuilder()
                .endpoint(cosmos.endpoint())
                .credential(identity)
                .gatewayMode()
                .buildClient(), database);
    }
}
