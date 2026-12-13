package io.github.haleshin.cloudshop.azure;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.azure.core.credential.TokenCredential;
import com.azure.core.http.jdk.httpclient.JdkHttpClientBuilder;
import com.azure.identity.ManagedIdentityCredentialBuilder;

/**
 * The API's own Azure identity, shared by everything that signs in as the app: the AWS federation
 * ({@code AwsConfig}) and the Cosmos DB client ({@code CosmosConfig}). Only when
 * {@code app.azure.client-id} is set (in the cloud); on the laptop and in tests there is no credential
 * at all. Building it makes no network call.
 * <p>
 * Its HTTP client is set explicitly to the JDK's: azure-cosmos puts azure-core-http-netty on the
 * classpath too, and azure-core would otherwise use whichever provider it finds first.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnExpression("!'${app.azure.client-id:}'.isBlank()")
public class AzureConfig {

    /** The user-assigned identity id-cloudshop-api, through the Container Apps identity endpoint. */
    @Bean
    public TokenCredential managedIdentityCredential(AzureProperties azure) {
        return new ManagedIdentityCredentialBuilder()
                .clientId(azure.clientId())
                .httpClient(new JdkHttpClientBuilder().build())
                .build();
    }
}
