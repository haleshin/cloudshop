package io.github.haleshin.cloudshop.cart;

import java.util.Optional;

/** Where carts are kept. {@link CosmosCartRepository} in the cloud; a mock in tests. */
public interface CartRepository {

    Optional<CartDocument> find(String userId);

    void save(CartDocument cart);
}
