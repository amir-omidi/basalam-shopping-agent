package com.basalam.model;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

/**
 * Documented product variant shape (core_a74ad8_VariantResponse).
 *
 * <p>Nullable fields distinguish missing/unknown values from explicit zero. The documented
 * discount schema is an untyped object and is kept as an opaque JSON tree.</p>
 */
public record ProductVariant(
        Long id,
        Integer stock,
        Long price,
        Long primaryPrice,
        String sku,
        JsonNode discount,
        List<PropertyValue> properties
) {
    public ProductVariant {
        properties = properties == null ? null : List.copyOf(properties);
    }

    /**
     * Documented variant property reference (core_a74ad8_VariantPropertyResponse).
     */
    public record Property(Long id, String title) {
    }

    /**
     * Documented variant value reference (core_a74ad8_VariantValueResponse).
     */
    public record Value(Long id, String title, String value) {
    }

    /**
     * Documented property/value pair (core_a74ad8_VariantPropertiesResponse).
     */
    public record PropertyValue(Property property, Value value) {
    }
}
