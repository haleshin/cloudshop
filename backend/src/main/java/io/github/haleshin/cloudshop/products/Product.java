package io.github.haleshin.cloudshop.products;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * One product, as the API serves it. The price is only ever taken from here, never from the browser.
 * BigDecimal, so money is exact (no 0.1 + 0.2 surprises).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Product(long id, String title, BigDecimal price, String thumbnail) {
}
