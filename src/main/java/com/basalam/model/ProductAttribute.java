package com.basalam.model;

/**
 * Documented product attribute pair. Flat {@code NewAttributeResponse} attributes use
 * {@code key}/{@code value}; grouped {@code AttributeResponse} attributes also carry a
 * nullable documented {@code unit}. Values are seller/platform-provided data.
 */
public record ProductAttribute(String key, String value, String unit) {
    /**
     * Backward-compatible constructor for flat attributes without a documented unit.
     */
    public ProductAttribute(String key, String value) {
        this(key, value, null);
    }
}
