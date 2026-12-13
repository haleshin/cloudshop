package io.github.haleshin.cloudshop.cart;

import java.util.Optional;

import org.springframework.stereotype.Repository;

import com.azure.cosmos.CosmosException;
import com.azure.cosmos.models.CosmosItemRequestOptions;
import com.azure.cosmos.models.PartitionKey;

import io.github.haleshin.cloudshop.cosmos.ConditionalOnCosmos;
import io.github.haleshin.cloudshop.cosmos.CosmosContainers;

/** Carts in Cosmos: a point read and an upsert, both inside the user's partition. */
@Repository
@ConditionalOnCosmos
public class CosmosCartRepository implements CartRepository {

    private final CosmosContainers cosmos;

    public CosmosCartRepository(CosmosContainers cosmos) {
        this.cosmos = cosmos;
    }

    @Override
    public Optional<CartDocument> find(String userId) {
        try {
            return Optional.of(cosmos.carts()
                    .readItem(userId, new PartitionKey(userId), CartDocument.class)
                    .getItem());
        } catch (CosmosException e) {
            if (e.getStatusCode() == 404) {
                return Optional.empty();
            }
            throw e;
        }
    }

    @Override
    public void save(CartDocument cart) {
        cosmos.carts().upsertItem(cart, new PartitionKey(cart.userId()), new CosmosItemRequestOptions());
    }
}
