package com.basalam.agent;

import com.basalam.agent.AgentToolArguments.AskUser;
import com.basalam.agent.AgentToolArguments.ListCategories;
import com.basalam.agent.AgentToolArguments.ProductId;
import com.basalam.agent.AgentToolArguments.Recommend;
import com.basalam.agent.AgentToolArguments.Search;
import com.basalam.config.AppConfig;
import com.basalam.llm.LlmTool;
import com.basalam.support.TestData;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentToolCatalogTest {
    private static final String H = "ه";

    @Test
    void catalogExposesOnlySixAllowlistedToolsWithConfigDrivenSchemas() {
        AppConfig config = TestData.config().maxRecommendations(2).maxDetailFetches(4).build();
        AgentToolCatalog catalog = new AgentToolCatalog(config);

        assertEquals(
                List.of("search_products", "list_categories", "get_product_details",
                        "get_shipping_info", "ask_user", "recommend"),
                catalog.tools().stream().map(LlmTool::name).toList());
        assertEquals(AgentToolCatalog.Kind.READ, catalog.find("search_products").orElseThrow().kind());
        assertEquals(AgentToolCatalog.Kind.READ, catalog.find("list_categories").orElseThrow().kind());
        assertEquals(AgentToolCatalog.Kind.READ, catalog.find("get_product_details").orElseThrow().kind());
        assertEquals(AgentToolCatalog.Kind.READ, catalog.find("get_shipping_info").orElseThrow().kind());
        assertEquals(AgentToolCatalog.Kind.CONTROL, catalog.find("ask_user").orElseThrow().kind());
        assertEquals(AgentToolCatalog.Kind.CONTROL, catalog.find("recommend").orElseThrow().kind());
        assertTrue(catalog.find("delete_everything").isEmpty());
        assertTrue(catalog.find("SEARCH_PRODUCTS").isEmpty());
        assertTrue(catalog.find(null).isEmpty());

        LlmTool detailsTool = catalog.find("get_product_details").orElseThrow().definition();
        assertTrue(detailsTool.description().contains("4 detail fetches"));
        JsonNode detailsSchema = Json.parse(Json.write(detailsTool.parameters()));
        assertFalse(detailsSchema.path("additionalProperties").asBoolean());
        assertEquals("product_id", detailsSchema.path("required").get(0).asText());
        assertEquals(1, detailsSchema.path("properties").size());
        assertEquals(1, detailsSchema.path("properties").path("product_id").path("minimum").asInt());

        LlmTool recommendTool = catalog.find("recommend").orElseThrow().definition();
        assertTrue(recommendTool.description().contains("1-2"));
        JsonNode recommendSchema = Json.parse(Json.write(recommendTool.parameters()));
        assertFalse(recommendSchema.path("additionalProperties").asBoolean());
        JsonNode productsSchema = recommendSchema.path("properties").path("products");
        assertEquals(1, productsSchema.path("minItems").asInt());
        assertEquals(2, productsSchema.path("maxItems").asInt());
        JsonNode itemSchema = productsSchema.path("items");
        assertFalse(itemSchema.path("additionalProperties").asBoolean());
        assertEquals(2, itemSchema.path("properties").size());
        assertTrue(itemSchema.path("properties").has("product_id"));
        assertTrue(itemSchema.path("properties").has("reason"));

        JsonNode searchSchema = Json.parse(Json.write(
                catalog.find("search_products").orElseThrow().definition().parameters()));
        assertFalse(searchSchema.path("additionalProperties").asBoolean());
        JsonNode searchProps = searchSchema.path("properties");
        assertEquals(4, searchProps.size());
        assertTrue(searchProps.has("q"));
        assertTrue(searchProps.has("rows"));
        assertTrue(searchProps.has("start"));
        assertTrue(searchProps.has("cursor"));
        assertFalse(searchProps.has("category"));
        assertFalse(searchProps.has("vendor"));
        assertEquals(200, searchProps.path("q").path("maxLength").asInt());
        assertEquals(12, searchProps.path("rows").path("default").asInt());
        assertEquals(0, searchProps.path("start").path("default").asInt());
        assertEquals(1, searchProps.path("cursor").path("minimum").asInt());

        JsonNode categoriesSchema = Json.parse(Json.write(
                catalog.find("list_categories").orElseThrow().definition().parameters()));
        assertFalse(categoriesSchema.path("additionalProperties").asBoolean());
        assertTrue(categoriesSchema.path("properties").isEmpty());
    }

    @Test
    void validArgumentsPassForEveryRegisteredTool() {
        AppConfig config = TestData.config().maxRecommendations(2).build();

        Search search = assertInstanceOf(Search.class,
                AgentToolArguments.validate("search_products",
                        "{\"q\":\"  هدیه  \",\"rows\":50,\"start\":1000}", config));
        assertEquals("هدیه", search.q());
        assertEquals(50, search.rows());
        assertEquals(1000, search.start());

        Search defaults = assertInstanceOf(Search.class,
                AgentToolArguments.validate("search_products",
                        "{\"q\":\"هدیه\",\"rows\":null,\"start\":null}", config));
        assertEquals(12, defaults.rows());
        assertEquals(0, defaults.start());
        assertNull(defaults.cursor());

        assertInstanceOf(ListCategories.class,
                AgentToolArguments.validate("list_categories", "{}", config));
        assertInstanceOf(ListCategories.class,
                AgentToolArguments.validate("list_categories", null, config));
        assertInstanceOf(ListCategories.class,
                AgentToolArguments.validate("list_categories", "   ", config));

        ProductId detail = assertInstanceOf(ProductId.class,
                AgentToolArguments.validate("get_product_details", "{\"product_id\":7}", config));
        assertEquals(7, detail.productId());
        ProductId shipping = assertInstanceOf(ProductId.class,
                AgentToolArguments.validate("get_shipping_info", "{\"product_id\":9}", config));
        assertEquals(9, shipping.productId());

        AskUser ask = assertInstanceOf(AskUser.class,
                AgentToolArguments.validate("ask_user",
                        "{\"question\":\"  بودجه شما چقدر است؟  \"}", config));
        assertEquals("بودجه شما چقدر است؟", ask.question());

        String recommendJson = Json.write(Map.of("products", List.of(
                Map.of("product_id", 1, "reason", "  مناسب  "),
                Map.of("product_id", 2, "reason", "خوب"))));
        Recommend recommend = assertInstanceOf(Recommend.class,
                AgentToolArguments.validate("recommend", recommendJson, config));
        assertEquals(2, recommend.products().size());
        assertEquals(1, recommend.products().get(0).productId());
        assertEquals("مناسب", recommend.products().get(0).reason());
        assertEquals(2, recommend.products().get(1).productId());
        assertEquals("خوب", recommend.products().get(1).reason());

        Recommend multiline = assertInstanceOf(Recommend.class,
                AgentToolArguments.validate("recommend",
                        "{\"products\":[{\"product_id\":3,\"reason\":\"مناسب\\r\\nخوب\"}]}", config));
        assertEquals("مناسب خوب", multiline.products().get(0).reason());
        assertFalse(multiline.products().get(0).reason().contains("\n"));
    }

    @Test
    void rejectsUnknownToolsMalformedJsonAndNonObjects() {
        AppConfig config = TestData.config().build();
        IllegalArgumentException unknown = assertThrows(IllegalArgumentException.class,
                () -> AgentToolArguments.validate("delete_everything", "{}", config));
        assertEquals("Unknown tool", unknown.getMessage());

        for (String body : List.of(
                "not-json",
                "{\"q\":\"هدیه\"",
                "{\"q\":\"هدیه\"} {\"extra\":true}",
                "[]",
                "null",
                "\"text\"",
                "42",
                "true")) {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> AgentToolArguments.validate("search_products", body, config));
            assertEquals("Invalid JSON arguments; expected an object.", error.getMessage());
        }
        IllegalArgumentException categories = assertThrows(IllegalArgumentException.class,
                () -> AgentToolArguments.validate("list_categories", "[]", config));
        assertEquals("Invalid JSON arguments; expected an object.", categories.getMessage());
    }

    @Test
    void rejectsSearchValidationViolationsAndBoundaries() {
        AppConfig config = TestData.config().build();
        for (String body : List.of(
                "{}",
                "{\"q\":null}",
                "{\"q\":\"   \"}",
                "{\"q\":12}",
                "{\"q\":[\"هدیه\"]}",
                "{\"q\":{\"text\":\"هدیه\"}}")) {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> AgentToolArguments.validate("search_products", body, config));
            assertEquals("q must be a non-empty string", error.getMessage());
        }

        IllegalArgumentException nonPersian = assertThrows(IllegalArgumentException.class,
                () -> AgentToolArguments.validate("search_products", "{\"q\":\"gift\"}", config));
        assertEquals("search query q must be in Persian", nonPersian.getMessage());

        assertInstanceOf(Search.class, AgentToolArguments.validate("search_products",
                Json.write(Map.of("q", H.repeat(200))), config));
        IllegalArgumentException tooLong = assertThrows(IllegalArgumentException.class,
                () -> AgentToolArguments.validate("search_products",
                        Json.write(Map.of("q", H.repeat(201))), config));
        assertEquals("q is too long", tooLong.getMessage());

        for (String rows : List.of("0", "51", "\"12\"", "12.5", "true",
                "123456789012345678901234567890")) {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> AgentToolArguments.validate("search_products",
                            "{\"q\":\"هدیه\",\"rows\":" + rows + "}", config));
            assertTrue(error.getMessage().startsWith("rows must be"), error.getMessage());
        }
        assertEquals(1, ((Search) AgentToolArguments.validate("search_products",
                "{\"q\":\"هدیه\",\"rows\":1}", config)).rows());
        assertEquals(50, ((Search) AgentToolArguments.validate("search_products",
                "{\"q\":\"هدیه\",\"rows\":50}", config)).rows());

        for (String start : List.of("-1", "1001", "\"0\"", "1.5", "false",
                "123456789012345678901234567890")) {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> AgentToolArguments.validate("search_products",
                            "{\"q\":\"هدیه\",\"start\":" + start + "}", config));
            assertTrue(error.getMessage().startsWith("start must be"), error.getMessage());
        }
        assertEquals(0, ((Search) AgentToolArguments.validate("search_products",
                "{\"q\":\"هدیه\",\"start\":0}", config)).start());
        assertEquals(1000, ((Search) AgentToolArguments.validate("search_products",
                "{\"q\":\"هدیه\",\"start\":1000}", config)).start());
    }

    @Test
    void validatesCursorContinuationArgumentsStrictly() {
        AppConfig config = TestData.config().build();

        Search continuation = assertInstanceOf(Search.class,
                AgentToolArguments.validate("search_products",
                        "{\"q\":\"هدیه\",\"cursor\":302}", config));
        assertEquals(302, continuation.cursor());
        assertEquals(0, continuation.start());

        Search zeroStart = assertInstanceOf(Search.class,
                AgentToolArguments.validate("search_products",
                        "{\"q\":\"هدیه\",\"cursor\":302,\"start\":0}", config));
        assertEquals(302, zeroStart.cursor());

        for (String cursor : List.of("0", "-1", "\"302\"", "302.5", "true", "[]",
                "123456789012345678901234567890")) {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> AgentToolArguments.validate("search_products",
                            "{\"q\":\"هدیه\",\"cursor\":" + cursor + "}", config));
            assertTrue(error.getMessage().startsWith("cursor must be"), error.getMessage());
        }

        IllegalArgumentException combination = assertThrows(IllegalArgumentException.class,
                () -> AgentToolArguments.validate("search_products",
                        "{\"q\":\"هدیه\",\"cursor\":302,\"start\":1}", config));
        assertTrue(combination.getMessage().contains("non-zero start"));
    }

    @Test
    void rejectsUnknownFieldsForAllTools() {
        AppConfig config = TestData.config().build();
        for (String tool : List.of("search_products", "list_categories",
                "get_product_details", "get_shipping_info", "ask_user")) {
            String args = switch (tool) {
                case "search_products" -> "{\"q\":\"هدیه\",\"filter\":\"x\"}";
                case "list_categories" -> "{\"extra\":1}";
                case "get_product_details", "get_shipping_info" ->
                        "{\"product_id\":1,\"extra\":true}";
                default -> "{\"question\":\"بودجه؟\",\"extra\":1}";
            };
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> AgentToolArguments.validate(tool, args, config));
            assertTrue(error.getMessage().contains("Unknown field"), error.getMessage());
            assertTrue(error.getMessage().contains("extra") || error.getMessage().contains("filter"),
                    error.getMessage());
        }

        IllegalArgumentException top = assertThrows(IllegalArgumentException.class,
                () -> AgentToolArguments.validate("recommend",
                        "{\"products\":[{\"product_id\":1,\"reason\":\"مناسب\"}],\"extra\":1}", config));
        assertTrue(top.getMessage().contains("Unknown field 'extra'"));

        IllegalArgumentException item = assertThrows(IllegalArgumentException.class,
                () -> AgentToolArguments.validate("recommend",
                        "{\"products\":[{\"product_id\":1,\"reason\":\"مناسب\",\"score\":5}]}", config));
        assertTrue(item.getMessage().contains("Unknown field 'score'"));
    }

    @Test
    void validatesProductIdFieldsStrictly() {
        AppConfig config = TestData.config().build();
        for (String tool : List.of("get_product_details", "get_shipping_info")) {
            for (String body : List.of(
                    "{}",
                    "{\"product_id\":null}",
                    "{\"product_id\":0}",
                    "{\"product_id\":-5}",
                    "{\"product_id\":\"1\"}",
                    "{\"product_id\":1.0}",
                    "{\"product_id\":true}",
                    "{\"product_id\":[]}",
                    "{\"product_id\":123456789012345678901234567890}")) {
                IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                        () -> AgentToolArguments.validate(tool, body, config));
                assertEquals("product_id must be a positive integer", error.getMessage());
            }
            assertEquals(1, ((ProductId) AgentToolArguments.validate(tool,
                    "{\"product_id\":1}", config)).productId());
            assertEquals(Long.MAX_VALUE, ((ProductId) AgentToolArguments.validate(tool,
                    "{\"product_id\":" + Long.MAX_VALUE + "}", config)).productId());
        }
    }

    @Test
    void validatesAskUserQuestionStrictly() {
        AppConfig config = TestData.config().build();
        for (String body : List.of(
                "{}",
                "{\"question\":null}",
                "{\"question\":\"   \"}",
                "{\"question\":123}")) {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> AgentToolArguments.validate("ask_user", body, config));
            assertEquals("question must be a non-empty string", error.getMessage());
        }
        IllegalArgumentException nonPersian = assertThrows(IllegalArgumentException.class,
                () -> AgentToolArguments.validate("ask_user", "{\"question\":\"Why?\"}", config));
        assertEquals("question must be in Persian", nonPersian.getMessage());

        assertInstanceOf(AskUser.class, AgentToolArguments.validate("ask_user",
                Json.write(Map.of("question", H.repeat(500))), config));
        IllegalArgumentException tooLong = assertThrows(IllegalArgumentException.class,
                () -> AgentToolArguments.validate("ask_user",
                        Json.write(Map.of("question", H.repeat(501))), config));
        assertEquals("question is too long", tooLong.getMessage());
    }

    @Test
    void validatesRecommendStrictlyIncludingNestedItemsAndConfiguredLimit() {
        AppConfig config = TestData.config().maxRecommendations(2).build();
        for (String body : List.of(
                "{}",
                "{\"products\":null}",
                "{\"products\":{}}",
                "{\"products\":\"x\"}")) {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> AgentToolArguments.validate("recommend", body, config));
            assertEquals("products array is required", error.getMessage());
        }

        IllegalArgumentException empty = assertThrows(IllegalArgumentException.class,
                () -> AgentToolArguments.validate("recommend", "{\"products\":[]}", config));
        assertEquals("products must be a non-empty array", empty.getMessage());

        String three = Json.write(Map.of("products", List.of(
                Map.of("product_id", 1, "reason", "مناسب"),
                Map.of("product_id", 2, "reason", "خوب"),
                Map.of("product_id", 3, "reason", "ارزان"))));
        IllegalArgumentException tooMany = assertThrows(IllegalArgumentException.class,
                () -> AgentToolArguments.validate("recommend", three, config));
        assertEquals("at most 2 products may be recommended", tooMany.getMessage());

        IllegalArgumentException nonObject = assertThrows(IllegalArgumentException.class,
                () -> AgentToolArguments.validate("recommend", "{\"products\":[\"x\"]}", config));
        assertEquals("each recommendation must be an object", nonObject.getMessage());

        for (String productId : List.of(
                "", "\"product_id\":null,", "\"product_id\":0,", "\"product_id\":-1,",
                "\"product_id\":\"1\",", "\"product_id\":1.0,", "\"product_id\":true,",
                "\"product_id\":123456789012345678901234567890,")) {
            String body = "{\"products\":[{" + productId + "\"reason\":\"مناسب\"}]}";
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> AgentToolArguments.validate("recommend", body, config));
            assertEquals("each recommendation needs a positive integer product_id", error.getMessage());
        }

        String duplicate = Json.write(Map.of("products", List.of(
                Map.of("product_id", 1, "reason", "مناسب"),
                Map.of("product_id", 1, "reason", "خوب"))));
        IllegalArgumentException duplicateError = assertThrows(IllegalArgumentException.class,
                () -> AgentToolArguments.validate("recommend", duplicate, config));
        assertEquals("duplicate product_id in recommendations", duplicateError.getMessage());

        for (String item : List.of(
                "{\"product_id\":1}",
                "{\"product_id\":1,\"reason\":null}",
                "{\"product_id\":1,\"reason\":\"   \"}",
                "{\"product_id\":1,\"reason\":12}",
                "{\"product_id\":1,\"reason\":\"" + H.repeat(301) + "\"}")) {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> AgentToolArguments.validate("recommend",
                            "{\"products\":[" + item + "]}", config));
            assertEquals("each recommendation needs a one-line reason (max 300 chars)", error.getMessage());
        }

        IllegalArgumentException nonPersianReason = assertThrows(IllegalArgumentException.class,
                () -> AgentToolArguments.validate("recommend",
                        "{\"products\":[{\"product_id\":1,\"reason\":\"good\"}]}", config));
        assertEquals("recommendation reason must be in Persian", nonPersianReason.getMessage());

        Recommend validBoundary = assertInstanceOf(Recommend.class,
                AgentToolArguments.validate("recommend",
                        Json.write(Map.of("products", List.of(
                                Map.of("product_id", 1, "reason", H.repeat(300)),
                                Map.of("product_id", 2, "reason", "خوب")))), config));
        assertEquals(2, validBoundary.products().size());
    }

    @Test
    void validationErrorsDoNotEchoSensitiveInvalidValues() {
        AppConfig config = TestData.config().build();
        String secret = "SUPER_SECRET_TOKEN_VALUE";
        IllegalArgumentException tooLong = assertThrows(IllegalArgumentException.class,
                () -> AgentToolArguments.validate("search_products",
                        Json.write(Map.of("q", H + secret.repeat(20))), config));
        assertFalse(tooLong.getMessage().contains(secret));

        IllegalArgumentException unknownField = assertThrows(IllegalArgumentException.class,
                () -> AgentToolArguments.validate("list_categories",
                        Json.write(Map.of(secret, 1)), config));
        assertFalse(unknownField.getMessage().length() > 140);
    }
}
