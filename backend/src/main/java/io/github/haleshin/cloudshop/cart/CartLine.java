package io.github.haleshin.cloudshop.cart;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** One line as stored and as sent by the browser: a product and how many. Never a price. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CartLine(Long productId, Integer quantity) {
}
