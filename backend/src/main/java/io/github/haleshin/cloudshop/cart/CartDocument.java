package io.github.haleshin.cloudshop.cart;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * A cart in the Cosmos container {@code carts}: one per user. {@code id} and {@code userId} are both
 * the user's {@code oid}, so a cart is a point read (id + partition key), the cheapest Cosmos call.
 * Cosmos adds its own fields ({@code _rid}, {@code _etag}, {@code _ts}, ...), ignored on read.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CartDocument(String id, String userId, List<CartLine> items, String updatedAt) {
}
