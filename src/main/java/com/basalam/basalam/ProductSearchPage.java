package com.basalam.basalam;

import com.basalam.model.Product;

import java.util.List;

/**
 * Result of one bounded product discovery call. {@code nextCursor} is the documented
 * product-ID cursor returned by {@code GET /v2/products}; it is never derived from the
 * search offset {@code start}. A null cursor means no further page is known.
 *
 * <p>{@code fallback} is true for pages sourced from the {@code GET /v2/products} listing
 * endpoint, including both the initial listing fallback after a recognized-empty
 * {@code POST /v1/products/search} response and explicit cursor-continuation pages.
 * It does not distinguish those two cases; callers use whether the request carried an
 * explicit cursor to tell them apart.</p>
 */
public record ProductSearchPage(List<Product> products, Integer nextCursor, boolean fallback) {
    public ProductSearchPage {
        products = products == null ? List.of() : List.copyOf(products);
    }
}
