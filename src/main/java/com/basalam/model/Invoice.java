package com.basalam.model;

import java.util.List;

public record Invoice(
        long id,
        Long amount,
        List<InvoiceItem> items,
        String recipientAddress,
        Long shippingCost,
        String status
) {
    public boolean matchesProduct(long productId) {
        return items != null && items.stream().anyMatch(i -> i.productId() != null && i.productId() == productId);
    }
}
