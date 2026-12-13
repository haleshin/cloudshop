package io.github.haleshin.cloudshop.products;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * The shop's products: the first 12 from DummyJSON, kept in memory for an hour.
 * <ul>
 *   <li>Loaded on first use, not at startup.</li>
 *   <li>If a refresh fails, the last good list is served (stale beats broken).</li>
 *   <li>Only if it never loaded does a request fail ({@link CatalogUnavailableException}, a 502).</li>
 * </ul>
 * The cart and checkout (Slice 4) price items with {@link #find(long)}, so the browser never sets a price.
 */
@Service
public class ProductCatalog {

    static final String PATH = "/products?limit=12&select=title,price,thumbnail";
    static final Duration TTL = Duration.ofHours(1);
    /**
     * After a failed refresh, the stale copy is served this long before the next try. Without it,
     * every call (and {@link #find} once per cart line) would wait on DummyJSON again, inside the lock.
     */
    static final Duration RETRY_AFTER = Duration.ofMinutes(1);

    private static final Logger log = LoggerFactory.getLogger(ProductCatalog.class);

    private final RestClient dummyJson;
    private final Clock clock;

    private List<Product> products;
    private Instant loadedAt;

    @Autowired
    public ProductCatalog(RestClient dummyJsonClient) {
        this(dummyJsonClient, Clock.systemUTC());
    }

    ProductCatalog(RestClient dummyJsonClient, Clock clock) {
        this.dummyJson = dummyJsonClient;
        this.clock = clock;
    }

    /** One request at a time: concurrent callers wait for the same refresh instead of each fetching. */
    public synchronized List<Product> products() {
        Instant now = clock.instant();
        if (products != null && now.isBefore(loadedAt.plus(TTL))) {
            return products;
        }
        try {
            products = fetch();
            loadedAt = now;
            log.info("Product catalog loaded: {} products", products.size());
        } catch (RuntimeException e) {
            if (products == null) {
                log.warn("Product catalog unavailable ({})", e.getClass().getSimpleName());
                throw new CatalogUnavailableException(e);
            }
            log.warn("Product catalog refresh failed ({}); serving the copy from {}, next try in {}",
                    e.getClass().getSimpleName(), loadedAt, RETRY_AFTER);
            loadedAt = now.minus(TTL).plus(RETRY_AFTER); // looks expired again RETRY_AFTER from now
        }
        return products;
    }

    public Optional<Product> find(long id) {
        return products().stream().filter(p -> p.id() == id).findFirst();
    }

    private List<Product> fetch() {
        Page page = dummyJson.get().uri(PATH).retrieve().body(Page.class);
        if (page == null || page.products() == null || page.products().isEmpty()) {
            throw new IllegalStateException("DummyJSON returned no products");
        }
        return List.copyOf(page.products());
    }

    /** DummyJSON's answer: {@code {"products":[...],"total":194,"skip":0,"limit":12}}. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Page(List<Product> products) {
    }
}
