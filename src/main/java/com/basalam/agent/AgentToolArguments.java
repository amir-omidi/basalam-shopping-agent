package com.basalam.agent;

import com.basalam.config.AppConfig;
import com.basalam.util.Json;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/**
 * Strict, provider-independent Java validation for every LLM tool call.
 * Validation failures throw IllegalArgumentException with a controlled, safe message.
 */
public final class AgentToolArguments {
    public sealed interface Validated
            permits Search, ListCategories, ProductId, AskUser, Recommend {}

    public record Search(String q, int rows, int start, Integer cursor) implements Validated {}

    public record ListCategories() implements Validated {}

    public record ProductId(long productId) implements Validated {}

    public record AskUser(String question) implements Validated {}

    public record RecommendationItem(long productId, String reason) {}

    public record Recommend(List<RecommendationItem> products) implements Validated {
        public Recommend {
            products = List.copyOf(products);
        }
    }

    private AgentToolArguments() {}

    public static Validated validate(String toolName, String argumentsJson, AppConfig config) {
        if (toolName == null || toolName.isBlank()) {
            throw new IllegalArgumentException("Unknown tool");
        }
        ObjectNode args = parseObject(argumentsJson);
        return switch (toolName) {
            case AgentToolCatalog.SEARCH_PRODUCTS -> validateSearch(args);
            case AgentToolCatalog.LIST_CATEGORIES -> validateListCategories(args);
            case AgentToolCatalog.GET_PRODUCT_DETAILS, AgentToolCatalog.GET_SHIPPING_INFO ->
                    validateProductId(args, toolName);
            case AgentToolCatalog.ASK_USER -> validateAskUser(args);
            case AgentToolCatalog.RECOMMEND -> validateRecommend(args, config);
            default -> throw new IllegalArgumentException("Unknown tool");
        };
    }

    private static ObjectNode parseObject(String json) {
        String text = json == null || json.isBlank() ? "{}" : json;
        try (JsonParser parser = Json.MAPPER.getFactory().createParser(text)) {
            parser.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
            JsonNode node = Json.MAPPER.readTree(parser);
            if (node == null || !node.isObject() || parser.nextToken() != null) {
                throw new IllegalArgumentException("Invalid JSON arguments; expected an object.");
            }
            return (ObjectNode) node;
        } catch (IOException e) {
            throw new IllegalArgumentException("Invalid JSON arguments; expected an object.");
        }
    }

    private static Validated validateSearch(ObjectNode args) {
        rejectUnknownFields(args, Set.of("q", "rows", "start", "cursor"), AgentToolCatalog.SEARCH_PRODUCTS);
        String q = requiredString(args, "q", 200);
        if (!containsPersianLetter(q)) {
            throw new IllegalArgumentException("search query q must be in Persian");
        }
        int rows = optionalInt(args, "rows", 12, 1, 50);
        int start = optionalInt(args, "start", 0, 0, 1000);
        Integer cursor = optionalPositiveInt(args, "cursor");
        if (cursor != null && start != 0) {
            throw new IllegalArgumentException("cursor continuation cannot be combined with a non-zero start");
        }
        return new Search(q, rows, start, cursor);
    }

    private static Validated validateListCategories(ObjectNode args) {
        rejectUnknownFields(args, Set.of(), AgentToolCatalog.LIST_CATEGORIES);
        return new ListCategories();
    }

    private static Validated validateProductId(ObjectNode args, String toolName) {
        rejectUnknownFields(args, Set.of("product_id"), toolName);
        return new ProductId(requiredPositiveLong(args, "product_id"));
    }

    private static Validated validateAskUser(ObjectNode args) {
        rejectUnknownFields(args, Set.of("question"), AgentToolCatalog.ASK_USER);
        String question = requiredString(args, "question", 500);
        if (!containsPersianLetter(question)) {
            throw new IllegalArgumentException("question must be in Persian");
        }
        return new AskUser(question);
    }

