package com.basalam.internalcheckout.builder;

import com.basalam.internalcheckout.domain.CheckoutEndpoint;
import com.basalam.internalcheckout.domain.CheckoutRequestPreview;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.basalam.internalcheckout.builder.BuilderSupport.errors;

public final class BasketRequestBuilder {
    private static final Set<String> QUERY_SOURCE_PAGE = Set.of("basket", "cart", "product", "checkout", "mock", "test");

    public CheckoutRequestPreview build(CheckoutEndpoint endpoint, JsonNode input) {
        List<String> errors = errors();
        return switch (endpoint.id()) {
            case "internal.basket.read", "official.basket.read" -> buildBasketRead(endpoint, input, errors);
            case "internal.basket.summary", "internal.basket.items" -> {
                BuilderSupport.rejectUnknownFields(input, Set.of(), errors);
                yield BuilderSupport.preview(endpoint, endpoint.path(), Map.of(), null,
                        true, "شکل پاسخ سرور زنده تأیید نشده است.",
                        "درخواست فقط خواندنی؛ بدون بدنه.", "basket", errors);
            }
            case "internal.basket.add-item" -> buildAddItem(endpoint, input, errors);
            case "internal.basket.add-batch" -> buildAddBatch(endpoint, input, errors);
            case "internal.basket.delete-item" -> {
                BuilderSupport.rejectUnknownFields(input, Set.of("itemId", "id"), errors);
                long id = BuilderSupport.requiredPositiveLong(input, errors, "itemId", "id");
                yield BuilderSupport.preview(endpoint, BuilderSupport.pathWithId(endpoint, id), Map.of(), null,
                        true, "شکل پاسخ سرور زنده تأیید نشده است.",
                        "شناسه قلم سبد در مسیر قرار می‌گیرد.", "basket", errors);
            }
            case "internal.basket.inactive-list" -> {
                BuilderSupport.rejectUnknownFields(input, Set.of(), errors);
                yield BuilderSupport.preview(endpoint, endpoint.path(), Map.of(), null,
                        true, "میزبانی روی order-stage-1 و پاسخ زنده تأیید نشده است.",
                        "درخواست فقط خواندنی؛ بدون بدنه.", "basket", errors);
            }
            case "internal.basket.inactive-restore" -> {
                BuilderSupport.rejectUnknownFields(input, Set.of("itemId", "id"), errors);
                long id = BuilderSupport.requiredPositiveLong(input, errors, "itemId", "id");
                yield BuilderSupport.preview(endpoint, BuilderSupport.pathWithId(endpoint, id), Map.of(), null,
                        true, "شکل پاسخ سرور زنده تأیید نشده است.",
                        "شناسه قلم غیرفعال در مسیر قرار می‌گیرد.", "basket", errors);
            }
            default -> throw new IllegalArgumentException("Unsupported basket operation: " + endpoint.id());
        };
    }

    private CheckoutRequestPreview buildBasketRead(CheckoutEndpoint endpoint, JsonNode input, List<String> errors) {
        boolean official = endpoint.official();
        BuilderSupport.rejectUnknownFields(input, Set.of("refresh", "source_page"), errors);
        Boolean refresh = BuilderSupport.optionalNullableBoolean(input, errors, "refresh");
        String sourcePage = BuilderSupport.optionalString(input, errors, "source_page");
        if (sourcePage != null) {
            if (sourcePage.length() > 40 || !sourcePage.matches("[A-Za-z0-9_-]+")) {
                errors.add("فیلد «source_page» باید فقط شامل حروف، عدد، خط تیره یا زیرخط باشد.");
            } else if (!official && !QUERY_SOURCE_PAGE.contains(sourcePage)) {
                errors.add("مقدار «source_page» در فهرست مجاز این پیکربندی نیست.");
            }
        }
        Map<String, String> query = new LinkedHashMap<>();
        if (refresh != null) query.put("refresh", Boolean.toString(refresh));
        if (sourcePage != null) query.put("source_page", sourcePage);
        boolean verified = official;
        String uncertainty = official
                ? "ساختار درخواست رسمی مستند است؛ پاسخ زنده در این محیط تأیید نشده است."
                : "پارامترهای query منبع‌محور هستند؛ پاسخ سرور زنده UNVERIFIED است.";
        return BuilderSupport.preview(endpoint, endpoint.path(), query, null,
                verified, uncertainty, "query فقط با پارامترهای فهرست‌شده ساخته می‌شود.", "basket", errors);
    }

