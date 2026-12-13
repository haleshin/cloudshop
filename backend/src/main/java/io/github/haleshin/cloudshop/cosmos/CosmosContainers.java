package io.github.haleshin.cloudshop.cosmos;

import java.util.function.Supplier;

import com.azure.cosmos.CosmosClient;
import com.azure.cosmos.CosmosContainer;

import jakarta.annotation.PreDestroy;

/**
 * The two containers, {@code carts} and {@code orders} (partition key {@code /userId}).
 * <p>
 * The client is built on first use, not at startup: building it already calls the account (and the
 * managed identity), and a container should report healthy without waiting for Azure. So there is no
 * {@code CosmosClient} bean. The code never creates databases or containers (Terraform does, and the
 * Data Contributor role couldn't anyway).
 */
public class CosmosContainers {

    private final Supplier<CosmosClient> factory;
    private final String database;
    private volatile CosmosClient client;

    public CosmosContainers(Supplier<CosmosClient> factory, String database) {
        this.factory = factory;
        this.database = database;
    }

    public CosmosContainer carts() {
        return client().getDatabase(database).getContainer("carts");
    }

    public CosmosContainer orders() {
        return client().getDatabase(database).getContainer("orders");
    }

    /** True once a request has needed Cosmos. Startup alone never builds the client. */
    public boolean isClientBuilt() {
        return client != null;
    }

    private CosmosClient client() {
        CosmosClient c = client;
        if (c == null) {
            synchronized (this) {
                if (client == null) {
                    client = factory.get();
                }
                c = client;
            }
        }
        return c;
    }

    @PreDestroy
    public synchronized void close() {
        if (client != null) {
            client.close();
        }
    }
}
