package com.basalam.internalcheckout.domain;

public class CheckoutUnknownOperationException extends RuntimeException {
    private final String operation;

    public CheckoutUnknownOperationException(String operation, String message) {
        super(message);
        this.operation = operation;
    }

    public String operation() {
        return operation;
    }
}