    private CheckoutRequestPreview buildAddItem(CheckoutEndpoint endpoint, JsonNode input, List<String> errors) {
        BuilderSupport.rejectUnknownFields(input, Set.of("productId", "quantity", "variationId", "light"), errors);
        long productId = BuilderSupport.requiredPositiveLong(input, errors, "productId");
        Long quantityValue = BuilderSupport.optionalPositiveLong(input, errors, "quantity");
        long quantity = quantityValue == null ? 1L : quantityValue;
        Long variationId = BuilderSupport.optionalPositiveLong(input, errors, "variationId");
        boolean light = BuilderSupport.optionalBoolean(input, errors, false, "light");
        ObjectNode body = Json.MAPPER.createObjectNode();
        body.put("productId", productId);
        body.put("quantity", quantity);
        if (variationId == null) body.putNull("variationId");
        else body.put("variationId", variationId);
        Map<String, String> query = new LinkedHashMap<>();
        query.put("light", Boolean.toString(light));
        return BuilderSupport.preview(endpoint, endpoint.path(), query, body,
                false,
                "نام فیلدهای بدنه camelCase از منبع مشاهده شده است؛ ادغام تکراری، موجودی و رفتار سرور UNVERIFIED است.",
                "افزودن تکی قلم؛ در حالت mock فقط شبیه‌سازی می‌شود و اجرای واقعی تغییر وضعیت مسدود است.",
                "basket", errors);
    }

    private CheckoutRequestPreview buildAddBatch(CheckoutEndpoint endpoint, JsonNode input, List<String> errors) {
        BuilderSupport.rejectUnknownFields(input, Set.of("items", "type", "light"), errors);
        JsonNode itemsNode = BuilderSupport.requiredArray(input, errors, "items");
        String type = BuilderSupport.optionalString(input, errors, "type");
        if (type == null) type = "default";
        if (!"default".equals(type)) {
            errors.add("فیلد «type» در قرارداد مشاهده‌شده فقط مقدار default دارد.");
        }
        boolean light = BuilderSupport.optionalBoolean(input, errors, false, "light");
        ArrayNode items = Json.MAPPER.createArrayNode();
        if (itemsNode != null) {
            if (!itemsNode.isArray() || itemsNode.isEmpty()) {
                errors.add("فهرست «items» باید حداقل یک قلم داشته باشد.");
            } else if (itemsNode.size() > 100) {
                errors.add("فهرست «items» بیش از حد بزرگ است.");
            }
            for (int i = 0; i < itemsNode.size(); i++) {
                JsonNode item = itemsNode.get(i);
                if (item == null || !item.isObject()) {
                    errors.add("قلم شماره " + (i + 1) + " باید JSON object باشد.");
                    continue;
                }
                List<String> itemErrors = errors();
                BuilderSupport.rejectUnknownFields(item, Set.of("productId", "quantity", "variationId"), itemErrors);
                long pid = BuilderSupport.requiredPositiveLong(item, itemErrors, "productId");
                Long q = BuilderSupport.optionalPositiveLong(item, itemErrors, "quantity");
                Long vid = BuilderSupport.optionalPositiveLong(item, itemErrors, "variationId");
                if (!itemErrors.isEmpty()) {
                    for (String err : itemErrors) {
                        errors.add("قلم " + (i + 1) + ": " + err);
                    }
                    continue;
                }
                ObjectNode out = Json.MAPPER.createObjectNode();
                out.put("productId", pid);
                out.put("quantity", q == null ? 1L : q);
                if (vid == null) out.putNull("variationId");
                else out.put("variationId", vid);
                items.add(out);
            }
        }
        ObjectNode body = Json.MAPPER.createObjectNode();
        body.set("items", items);
        body.put("type", "default");
        Map<String, String> query = new LinkedHashMap<>();
        query.put("light", Boolean.toString(light));
        return BuilderSupport.preview(endpoint, endpoint.path(), query, body,
                false,
                "قرارداد دسته‌ای منبع‌محور است؛ رفتار سرور برای اقلام نامعتبر UNVERIFIED است.",
                "افزودن دسته‌ای؛ فقط mock مجاز است و اجرای واقعی مسدود است.",
                "basket", errors);
    }
}
