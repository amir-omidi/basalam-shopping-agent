package com.basalam.internalcheckout.service;

import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Recursive redaction for response bodies and error strings. Credential values must never
 * appear in previews, results, or logs.
 */
public final class CheckoutRedactor {
    private static final Set<String> SENSITIVE_FRAGMENTS = Set.of(
            "authorization", "cookie", "set-cookie", "csrf", "xsrf", "token", "secret",
            "password", "api_key", "api-key", "apikey", "credential", "session", "jwt",
            "mobile", "phone", "email", "national_id", "national_code", "postal_code",
            "address", "sheba", "credit_card", "bank_information", "otp", "verification_code"
    );
    private static final Pattern JWT = Pattern.compile("eyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{4,}");
    private static final Pattern BEARER = Pattern.compile("(?i)Bearer\\s+[A-Za-z0-9._~+/=-]{6,}");
    private static final Pattern SECRET_ASSIGNMENT = Pattern.compile(
            "(?i)(access_token|refresh_token|token|api[_-]?key|password|secret|cookie|authorization)\\s*[=:]\\s*[^\\s,;]+");
    private static final Pattern EMAIL = Pattern.compile("(?i)[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}");
    private static final Pattern MOBILE = Pattern.compile("(?<!\\d)(?:\\+98|0)9\\d{9}(?!\\d)");

    private CheckoutRedactor() {}

    public static JsonNode redact(JsonNode node) {
        if (node == null || node.isNull()) return node;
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
            for (JsonNode child : node) out.add(redact(child));
            return out;
        }
        if (node.isTextual()) {
            return TextNode.valueOf(redactText(node.asText()));
        }
        return node.deepCopy();
    }

    public static String redactText(String raw) {
        if (raw == null) return "";
        String out = raw.length() > 2000 ? raw.substring(0, 2000) : raw;
        StringBuilder cleaned = new StringBuilder();
        for (int i = 0; i < out.length(); i++) {
            char c = out.charAt(i);
            if (c == '\r' || c == '\n' || c == '\t') cleaned.append(' ');
            else if (!Character.isISOControl(c)) cleaned.append(c);
        }
        String text = cleaned.toString();
        text = JWT.matcher(text).replaceAll("[REDACTED_JWT]");
        text = BEARER.matcher(text).replaceAll("Bearer [REDACTED]");
        text = SECRET_ASSIGNMENT.matcher(text).replaceAll("$1=[REDACTED]");
        text = EMAIL.matcher(text).replaceAll("[REDACTED_EMAIL]");
        text = MOBILE.matcher(text).replaceAll("[REDACTED_MOBILE]");
        return text.trim();
    }

    private static boolean isSensitiveKey(String key) {
        String lower = key == null ? "" : key.toLowerCase(Locale.ROOT);
        for (String fragment : SENSITIVE_FRAGMENTS) {
            if (lower.contains(fragment)) return true;
        }
        return false;
    }
}
