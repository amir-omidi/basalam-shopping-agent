package com.basalam.internalcheckout.builder;

import com.basalam.internalcheckout.domain.CheckoutEndpoint;
import com.basalam.internalcheckout.domain.CheckoutRequestPreview;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.basalam.internalcheckout.builder.BuilderSupport.errors;

public final class FactorRequestBuilder {
    public CheckoutRequestPreview build(CheckoutEndpoint endpoint, JsonNode input) {
        List<String> errors = errors();
        return switch (endpoint.id()) {
            case "internal.factor.create" -> {
                BuilderSupport.rejectUnknownFields(input, Set.of("userId", "vendorId"), errors);
                long userId = BuilderSupport.requiredPositiveLong(input, errors, "userId");
                long vendorId = BuilderSupport.requiredPositiveLong(input, errors, "vendorId");
                ObjectNode body = Json.MAPPER.createObjectNode();
                body.put("userId", userId);
                body.put("vendorId", vendorId);
                yield BuilderSupport.preview(endpoint, endpoint.path(), Map.of(), body,
                        true,
                        "ساخت Factor ثابت نمی‌کند که Invoice قابل پرداخت یا سفارش مشتری ساخته شده است؛ رابطه UNVERIFIED است.",
                        "ساخت موجودیت Factor در جریان چت/فروشنده؛ mock فقط برای آزمون قرارداد و اجرای واقعی مسدود است.",
                        "factor", errors);
            }
            case "internal.factor.add-items" -> buildAddItems(endpoint, input, errors);
            case "internal.factor.get" -> {
                BuilderSupport.rejectUnknownFields(input, Set.of("factorId", "id"), errors);
                long factorId = BuilderSupport.requiredPositiveLong(input, errors, "factorId", "id");
                yield BuilderSupport.preview(endpoint, BuilderSupport.pathWithId(endpoint, factorId), Map.of(), null,
                        true,
                        "پاسخ زنده UNVERIFIED است؛ فیلدهای order و status.code از منبع مشاهده شده‌اند.",
                        "خواندن جزئیات Factor؛ mock یا live read-only مجاز است.",
                        "factor", errors);
            }
            case "internal.factor.delete" -> {
                BuilderSupport.rejectUnknownFields(input, Set.of("factorId", "id"), errors);
                long factorId = BuilderSupport.requiredPositiveLong(input, errors, "factorId", "id");
                yield BuilderSupport.preview(endpoint, BuilderSupport.pathWithId(endpoint, factorId), Map.of(), null,
                        true, "پاسخ سرور زنده UNVERIFIED است.",
                        "حذف Factor؛ اجرای واقعی تغییر وضعیت مسدود است.",
                        "factor", errors);
            }
            default -> throw new IllegalArgumentException("Unsupported factor operation: " + endpoint.id());
        };
    }

    private CheckoutRequestPreview buildAddItems(CheckoutEndpoint endpoint, JsonNode input, List<String> errors) {
        BuilderSupport.rejectUnknownFields(input, Set.of("factorId", "type", "items"), errors);
        long factorId = BuilderSupport.requiredPositiveLong(input, errors, "factorId");
        String type = BuilderSupport.optionalString(input, errors, "type");
        if (type == null) type = "default";
        if (!"default".equals(type)) {
            errors.add("فیلد «type» در قرارداد مشاهده‌شده فقط مقدار default دارد.");
        }
        JsonNode itemsNode = BuilderSupport.requiredArray(input, errors, "items");
        ArrayNode items = Json.MAPPER.createArrayNode();
        if (itemsNode != null) {
            if (itemsNode.isEmpty()) {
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
                BuilderSupport.rejectUnknownFields(item, Set.of("product_id", "variation_id", "quantity"), itemErrors);
                long productId = BuilderSupport.requiredPositiveLong(item, itemErrors, "product_id");
                Long variationId = BuilderSupport.optionalPositiveLong(item, itemErrors, "variation_id");
                Long quantity = BuilderSupport.optionalPositiveLong(item, itemErrors, "quantity");
                if (!itemErrors.isEmpty()) {
                    for (String err : itemErrors) errors.add("قلم " + (i + 1) + ": " + err);
                    continue;
                }
                ObjectNode out = Json.MAPPER.createObjectNode();
                out.put("quantity", quantity == null ? 1L : quantity);
                out.put("product_id", productId);
                if (variationId == null) out.putNull("variation_id");
                else out.put("variation_id", variationId);
                items.add(out);
            }
        }
        ObjectNode body = Json.MAPPER.createObjectNode();
        body.put("factorId", factorId);
        body.put("type", "default");
        body.set("items", items);
        return BuilderSupport.preview(endpoint, endpoint.path(), Map.of(), body,
                true,
                "نام فیلدهای قلم snake_case است و با بدنهٔ سبد متفاوت است؛ تبدیل Factor به Invoice قابل پرداخت و رفتار کامل سرور UNVERIFIED است.",
                "افزودن اقلام به Factor؛ mock فقط برای آزمون قرارداد و اجرای واقعی مسدود است.",
                "factor", errors);
    }
}
