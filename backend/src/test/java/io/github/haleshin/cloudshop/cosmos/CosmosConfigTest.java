package io.github.haleshin.cloudshop.cosmos;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import io.github.haleshin.cloudshop.azure.AzureConfig;
import io.github.haleshin.cloudshop.azure.AzureProperties;

class CosmosConfigTest {

    @Configuration
    @EnableConfigurationProperties({CosmosProperties.class, AzureProperties.class})
    static class Properties {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Properties.class, AzureConfig.class, CosmosConfig.class)
            .withPropertyValues("app.cosmos.database=cloudshop");

    @Test
    void noCosmosWithoutAnEndpoint() {
        runner.withPropertyValues("app.cosmos.endpoint= ")
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(CosmosContainers.class));
    }

    @Test
    void theContainersAreReadyButTheClientIsNotBuilt() {
        runner.withPropertyValues("app.cosmos.endpoint=https://cosmos.invalid:443/",
                        "app.azure.client-id=66666666-7777-8888-9999-000000000000")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(CosmosContainers.class);
                    assertThat(context.getBean(CosmosContainers.class).isClientBuilt()).isFalse();
                });
    }

    @Test
    void failsAtStartupWithoutTheManagedIdentity() {
        runner.withPropertyValues("app.cosmos.endpoint=https://cosmos.invalid:443/")
                .run(context -> assertThat(context).getFailure()
                        .rootCause().hasMessageContaining("AZURE_CLIENT_ID"));
    }
}
