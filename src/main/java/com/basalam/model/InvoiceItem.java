package com.basalam.model;

public record InvoiceItem(Long productId, String title, Integer quantity, Long price) {
}
