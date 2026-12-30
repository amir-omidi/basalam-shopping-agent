package com.basalam.internalcheckout.builder;

import com.basalam.internalcheckout.domain.CheckoutEndpoint;
import com.basalam.internalcheckout.domain.CheckoutRequestPreview;
import com.basalam.internalcheckout.domain.CheckoutValidationException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Shared strict validation and preview construction helpers for internal checkout builders.
 * Builders only accept declared scalar fields, validate identifiers and never accept arbitrary URLs/methods.
 */
final class BuilderSupport {
    private BuilderSupport() {}

    static void rejectUnknownFields(JsonNode input, Set<String> allowed, List<String> errors) {
        if (input == null || !input.isObject()) return;
        input.fieldNames().forEachRemaining(name -> {
            if (!allowed.contains(name)) {
                errors.add("فیلد ناشناخته در ورودی: " + name);
            }
        });
    }

    static long requiredPositiveLong(JsonNode input, List<String> errors, String... names) {
        Long value = optionalPositiveLong(input, errors, names);
        if (value == null) {
            errors.add("فیلد اجباری «" + names[0] + "» باید عدد صحیح مثبت باشد.");
            return 0L;
        }
        return value;
    }

    static Long optionalPositiveLong(JsonNode input, List<String> errors, String... names) {
        Field field = findField(input, names);
        if (field == null || field.value.isNull()) return null;
        JsonNode node = field.value;
        if (!node.isIntegralNumber()) {
            errors.add("فیلد «" + field.name + "» باید عدد صحیح باشد.");
            return null;
        }
        long value = node.asLong();
        if (value <= 0) {
            errors.add("فیلد «" + field.name + "» باید عدد صحیح مثبت باشد.");
            return null;
        }
        return value;
    }

    static Long optionalNonNegativeLong(JsonNode input, List<String> errors, String... names) {
        Field field = findField(input, names);
        if (field == null || field.value.isNull()) return null;
        JsonNode node = field.value;
        if (!node.isIntegralNumber()) {
            errors.add("فیلد «" + field.name + "» باید عدد صحیح باشد.");
            return null;
        }
        long value = node.asLong();
        if (value < 0) {
            errors.add("فیلد «" + field.name + "» نباید منفی باشد.");
            return null;
        }
        return value;
    }

    static long requiredNonNegativeLong(JsonNode input, List<String> errors, String... names) {
        Long value = optionalNonNegativeLong(input, errors, names);
        if (value == null) {
            errors.add("فیلد اجباری «" + names[0] + "» باید عدد صحیح نامنفی باشد.");
            return 0L;
        }
        return value;
    }

    static long requiredLong(JsonNode input, List<String> errors, String... names) {
        Field field = findField(input, names);
        if (field == null || field.value.isNull() || !field.value.isIntegralNumber()) {
            errors.add("فیلد اجباری «" + names[0] + "» باید عدد صحیح باشد.");
            return 0L;
        }
        return field.value.asLong();
    }

    static Long optionalLong(JsonNode input, List<String> errors, String... names) {
        Field field = findField(input, names);
        if (field == null || field.value.isNull()) return null;
        if (!field.value.isIntegralNumber()) {
            errors.add("فیلد «" + field.name + "» باید عدد صحیح باشد.");
            return null;
        }
        return field.value.asLong();
    }

    static boolean optionalBoolean(JsonNode input, List<String> errors, boolean fallback, String... names) {
        Field field = findField(input, names);
        if (field == null || field.value.isNull()) return fallback;
        if (!field.value.isBoolean()) {
            errors.add("فیلد «" + field.name + "» باید boolean باشد.");
            return fallback;
        }
        return field.value.asBoolean();
    }

    static Boolean optionalNullableBoolean(JsonNode input, List<String> errors, String... names) {
        Field field = findField(input, names);
        if (field == null || field.value.isNull()) return null;
        if (!field.value.isBoolean()) {
            errors.add("فیلد «" + field.name + "» باید boolean یا null باشد.");
            return null;
        }
        return field.value.asBoolean();
    }

    static String requiredString(JsonNode input, List<String> errors, String... names) {
        Field field = findField(input, names);
        if (field == null || field.value.isNull() || !field.value.isTextual() || field.value.asText().isBlank()) {
            errors.add("فیلد اجباری «" + names[0] + "» باید متن غیرخالی باشد.");
            return null;
        }
        return field.value.asText().trim();
    }

    static String optionalString(JsonNode input, List<String> errors, String... names) {
        Field field = findField(input, names);
        if (field == null || field.value.isNull()) return null;
        if (!field.value.isTextual()) {
            errors.add("فیلد «" + field.name + "» باید متن باشد.");
            return null;
        }
        return field.value.asText().trim();
    }

    static String requirePattern(String value, String field, String pattern, String description, List<String> errors) {
        if (value == null) return null;
        if (!value.matches(pattern) || value.length() > 100) {
            errors.add("فیلد «" + field + "» " + description + " نیست.");
            return null;
        }
        return value;
    }

    static String requireEnum(String value, String field, Set<String> allowed, List<String> errors) {
        if (value == null) return null;
        if (!allowed.contains(value)) {
            errors.add("مقدار فیلد «" + field + "» مجاز نیست: " + value);
            return null;
        }
        return value;
    }

    static ObjectNode requiredObject(JsonNode input, List<String> errors, String... names) {
        Field field = findField(input, names);
        if (field == null || field.value.isNull() || !field.value.isObject()) {
            errors.add("فیلد اجباری «" + names[0] + "» باید JSON object باشد.");
            return null;
        }
        return (ObjectNode) field.value;
    }

