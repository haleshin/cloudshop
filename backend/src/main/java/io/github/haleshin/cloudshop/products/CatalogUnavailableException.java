package io.github.haleshin.cloudshop.products;

/** DummyJSON failed and there is no earlier copy of the catalog to fall back on. */
public class CatalogUnavailableException extends RuntimeException {

    public CatalogUnavailableException(Throwable cause) {
        super("product catalog unavailable", cause);
    }
}
