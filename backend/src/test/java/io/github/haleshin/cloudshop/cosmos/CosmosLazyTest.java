package io.github.haleshin.cloudshop.cosmos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.test.web.servlet.MockMvc;

import io.github.haleshin.cloudshop.cart.CartController;
import io.github.haleshin.cloudshop.cart.CosmosCartRepository;
import io.github.haleshin.cloudshop.orders.CosmosOrderRepository;
import io.github.haleshin.cloudshop.orders.OrderController;
import io.github.haleshin.cloudshop.receipts.ReceiptCallbackController;

/**
 * The cloud's settings, nothing mocked, but the hosts don't exist ({@code .invalid}): the app still
 * starts and is healthy, because neither the Cosmos client nor any AWS client calls out until a
 * request needs it. A callback with no signature is refused without touching Cosmos.
 */
@SpringBootTest(properties = {
        "app.cosmos.endpoint=https://cosmos.invalid:443/",
        "app.azure.client-id=66666666-7777-8888-9999-000000000000",
        "app.receipt.callback-secret=test-secret",
        "app.aws.role-arn=arn:aws:iam::123456789012:role/cloudshop-app-api",
        "app.aws.bucket=cloudshop-app-files-123456789012",
        "app.aws.token-audience=api://11111111-2222-3333-4444-555555555555"})
@AutoConfigureMockMvc
class CosmosLazyTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private CosmosContainers containers;

    @Test
    void startsHealthyWithoutBuildingTheClient() throws Exception {
        mvc.perform(get("/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(post("/internal/orders/00000000-0000-0000-0000-000000000001/receipt-ready"))
                .andExpect(status().isUnauthorized());

        assertThat(containers.isClientBuilt()).isFalse();
        for (Class<?> type : new Class<?>[] {CosmosCartRepository.class, CosmosOrderRepository.class,
                CartController.class, OrderController.class, ReceiptCallbackController.class}) {
            assertThat(context.getBeanNamesForType(type)).as(type.getSimpleName()).hasSize(1);
        }
    }
}
