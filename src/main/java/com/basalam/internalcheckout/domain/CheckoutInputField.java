package com.basalam.internalcheckout.domain;

/**
 * Backend-owned input field metadata used by the UI to build request input.
 */
public record CheckoutInputField(
        String name,
        String type,
        boolean required,
        String description,
        Object example) {
}