    private static Validated validateRecommend(ObjectNode args, AppConfig config) {
        rejectUnknownFields(args, Set.of("products"), AgentToolCatalog.RECOMMEND);
        JsonNode products = args.get("products");
        if (products == null || !products.isArray()) {
            throw new IllegalArgumentException("products array is required");
        }
        if (products.isEmpty()) {
            throw new IllegalArgumentException("products must be a non-empty array");
        }
        if (products.size() > config.maxRecommendations) {
            throw new IllegalArgumentException("at most " + config.maxRecommendations + " products may be recommended");
        }
        List<RecommendationItem> items = new ArrayList<>();
        Set<Long> ids = new HashSet<>();
        for (JsonNode item : products) {
            if (item == null || !item.isObject()) {
                throw new IllegalArgumentException("each recommendation must be an object");
            }
            ObjectNode obj = (ObjectNode) item;
            rejectUnknownFields(obj, Set.of("product_id", "reason"), "recommendation item");
            JsonNode pidNode = obj.get("product_id");
            if (pidNode == null || !pidNode.isIntegralNumber() || !pidNode.canConvertToLong()
                    || pidNode.asLong() <= 0) {
                throw new IllegalArgumentException("each recommendation needs a positive integer product_id");
            }
            long productId = pidNode.asLong();
            if (!ids.add(productId)) {
                throw new IllegalArgumentException("duplicate product_id in recommendations");
            }
            String reason = recommendationReason(obj);
            items.add(new RecommendationItem(productId, reason));
        }
        return new Recommend(items);
    }

    private static String recommendationReason(ObjectNode item) {
        JsonNode node = item.get("reason");
        if (node == null || !node.isTextual() || node.asText().isBlank()) {
            throw new IllegalArgumentException("each recommendation needs a one-line reason (max 300 chars)");
        }
        String reason = normalizeSingleLine(node.asText());
        if (reason.length() > 300) {
            throw new IllegalArgumentException("each recommendation needs a one-line reason (max 300 chars)");
        }
        if (!containsPersianLetter(reason)) {
            throw new IllegalArgumentException("recommendation reason must be in Persian");
        }
        return reason;
    }

    private static String normalizeSingleLine(String text) {
        if (text == null) return "";
        StringBuilder out = new StringBuilder();
        boolean pendingSpace = false;
        int i = 0;
        while (i < text.length()) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isWhitespace(cp) || Character.isSpaceChar(cp) || Character.isISOControl(cp)) {
                if (out.length() > 0) pendingSpace = true;
                continue;
            }
            if (pendingSpace) {
                out.append(' ');
                pendingSpace = false;
            }
            out.appendCodePoint(cp);
        }
        return out.toString();
    }

    private static String requiredString(ObjectNode args, String field, int maxLen) {
        JsonNode node = args.get(field);
        if (node == null || !node.isTextual() || node.asText().isBlank()) {
            throw new IllegalArgumentException(field + " must be a non-empty string");
        }
        String value = node.asText().strip();
        if (value.length() > maxLen) {
            throw new IllegalArgumentException(field + " is too long");
        }
        return value;
    }

    private static Integer optionalPositiveInt(ObjectNode args, String field) {
        JsonNode node = args.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isIntegralNumber() || !node.canConvertToLong()) {
            throw new IllegalArgumentException(field + " must be a positive integer");
        }
        long value = node.asLong();
        if (value <= 0 || value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(field + " must be a positive integer");
        }
        return (int) value;
    }

    private static int optionalInt(ObjectNode args, String field, int fallback, int min, int max) {
        JsonNode node = args.get(field);
        if (node == null || node.isNull()) {
            return fallback;
        }
        if (!node.isIntegralNumber()) {
            throw new IllegalArgumentException(field + " must be an integer");
        }
        if (!node.canConvertToLong()) {
            throw new IllegalArgumentException(field + " must be between " + min + " and " + max);
        }
        long value = node.asLong();
        if (value < min || value > max) {
            throw new IllegalArgumentException(field + " must be between " + min + " and " + max);
        }
        return (int) value;
    }

    private static long requiredPositiveLong(ObjectNode args, String field) {
        JsonNode node = args.get(field);
        if (node == null || !node.isIntegralNumber() || !node.canConvertToLong() || node.asLong() <= 0) {
            throw new IllegalArgumentException(field + " must be a positive integer");
        }
        return node.asLong();
    }

    private static void rejectUnknownFields(ObjectNode args, Set<String> allowed, String scope) {
        Iterator<String> names = args.fieldNames();
        while (names.hasNext()) {
            String name = names.next();
            if (!allowed.contains(name)) {
                throw new IllegalArgumentException("Unknown field '" + safeFieldName(name) + "' for " + scope);
            }
        }
    }

    private static String safeFieldName(String name) {
        if (name == null) {
            return "<unknown>";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < name.length() && sb.length() < 64; i++) {
            char c = name.charAt(i);
            if (!Character.isISOControl(c)) {
                sb.append(c);
            }
        }
        return sb.length() == 0 ? "<unknown>" : sb.toString();
    }

    private static boolean containsPersianLetter(String text) {
        if (text == null) return false;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if ((cp >= 0x0600 && cp <= 0x06FF) || (cp >= 0xFB50 && cp <= 0xFDFF) || (cp >= 0xFE70 && cp <= 0xFEFF)) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }
}
