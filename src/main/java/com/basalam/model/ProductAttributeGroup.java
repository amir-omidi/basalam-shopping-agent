package com.basalam.model;

import java.util.List;

/**
 * Documented product attribute group (core_a74ad8_AttributeGroupResponse).
 * The group title and each attribute title/value are seller/platform-provided data.
 */
public record ProductAttributeGroup(String title, List<ProductAttribute> attributes) {
    public ProductAttributeGroup {
        attributes = attributes == null ? null : List.copyOf(attributes);
    }
}
