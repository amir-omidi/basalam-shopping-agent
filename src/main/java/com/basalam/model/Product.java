package com.basalam.model;

import com.basalam.basalam.ProductUrl;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

/**
 * Trimmed product record used by the agent. Product text is seller-provided data.
 *
 * <p>Nullable fields distinguish a missing/unknown API value from an explicit false or zero.
 * Monetary values are preserved as raw API numbers; their currency unit is not assumed here.
 * The documented discount schema is an untyped object, so it is kept as an opaque JSON tree.</p>
 */
public record Product(
        long id,
        String title,
        Long price,
        Long primaryPrice,
        JsonNode discount,
        Double rating,
        Integer reviewCount,
        Integer inventory,
        Integer variantStock,
        Boolean canAddToCart,
        Boolean saleable,
        Boolean showable,
        Boolean available,
        Boolean published,
        Boolean hasVariation,
        Boolean hasSelectableVariation,
        String imageUrl,
        String productUrl,
        String vendorName,
        Long vendorId,
        String categoryTitle,
        Integer preparationDays,
        Boolean freeShipping,
        Boolean shippingIllegalIran,
        Boolean shippingIllegalSameCity,
        String summary,
        String description,
        List<ProductVariant> variants,
        List<ProductAttribute> attributes,
        List<ProductAttributeGroup> attributeGroups,
        boolean variantsDetailConfirmed,
        boolean attributesDetailConfirmed,
        boolean attributeGroupsDetailConfirmed,
        boolean summaryDetailConfirmed,
        boolean descriptionDetailConfirmed,
        boolean inventoryDetailConfirmed,
        boolean variantStockDetailConfirmed,
        boolean canAddToCartDetailConfirmed,
        boolean showableDetailConfirmed,
        boolean availableDetailConfirmed,
        boolean publishedDetailConfirmed,
        boolean detailLoaded
) {
    public Product {
        productUrl = ProductUrl.validateOrNull(productUrl);
        variants = variants == null ? null : List.copyOf(variants);
        attributes = attributes == null ? null : List.copyOf(attributes);
        attributeGroups = attributeGroups == null ? null : List.copyOf(attributeGroups);
    }

    /**
     * Backward-compatible constructor for callers that used the original compact record shape.
     */
    public Product(
            long id,
            String title,
            Long price,
            Double rating,
            Integer reviewCount,
            Integer inventory,
            Integer variantStock,
            Boolean canAddToCart,
            Boolean saleable,
            String imageUrl,
            String productUrl,
            String vendorName,
            Long vendorId,
            String categoryTitle,
            Integer preparationDays,
            Boolean freeShipping,
            Boolean shippingIllegalIran,
            Boolean shippingIllegalSameCity,
            String summary,
            boolean detailLoaded
    ) {
        this(id, title, price, null, null, rating, reviewCount, inventory, variantStock,
                canAddToCart, saleable, null, null, null, null, null, imageUrl, productUrl,
                vendorName, vendorId, categoryTitle, preparationDays, freeShipping,
                shippingIllegalIran, shippingIllegalSameCity, summary, null, null,
                null, null, false, false, false, false, false,
                detailLoaded && inventory != null,
                detailLoaded && variantStock != null,
                detailLoaded && canAddToCart != null,
                false, false, false, detailLoaded);
    }

    public boolean isOutOfStock() {
        if (inventory != null && inventory <= 0) {
            // A documented detail variant list can prove stock even when the aggregate
            // inventory field is zero; without such proof, non-positive inventory is out of stock.
            return variantStock == null || variantStock <= 0;
        }
        if (variantStock != null && variantStock <= 0) {
            return true;
        }
        return false;
    }

    public boolean isUnsaleable() {
        if (Boolean.FALSE.equals(saleable)) {
            return true;
        }
        return Boolean.FALSE.equals(canAddToCart);
    }

    /**
     * Explicit buyer-safe saleability state. Unknown (the field was not present in the
     * documented source) is never conflated with confirmed saleable/purchasable.
     */
    public String saleabilityStatus() {
        if (Boolean.TRUE.equals(saleable)) {
            return "confirmed_saleable";
        }
        if (Boolean.FALSE.equals(saleable)) {
            return "confirmed_unsaleable";
        }
        return "unknown";
    }

    public boolean hasPrice() {
        return price != null && price > 0;
    }

    /**
     * Merges detail fields into a compact list/search record without losing its URL/photo.
     * Non-null detail fields enrich the existing values; null detail fields never erase known values,
     * except saleability: {@code is_saleable} is detail-authoritative, so a detail response without
     * it leaves the merged value unknown rather than inheriting a non-authoritative list value.
     * When detail variants are present (even empty), both variants and variantStock are replaced
     * so an aggregate from the list record cannot outlive a detail variant list.
     */
    public Product mergeDetail(Product d) {
        return new Product(
                id,
                d.title != null && !d.title.isBlank() ? d.title : title,
                d.price != null ? d.price : price,
                d.primaryPrice != null ? d.primaryPrice : primaryPrice,
                d.discount != null ? d.discount : discount,
                d.rating != null ? d.rating : rating,
                d.reviewCount != null ? d.reviewCount : reviewCount,
                d.inventory != null ? d.inventory : inventory,
                d.variants != null ? d.variantStock
                        : d.variantStock != null ? d.variantStock : variantStock,
                d.canAddToCart != null ? d.canAddToCart : canAddToCart,
                d.saleable,
                d.showable != null ? d.showable : showable,
                d.available != null ? d.available : available,
                d.published != null ? d.published : published,
                d.hasVariation != null ? d.hasVariation : hasVariation,
                d.hasSelectableVariation != null ? d.hasSelectableVariation : hasSelectableVariation,
                d.imageUrl != null ? d.imageUrl : imageUrl,
                d.productUrl != null ? d.productUrl : productUrl,
                d.vendorName != null && !d.vendorName.isBlank() ? d.vendorName : vendorName,
                d.vendorId != null ? d.vendorId : vendorId,
                d.categoryTitle != null && !d.categoryTitle.isBlank() ? d.categoryTitle : categoryTitle,
                d.preparationDays != null ? d.preparationDays : preparationDays,
                d.freeShipping != null ? d.freeShipping : freeShipping,
                d.shippingIllegalIran != null ? d.shippingIllegalIran : shippingIllegalIran,
                d.shippingIllegalSameCity != null ? d.shippingIllegalSameCity : shippingIllegalSameCity,
                d.summary != null ? d.summary : summary,
                d.description != null ? d.description : description,
                d.variants != null ? d.variants : variants,
                d.attributes != null ? d.attributes : attributes,
                d.attributeGroups != null ? d.attributeGroups : attributeGroups,
                d.variants != null ? d.variantsDetailConfirmed : variantsDetailConfirmed,
                d.attributes != null ? d.attributesDetailConfirmed : attributesDetailConfirmed,
                d.attributeGroups != null ? d.attributeGroupsDetailConfirmed : attributeGroupsDetailConfirmed,
                d.summary != null ? d.summaryDetailConfirmed : summaryDetailConfirmed,
                d.description != null ? d.descriptionDetailConfirmed : descriptionDetailConfirmed,
                d.inventory != null ? d.inventoryDetailConfirmed : inventoryDetailConfirmed,
                d.variants != null
                        ? (d.variantStock != null && d.variantStockDetailConfirmed)
                        : d.variantStock != null ? d.variantStockDetailConfirmed
                        : variantStockDetailConfirmed,
                d.canAddToCart != null ? d.canAddToCartDetailConfirmed : canAddToCartDetailConfirmed,
                d.showable != null ? d.showableDetailConfirmed : showableDetailConfirmed,
                d.available != null ? d.availableDetailConfirmed : availableDetailConfirmed,
                d.published != null ? d.publishedDetailConfirmed : publishedDetailConfirmed,
                true
        );
    }

    /**
     * Returns a copy carrying an authoritative resolved product URL only when this product has no
     * valid URL yet. Missing/invalid candidates and products with an existing valid URL are
     * returned unchanged. Every other field and detail-provenance flag is preserved exactly.
     */
    public Product withResolvedProductUrl(String resolvedUrl) {
        String validated = ProductUrl.validateOrNull(resolvedUrl);
        if (validated == null || productUrl != null) {
            return this;
        }
        return new Product(
                id,
                title,
                price,
                primaryPrice,
                discount,
                rating,
                reviewCount,
                inventory,
                variantStock,
                canAddToCart,
                saleable,
                showable,
                available,
                published,
                hasVariation,
                hasSelectableVariation,
                imageUrl,
                validated,
                vendorName,
                vendorId,
                categoryTitle,
                preparationDays,
                freeShipping,
                shippingIllegalIran,
                shippingIllegalSameCity,
                summary,
                description,
                variants,
                attributes,
                attributeGroups,
                variantsDetailConfirmed,
                attributesDetailConfirmed,
                attributeGroupsDetailConfirmed,
                summaryDetailConfirmed,
                descriptionDetailConfirmed,
                inventoryDetailConfirmed,
                variantStockDetailConfirmed,
                canAddToCartDetailConfirmed,
                showableDetailConfirmed,
                availableDetailConfirmed,
                publishedDetailConfirmed,
                detailLoaded
        );
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private long id;
        private String title = "";
        private Long price;
        private Long primaryPrice;
        private JsonNode discount;
        private Double rating;
        private Integer reviewCount;
        private Integer inventory;
        private Integer variantStock;
        private Boolean canAddToCart;
        private Boolean saleable;
        private Boolean showable;
        private Boolean available;
        private Boolean published;
        private Boolean hasVariation;
        private Boolean hasSelectableVariation;
        private String imageUrl;
        private String productUrl;
        private String vendorName;
        private Long vendorId;
        private String categoryTitle;
        private Integer preparationDays;
        private Boolean freeShipping;
        private Boolean shippingIllegalIran;
        private Boolean shippingIllegalSameCity;
        private String summary;
        private String description;
        private List<ProductVariant> variants;
        private List<ProductAttribute> attributes;
        private List<ProductAttributeGroup> attributeGroups;
        private Boolean variantsDetailConfirmed;
        private Boolean attributesDetailConfirmed;
        private Boolean attributeGroupsDetailConfirmed;
        private Boolean summaryDetailConfirmed;
        private Boolean descriptionDetailConfirmed;
        private Boolean inventoryDetailConfirmed;
        private Boolean variantStockDetailConfirmed;
        private Boolean canAddToCartDetailConfirmed;
        private Boolean showableDetailConfirmed;
        private Boolean availableDetailConfirmed;
        private Boolean publishedDetailConfirmed;
        private boolean detailLoaded;

        public Builder id(long v) { this.id = v; return this; }
        public Builder title(String v) { this.title = v == null ? "" : v; return this; }
        public Builder price(Long v) { this.price = v; return this; }
        public Builder primaryPrice(Long v) { this.primaryPrice = v; return this; }
        public Builder discount(JsonNode v) { this.discount = v; return this; }
        public Builder rating(Double v) { this.rating = v; return this; }
        public Builder reviewCount(Integer v) { this.reviewCount = v; return this; }
        public Builder inventory(Integer v) { this.inventory = v; return this; }
        public Builder variantStock(Integer v) { this.variantStock = v; return this; }
        public Builder canAddToCart(Boolean v) { this.canAddToCart = v; return this; }
        public Builder saleable(Boolean v) { this.saleable = v; return this; }
        public Builder showable(Boolean v) { this.showable = v; return this; }
        public Builder available(Boolean v) { this.available = v; return this; }
        public Builder published(Boolean v) { this.published = v; return this; }
        public Builder hasVariation(Boolean v) { this.hasVariation = v; return this; }
        public Builder hasSelectableVariation(Boolean v) { this.hasSelectableVariation = v; return this; }
        public Builder imageUrl(String v) { this.imageUrl = v; return this; }
        public Builder productUrl(String v) { this.productUrl = v; return this; }
        public Builder vendorName(String v) { this.vendorName = v; return this; }
        public Builder vendorId(Long v) { this.vendorId = v; return this; }
        public Builder categoryTitle(String v) { this.categoryTitle = v; return this; }
        public Builder preparationDays(Integer v) { this.preparationDays = v; return this; }
        public Builder freeShipping(Boolean v) { this.freeShipping = v; return this; }
        public Builder shippingIllegalIran(Boolean v) { this.shippingIllegalIran = v; return this; }
        public Builder shippingIllegalSameCity(Boolean v) { this.shippingIllegalSameCity = v; return this; }
        public Builder summary(String v) { this.summary = v; return this; }
        public Builder description(String v) { this.description = v; return this; }
        public Builder variants(List<ProductVariant> v) { this.variants = v; return this; }
        public Builder attributes(List<ProductAttribute> v) { this.attributes = v; return this; }
        public Builder attributeGroups(List<ProductAttributeGroup> v) { this.attributeGroups = v; return this; }
        public Builder variantsDetailConfirmed(boolean v) { this.variantsDetailConfirmed = v; return this; }
        public Builder attributesDetailConfirmed(boolean v) { this.attributesDetailConfirmed = v; return this; }
        public Builder attributeGroupsDetailConfirmed(boolean v) { this.attributeGroupsDetailConfirmed = v; return this; }
        public Builder summaryDetailConfirmed(boolean v) { this.summaryDetailConfirmed = v; return this; }
        public Builder descriptionDetailConfirmed(boolean v) { this.descriptionDetailConfirmed = v; return this; }
        public Builder inventoryDetailConfirmed(boolean v) { this.inventoryDetailConfirmed = v; return this; }
        public Builder variantStockDetailConfirmed(boolean v) { this.variantStockDetailConfirmed = v; return this; }
        public Builder canAddToCartDetailConfirmed(boolean v) { this.canAddToCartDetailConfirmed = v; return this; }
        public Builder showableDetailConfirmed(boolean v) { this.showableDetailConfirmed = v; return this; }
        public Builder availableDetailConfirmed(boolean v) { this.availableDetailConfirmed = v; return this; }
        public Builder publishedDetailConfirmed(boolean v) { this.publishedDetailConfirmed = v; return this; }
        public Builder detailLoaded(boolean v) { this.detailLoaded = v; return this; }

        public Product build() {
            boolean variantsConfirmed = variantsDetailConfirmed != null
                    ? variantsDetailConfirmed : detailLoaded && variants != null;
            boolean attributesConfirmed = attributesDetailConfirmed != null
                    ? attributesDetailConfirmed : detailLoaded && attributes != null;
            boolean groupsConfirmed = attributeGroupsDetailConfirmed != null
                    ? attributeGroupsDetailConfirmed : detailLoaded && attributeGroups != null;
            boolean summaryConfirmed = summaryDetailConfirmed != null
                    ? summaryDetailConfirmed : detailLoaded && summary != null;
            boolean descriptionConfirmed = descriptionDetailConfirmed != null
                    ? descriptionDetailConfirmed : detailLoaded && description != null;
            boolean inventoryConfirmed = inventoryDetailConfirmed != null
                    ? inventoryDetailConfirmed : detailLoaded && inventory != null;
            boolean variantStockConfirmed = variantStockDetailConfirmed != null
                    ? variantStockDetailConfirmed : detailLoaded && variantStock != null;
            boolean canAddToCartConfirmed = canAddToCartDetailConfirmed != null
                    ? canAddToCartDetailConfirmed : detailLoaded && canAddToCart != null;
            boolean showableConfirmed = showableDetailConfirmed != null
                    ? showableDetailConfirmed : detailLoaded && showable != null;
            boolean availableConfirmed = availableDetailConfirmed != null
                    ? availableDetailConfirmed : detailLoaded && available != null;
            boolean publishedConfirmed = publishedDetailConfirmed != null
                    ? publishedDetailConfirmed : detailLoaded && published != null;
            return new Product(id, title, price, primaryPrice, discount, rating, reviewCount,
                    inventory, variantStock, canAddToCart, saleable, showable, available,
                    published, hasVariation, hasSelectableVariation, imageUrl, productUrl,
                    vendorName, vendorId, categoryTitle, preparationDays, freeShipping,
                    shippingIllegalIran, shippingIllegalSameCity, summary, description,
                    variants, attributes, attributeGroups,
                    variantsConfirmed, attributesConfirmed, groupsConfirmed,
                    summaryConfirmed, descriptionConfirmed,
                    inventoryConfirmed, variantStockConfirmed, canAddToCartConfirmed,
                    showableConfirmed, availableConfirmed, publishedConfirmed,
                    detailLoaded);
        }
    }
}
