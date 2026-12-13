package io.github.haleshin.cloudshop.azure;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.azure.core.credential.TokenCredential;
import com.azure.identity.ManagedIdentityCredentialBuilder;

/**
 * The API's own Azure identity, shared by everything that signs in as the app: the AWS federation
 * now, the Cosmos DB client in Slice 4. Only when {@code app.azure.client-id} is set (in the cloud);
 * on the laptop and in tests there is no credential at all. Building it makes no network call.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnExpression("!'${app.azure.client-id:}'.isBlank()")
public class AzureConfig {

    /** The user-assigned identity id-cloudshop-api, through the Container Apps identity endpoint. */
    @Bean
    public TokenCredential managedIdentityCredential(AzureProperties azure) {
        return new ManagedIdentityCredentialBuilder().clientId(azure.clientId()).build();
    }
}
