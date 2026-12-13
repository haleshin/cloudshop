package io.github.haleshin.cloudshop;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.security.web.SecurityFilterChain;

import com.azure.core.credential.TokenCredential;

import io.github.haleshin.cloudshop.cart.CartController;
import io.github.haleshin.cloudshop.cart.CartRepository;
import io.github.haleshin.cloudshop.cosmos.CosmosContainers;
import io.github.haleshin.cloudshop.files.S3FileStore;
import io.github.haleshin.cloudshop.orders.OrderController;
import io.github.haleshin.cloudshop.orders.OrderRepository;
import io.github.haleshin.cloudshop.receipts.ReceiptCallbackController;
import io.github.haleshin.cloudshop.products.ProductsProperties;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.sts.StsClient;

/** Laptop and CI: no cloud settings, so the whole app starts without touching Azure, AWS or Entra. */
@SpringBootTest
class CloudshopApplicationTests {

    @Autowired
    private ApplicationContext context;

    @Test
    void startsWithoutAnyCloudBeans() {
        for (Class<?> type : new Class<?>[] {TokenCredential.class, AwsCredentialsProvider.class,
                StsClient.class, S3Client.class, S3Presigner.class, S3FileStore.class,
                CosmosContainers.class, CartRepository.class, OrderRepository.class,
                CartController.class, OrderController.class, ReceiptCallbackController.class}) {
            assertThat(context.getBeanNamesForType(type)).as(type.getSimpleName()).isEmpty();
        }
    }

    @Test
    void hasTheTwoSecurityChains() {
        assertThat(context.getBeansOfType(SecurityFilterChain.class)).containsOnlyKeys("internalChain", "apiChain");
    }

    @Test
    void dummyJsonDefaults() {
        ProductsProperties products = context.getBean(ProductsProperties.class);
        assertThat(products.baseUrl()).isEqualTo("https://dummyjson.com");
        assertThat(products.connectTimeout()).isEqualTo(Duration.ofSeconds(2));
        assertThat(products.readTimeout()).isEqualTo(Duration.ofSeconds(5));
    }
}
