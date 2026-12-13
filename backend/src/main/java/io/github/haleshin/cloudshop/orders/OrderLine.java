package io.github.haleshin.cloudshop.orders;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** One priced line of an order, frozen at checkout: later catalog changes don't touch it. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record OrderLine(long productId, String title, BigDecimal price, int quantity, BigDecimal lineTotal) {
}
