package io.github.haleshin.cloudshop.cart;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Service;

import io.github.haleshin.cloudshop.cosmos.ConditionalOnCosmos;
import io.github.haleshin.cloudshop.cosmos.Timestamps;
import io.github.haleshin.cloudshop.products.Product;
import io.github.haleshin.cloudshop.products.ProductCatalog;
import io.github.haleshin.cloudshop.web.ApiException;

/**
 * The signed-in user's cart. The browser only says which products and how many; the prices
 * always come from {@link ProductCatalog}, so a tampered request can't change what anything costs.
 */
@Service
@ConditionalOnCosmos
public class CartService {

    static final int MAX_QUANTITY = 10;
    static final int MAX_LINES = 20;

    private final CartRepository carts;
    private final ProductCatalog catalog;
    private final Clock clock;

    public CartService(CartRepository carts, ProductCatalog catalog, Clock clock) {
        this.carts = carts;
        this.catalog = catalog;
        this.clock = clock;
    }

    public PricedCart get(String userId) {
        return price(stored(userId));
    }

    /** Replaces the whole cart. Any invalid line rejects the request (400) and keeps the old cart. */
    public PricedCart replace(String userId, List<CartLine> lines) {
        if (lines == null) {
            throw ApiException.badRequest("InvalidCart", "items is required");
        }
        if (lines.size() > MAX_LINES) {
            throw ApiException.badRequest("InvalidCart", "at most " + MAX_LINES + " lines");
        }
        Set<Long> seen = new HashSet<>();
        List<CartLine> clean = new ArrayList<>();
        for (CartLine line : lines) {
            if (line == null || line.productId() == null || line.quantity() == null) {
                throw ApiException.badRequest("InvalidCart", "every line needs productId and quantity");
            }
            if (line.quantity() < 1 || line.quantity() > MAX_QUANTITY) {
                throw ApiException.badRequest("InvalidQuantity", "quantity must be 1 to " + MAX_QUANTITY);
            }
            if (!seen.add(line.productId())) {
                throw ApiException.badRequest("InvalidCart", "product " + line.productId() + " appears twice");
            }
            if (catalog.find(line.productId()).isEmpty()) {
                throw ApiException.badRequest("UnknownProduct", "product " + line.productId() + " is not in the catalog");
            }
            clean.add(new CartLine(line.productId(), line.quantity()));
        }
        save(userId, clean);
        return price(clean);
    }

    /** After a successful checkout. */
    public void clear(String userId) {
        save(userId, List.of());
    }

    private List<CartLine> stored(String userId) {
        return carts.find(userId).map(CartDocument::items).filter(items -> items != null).orElse(List.of());
    }

    private void save(String userId, List<CartLine> lines) {
        carts.save(new CartDocument(userId, userId, lines, Timestamps.format(clock.instant())));
    }

    /** Prices stored lines. A product that has left the catalog since is dropped. */
    private PricedCart price(List<CartLine> lines) {
        List<PricedCart.Line> priced = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (CartLine line : lines) {
            Optional<Product> product = catalog.find(line.productId());
            if (product.isEmpty()) {
                continue;
            }
            BigDecimal price = product.get().price();
            BigDecimal lineTotal = price.multiply(BigDecimal.valueOf(line.quantity()));
            priced.add(new PricedCart.Line(line.productId(), product.get().title(), price, line.quantity(), lineTotal));
            total = total.add(lineTotal);
        }
        return new PricedCart(List.copyOf(priced), total);
    }
}
