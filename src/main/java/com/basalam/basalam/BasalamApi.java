package com.basalam.basalam;

import com.basalam.util.CancellationToken;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.Map;

public interface BasalamApi {
    /**
     * Searches products. The response shape of POST /v1/products/search is undocumented,
     * so implementations parse defensively and may fall back to the documented list endpoint.
     */
    java.util.List<com.basalam.model.Product> searchProducts(String query, int rows, int start);

    default java.util.List<com.basalam.model.Product> searchProducts(
            String query, int rows, int start, CancellationToken cancellation) {
        return searchProducts(query, rows, start);
    }

    /**
     * One bounded search page with optional fallback cursor metadata. Implementations that
     * only support the list-returning contract remain compatible through this default.
     */
    default ProductSearchPage searchProductsPage(String query, int rows, int start) {
        return new ProductSearchPage(searchProducts(query, rows, start), null, false);
    }

    default ProductSearchPage searchProductsPage(
            String query, int rows, int start, CancellationToken cancellation) {
        return new ProductSearchPage(searchProducts(query, rows, start, cancellation), null, false);
    }

    /**
     * Fetches one bounded cursor-based listing page from documented {@code GET /v2/products}.
     * {@code cursor} is the product-ID cursor from a previous {@code next_cursor}, never the
     * search offset {@code start}.
     */
    default ProductSearchPage listProductsByCursor(String query, int rows, int cursor) {
        return listProductsByCursor(query, rows, cursor, CancellationToken.none());
    }

    default ProductSearchPage listProductsByCursor(
            String query, int rows, int cursor, CancellationToken cancellation) {
        throw new UnsupportedOperationException("Cursor listing is not supported by this BasalamApi implementation");
    }

    com.basalam.model.Product getProductDetails(long productId);

    default com.basalam.model.Product getProductDetails(long productId, CancellationToken cancellation) {
        return getProductDetails(productId);
    }

    java.util.List<com.basalam.model.Category> listCategories();

    default java.util.List<com.basalam.model.Category> listCategories(CancellationToken cancellation) {
        return listCategories();
    }

    com.basalam.model.ShippingInfo getShippingInfo(long productId);

    default com.basalam.model.ShippingInfo getShippingInfo(long productId, CancellationToken cancellation) {
        return getShippingInfo(productId);
    }

    com.basalam.model.UserProfile getMe();

    com.basalam.model.WalletBalance getWalletBalance(long userId);

    JsonNode getActiveBasket();

    java.util.List<com.basalam.model.Invoice> getUnpaidInvoices();

    java.util.List<com.basalam.model.Invoice> getUnpaidInvoice(long invoiceId);

    java.util.List<com.basalam.model.Invoice> getPayableInvoices();

    java.util.List<com.basalam.model.CustomerOrder> getCustomerOrders();

    com.basalam.model.PaymentCallResult createPayment(long invoiceId, String driver, long amount, String callback);

    /**
     * Exposes only the documented balance filter shape.
     */
    default Map<String, Object> balanceFilterBody() {
        return Map.of("filters", java.util.List.of(Map.of(
                "cash", true,
                "settleable", true,
                "vendor", false,
                "customer", true,
                "gold", false,
                "salam_tamin", false
        )));
    }
}
