package com.basalam.basalam;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Map;

public interface BasalamApi {
    /**
     * Searches products. The response shape of POST /v1/products/search is undocumented,
     * so implementations parse defensively and may fall back to the documented list endpoint.
     */
    java.util.List<com.basalam.model.Product> searchProducts(String query, int rows, int start);

    com.basalam.model.Product getProductDetails(long productId);

    java.util.List<com.basalam.model.Category> listCategories();

    com.basalam.model.ShippingInfo getShippingInfo(long productId);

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
