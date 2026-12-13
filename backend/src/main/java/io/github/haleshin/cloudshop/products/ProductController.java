package io.github.haleshin.cloudshop.products;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /api/products}: public, no sign-in needed to browse. */
@RestController
public class ProductController {

    private final ProductCatalog catalog;

    public ProductController(ProductCatalog catalog) {
        this.catalog = catalog;
    }

    @GetMapping("/api/products")
    public List<Product> products() {
        return catalog.products();
    }

    /** 502 Bad Gateway: our upstream (DummyJSON) failed, not this API. */
    @ExceptionHandler(CatalogUnavailableException.class)
    public ResponseEntity<Map<String, String>> unavailable(CatalogUnavailableException e) {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("status", "error");
        body.put("error", "CatalogUnavailable");
        body.put("message", e.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(body);
    }
}