    static ObjectNode optionalObject(JsonNode input, List<String> errors, String... names) {
        Field field = findField(input, names);
        if (field == null || field.value.isNull()) return null;
        if (!field.value.isObject()) {
            errors.add("فیلد «" + field.name + "» باید JSON object باشد.");
            return null;
        }
        return (ObjectNode) field.value;
    }

    static JsonNode requiredArray(JsonNode input, List<String> errors, String... names) {
        Field field = findField(input, names);
        if (field == null || field.value.isNull() || !field.value.isArray()) {
            errors.add("فیلد اجباری «" + names[0] + "» باید JSON array باشد.");
            return null;
        }
        return field.value;
    }

    static JsonNode optionalArray(JsonNode input, List<String> errors, String... names) {
        Field field = findField(input, names);
        if (field == null || field.value.isNull()) return null;
        if (!field.value.isArray()) {
            errors.add("فیلد «" + field.name + "» باید JSON array یا null باشد.");
            return null;
        }
        return field.value;
    }

    static boolean hasField(JsonNode input, String name) {
        return input != null && input.has(name);
    }

    static void rejectUnknownObjectFields(ObjectNode object, Set<String> allowed, String prefix, List<String> errors) {
        object.fieldNames().forEachRemaining(name -> {
            if (!allowed.contains(name)) {
                errors.add("فیلد ناشناخته " + prefix + name + " مجاز نیست.");
            }
        });
    }

    private static Field findField(JsonNode input, String... names) {
        if (input == null || !input.isObject()) return null;
        for (String name : names) {
            if (input.has(name)) {
                return new Field(name, input.get(name));
            }
        }
        return null;
    }

    private record Field(String name, JsonNode value) {}

    static CheckoutRequestPreview preview(CheckoutEndpoint endpoint,
                                          String resolvedPath,
                                          Map<String, String> query,
                                          Object body,
                                          boolean payloadSemanticsVerified,
                                          String payloadUncertainty,
                                          String wrapperBehavior,
                                          String destination,
                                          List<String> errors) {
        if (!errors.isEmpty()) {
            throw new CheckoutValidationException("ورودی درخواست معتبر نیست.", errors);
        }
        if (resolvedPath == null || !resolvedPath.startsWith("/") || resolvedPath.contains("..") || resolvedPath.contains("://")) {
            throw new CheckoutValidationException("مسیر درخواست نامعتبر است.",
                    List.of("مسیر تولیدشده با فهرست مجاز سازگار نیست."));
        }
        Map<String, String> safeQuery = new LinkedHashMap<>();
        if (query != null) {
            for (Map.Entry<String, String> e : query.entrySet()) {
                if (e.getValue() != null) safeQuery.put(e.getKey(), e.getValue());
            }
        }
        String url = endpoint.baseUrl() + resolvedPath;
        if (!safeQuery.isEmpty()) {
            StringBuilder sb = new StringBuilder(url).append('?');
            boolean first = true;
            for (Map.Entry<String, String> e : safeQuery.entrySet()) {
                if (!first) sb.append('&');
                first = false;
                sb.append(encode(e.getKey())).append('=').append(encode(e.getValue()));
            }
            url = sb.toString();
        }
        boolean liveReadOnlyAllowed = endpoint.liveExecutionAllowed();
        String executionReason = liveReadOnlyAllowed
                ? "MOCK_OR_LIVE_READ_ONLY_ALLOWED"
                : endpoint.stateChanging()
                ? "MOCK_ONLY_LIVE_EXECUTION_DISABLED"
                : "MOCK_ONLY_LIVE_READ_ONLY_BLOCKED_BY_METHOD_OR_READ_SEMANTICS";
        return new CheckoutRequestPreview(
                endpoint.id(),
                endpoint.method(),
                endpoint.baseUrl(),
                resolvedPath,
                url,
                headersDescription(endpoint, body != null),
                safeQuery,
                body,
                endpoint.evidence(),
                endpoint.sideEffect(),
                endpoint.mockSupported(),
                liveReadOnlyAllowed,
                executionReason,
                payloadSemanticsVerified,
                payloadUncertainty,
                wrapperBehavior,
                destination);
    }

    private static Map<String, Object> headersDescription(CheckoutEndpoint endpoint, boolean hasBody) {
        Map<String, Object> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/json");
        if (hasBody) {
            headers.put("Content-Type", "application/json");
        }
        if (endpoint.official()) {
            headers.put("Authorization", "Bearer [REDACTED] — from existing official Basalam token configuration; injected only at live execution time and never shown in previews");
        } else {
            headers.put("Authorization", "Bearer [REDACTED] — internal first-party session token; injected only at live execution time from environment and never shown in previews");
            headers.put("Cookie", "[REDACTED] — optional first-party session cookie; injected only at live execution time and never shown in previews");
            headers.put("X-Client-Info", "synthetic first-party client metadata; no real device id is used or exposed");
        }
        return headers;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    static String pathWithId(CheckoutEndpoint endpoint, long id) {
        return endpoint.path().replace("{id}", Long.toString(id));
    }

    static String pathWith(CheckoutEndpoint endpoint, String placeholder, long id) {
        return endpoint.path().replace(placeholder, Long.toString(id));
    }

    static List<String> errors() {
        return new ArrayList<>();
    }

    static String lower(String value) {
        return value == null ? null : value.trim().toLowerCase(Locale.ROOT);
    }
}
