package io.github.haleshin.cloudshop.orders;

import java.util.List;
import java.util.Optional;

/** Where orders are kept. {@link CosmosOrderRepository} in the cloud; a mock in tests. */
public interface OrderRepository {

    /** A point read: found only if the order belongs to {@code userId}. */
    Optional<OrderDocument> find(String id, String userId);

    void save(OrderDocument order);

    /** The user's newest orders first, at most {@code limit}. */
    List<OrderDocument> latest(String userId, int limit);
}
