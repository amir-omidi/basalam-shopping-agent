package com.basalam.checkout;

import com.basalam.basalam.ProductUrl;

public record CheckoutStart(String instructions, String productLink) {
    public CheckoutStart {
        productLink = ProductUrl.validateOrNull(productLink);
        instructions = ProductUrl.sanitizeUntrustedUrls(instructions);
    }
}
