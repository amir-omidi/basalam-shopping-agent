package com.basalam.model;

/**
 * Trimmed product record used by the agent. Product text is seller-provided data.
 */
public record Product(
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
    public boolean isOutOfStock() {
        if (inventory != null && inventory <= 0) {
            return true;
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

    public boolean hasPrice() {
        return price != null && price > 0;
    }

    /**
     * Merges detail fields into a compact list/search record without losing its URL/photo.
     */
    public Product mergeDetail(Product d) {
        return new Product(
                id,
                d.title != null && !d.title.isBlank() ? d.title : title,
                d.price != null ? d.price : price,
                d.rating != null ? d.rating : rating,
                d.reviewCount != null ? d.reviewCount : reviewCount,
                d.inventory != null ? d.inventory : inventory,
                d.variantStock != null ? d.variantStock : variantStock,
                d.canAddToCart != null ? d.canAddToCart : canAddToCart,
                d.saleable != null ? d.saleable : saleable,
                d.imageUrl != null ? d.imageUrl : imageUrl,
                d.productUrl != null ? d.productUrl : productUrl,
                d.vendorName != null ? d.vendorName : vendorName,
                d.vendorId != null ? d.vendorId : vendorId,
                d.categoryTitle != null ? d.categoryTitle : categoryTitle,
                d.preparationDays != null ? d.preparationDays : preparationDays,
                d.freeShipping != null ? d.freeShipping : freeShipping,
                d.shippingIllegalIran != null ? d.shippingIllegalIran : shippingIllegalIran,
                d.shippingIllegalSameCity != null ? d.shippingIllegalSameCity : shippingIllegalSameCity,
                d.summary != null ? d.summary : summary,
                true
        );
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private long id;
        private String title = "";
        private Long price;
        private Double rating;
        private Integer reviewCount;
        private Integer inventory;
        private Integer variantStock;
        private Boolean canAddToCart;
        private Boolean saleable;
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
        private boolean detailLoaded;

        public Builder id(long v) { this.id = v; return this; }
        public Builder title(String v) { this.title = v == null ? "" : v; return this; }
        public Builder price(Long v) { this.price = v; return this; }
        public Builder rating(Double v) { this.rating = v; return this; }
        public Builder reviewCount(Integer v) { this.reviewCount = v; return this; }
        public Builder inventory(Integer v) { this.inventory = v; return this; }
        public Builder variantStock(Integer v) { this.variantStock = v; return this; }
        public Builder canAddToCart(Boolean v) { this.canAddToCart = v; return this; }
        public Builder saleable(Boolean v) { this.saleable = v; return this; }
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
        public Builder detailLoaded(boolean v) { this.detailLoaded = v; return this; }

        public Product build() {
            return new Product(id, title, price, rating, reviewCount, inventory, variantStock,
                    canAddToCart, saleable, imageUrl, productUrl, vendorName, vendorId,
                    categoryTitle, preparationDays, freeShipping, shippingIllegalIran,
                    shippingIllegalSameCity, summary, detailLoaded);
        }
    }
}
