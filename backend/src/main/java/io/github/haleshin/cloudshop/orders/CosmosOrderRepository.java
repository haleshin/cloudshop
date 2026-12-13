package io.github.haleshin.cloudshop.orders;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Repository;

import com.azure.cosmos.CosmosException;
import com.azure.cosmos.models.CosmosItemRequestOptions;
import com.azure.cosmos.models.CosmosQueryRequestOptions;
import com.azure.cosmos.models.PartitionKey;
import com.azure.cosmos.models.SqlParameter;
import com.azure.cosmos.models.SqlQuerySpec;

import io.github.haleshin.cloudshop.cosmos.ConditionalOnCosmos;
import io.github.haleshin.cloudshop.cosmos.CosmosContainers;

/** Orders in Cosmos. Every call names the user's partition, so none fans out across partitions. */
@Repository
@ConditionalOnCosmos
public class CosmosOrderRepository implements OrderRepository {

    private final CosmosContainers cosmos;

    public CosmosOrderRepository(CosmosContainers cosmos) {
        this.cosmos = cosmos;
    }

    @Override
    public Optional<OrderDocument> find(String id, String userId) {
        try {
            return Optional.of(cosmos.orders()
                    .readItem(id, new PartitionKey(userId), OrderDocument.class)
                    .getItem());
        } catch (CosmosException e) {
            if (e.getStatusCode() == 404) {
                return Optional.empty();
            }
            throw e;
        }
    }

    @Override
    public void save(OrderDocument order) {
        cosmos.orders().upsertItem(order, new PartitionKey(order.userId()), new CosmosItemRequestOptions());
    }

    @Override
    public List<OrderDocument> latest(String userId, int limit) {
        SqlQuerySpec query = new SqlQuerySpec(
                "SELECT TOP @limit * FROM c WHERE c.userId = @userId ORDER BY c.createdAt DESC",
                List.of(new SqlParameter("@limit", limit), new SqlParameter("@userId", userId)));
        CosmosQueryRequestOptions options = new CosmosQueryRequestOptions().setPartitionKey(new PartitionKey(userId));
        return cosmos.orders().queryItems(query, options, OrderDocument.class).stream().toList();
    }
}
