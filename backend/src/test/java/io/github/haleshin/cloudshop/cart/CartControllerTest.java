package io.github.haleshin.cloudshop.cart;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import io.github.haleshin.cloudshop.CosmosEnabledTestBase;

class CartControllerTest extends CosmosEnabledTestBase {

    private ResultActions putCart(String json) throws Exception {
        return mvc.perform(put("/api/cart").with(user()).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Test
    void noCartYetIsAnEmptyCart() throws Exception {
        mvc.perform(get("/api/cart").with(user()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.total").value(0));
    }

    @Test
    void theStoredCartIsPricedFromTheCatalog() throws Exception {
        when(carts.find(OID)).thenReturn(Optional.of(new CartDocument(OID, OID,
                List.of(new CartLine(2L, 1), new CartLine(1L, 3)), NOW_TEXT)));

        mvc.perform(get("/api/cart").with(user()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].productId").value(2))
                .andExpect(jsonPath("$.items[0].title").value("Eyeshadow Palette"))
                .andExpect(jsonPath("$.items[0].price").value(19.99))
                .andExpect(jsonPath("$.items[0].quantity").value(1))
                .andExpect(jsonPath("$.items[0].lineTotal").value(19.99))
                .andExpect(jsonPath("$.items[1].lineTotal").value(29.97))
                .andExpect(jsonPath("$.total").value(49.96));
    }

    @Test
    void putStoresOnlyProductAndQuantityAndIgnoresClientPrices() throws Exception {
        putCart("{\"items\":[{\"productId\":1,\"quantity\":2,\"price\":0.01}],\"total\":0.02}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].price").value(9.99))
                .andExpect(jsonPath("$.items[0].lineTotal").value(19.98))
                .andExpect(jsonPath("$.total").value(19.98));

        ArgumentCaptor<CartDocument> saved = ArgumentCaptor.forClass(CartDocument.class);
        verify(carts).save(saved.capture());
        assertThat(saved.getValue()).isEqualTo(new CartDocument(OID, OID, List.of(new CartLine(1L, 2)), NOW_TEXT));
    }

    @Test
    void anEmptyListEmptiesTheCart() throws Exception {
        putCart("{\"items\":[]}").andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        verify(carts).save(new CartDocument(OID, OID, List.of(), NOW_TEXT));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 11})
    void quantityMustBeOneToTen(int quantity) throws Exception {
        putCart("{\"items\":[{\"productId\":1,\"quantity\":" + quantity + "}]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("InvalidQuantity"));
        verify(carts, never()).save(any());
    }

    @Test
    void tenIsAllowed() throws Exception {
        putCart("{\"items\":[{\"productId\":1,\"quantity\":10}]}").andExpect(status().isOk());
    }

    @Test
    void atMostTwentyLines() throws Exception {
        // 21 distinct products, all in the catalog: only the line count is wrong.
        for (long id = 1; id <= 21; id++) {
            when(catalog.find(id)).thenReturn(Optional.of(MASCARA));
        }
        String lines = IntStream.rangeClosed(1, 21)
                .mapToObj(i -> "{\"productId\":" + i + ",\"quantity\":1}")
                .collect(Collectors.joining(","));
        putCart("{\"items\":[" + lines + "]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("InvalidCart"));
        verify(carts, never()).save(any());
    }

    @Test
    void unknownProductsAreRejected() throws Exception {
        putCart("{\"items\":[{\"productId\":1,\"quantity\":1},{\"productId\":999,\"quantity\":1}]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("UnknownProduct"));
        verify(carts, never()).save(any());
    }

    @Test
    void aProductAppearsOnlyOnce() throws Exception {
        putCart("{\"items\":[{\"productId\":1,\"quantity\":1},{\"productId\":1,\"quantity\":2}]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("InvalidCart"));
    }

    @Test
    void malformedBodiesAreRejected() throws Exception {
        putCart("{\"items\":[{\"productId\":\"one\",\"quantity\":1}]}").andExpect(status().isBadRequest());
        putCart("not json").andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("BadRequest"));
        putCart("{}").andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("InvalidCart"));
        putCart("{\"items\":[{\"productId\":1}]}").andExpect(status().isBadRequest());
    }
}
