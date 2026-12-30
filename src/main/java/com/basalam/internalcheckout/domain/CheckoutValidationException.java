package com.basalam.internalcheckout.domain;

import java.util.List;

public class CheckoutValidationException extends RuntimeException {
    private final List<String> validationErrors;

    public CheckoutValidationException(String message, List<String> validationErrors) {
        super(message);
        this.validationErrors = validationErrors == null ? List.of() : List.copyOf(validationErrors);
    }

    public List<String> validationErrors() {
        return validationErrors;
    }
}
