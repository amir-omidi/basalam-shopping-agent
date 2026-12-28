package com.basalam.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Removes credentials and personal data from API samples before saving fixtures.
 */
public final class Redactor {
    private static final Set<String> SENSITIVE_FRAGMENTS = Set.of(
            "mobile", "phone", "email", "national_code", "national_id", "birthday",
            "credit_card", "sheba", "bank_information", "postal_code", "postal_address",
            "recipient", "address", "latitude", "longitude", "house_number", "house_unit",
            "token", "authorization", "password", "secret", "otp", "verification_code"
    );

    private Redactor() {}

    public static JsonNode redact(JsonNode node) {
        if (node == null || node.isNull()) {
            return node;
        }
        if (node.isObject()) {
            ObjectNode out = Json.MAPPER.createObjectNode();
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> e = fields.next();
                if (isSensitiveKey(e.getKey())) {
                    out.set(e.getKey(), TextNode.valueOf("[REDACTED]"));
                } else {
                    out.set(e.getKey(), redact(e.getValue()));
                }
            }
            return out;
        }
        if (node.isArray()) {
            ArrayNode out = Json.MAPPER.createArrayNode();
            for (JsonNode child : node) {
                out.add(redact(child));
            }
            return out;
        }
        return node.deepCopy();
    }

    private static boolean isSensitiveKey(String key) {
        String lower = key.toLowerCase(Locale.ROOT);
        for (String fragment : SENSITIVE_FRAGMENTS) {
            if (lower.contains(fragment)) {
                return true;
            }
        }
        return false;
    }
}
