package com.basalam.model;

import java.util.List;

public record CustomerOrder(long id, Long amount, String paidAt, List<Long> productIds) {
    public boolean isPaid() {
        return paidAt != null && !paidAt.isBlank();
    }

    public boolean containsProduct(long productId) {
        return productIds != null && productIds.stream().anyMatch(p -> p != null && p == productId);
    }
}
