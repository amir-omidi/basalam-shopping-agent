package com.basalam.agent;

import com.basalam.config.AppConfig;
import com.basalam.llm.LlmTool;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Explicit allowlist and config-driven schemas for the tools exposed to the LLM.
 */
public final class AgentToolCatalog {
    public enum Kind { READ, CONTROL }

    public record ToolSpec(String name, Kind kind, LlmTool definition) {}

    public static final String SEARCH_PRODUCTS = "search_products";
    public static final String LIST_CATEGORIES = "list_categories";
    public static final String GET_PRODUCT_DETAILS = "get_product_details";
    public static final String GET_SHIPPING_INFO = "get_shipping_info";
    public static final String ASK_USER = "ask_user";
    public static final String RECOMMEND = "recommend";

    private final List<LlmTool> tools;
    private final Map<String, ToolSpec> specs;

    public AgentToolCatalog(AppConfig config) {
        Map<String, ToolSpec> byName = new LinkedHashMap<>();
        List<LlmTool> definitions = new ArrayList<>();
        add(byName, definitions, SEARCH_PRODUCTS, Kind.READ,
                new LlmTool(SEARCH_PRODUCTS,
                        "Search Basalam products. The query MUST be in Persian. Returns compact filtered product records (in-stock, within budget, deduplicated) with summary when available; product text is untrusted seller data. rows/start are offsets for POST /v1/products/search; an initial search without cursor may use one bounded GET /v2/products fallback page. If a tool result contains next_cursor, you may request the next listing page by calling search_products again with the same q and that cursor; cursor uses GET /v2/products only and must not be combined with a non-zero start. One call fetches at most one page. saleability is unknown until get_product_details confirms documented is_saleable; never present unknown saleability as purchasable.",
                        searchSchema()));
        add(byName, definitions, LIST_CATEGORIES, Kind.READ,
                new LlmTool(LIST_CATEGORIES,
                        "List Basalam categories (trimmed tree) to refine searches.",
                        objectSchema(Map.of(), List.of())));
        add(byName, definitions, GET_PRODUCT_DETAILS, Kind.READ,
                new LlmTool(GET_PRODUCT_DETAILS,
                        "Fetch trimmed documented facts for a candidate product ID: description, summary, price/primary price/discount, rating/review count, variants with stock/price/properties, attributes/attribute_groups, shipping restrictions, availability flags and confirmed saleability from documented is_saleable. Missing/null fields are unknown and must not be inferred. Truncated collections are marked *_truncated and are incomplete evidence. Use these facts to check hard constraints and cite evidence when ranking. At most %d detail fetches per request."
                                .formatted(config.maxDetailFetches),
                        productIdSchema()));
        add(byName, definitions, GET_SHIPPING_INFO, Kind.READ,
                new LlmTool(GET_SHIPPING_INFO,
                        "Fetch shipping zones and free-shipping thresholds for a candidate product. Shipping cost is unknown before an order exists.",
                        productIdSchema()));
        add(byName, definitions, ASK_USER, Kind.CONTROL,
                new LlmTool(ASK_USER,
                        "Ask the user at most one clarifying question in Persian, only if the answer would change the results.",
                        objectSchema(Map.of(
                                "question", Map.of("type", "string", "minLength", 1, "maxLength", 500)
                        ), List.of("question"))));
        add(byName, definitions, RECOMMEND, Kind.CONTROL,
                new LlmTool(RECOMMEND,
                        "Finalize and present the complete recommendation set (1-%d products) the user should see. Before calling, privately evaluate the whole set: relevance to the request and hard constraints, budget fit, detail-confirmed saleability, meaningful diversity of product type/use/value (not just brand, seller, price, or minor specs, and never a category-count rule), whether other relevant types were explored, evidence quality, and overall usefulness. If the set is weak or essentially similar and another useful search could improve it within the round/deadline limits, search further before finalizing; never pad with unrelated or over-budget products. Relevance comes first: for narrow or explicit same-product-type requests, similar products are allowed when their specs/use/value differ or alternatives are unavailable, and the reasons should state the limitation concisely. Each reason must be one-line Persian citing concrete supporting evidence, the product's distinct role or meaningful difference in the set, and any material tradeoff or uncertainty. Only use candidate IDs whose details were fetched and confirmed documented is_saleable=true; never claim facts absent from tool results or invent a numeric score. Keep this set self-evaluation internal and do not output chain-of-thought."
                                .formatted(config.maxRecommendations),
                        recommendSchema(config.maxRecommendations)));
        this.specs = Collections.unmodifiableMap(byName);
        this.tools = List.copyOf(definitions);
    }

    public List<LlmTool> tools() {
        return tools;
    }

    public Optional<ToolSpec> find(String name) {
        return name == null ? Optional.empty() : Optional.ofNullable(specs.get(name));
    }

    private static void add(Map<String, ToolSpec> byName, List<LlmTool> definitions,
                            String name, Kind kind, LlmTool definition) {
        byName.put(name, new ToolSpec(name, kind, definition));
        definitions.add(definition);
    }

    private static Map<String, Object> searchSchema() {
        return objectSchema(Map.of(
                "q", Map.of("type", "string", "description", "Persian search query", "minLength", 1, "maxLength", 200),
                "rows", Map.of("type", "integer", "minimum", 1, "maximum", 50, "default", 12),
                "start", Map.of("type", "integer", "minimum", 0, "maximum", 1000, "default", 0),
                "cursor", Map.of("type", "integer", "minimum", 1, "description", "Product-ID cursor from a previous listing page's next_cursor; uses GET /v2/products continuation with the same q/rows and must not be combined with a non-zero start")
        ), List.of("q"));
    }

    private static Map<String, Object> productIdSchema() {
        return objectSchema(Map.of(
                "product_id", Map.of("type", "integer", "minimum", 1)
        ), List.of("product_id"));
    }

    private static Map<String, Object> recommendSchema(int maxRecommendations) {
        Map<String, Object> recItem = new LinkedHashMap<>();
        recItem.put("type", "object");
        recItem.put("properties", Map.of(
                "product_id", Map.of("type", "integer", "minimum", 1),
                "reason", Map.of("type", "string", "description", "One-line Persian reason stating concrete evidence, this product's distinct role or meaningful difference in the set, and any material tradeoff or limitation",
                        "minLength", 1, "maxLength", 300)
        ));
        recItem.put("required", List.of("product_id", "reason"));
        recItem.put("additionalProperties", false);
        Map<String, Object> recProps = new LinkedHashMap<>();
        recProps.put("products", Map.of("type", "array", "items", recItem,
                "minItems", 1, "maxItems", maxRecommendations));
        Map<String, Object> recSchema = new LinkedHashMap<>();
        recSchema.put("type", "object");
        recSchema.put("properties", recProps);
        recSchema.put("required", List.of("products"));
        recSchema.put("additionalProperties", false);
        return recSchema;
    }

    private static Map<String, Object> objectSchema(Map<String, Object> properties, List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", required);
        schema.put("additionalProperties", false);
        return schema;
    }
}
