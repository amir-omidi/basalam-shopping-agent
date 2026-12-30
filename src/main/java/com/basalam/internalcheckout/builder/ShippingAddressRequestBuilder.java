package com.basalam.internalcheckout.builder;

import com.basalam.internalcheckout.domain.CheckoutEndpoint;
import com.basalam.internalcheckout.domain.CheckoutRequestPreview;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.basalam.internalcheckout.builder.BuilderSupport.errors;

public final class ShippingAddressRequestBuilder {
    private static final String DELIVERY_PATTERN = "[a-zA-Z0-9_-]{1,30}";

    public CheckoutRequestPreview build(CheckoutEndpoint endpoint, JsonNode input) {
        List<String> errors = errors();
        return switch (endpoint.id()) {
            case "internal.shipping.rates.read", "internal.address.read" -> {
                BuilderSupport.rejectUnknownFields(input, Set.of(), errors);
                yield BuilderSupport.preview(endpoint, endpoint.path(), Map.of(), null,
                        true, "شکل پاسخ سرور زنده UNVERIFIED است.",
                        "درخواست فقط خواندنی؛ بدون بدنه.", "shipping_address", errors);
            }
            case "internal.shipping.rates.select" -> {
                BuilderSupport.rejectUnknownFields(input, Set.of("rateId", "deliveryMethod"), errors);
                long rateId = BuilderSupport.requiredPositiveLong(input, errors, "rateId");
                String deliveryMethod = BuilderSupport.requiredString(input, errors, "deliveryMethod");
                deliveryMethod = BuilderSupport.requirePattern(deliveryMethod, "deliveryMethod",
                        DELIVERY_PATTERN, "یک شناسهٔ متنی کوتاه", errors);
                ObjectNode body = Json.MAPPER.createObjectNode();
                body.put("rateId", rateId);
                if (deliveryMethod != null) body.put("deliveryMethod", deliveryMethod);
                yield BuilderSupport.preview(endpoint, endpoint.path(), Map.of(), body,
                        false,
                        "شکل دقیق بدنهٔ انتخاب نرخ ارسال در منبع قطعی نیست؛ این بدنه نمونهٔ پژوهشی است و UNVERIFIED محسوب می‌شود.",
                        "انتخاب نرخ ارسال؛ mock فقط برای آزمون قرارداد، اجرای واقعی مسدود است.",
                        "shipping_address", errors);
            }
            case "internal.address.delete" -> {
                BuilderSupport.rejectUnknownFields(input, Set.of("addressId", "id"), errors);
                long id = BuilderSupport.requiredPositiveLong(input, errors, "addressId", "id");
                yield BuilderSupport.preview(endpoint, BuilderSupport.pathWithId(endpoint, id), Map.of(), null,
                        true, "شکل پاسخ سرور زنده UNVERIFIED است.",
                        "شناسه آدرس در مسیر قرار می‌گیرد؛ اجرای واقعی مسدود است.",
                        "shipping_address", errors);
            }
            case "internal.address.select" -> {
                BuilderSupport.rejectUnknownFields(input, Set.of("addressId"), errors);
                long addressId = BuilderSupport.requiredPositiveLong(input, errors, "addressId");
                ObjectNode body = Json.MAPPER.createObjectNode();
                body.put("addressId", addressId);
                yield BuilderSupport.preview(endpoint, endpoint.path(), Map.of(), body,
                        true, "قرارداد بدنه از منبع مشاهده شده است؛ پاسخ سرور زنده UNVERIFIED است.",
                        "انتخاب آدرس سبد؛ اجرای واقعی تغییر وضعیت مسدود است.",
                        "shipping_address", errors);
            }
            case "internal.delivery.select" -> {
                BuilderSupport.rejectUnknownFields(input, Set.of("deliveryMethod"), errors);
                String deliveryMethod = BuilderSupport.requiredString(input, errors, "deliveryMethod");
                deliveryMethod = BuilderSupport.requirePattern(deliveryMethod, "deliveryMethod",
                        DELIVERY_PATTERN, "یک شناسهٔ متنی کوتاه", errors);
                ObjectNode body = Json.MAPPER.createObjectNode();
                if (deliveryMethod != null) body.put("deliveryMethod", deliveryMethod);
                yield BuilderSupport.preview(endpoint, endpoint.path(), Map.of(), body,
                        true, "قرارداد بدنه از منبع مشاهده شده است؛ پاسخ سرور زنده UNVERIFIED است.",
                        "انتخاب روش تحویل؛ اجرای واقعی تغییر وضعیت مسدود است.",
                        "shipping_address", errors);
            }
            default -> throw new IllegalArgumentException("Unsupported shipping/address operation: " + endpoint.id());
        };
    }
}
