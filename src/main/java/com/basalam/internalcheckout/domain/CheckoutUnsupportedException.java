package com.basalam.internalcheckout.domain;

public class CheckoutUnsupportedException extends RuntimeException {
    private final String operation;

    public CheckoutUnsupportedException(String operation, String message) {
        super(message);
        this.operation = operation;
    }

    public String operation() {
        return operation;
    }
}
