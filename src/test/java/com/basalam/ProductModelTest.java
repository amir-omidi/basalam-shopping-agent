package com.basalam;

import com.basalam.model.Product;
import com.basalam.model.ProductAttribute;
import com.basalam.model.ProductAttributeGroup;
import com.basalam.model.ProductVariant;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProductModelTest {
    @Test
    void mergeDetailEnrichesExistingProductWithNonNullDetailValues() {
        List<ProductVariant> searchVariants = List.of(new ProductVariant(
                10L, 5, 100_000L, null, "LIST-SKU", null, List.of()));
        List<ProductVariant> detailVariants = List.of(new ProductVariant(
                11L, 4, 90_000L, null, "DETAIL-SKU", null, List.of()));

        Product existing = Product.builder()
                .id(1L)
                .title("List title")
                .price(100_000L)
                .primaryPrice(120_000L)
                .discount(Json.parse("{\"amount\":1000}"))
                .rating(4.0)
                .reviewCount(2)
                .inventory(5)
                .variantStock(5)
                .canAddToCart(true)
                .saleable(true)
                .showable(true)
                .available(true)
                .published(true)
                .hasVariation(true)
                .hasSelectableVariation(false)
                .imageUrl("https://example.test/list.jpg")
                .productUrl("https://basalam.com/p/1")
                .vendorName("List Vendor")
                .vendorId(10L)
                .categoryTitle("List Category")
                .preparationDays(2)
                .freeShipping(false)
                .shippingIllegalIran(false)
                .shippingIllegalSameCity(false)
                .summary("list summary")
                .description("list description")
                .variants(searchVariants)
                .detailLoaded(false)
                .build();

        Product detail = Product.builder()
                .id(1L)
                .title("Detail title")
                .price(90_000L)
                .primaryPrice(110_000L)
                .discount(Json.parse("{\"amount\":2000}"))
                .rating(4.8)
                .reviewCount(3)
                .inventory(4)
                .variantStock(4)
                .canAddToCart(false)
                .saleable(false)
                .showable(false)
                .available(false)
                .hasSelectableVariation(true)
                .summary("detail summary")
                .description("detail description")
                .variants(detailVariants)
                .detailLoaded(true)
                .build();

        Product merged = existing.mergeDetail(detail);

        assertEquals(1L, merged.id());
        assertEquals("Detail title", merged.title());
        assertEquals(90_000L, merged.price());
        assertEquals(110_000L, merged.primaryPrice());
        assertNotNull(merged.discount());
        assertEquals(2000L, merged.discount().get("amount").asLong());
        assertEquals(4.8, merged.rating());
        assertEquals(3, merged.reviewCount());
        assertEquals(4, merged.inventory());
        assertEquals(4, merged.variantStock());
        assertEquals(Boolean.FALSE, merged.canAddToCart());
        assertEquals(Boolean.FALSE, merged.saleable());
        assertEquals(Boolean.FALSE, merged.showable());
        assertEquals(Boolean.FALSE, merged.available());
        assertEquals(Boolean.TRUE, merged.published());
        assertEquals(Boolean.TRUE, merged.hasVariation());
        assertEquals(Boolean.TRUE, merged.hasSelectableVariation());
        assertEquals("https://example.test/list.jpg", merged.imageUrl());
        assertEquals("https://basalam.com/p/1", merged.productUrl());
        assertEquals("List Vendor", merged.vendorName());
        assertEquals(10L, merged.vendorId());
        assertEquals("List Category", merged.categoryTitle());
        assertEquals(2, merged.preparationDays());
        assertEquals(Boolean.FALSE, merged.freeShipping());
        assertEquals(Boolean.FALSE, merged.shippingIllegalIran());
        assertEquals(Boolean.FALSE, merged.shippingIllegalSameCity());
        assertEquals("detail summary", merged.summary());
        assertEquals("detail description", merged.description());
        assertEquals(detailVariants, merged.variants());
        assertTrue(merged.detailLoaded());
    }

    @Test
    void mergeDetailNullFieldsPreserveExistingValuesExceptDetailAuthoritativeSaleability() {
        List<ProductVariant> variants = List.of(new ProductVariant(
                10L, 5, 100_000L, 110_000L, "LIST-SKU",
                Json.parse("{\"amount\":1000}"), List.of()));
        JsonNode discount = Json.parse("{\"amount\":1000}");

        Product existing = Product.builder()
                .id(1L)
                .title("Existing title")
                .price(100_000L)
                .primaryPrice(120_000L)
                .discount(discount)
                .rating(4.0)
                .reviewCount(2)
                .inventory(5)
                .variantStock(5)
                .canAddToCart(true)
                .saleable(true)
                .showable(true)
                .available(true)
                .published(true)
                .hasVariation(true)
                .hasSelectableVariation(true)
                .imageUrl("https://example.test/list.jpg")
                .productUrl("https://basalam.com/p/1")
                .vendorName("List Vendor")
                .vendorId(10L)
                .categoryTitle("List Category")
                .preparationDays(2)
                .freeShipping(true)
                .shippingIllegalIran(true)
                .shippingIllegalSameCity(true)
                .summary("existing summary")
                .description("existing description")
                .variants(variants)
                .detailLoaded(false)
                .build();

        Product detailWithNulls = Product.builder()
                .id(1L)
                .title("")
                .detailLoaded(true)
                .build();

        Product merged = existing.mergeDetail(detailWithNulls);

        assertEquals(existing.id(), merged.id());
        assertEquals("Existing title", merged.title());
        assertEquals(100_000L, merged.price());
        assertEquals(120_000L, merged.primaryPrice());
        assertEquals(discount, merged.discount());
        assertEquals(4.0, merged.rating());
        assertEquals(2, merged.reviewCount());
        assertEquals(5, merged.inventory());
        assertEquals(5, merged.variantStock());
        assertEquals(Boolean.TRUE, merged.canAddToCart());
        assertNull(merged.saleable(), "detail without is_saleable leaves saleability unknown");
        assertEquals("unknown", merged.saleabilityStatus());
        assertEquals(Boolean.TRUE, merged.showable());
        assertEquals(Boolean.TRUE, merged.available());
        assertEquals(Boolean.TRUE, merged.published());
        assertEquals(Boolean.TRUE, merged.hasVariation());
        assertEquals(Boolean.TRUE, merged.hasSelectableVariation());
        assertEquals("https://example.test/list.jpg", merged.imageUrl());
        assertEquals("https://basalam.com/p/1", merged.productUrl());
        assertEquals("List Vendor", merged.vendorName());
        assertEquals(10L, merged.vendorId());
        assertEquals("List Category", merged.categoryTitle());
        assertEquals(2, merged.preparationDays());
        assertEquals(Boolean.TRUE, merged.freeShipping());
        assertEquals(Boolean.TRUE, merged.shippingIllegalIran());
        assertEquals(Boolean.TRUE, merged.shippingIllegalSameCity());
        assertEquals("existing summary", merged.summary());
        assertEquals("existing description", merged.description());
        assertEquals(variants, merged.variants());
        assertTrue(merged.detailLoaded());
    }

    @Test
    void mergeDetailReplacesVariantsAndStockWhenDetailVariantsArePresent() {
        List<ProductVariant> listVariants = List.of(new ProductVariant(
                10L, 5, 100_000L, null, "LIST-SKU", null, List.of()));

        Product existing = Product.builder()
                .id(1L)
                .title("List title")
                .price(100_000L)
                .inventory(5)
                .variantStock(5)
                .variants(listVariants)
                .detailLoaded(false)
                .build();

        Product emptyDetail = Product.builder()
                .id(1L)
                .title("Detail title")
                .variants(List.of())
                .detailLoaded(true)
                .build();
        Product mergedEmpty = existing.mergeDetail(emptyDetail);
        assertTrue(mergedEmpty.variants().isEmpty());
        assertNull(mergedEmpty.variantStock(),
                "explicit empty detail variants must clear stale list variantStock");

        List<ProductVariant> partialDetailVariants = List.of(
                new ProductVariant(11L, 3, 90_000L, null, "DETAIL-SKU", null, List.of()),
                new ProductVariant(12L, null, 80_000L, null, "PARTIAL-SKU", null, List.of()));
        Product partialDetail = Product.builder()
                .id(1L)
                .title("Detail title")
                .variants(partialDetailVariants)
                .variantStock(null)
                .detailLoaded(true)
                .build();
        Product mergedPartial = existing.mergeDetail(partialDetail);
        assertEquals(partialDetailVariants, mergedPartial.variants());
        assertNull(mergedPartial.variantStock(),
                "detail variants with incomplete stock must clear stale list variantStock");
    }

    @Test
    void mergeDetailPreservesVariantsAndStockWhenDetailVariantsAreNull() {
        List<ProductVariant> listVariants = List.of(new ProductVariant(
                10L, 5, 100_000L, null, "LIST-SKU", null, List.of()));
        Product existing = Product.builder()
                .id(1L)
                .title("List title")
                .price(100_000L)
                .inventory(5)
                .variantStock(5)
                .variants(listVariants)
                .detailLoaded(false)
                .build();
        Product detailWithNullVariants = Product.builder()
                .id(1L)
                .title("Detail title")
                .variants(null)
                .variantStock(null)
                .detailLoaded(true)
                .build();

        Product merged = existing.mergeDetail(detailWithNullVariants);
        assertEquals(listVariants, merged.variants());
        assertEquals(5, merged.variantStock());
    }

    @Test
    void mergeDetailBlankVendorAndCategoryDoNotEraseExistingValues() {
        Product existing = Product.builder()
                .id(1L)
                .title("List title")
                .vendorName("List Vendor")
                .categoryTitle("List Category")
                .build();
        Product detailWithBlankText = Product.builder()
                .id(1L)
                .title("Detail title")
                .vendorName("   ")
                .categoryTitle("")
                .detailLoaded(true)
                .build();

        Product merged = existing.mergeDetail(detailWithBlankText);
        assertEquals("List Vendor", merged.vendorName());
        assertEquals("List Category", merged.categoryTitle());
    }

    @Test
    void saleabilityStatusDistinguishesUnknownFromConfirmed() {
        assertEquals("unknown", Product.builder().id(1).build().saleabilityStatus());
        assertEquals("confirmed_saleable", Product.builder().id(1).saleable(true).build().saleabilityStatus());
        assertEquals("confirmed_unsaleable", Product.builder().id(1).saleable(false).build().saleabilityStatus());
    }

    @Test
    void detailVariantStockCanProveAvailabilityWhenAggregateInventoryIsZero() {
        assertFalse(Product.builder().id(1).inventory(0).variantStock(3).build().isOutOfStock());
        assertTrue(Product.builder().id(1).inventory(0).variantStock(0).build().isOutOfStock());
        assertTrue(Product.builder().id(1).inventory(0).build().isOutOfStock());
    }

    @Test
    void existingHelperMethodsKeepTheirMeaning() {
        assertFalse(Product.builder().id(1).inventory(1).variantStock(1).build().isOutOfStock());
        assertFalse(Product.builder().id(1).build().isOutOfStock(), "missing stock is unknown, not out of stock");
        assertTrue(Product.builder().id(1).inventory(0).build().isOutOfStock());
        assertTrue(Product.builder().id(1).variantStock(0).build().isOutOfStock());
        assertTrue(Product.builder().id(1).inventory(null).variantStock(0).build().isOutOfStock());

        assertTrue(Product.builder().id(1).saleable(false).build().isUnsaleable());
        assertTrue(Product.builder().id(1).canAddToCart(false).build().isUnsaleable());
        assertFalse(Product.builder().id(1).saleable(true).canAddToCart(true).build().isUnsaleable());
        assertFalse(Product.builder().id(1).build().isUnsaleable());
        // New documented availability flags do not silently change isUnsaleable().
        assertFalse(Product.builder().id(1)
                .showable(false).available(false).published(false)
                .build().isUnsaleable());

        assertFalse(Product.builder().id(1).price(null).build().hasPrice());
        assertFalse(Product.builder().id(1).price(0L).build().hasPrice());
        assertFalse(Product.builder().id(1).price(-1L).build().hasPrice());
        assertTrue(Product.builder().id(1).price(1L).build().hasPrice());
    }

    @Test
    void backwardCompatibleConstructorAndBuilderDefaultsArePreserved() {
        Product fromOldConstructor = new Product(
                1L, "Old title", 1000L, 4.2, 3, 2, 1, true, true,
                "https://example.test/p.jpg", "https://basalam.com/p/1",
                "Vendor", 7L, "Category", 2, false, true, false, "Summary", false);

        assertEquals(1L, fromOldConstructor.id());
        assertEquals("Old title", fromOldConstructor.title());
        assertEquals(1000L, fromOldConstructor.price());
        assertEquals(4.2, fromOldConstructor.rating());
        assertEquals(3, fromOldConstructor.reviewCount());
        assertEquals(2, fromOldConstructor.inventory());
        assertEquals(1, fromOldConstructor.variantStock());
        assertEquals(Boolean.TRUE, fromOldConstructor.canAddToCart());
        assertEquals(Boolean.TRUE, fromOldConstructor.saleable());
        assertEquals("https://example.test/p.jpg", fromOldConstructor.imageUrl());
        assertEquals("https://basalam.com/p/1", fromOldConstructor.productUrl());
        assertEquals("Vendor", fromOldConstructor.vendorName());
        assertEquals(7L, fromOldConstructor.vendorId());
        assertEquals("Category", fromOldConstructor.categoryTitle());
        assertEquals(2, fromOldConstructor.preparationDays());
        assertEquals(Boolean.FALSE, fromOldConstructor.freeShipping());
        assertEquals(Boolean.TRUE, fromOldConstructor.shippingIllegalIran());
        assertEquals(Boolean.FALSE, fromOldConstructor.shippingIllegalSameCity());
        assertEquals("Summary", fromOldConstructor.summary());
        assertFalse(fromOldConstructor.detailLoaded());
        assertNull(fromOldConstructor.primaryPrice());
        assertNull(fromOldConstructor.discount());
        assertNull(fromOldConstructor.showable());
        assertNull(fromOldConstructor.available());
        assertNull(fromOldConstructor.published());
        assertNull(fromOldConstructor.hasVariation());
        assertNull(fromOldConstructor.hasSelectableVariation());
        assertNull(fromOldConstructor.description());
        assertNull(fromOldConstructor.variants());
        assertNull(fromOldConstructor.attributes());
        assertNull(fromOldConstructor.attributeGroups());

        Product minimal = Product.builder().id(2L).build();
        assertEquals(2L, minimal.id());
        assertEquals("", minimal.title());
        assertNull(minimal.price());
        assertNull(minimal.primaryPrice());
        assertNull(minimal.discount());
        assertNull(minimal.rating());
        assertNull(minimal.reviewCount());
        assertNull(minimal.inventory());
        assertNull(minimal.variantStock());
        assertNull(minimal.canAddToCart());
        assertNull(minimal.saleable());
        assertNull(minimal.showable());
        assertNull(minimal.available());
        assertNull(minimal.published());
        assertNull(minimal.hasVariation());
        assertNull(minimal.hasSelectableVariation());
        assertNull(minimal.imageUrl());
        assertNull(minimal.productUrl());
        assertNull(minimal.vendorName());
        assertNull(minimal.vendorId());
        assertNull(minimal.categoryTitle());
        assertNull(minimal.preparationDays());
        assertNull(minimal.freeShipping());
        assertNull(minimal.shippingIllegalIran());
        assertNull(minimal.shippingIllegalSameCity());
        assertNull(minimal.summary());
        assertNull(minimal.description());
        assertNull(minimal.variants());
        assertNull(minimal.attributes());
        assertNull(minimal.attributeGroups());
        assertFalse(minimal.detailLoaded());
    }

    @Test
    void mergeDetailPreservesOrReplacesDocumentedAttributesAndGroups() {
        List<ProductAttribute> listAttributes = List.of(new ProductAttribute("list-key", "list-value"));
        List<ProductAttributeGroup> listGroups = List.of(
                new ProductAttributeGroup("list-group", List.of(new ProductAttribute("k", "v"))));
        Product existing = Product.builder()
                .id(1L)
                .title("List")
                .attributes(listAttributes)
                .attributeGroups(listGroups)
                .build();

        Product mergedWithoutDetailAttributes = existing.mergeDetail(Product.builder()
                .id(1L)
                .title("Detail")
                .saleable(true)
                .detailLoaded(true)
                .build());
        assertEquals(listAttributes, mergedWithoutDetailAttributes.attributes());
        assertEquals(listGroups, mergedWithoutDetailAttributes.attributeGroups());

        List<ProductAttribute> detailAttributes = List.of(new ProductAttribute("detail-key", "detail-value"));
        List<ProductAttributeGroup> detailGroups = List.of(
                new ProductAttributeGroup("detail-group", List.of(new ProductAttribute("dk", "dv"))));
        Product mergedWithDetailAttributes = existing.mergeDetail(Product.builder()
                .id(1L)
                .title("Detail")
                .saleable(true)
                .attributes(detailAttributes)
                .attributeGroups(detailGroups)
                .detailLoaded(true)
                .build());
        assertEquals(detailAttributes, mergedWithDetailAttributes.attributes());
        assertEquals(detailGroups, mergedWithDetailAttributes.attributeGroups());
        assertTrue(mergedWithDetailAttributes.detailLoaded());

        Product mergedWithEmptyDetailAttributes = existing.mergeDetail(Product.builder()
                .id(1L)
                .title("Detail")
                .saleable(true)
                .attributes(List.of())
                .attributeGroups(List.of())
                .detailLoaded(true)
                .build());
        assertTrue(mergedWithEmptyDetailAttributes.attributes().isEmpty());
        assertTrue(mergedWithEmptyDetailAttributes.attributeGroups().isEmpty());
    }

    @Test
    void mergeDetailTracksDetailProvenanceAndNeverUpgradesListOnlyFields() {
        Product list = Product.builder().id(1L).title("List")
                .summary("list summary").description("list description")
                .inventory(5).variantStock(2).canAddToCart(true)
                .showable(true).available(true).published(true)
                .variants(List.of(new ProductVariant(10L, 2, 1000L, null, "LIST", null, List.of())))
                .attributes(List.of(new ProductAttribute("جنس", "لیست")))
                .attributeGroups(List.of(new ProductAttributeGroup("گروه", List.of(new ProductAttribute("k", "v")))))
                .detailLoaded(false).build();
        assertFalse(list.variantsDetailConfirmed());
        assertFalse(list.attributesDetailConfirmed());
        assertFalse(list.attributeGroupsDetailConfirmed());
        assertFalse(list.summaryDetailConfirmed());
        assertFalse(list.descriptionDetailConfirmed());
        assertFalse(list.inventoryDetailConfirmed());
        assertFalse(list.variantStockDetailConfirmed());
        assertFalse(list.canAddToCartDetailConfirmed());
        assertFalse(list.showableDetailConfirmed());
        assertFalse(list.availableDetailConfirmed());
        assertFalse(list.publishedDetailConfirmed());

        Product mergedWithoutFields = list.mergeDetail(Product.builder()
                .id(1L).title("Detail").saleable(true).detailLoaded(true).build());
        assertEquals(list.variants(), mergedWithoutFields.variants());
        assertEquals(list.attributes(), mergedWithoutFields.attributes());
        assertEquals(list.attributeGroups(), mergedWithoutFields.attributeGroups());
        assertEquals("list summary", mergedWithoutFields.summary());
        assertEquals("list description", mergedWithoutFields.description());
        assertEquals(5, mergedWithoutFields.inventory());
        assertEquals(2, mergedWithoutFields.variantStock());
        assertEquals(Boolean.TRUE, mergedWithoutFields.canAddToCart());
        assertEquals(Boolean.TRUE, mergedWithoutFields.showable());
        assertEquals(Boolean.TRUE, mergedWithoutFields.available());
        assertEquals(Boolean.TRUE, mergedWithoutFields.published());
        assertFalse(mergedWithoutFields.variantsDetailConfirmed());
        assertFalse(mergedWithoutFields.attributesDetailConfirmed());
        assertFalse(mergedWithoutFields.attributeGroupsDetailConfirmed());
        assertFalse(mergedWithoutFields.summaryDetailConfirmed());
        assertFalse(mergedWithoutFields.descriptionDetailConfirmed());
        assertFalse(mergedWithoutFields.inventoryDetailConfirmed());
        assertFalse(mergedWithoutFields.variantStockDetailConfirmed());
        assertFalse(mergedWithoutFields.canAddToCartDetailConfirmed());
        assertFalse(mergedWithoutFields.showableDetailConfirmed());
        assertFalse(mergedWithoutFields.availableDetailConfirmed());
        assertFalse(mergedWithoutFields.publishedDetailConfirmed());

        Product detail = Product.builder().id(1L).title("Detail")
                .summary("detail summary").description("detail description")
                .inventory(4).variantStock(3).canAddToCart(false)
                .showable(false).available(false).published(true)
                .variants(List.of(new ProductVariant(20L, 3, 2000L, null, "DETAIL", null, List.of())))
                .attributes(List.of(new ProductAttribute("جنس", "پنبه")))
                .attributeGroups(List.of(new ProductAttributeGroup("گروه", List.of(new ProductAttribute("k2", "v2")))))
                .saleable(true).detailLoaded(true).build();
        Product mergedDetail = list.mergeDetail(detail);
        assertTrue(mergedDetail.variantsDetailConfirmed());
        assertTrue(mergedDetail.attributesDetailConfirmed());
        assertTrue(mergedDetail.attributeGroupsDetailConfirmed());
        assertTrue(mergedDetail.summaryDetailConfirmed());
        assertTrue(mergedDetail.descriptionDetailConfirmed());
        assertTrue(mergedDetail.inventoryDetailConfirmed());
        assertTrue(mergedDetail.variantStockDetailConfirmed());
        assertTrue(mergedDetail.canAddToCartDetailConfirmed());
        assertTrue(mergedDetail.showableDetailConfirmed());
        assertTrue(mergedDetail.availableDetailConfirmed());
        assertTrue(mergedDetail.publishedDetailConfirmed());
        assertEquals("detail summary", mergedDetail.summary());
        assertEquals("detail description", mergedDetail.description());
        assertEquals(4, mergedDetail.inventory());
        assertEquals(3, mergedDetail.variantStock());
        assertEquals(20L, mergedDetail.variants().get(0).id());
    }

    @Test
    void mergeDetailSaleabilityIsDetailAuthoritative() {
        Product list = Product.builder().id(1L).title("List").saleable(true).detailLoaded(false).build();

        Product detailNull = Product.builder().id(1L).title("Detail").detailLoaded(true).build();
        Product mergedNull = list.mergeDetail(detailNull);
        assertNull(mergedNull.saleable());
        assertEquals("unknown", mergedNull.saleabilityStatus());

        Product detailTrue = Product.builder().id(1L).title("Detail").saleable(true).detailLoaded(true).build();
        assertEquals(Boolean.TRUE, list.mergeDetail(detailTrue).saleable());

        Product detailFalse = Product.builder().id(1L).title("Detail").saleable(false).detailLoaded(true).build();
        assertEquals(Boolean.FALSE, list.mergeDetail(detailFalse).saleable());

        Product listFalse = Product.builder().id(1L).title("List").saleable(false).detailLoaded(false).build();
        assertNull(listFalse.mergeDetail(detailNull).saleable());
    }

    @Test
    void productCollectionsAreDefensivelyCopiedAndUnmodifiable() {
        List<ProductVariant.PropertyValue> properties = new ArrayList<>();
        properties.add(new ProductVariant.PropertyValue(
                new ProductVariant.Property(1L, "Color"),
                new ProductVariant.Value(2L, "Red", "red")));
        ProductVariant variant = new ProductVariant(10L, 1, 1000L, null, "SKU", null, properties);
        properties.clear();
        assertEquals(1, variant.properties().size());
        assertThrows(UnsupportedOperationException.class, () -> variant.properties().clear());

        List<ProductVariant> variants = new ArrayList<>();
        variants.add(variant);
        List<ProductAttribute> attributes = new ArrayList<>();
        attributes.add(new ProductAttribute("key", "value", "unit"));
        List<ProductAttributeGroup> groups = new ArrayList<>();
        groups.add(new ProductAttributeGroup("group", new ArrayList<>(List.of(new ProductAttribute("gk", "gv")))));

        Product product = Product.builder().id(1L).title("Product")
                .variants(variants).attributes(attributes).attributeGroups(groups).build();
        variants.clear();
        attributes.clear();
        groups.clear();

        assertEquals(1, product.variants().size());
        assertEquals(1, product.attributes().size());
        assertEquals(1, product.attributeGroups().size());
        assertEquals("unit", product.attributes().get(0).unit());
        assertThrows(UnsupportedOperationException.class, () -> product.variants().clear());
        assertThrows(UnsupportedOperationException.class, () -> product.attributes().clear());
        assertThrows(UnsupportedOperationException.class, () -> product.attributeGroups().clear());

        Product minimal = Product.builder().id(2L).build();
        assertNull(minimal.variants());
        assertNull(minimal.attributes());
        assertNull(minimal.attributeGroups());
    }

    @Test
    void productAndGroupCollectionsRejectNullElements() {
        assertThrows(NullPointerException.class, () -> Product.builder().id(1L)
                .variants(Arrays.asList((ProductVariant) null)).build());
        assertThrows(NullPointerException.class, () -> Product.builder().id(1L)
                .attributes(Arrays.asList(new ProductAttribute("k", "v"), null)).build());
        assertThrows(NullPointerException.class, () -> Product.builder().id(1L)
                .attributeGroups(Arrays.asList((ProductAttributeGroup) null)).build());
        assertThrows(NullPointerException.class, () -> new ProductAttributeGroup("group",
                Arrays.asList(new ProductAttribute("k", "v"), null)));
        assertThrows(NullPointerException.class, () -> new ProductVariant(
                1L, 1, 1000L, null, null, null, Arrays.asList((ProductVariant.PropertyValue) null)));
    }

    @Test
    void productAttributeUnitIsNullableAndBackwardCompatible() {
        ProductAttribute withoutUnit = new ProductAttribute("key", "value");
        assertNull(withoutUnit.unit());
        ProductAttribute withUnit = new ProductAttribute("وزن", "500", "گرم");
        assertEquals("گرم", withUnit.unit());
        assertEquals(withoutUnit, new ProductAttribute("key", "value", null));
    }

    @Test
    void withResolvedProductUrlAddsUrlAndPreservesEveryFieldAndProvenanceFlag() {
        List<ProductVariant> variants = List.of(new ProductVariant(
                10L, 3, 100_000L, 120_000L, "SKU-42",
                Json.parse("{\"amount\":1000}"), List.of()));
        List<ProductAttribute> attributes = List.of(new ProductAttribute("جنس", "پنبه", "نوع"));
        List<ProductAttributeGroup> groups = List.of(new ProductAttributeGroup(
                "مشخصات", List.of(new ProductAttribute("سایز", "بزرگ"))));
        JsonNode discount = Json.parse("{\"amount\":5000}");

        Product original = Product.builder()
                .id(42L)
                .title("Original title")
                .price(95_000L)
                .primaryPrice(100_000L)
                .discount(discount)
                .rating(4.5)
                .reviewCount(12)
                .inventory(7)
                .variantStock(3)
                .canAddToCart(true)
                .saleable(true)
                .showable(false)
                .available(true)
                .published(true)
                .hasVariation(true)
                .hasSelectableVariation(false)
                .imageUrl("https://example.test/42.jpg")
                .vendorName("Vendor")
                .vendorId(9L)
                .categoryTitle("Category")
                .preparationDays(2)
                .freeShipping(true)
                .shippingIllegalIran(false)
                .shippingIllegalSameCity(true)
                .summary("summary")
                .description("description")
                .variants(variants)
                .attributes(attributes)
                .attributeGroups(groups)
                .variantsDetailConfirmed(true)
                .attributesDetailConfirmed(true)
                .attributeGroupsDetailConfirmed(true)
                .summaryDetailConfirmed(true)
                .descriptionDetailConfirmed(true)
                .inventoryDetailConfirmed(true)
                .variantStockDetailConfirmed(true)
                .canAddToCartDetailConfirmed(true)
                .showableDetailConfirmed(true)
                .availableDetailConfirmed(true)
                .publishedDetailConfirmed(true)
                .detailLoaded(true)
                .build();

        String url = "https://basalam.com/vendor/product/42";
        Product enriched = original.withResolvedProductUrl(url);

        assertNull(original.productUrl());
        assertEquals(url, enriched.productUrl());
        assertEquals(original.id(), enriched.id());
        assertEquals(original.title(), enriched.title());
        assertEquals(original.price(), enriched.price());
        assertEquals(original.primaryPrice(), enriched.primaryPrice());
        assertEquals(original.discount(), enriched.discount());
        assertEquals(original.rating(), enriched.rating());
        assertEquals(original.reviewCount(), enriched.reviewCount());
        assertEquals(original.inventory(), enriched.inventory());
        assertEquals(original.variantStock(), enriched.variantStock());
        assertEquals(original.canAddToCart(), enriched.canAddToCart());
        assertEquals(original.saleable(), enriched.saleable());
        assertEquals(original.showable(), enriched.showable());
        assertEquals(original.available(), enriched.available());
        assertEquals(original.published(), enriched.published());
        assertEquals(original.hasVariation(), enriched.hasVariation());
        assertEquals(original.hasSelectableVariation(), enriched.hasSelectableVariation());
        assertEquals(original.imageUrl(), enriched.imageUrl());
        assertEquals(original.vendorName(), enriched.vendorName());
        assertEquals(original.vendorId(), enriched.vendorId());
        assertEquals(original.categoryTitle(), enriched.categoryTitle());
        assertEquals(original.preparationDays(), enriched.preparationDays());
        assertEquals(original.freeShipping(), enriched.freeShipping());
        assertEquals(original.shippingIllegalIran(), enriched.shippingIllegalIran());
        assertEquals(original.shippingIllegalSameCity(), enriched.shippingIllegalSameCity());
        assertEquals(original.summary(), enriched.summary());
        assertEquals(original.description(), enriched.description());
        assertEquals(original.variants(), enriched.variants());
        assertEquals(original.attributes(), enriched.attributes());
        assertEquals(original.attributeGroups(), enriched.attributeGroups());
        assertEquals(original.variantsDetailConfirmed(), enriched.variantsDetailConfirmed());
        assertEquals(original.attributesDetailConfirmed(), enriched.attributesDetailConfirmed());
        assertEquals(original.attributeGroupsDetailConfirmed(), enriched.attributeGroupsDetailConfirmed());
        assertEquals(original.summaryDetailConfirmed(), enriched.summaryDetailConfirmed());
        assertEquals(original.descriptionDetailConfirmed(), enriched.descriptionDetailConfirmed());
        assertEquals(original.inventoryDetailConfirmed(), enriched.inventoryDetailConfirmed());
        assertEquals(original.variantStockDetailConfirmed(), enriched.variantStockDetailConfirmed());
        assertEquals(original.canAddToCartDetailConfirmed(), enriched.canAddToCartDetailConfirmed());
        assertEquals(original.showableDetailConfirmed(), enriched.showableDetailConfirmed());
        assertEquals(original.availableDetailConfirmed(), enriched.availableDetailConfirmed());
        assertEquals(original.publishedDetailConfirmed(), enriched.publishedDetailConfirmed());
        assertEquals(original.detailLoaded(), enriched.detailLoaded());
    }

    @Test
    void withResolvedProductUrlPreservesExistingUrlAndIgnoresMissingOrInvalidCandidates() {
        Product existing = Product.builder().id(1L)
                .productUrl("https://basalam.com/vendor/product/1").build();
        assertSame(existing, existing.withResolvedProductUrl("https://basalam.com/other/product/2"));
        assertSame(existing, existing.withResolvedProductUrl(null));
        assertSame(existing, existing.withResolvedProductUrl("https://evil.example/p/1"));

        Product noUrl = Product.builder().id(2L).title("No URL").build();
        assertSame(noUrl, noUrl.withResolvedProductUrl(null));
        assertSame(noUrl, noUrl.withResolvedProductUrl(""));
        assertSame(noUrl, noUrl.withResolvedProductUrl("   "));
        assertSame(noUrl, noUrl.withResolvedProductUrl("not-a-url"));
        assertSame(noUrl, noUrl.withResolvedProductUrl("https://evil.example/vendor/product/2"));
        assertSame(noUrl, noUrl.withResolvedProductUrl("https://basalam.com:8443/vendor/product/2"));
        assertSame(noUrl, noUrl.withResolvedProductUrl("https://basalam.com/"));
        assertNull(noUrl.productUrl());
    }
}
