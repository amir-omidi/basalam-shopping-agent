package com.basalam;

import com.basalam.agent.AgentSession;
import com.basalam.agent.AgentState;
import com.basalam.agent.ShoppingAgent;
import com.basalam.basalam.BasalamException;
import com.basalam.basalam.HttpBasalamApi;
import com.basalam.basalam.ProductSearchPage;
import com.basalam.checkout.PaymentAttemptLog;
import com.basalam.checkout.PaymentService;
import com.basalam.config.AppConfig;
import com.basalam.config.PriceUnit;
import com.basalam.model.Category;
import com.basalam.model.CustomerOrder;
import com.basalam.model.Invoice;
import com.basalam.model.PaymentCallResult;
import com.basalam.model.Product;
import com.basalam.model.ProductAttribute;
import com.basalam.model.ProductVariant;
import com.basalam.model.ShippingInfo;
import com.basalam.model.UserProfile;
import com.basalam.support.FakeLlmClient;
import com.basalam.support.RecordingGateway;
import com.basalam.support.TestData;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpBasalamApiTest {
    @TempDir
    Path tempDir;
    private HttpServer server;
    private final List<Recorded> requests = Collections.synchronizedList(new ArrayList<>());
    private final Map<String, Responder> responders = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> hits = new ConcurrentHashMap<>();

    @FunctionalInterface
    interface Responder {
        Response respond(HttpExchange exchange, String body) throws IOException;
    }

    record Response(int status, String body, long delayMs) {}

    record Recorded(String method, String path, String query, String auth, String body,
                    String withOutVendor, String accept, String contentType, String userAgent) {}

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String body;
            try (InputStream in = exchange.getRequestBody()) {
                body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            requests.add(new Recorded(
                    exchange.getRequestMethod(),
                    path,
                    exchange.getRequestURI().getRawQuery(),
                    exchange.getRequestHeaders().getFirst("Authorization"),
                    body,
                    exchange.getRequestHeaders().getFirst("with-out-vendor"),
                    exchange.getRequestHeaders().getFirst("Accept"),
                    exchange.getRequestHeaders().getFirst("Content-Type"),
                    exchange.getRequestHeaders().getFirst("User-Agent")));
            hits.computeIfAbsent(path, k -> new AtomicInteger()).incrementAndGet();
            Responder responder = responders.get(exchange.getRequestMethod() + " " + path);
            Response response;
            if (responder == null) {
                response = new Response(404, "{\"detail\":\"not found\"}", 0);
            } else {
                try {
                    response = responder.respond(exchange, body);
                } catch (Exception e) {
                    response = new Response(500, "{\"detail\":\"handler error\"}", 0);
                }
            }
            if (response.delayMs() > 0) {
                try { Thread.sleep(response.delayMs()); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            }
            byte[] bytes = response.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            try {
                exchange.sendResponseHeaders(response.status(), bytes.length);
                exchange.getResponseBody().write(bytes);
            } catch (IOException ignored) {
                // Client may have timed out.
            } finally {
                exchange.close();
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    private HttpBasalamApi api(int maxRetries, int requestTimeoutMs) {
        return api(maxRetries, requestTimeoutMs, "test-token-not-real", "");
    }

    private HttpBasalamApi api(int maxRetries, int requestTimeoutMs, String token, String refreshToken) {
        AppConfig config = TestData.config()
                .basalamBaseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .basalamToken(token)
                .basalamRefreshToken(refreshToken)
                .priceUnit(PriceUnit.TOMAN)
                .httpMaxRetries(maxRetries)
                .httpConnectTimeoutMs(500)
                .httpRequestTimeoutMs(requestTimeoutMs)
                .build();
        return new HttpBasalamApi(config);
    }

    private void respond(String method, String path, int status, String body) {
        responders.put(method + " " + path, (ex, reqBody) -> new Response(status, body, 0));
    }

    private static String fixture(String name) {
        try (InputStream in = HttpBasalamApiTest.class.getResourceAsStream("/fixtures/" + name)) {
            if (in == null) throw new IllegalStateException("missing fixture " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void searchFallsBackToListingWhenSearchShapeIsEmpty() {
        respond("POST", "/v1/products/search", 200, "{}");
        respond("GET", "/v2/products", 200, fixture("products_search_fallback.json"));
        HttpBasalamApi api = api(1, 2000);

        List<Product> products = api.searchProducts("فنجان", 5, 0);

        assertEquals(1, products.size());
        Product p = products.get(0);
        assertEquals(101L, p.id());
        assertEquals("فنجان سرامیکی دست‌ساز", p.title());
        assertEquals(250_000L, p.price());
        assertEquals(250_000L, p.primaryPrice());
        assertNull(p.discount());
        assertNull(p.description());
        assertNull(p.published());
        assertNull(p.variants());
        assertEquals(4.6, p.rating());
        assertEquals(7, p.inventory());
        assertEquals("فروشگاه نمونه", p.vendorName());
        assertEquals("خانه", p.categoryTitle());
        assertEquals("https://basalam.com/p/101", p.productUrl());
        assertEquals("https://example.test/p/101.jpg", p.imageUrl());
        assertFalse(p.isOutOfStock());
        assertFalse(p.isUnsaleable());
        assertEquals(2, requests.size());

        Recorded search = requests.get(0);
        assertEquals("POST", search.method());
        assertEquals("/v1/products/search", search.path());
        assertNull(search.query());
        assertEquals("Bearer test-token-not-real", search.auth());
        assertEquals("application/json", search.accept());
        assertEquals("application/json", search.contentType());
        assertEquals("basalam-shopping-agent/1.0", search.userAgent());
        JsonNode searchBody = Json.parse(search.body());
        assertEquals(3, searchBody.size());
        assertEquals("فنجان", searchBody.get("q").asText());
        assertEquals(5, searchBody.get("rows").asInt());
        assertEquals(0, searchBody.get("start").asInt());
        assertFalse(searchBody.has("filters"));
        assertFalse(searchBody.has("spellCheck"));

        Recorded fallback = requests.get(1);
        assertEquals("GET", fallback.method());
        assertEquals("/v2/products", fallback.path());
        assertTrue(fallback.query().matches("product_title=[^&]+&per_page=5&sort=id:desc"));
        assertFalse(fallback.query().contains("cursor"));
        assertFalse(fallback.query().contains("start"));
        assertEquals("Bearer test-token-not-real", fallback.auth());
        assertEquals("application/json", fallback.accept());
        assertNull(fallback.contentType());
    }

    @Test
    void searchProductUrlsRequireValidBasalamStorefrontHostAndNeverGuessMissingUrls() {
        respond("POST", "/v1/products/search", 200, """
                {"products":[
                  {"id":7001,"title":"Valid","price":1000,"url":"https://basalam.com/p/7001"},
                  {"id":7002,"title":"Valid www","price":1000,"url":"https://www.basalam.com/p/7002?variant=2"},
                  {"id":7003,"title":"Missing url","price":1000},
                  {"id":7004,"title":"Malformed","price":1000,"url":"not a url"},
                  {"id":7005,"title":"Untrusted host","price":1000,"url":"https://basalam.com.evil.example/p/7005"},
                  {"id":7006,"title":"Root only","price":1000,"url":"https://basalam.com/"}
                ]}
                """);
        HttpBasalamApi api = api(0, 2000);

        List<Product> products = api.searchProducts("ماگ", 10, 0);

        assertEquals(6, products.size());
        assertEquals("https://basalam.com/p/7001", products.get(0).productUrl());
        assertEquals("https://www.basalam.com/p/7002?variant=2", products.get(1).productUrl());
        assertNull(products.get(2).productUrl());
        assertNull(products.get(3).productUrl());
        assertNull(products.get(4).productUrl());
        assertNull(products.get(5).productUrl());
        assertEquals(1, requests.size());
    }

    @Test
    void searchRejectsInvalidInputsBeforeNetwork() {
        HttpBasalamApi api = api(0, 2000);

        assertThrows(IllegalArgumentException.class, () -> api.searchProducts(null, 5, 0));
        assertThrows(IllegalArgumentException.class, () -> api.searchProducts("   ", 5, 0));
        assertThrows(IllegalArgumentException.class, () -> api.searchProducts("x".repeat(201), 5, 0));
        assertThrows(IllegalArgumentException.class, () -> api.searchProducts("فنجان", 0, 0));
        assertThrows(IllegalArgumentException.class, () -> api.searchProducts("فنجان", 51, 0));
        assertThrows(IllegalArgumentException.class, () -> api.searchProducts("فنجان", 5, -1));
        assertThrows(IllegalArgumentException.class, () -> api.searchProducts("فنجان", 5, 1001));
        assertTrue(requests.isEmpty());
        assertTrue(hits.isEmpty());
    }

    @Test
    void searchAcceptsBoundaryValuesAndSendsTrimmedQuery() {
        respond("POST", "/v1/products/search", 200, fixture("products_search_fallback.json"));
        HttpBasalamApi api = api(0, 2000);
        String paddedQuery = "  " + "x".repeat(200) + "  ";

        List<Product> min = api.searchProducts(paddedQuery, 1, 0);
        List<Product> max = api.searchProducts(paddedQuery, 50, 1000);

        assertEquals(1, min.size());
        assertEquals(1, max.size());
        assertEquals(2, requests.size());
        JsonNode firstBody = Json.parse(requests.get(0).body());
        assertEquals(200, firstBody.get("q").asText().length());
        assertEquals("x".repeat(200), firstBody.get("q").asText());
        assertEquals(1, firstBody.get("rows").asInt());
        assertEquals(0, firstBody.get("start").asInt());
        JsonNode secondBody = Json.parse(requests.get(1).body());
        assertEquals(50, secondBody.get("rows").asInt());
        assertEquals(1000, secondBody.get("start").asInt());
        assertFalse(hits.containsKey("/v2/products"));
    }

    @Test
    void searchMalformedJsonFailsClosedWithoutFallbackOrTokenLeak() {
        respond("GET", "/v2/products", 200, fixture("products_search_fallback.json"));
        HttpBasalamApi api = api(0, 2000);

        for (String malformed : List.of("{not-json test-token-not-real", "")) {
            requests.clear();
            hits.clear();
            respond("POST", "/v1/products/search", 200, malformed);
            BasalamException error = assertThrows(BasalamException.class, () -> api.searchProducts("فنجان", 5, 0));
            assertEquals(BasalamException.Kind.PARSE, error.kind());
            assertEquals(1, requests.size());
            assertFalse(hits.containsKey("/v2/products"));
            assertFalse(error.getMessage().contains("test-token-not-real"));
            assertFalse(error.getMessage().contains("not-json"));
        }
    }

    @Test
    void searchUnrecognizedResponsesFailClosedWithoutFallback() {
        respond("GET", "/v2/products", 200, fixture("products_search_fallback.json"));
        HttpBasalamApi api = api(0, 2000);

        for (String body : List.of(
                "{\"unexpected\":\"value\"}",
                "{\"data\":\"not-an-array\"}",
                "{\"data\":[{\"product_id\":101,\"name\":\"legacy alias\"}]}",
                "{\"data\":[] , \"items\":\"bad\"}",
                "null",
                "123")) {
            requests.clear();
            hits.clear();
            respond("POST", "/v1/products/search", 200, body);
            BasalamException error = assertThrows(BasalamException.class, () -> api.searchProducts("فنجان", 5, 0));
            assertEquals(BasalamException.Kind.PARSE, error.kind());
            assertEquals(1, requests.size());
            assertFalse(hits.containsKey("/v2/products"));
            assertFalse(error.getMessage().contains("legacy alias"));
        }
    }

    @Test
    void searchRecognizedEmptyResponsesTriggerDocumentedFallback() {
        respond("GET", "/v2/products", 200, "{\"data\":[]}");
        HttpBasalamApi api = api(0, 2000);

        for (String emptyBody : List.of("{}", "[]", "{\"data\":[]}")) {
            requests.clear();
            hits.clear();
            respond("POST", "/v1/products/search", 200, emptyBody);
            List<Product> products = api.searchProducts("فنجان", 5, 10);
            assertTrue(products.isEmpty());
            assertEquals(2, requests.size());
            assertEquals(1, hits.get("/v2/products").get());
            Recorded fallback = requests.get(1);
            assertTrue(fallback.query().matches("product_title=[^&]+&per_page=5&sort=id:desc"));
            assertFalse(fallback.query().contains("cursor"));
            assertFalse(fallback.query().contains("start"));
        }
    }

    @Test
    void searchExplicitEmptyProductsArrayIsLegitimateEmptyWithoutFallback() {
        respond("GET", "/v2/products", 200, fixture("products_search_fallback.json"));
        HttpBasalamApi api = api(0, 2000);

        for (String emptyBody : List.of(
                "{\"products\":[]}",
                "{\"products\":[],\"meta\":{\"count\":0},\"metadata\":{},\"facets\":[]}")) {
            requests.clear();
            hits.clear();
            respond("POST", "/v1/products/search", 200, emptyBody);
            ProductSearchPage page = api.searchProductsPage("فنجان", 5, 10);
            assertTrue(page.products().isEmpty());
            assertNull(page.nextCursor());
            assertFalse(page.fallback());
            assertEquals(1, requests.size());
            assertEquals(0, hits.getOrDefault("/v2/products", new AtomicInteger()).get());
        }
    }

    @Test
    void searchParsesObservedLiveSearchProductsEnvelope() {
        respond("POST", "/v1/products/search", 200, fixture("synthetic_products_search_live_shape.json"));
        HttpBasalamApi api = api(0, 2000);

        ProductSearchPage page = api.searchProductsPage("ماگ", 5, 0);

        assertFalse(page.fallback());
        assertNull(page.nextCursor());
        assertEquals(2, page.products().size());
        assertEquals(1, requests.size());
        assertEquals(0, hits.getOrDefault("/v2/products", new AtomicInteger()).get());
        Recorded search = requests.get(0);
        assertEquals("POST", search.method());
        assertEquals("/v1/products/search", search.path());
        JsonNode searchBody = Json.parse(search.body());
        assertEquals(3, searchBody.size());
        assertEquals("ماگ", searchBody.get("q").asText());
        assertEquals(5, searchBody.get("rows").asInt());
        assertEquals(0, searchBody.get("start").asInt());

        Product first = page.products().get(0);
        assertEquals(9101L, first.id());
        assertEquals("Synthetic Live Shape Mug", first.title());
        assertEquals(185_000L, first.price());
        assertEquals(210_000L, first.primaryPrice());
        assertNull(first.discount());
        assertEquals(4.4, first.rating());
        assertEquals(18, first.reviewCount());
        assertEquals(6, first.inventory());
        assertEquals(Boolean.TRUE, first.canAddToCart());
        assertFalse(first.inventoryDetailConfirmed());
        assertFalse(first.variantStockDetailConfirmed());
        assertFalse(first.canAddToCartDetailConfirmed());
        assertFalse(first.showableDetailConfirmed());
        assertFalse(first.availableDetailConfirmed());
        assertFalse(first.publishedDetailConfirmed());
        assertNull(first.saleable());
        assertEquals("unknown", first.saleabilityStatus());
        assertNull(first.showable());
        assertEquals(Boolean.TRUE, first.available());
        assertNull(first.published());
        assertEquals(Boolean.FALSE, first.hasVariation());
        assertNull(first.hasSelectableVariation());
        assertEquals("https://example.test/synthetic/9101-medium.jpg", first.imageUrl());
        assertNull(first.productUrl());
        assertEquals("Synthetic Live Vendor", first.vendorName());
        assertEquals(91L, first.vendorId());
        assertEquals("Synthetic Live Category", first.categoryTitle());
        assertEquals(2, first.preparationDays());
        assertEquals(Boolean.TRUE, first.freeShipping());
        assertNull(first.summary());
        assertNull(first.description());
        assertNull(first.variants());
        assertNull(first.attributes());
        assertNull(first.attributeGroups());
        assertFalse(first.detailLoaded());

        Product second = page.products().get(1);
        assertEquals(9102L, second.id());
        assertEquals("Synthetic Live Shape Minimal", second.title());
        assertEquals(99_000L, second.price());
        assertNull(second.primaryPrice());
        assertNull(second.rating());
        assertNull(second.reviewCount());
        assertEquals(0, second.inventory());
        assertEquals(Boolean.FALSE, second.canAddToCart());
        assertNull(second.saleable());
        assertEquals("unknown", second.saleabilityStatus());
        assertNull(second.showable());
        assertEquals(Boolean.FALSE, second.available());
        assertEquals(Boolean.TRUE, second.hasVariation());
        assertNull(second.imageUrl());
        assertEquals("Synthetic Minimal Vendor", second.vendorName());
        assertEquals(92L, second.vendorId());
        assertNull(second.categoryTitle());
        assertEquals(0, second.preparationDays());
        assertEquals(Boolean.FALSE, second.freeShipping());
    }

    @Test
    void searchLiveProductsEnvelopeFailsClosedForMalformedProducts() {
        respond("GET", "/v2/products", 200, fixture("products_search_fallback.json"));
        HttpBasalamApi api = api(0, 2000);

        for (String body : List.of(
                "{\"products\":null}",
                "{\"products\":\"not-an-array\"}",
                "{\"products\":{}}",
                "{\"products\":[null]}",
                "{\"products\":[123]}",
                "{\"products\":[{\"id\":0,\"name\":\"invalid id\"}]}",
                "{\"products\":[{\"id\":1}]}")) {
            requests.clear();
            hits.clear();
            respond("POST", "/v1/products/search", 200, body);
            BasalamException error = assertThrows(BasalamException.class,
                    () -> api.searchProductsPage("ماگ", 5, 0));
            assertEquals(BasalamException.Kind.PARSE, error.kind());
            assertEquals(1, requests.size());
            assertFalse(hits.containsKey("/v2/products"));
            assertFalse(error.getMessage().contains("invalid id"));
        }
    }

    @Test
    void searchLiveProductsEnvelopeParsesValidEntriesAndPrefersTitleOverName() {
        respond("POST", "/v1/products/search", 200, """
                {"products":[
                  {"id":9201,"name":"Name only","price":1000},
                  {"id":9202,"title":"Title wins","name":"Name ignored","price":2000},
                  {"id":9203,"title":"List-style title","price":3000},
                  {"id":0,"name":"Invalid id skipped"},
                  {"name":"Missing id skipped"},
                  null
                ],"meta":{"count":6}}
                """);
        HttpBasalamApi api = api(0, 2000);

        List<Product> products = api.searchProducts("ماگ", 5, 0);

        assertEquals(3, products.size());
        assertEquals(9201L, products.get(0).id());
        assertEquals("Name only", products.get(0).title());
        assertEquals(9202L, products.get(1).id());
        assertEquals("Title wins", products.get(1).title());
        assertEquals(9203L, products.get(2).id());
        assertEquals("List-style title", products.get(2).title());
        assertEquals(1, requests.size());
        assertFalse(hits.containsKey("/v2/products"));
    }

    @Test
    void listResponseStillRequiresDocumentedTitleField() {
        respond("GET", "/v2/products", 200,
                "{\"data\":[{\"id\":9301,\"name\":\"List name only\",\"price\":1000}]}");
        HttpBasalamApi api = api(0, 2000);

        BasalamException error = assertThrows(BasalamException.class,
                () -> api.listProductsByCursor("فنجان", 5, 302));
        assertEquals(BasalamException.Kind.PARSE, error.kind());
        assertFalse(error.getMessage().contains("List name only"));
    }

    @Test
    void fallbackParsesDocumentedCursorResponseAndBoundsWithoutConvertingStartToCursor() {
        respond("GET", "/v2/products", 200, fixture("products_v2_cursor.json"));
        HttpBasalamApi api = api(0, 2000);

        for (int rows : List.of(1, 50)) {
            requests.clear();
            hits.clear();
            respond("POST", "/v1/products/search", 200, "{}");
            List<Product> products = api.searchProducts("فنجان", rows, 1000);
            assertEquals(1, products.size());
            Product p = products.get(0);
            assertEquals(202L, p.id());
            assertEquals("Cursor Product", p.title());
            assertEquals(123_000L, p.price());
            assertEquals("https://example.test/202-md.jpg", p.imageUrl());
            assertEquals("Cursor Vendor", p.vendorName());
            assertEquals("Cursor Category", p.categoryTitle());
            assertEquals("https://basalam.com/p/202", p.productUrl());
            assertEquals(2, requests.size());
            Recorded fallback = requests.get(1);
            assertTrue(fallback.query().matches("product_title=[^&]+&per_page=" + rows + "&sort=id:desc"));
            assertFalse(fallback.query().contains("cursor"));
            assertFalse(fallback.query().contains("start"));
        }
    }

    @Test
    void fallbackMalformedOrUnrecognizedResponsesFailClosed() {
        respond("POST", "/v1/products/search", 200, "{}");
        HttpBasalamApi api = api(0, 2000);

        for (String body : List.of(
                "{not-json test-token-not-real",
                "",
                "{}",
                "{\"foo\":[]}",
                "{\"data\":\"bad\"}",
                "{\"data\":[{\"product_id\":1,\"name\":\"legacy alias\"}]}")) {
            requests.clear();
            hits.clear();
            respond("GET", "/v2/products", 200, body);
            BasalamException error = assertThrows(BasalamException.class, () -> api.searchProducts("فنجان", 5, 0));
            assertEquals(BasalamException.Kind.PARSE, error.kind());
            assertEquals(2, requests.size());
            assertFalse(error.getMessage().contains("test-token-not-real"));
            assertFalse(error.getMessage().contains("legacy alias"));
        }
    }

    @Test
    void searchHttpAndAuthErrorsDoNotTriggerFallback() {
        respond("GET", "/v2/products", 200, fixture("products_search_fallback.json"));
        HttpBasalamApi api = api(0, 2000);

        for (int status : List.of(401, 403, 404, 422, 500)) {
            requests.clear();
            hits.clear();
            respond("POST", "/v1/products/search", status,
                    "{\"detail\":\"error test-token-not-real\"}");
            BasalamException error = assertThrows(BasalamException.class, () -> api.searchProducts("فنجان", 5, 0));
            BasalamException.Kind expected = status == 401 ? BasalamException.Kind.AUTH
                    : status == 403 ? BasalamException.Kind.FORBIDDEN
                    : BasalamException.Kind.HTTP;
            assertEquals(expected, error.kind());
            assertEquals(status, error.statusCode());
            assertEquals(1, requests.size());
            assertFalse(hits.containsKey("/v2/products"));
            assertFalse(error.getMessage().contains("test-token-not-real"));
        }
    }

    @Test
    void parsesDocumentedProductListFieldsFromSyntheticCursorFixture() {
        respond("POST", "/v1/products/search", 200, "{}");
        respond("GET", "/v2/products", 200, fixture("synthetic_products_v2_documented.json"));
        HttpBasalamApi api = api(0, 2000);

        List<Product> products = api.searchProducts("synthetic", 2, 0);

        assertEquals(2, products.size());
        Product first = products.get(0);
        assertEquals(301L, first.id());
        assertEquals("Synthetic List Product", first.title());
        assertEquals(150_000L, first.price());
        assertEquals(170_000L, first.primaryPrice());
        assertNotNull(first.discount());
        assertEquals(20_000L, first.discount().get("amount").asLong());
        assertEquals(11.76, first.discount().get("percent").asDouble());
        assertEquals("synthetic", first.discount().get("label").asText());
        assertEquals(4.5, first.rating());
        assertEquals(8, first.reviewCount());
        assertEquals(6, first.inventory());
        assertEquals(Boolean.TRUE, first.canAddToCart());
        assertFalse(first.inventoryDetailConfirmed());
        assertFalse(first.variantStockDetailConfirmed());
        assertFalse(first.canAddToCartDetailConfirmed());
        assertFalse(first.showableDetailConfirmed());
        assertFalse(first.availableDetailConfirmed());
        assertFalse(first.publishedDetailConfirmed());
        assertNull(first.saleable());
        assertNull(first.showable());
        assertNull(first.available());
        assertEquals(Boolean.TRUE, first.published());
        assertEquals(Boolean.FALSE, first.hasVariation());
        assertNull(first.hasSelectableVariation());
        assertEquals("https://example.test/synthetic/301-md.jpg", first.imageUrl());
        assertEquals("https://basalam.com/p/301", first.productUrl());
        assertEquals("Synthetic List Vendor", first.vendorName());
        assertEquals(31L, first.vendorId());
        assertEquals("Synthetic List Category", first.categoryTitle());
        assertEquals(2, first.preparationDays());
        assertNull(first.freeShipping());
        assertNull(first.shippingIllegalIran());
        assertNull(first.shippingIllegalSameCity());
        assertEquals("Synthetic list summary", first.summary());
        assertEquals("Synthetic list description", first.description());
        assertNull(first.variants());
        assertFalse(first.detailLoaded());

        Product second = products.get(1);
        assertEquals(302L, second.id());
        assertEquals(0L, second.price());
        assertNull(second.primaryPrice());
        assertNull(second.discount());
        assertNull(second.rating());
        assertNull(second.reviewCount());
        assertEquals(0, second.inventory());
        assertEquals(Boolean.FALSE, second.canAddToCart());
        assertEquals(Boolean.FALSE, second.published());
        assertEquals(Boolean.TRUE, second.hasVariation());
        assertNull(second.hasSelectableVariation());
        assertNull(second.summary());
        assertNull(second.description());
        assertNull(second.preparationDays());
        assertNull(second.productUrl());
        assertNull(second.imageUrl());
    }

    @Test
    void parsesSaleableOnlyFromDocumentedDetailResponse() {
        respond("POST", "/v1/products/search", 200, "{}");
        respond("GET", "/v2/products", 200, """
                {"data":[{"id":801,"title":"List with undocumented flag","price":1000,
                  "is_saleable":true,"is_showable":true,"is_available":true}]}
                """);
        HttpBasalamApi api = api(0, 2000);

        Product list = api.searchProducts("synthetic", 1, 0).get(0);
        assertNull(list.saleable());
        assertEquals("unknown", list.saleabilityStatus());

        respond("GET", "/v1/products/801", 200, """
                {"id":801,"title":"Detail without flag","price":1000}
                """);
        Product detailUnknown = api.getProductDetails(801);
        assertNull(detailUnknown.saleable());
        assertEquals("unknown", detailUnknown.saleabilityStatus());

        respond("GET", "/v1/products/802", 200, """
                {"id":802,"title":"Detail false","price":1000,"is_saleable":false}
                """);
        Product detailFalse = api.getProductDetails(802);
        assertEquals(Boolean.FALSE, detailFalse.saleable());
        assertEquals("confirmed_unsaleable", detailFalse.saleabilityStatus());

        respond("GET", "/v1/products/803", 200, """
                {"id":803,"title":"Detail true","price":1000,"is_saleable":true}
                """);
        Product detailTrue = api.getProductDetails(803);
        assertEquals(Boolean.TRUE, detailTrue.saleable());
        assertEquals("confirmed_saleable", detailTrue.saleabilityStatus());
    }

    @Test
    void searchPageReturnsSearchProductsWithoutListingFallbackMetadata() {
        respond("POST", "/v1/products/search", 200, """
                {"data":[{"id":810,"title":"Search Product","price":5000,"is_saleable":true}]}
                """);
        HttpBasalamApi api = api(0, 2000);

        ProductSearchPage page = api.searchProductsPage("کتاب", 5, 10);

        assertFalse(page.fallback());
        assertNull(page.nextCursor());
        assertEquals(1, page.products().size());
        assertNull(page.products().get(0).saleable());
        assertEquals("unknown", page.products().get(0).saleabilityStatus());
        assertEquals(1, requests.size());
        assertEquals(0, hits.getOrDefault("/v2/products", new AtomicInteger()).get());
    }

    @Test
    void searchPageExposesFallbackCursorAndDoesNotAutoPaginate() {
        respond("POST", "/v1/products/search", 200, "{}");
        respond("GET", "/v2/products", 200, fixture("synthetic_products_v2_documented.json"));
        HttpBasalamApi api = api(0, 2000);

        ProductSearchPage page = api.searchProductsPage("synthetic", 2, 500);

        assertTrue(page.fallback());
        assertEquals(302, page.nextCursor());
        assertEquals(2, page.products().size());
        assertEquals(2, requests.size());
        assertEquals(1, hits.get("/v2/products").get());
        Recorded fallback = requests.get(1);
        assertTrue(fallback.query().matches("product_title=[^&]+&per_page=2&sort=id:desc"));
        assertFalse(fallback.query().contains("cursor"));
        assertFalse(fallback.query().contains("start"));
    }

    @Test
    void fallbackParsesNullableCursorMetadataAndRejectsMalformedNextCursor() {
        respond("POST", "/v1/products/search", 200, "{}");
        HttpBasalamApi api = api(0, 2000);

        respond("GET", "/v2/products", 200,
                "{\"data\":null,\"next_cursor\":null,\"per_page\":10,\"result_count\":0}");
        ProductSearchPage emptyNullData = api.searchProductsPage("فنجان", 5, 0);
        assertTrue(emptyNullData.fallback());
        assertTrue(emptyNullData.products().isEmpty());
        assertNull(emptyNullData.nextCursor());

        respond("GET", "/v2/products", 200, "{\"data\":[],\"next_cursor\":777}");
        ProductSearchPage emptyWithCursor = api.searchProductsPage("فنجان", 5, 0);
        assertTrue(emptyWithCursor.products().isEmpty());
        assertEquals(777, emptyWithCursor.nextCursor());

        for (String cursor : List.of("\"777\"", "1.5", "true", "[]", "{}", "0", "-5")) {
            respond("GET", "/v2/products", 200,
                    "{\"data\":[{\"id\":1,\"title\":\"x\"}],\"next_cursor\":" + cursor + "}");
            BasalamException error = assertThrows(BasalamException.class,
                    () -> api.searchProductsPage("فنجان", 5, 0));
            assertEquals(BasalamException.Kind.PARSE, error.kind());
        }
    }

    @Test
    void cursorContinuationUsesDocumentedCursorAndPreservesListingFilters() {
        respond("GET", "/v2/products", 200, """
                {"data":[{"id":901,"title":"صفحه دوم","price":12000,
                  "can_add_to_cart":true,"published":true}],
                 "next_cursor":902,"per_page":5,"result_count":1}
                """);
        HttpBasalamApi api = api(0, 2000);

        ProductSearchPage page = api.listProductsByCursor("فنجان & نعلبکی", 5, 302);

        assertEquals(1, requests.size());
        assertEquals(1, page.products().size());
        assertEquals(901L, page.products().get(0).id());
        assertEquals(902, page.nextCursor());
        assertTrue(page.fallback());
        assertFalse(hits.containsKey("/v1/products/search"));
        Recorded request = requests.get(0);
        assertEquals("GET", request.method());
        assertEquals("/v2/products", request.path());
        assertTrue(request.query().startsWith("product_title="));
        assertTrue(request.query().contains("%20%26%20"), request.query());
        assertTrue(request.query().contains("&per_page=5&"), request.query());
        assertTrue(request.query().contains("&sort=id:desc&"), request.query());
        assertTrue(request.query().endsWith("&cursor=302"), request.query());
        assertFalse(request.query().contains("start="), request.query());
    }

    @Test
    void cursorContinuationHandlesNullCursorFailsClosedAndValidatesBeforeNetwork() {
        HttpBasalamApi api = api(0, 2000);

        respond("GET", "/v2/products", 200, """
                {"data":[{"id":903,"title":"آخرین صفحه","price":12000}],
                 "next_cursor":null,"per_page":5,"result_count":1}
                """);
        ProductSearchPage lastPage = api.listProductsByCursor("فنجان", 5, 302);
        assertEquals(1, lastPage.products().size());
        assertNull(lastPage.nextCursor());
        assertEquals(1, requests.size());

        requests.clear();
        hits.clear();
        respond("GET", "/v2/products", 200, """
                {"data":[{"id":904,"title":"بدلایل","price":12000}],"next_cursor":"905"}
                """);
        BasalamException malformed = assertThrows(BasalamException.class,
                () -> api.listProductsByCursor("فنجان", 5, 302));
        assertEquals(BasalamException.Kind.PARSE, malformed.kind());
        assertEquals(1, requests.size());

        requests.clear();
        hits.clear();
        for (int cursor : List.of(0, -1)) {
            assertThrows(IllegalArgumentException.class,
                    () -> api.listProductsByCursor("فنجان", 5, cursor));
        }
        assertThrows(IllegalArgumentException.class, () -> api.listProductsByCursor(" ", 5, 302));
        assertThrows(IllegalArgumentException.class, () -> api.listProductsByCursor("فنجان", 0, 302));
        assertThrows(IllegalArgumentException.class, () -> api.listProductsByCursor("فنجان", 51, 302));
        assertTrue(requests.isEmpty());
        assertTrue(hits.isEmpty());
    }

    @Test
    void listCategoriesParsesNestedDocumentedTreeAndSkipsInvalidIds() {
        respond("GET", "/v1/categories", 200, """
                {"data":[
                  {"id":1,"title":"ریشه","children":[
                    {"id":2,"title":"فرزند","children":[{"id":3,"title":"نوه"}]}
                  ]},
                  {"id":0,"title":"نامعتبر"}
                ]}
                """);
        HttpBasalamApi api = api(0, 2000);

        List<Category> categories = api.listCategories();

        assertEquals(1, categories.size());
        assertEquals(1L, categories.get(0).id());
        assertEquals("ریشه", categories.get(0).title());
        assertEquals(1, categories.get(0).children().size());
        assertEquals(2L, categories.get(0).children().get(0).id());
        assertEquals(3L, categories.get(0).children().get(0).children().get(0).id());
    }

    @Test
    void parsesDocumentedDetailFieldsAndVariantsFromSyntheticFixture() {
        respond("GET", "/v1/products/303", 200, fixture("synthetic_product_detail_documented.json"));
        HttpBasalamApi api = api(0, 2000);

        Product p = api.getProductDetails(303);

        assertEquals(303L, p.id());
        assertEquals("Synthetic Detail Product", p.title());
        assertEquals(180_000L, p.price());
        assertEquals(200_000L, p.primaryPrice());
        assertNotNull(p.discount());
        assertEquals(20_000L, p.discount().get("amount").asLong());
        assertEquals("synthetic-detail", p.discount().get("label").asText());
        assertEquals("Synthetic detail summary", p.summary());
        assertEquals("Synthetic detail description", p.description());
        assertEquals(2, p.attributes().size());
        assertEquals("جنس", p.attributes().get(0).key());
        assertEquals("پنبه", p.attributes().get(0).value());
        assertEquals(1, p.attributeGroups().size());
        assertEquals("مشخصات", p.attributeGroups().get(0).title());
        assertEquals(2, p.attributeGroups().get(0).attributes().size());
        assertEquals("سایز", p.attributeGroups().get(0).attributes().get(0).key());
        assertEquals("بزرگ", p.attributeGroups().get(0).attributes().get(0).value());
        assertEquals("رنگ", p.attributeGroups().get(0).attributes().get(1).key());
        assertEquals("آبی", p.attributeGroups().get(0).attributes().get(1).value());
        assertEquals(4.7, p.rating());
        assertEquals(21, p.reviewCount());
        assertEquals(9, p.inventory());
        assertEquals(4, p.variantStock());
        assertEquals(Boolean.TRUE, p.canAddToCart());
        assertEquals(Boolean.TRUE, p.saleable());
        assertEquals(Boolean.FALSE, p.showable());
        assertEquals(Boolean.TRUE, p.available());
        assertNull(p.published());
        assertNull(p.hasVariation());
        assertEquals(Boolean.TRUE, p.hasSelectableVariation());
        assertEquals("https://example.test/synthetic/303-md.jpg", p.imageUrl());
        assertEquals("Synthetic Detail Vendor", p.vendorName());
        assertEquals(30L, p.vendorId());
        assertEquals("Synthetic Detail Category", p.categoryTitle());
        assertEquals(3, p.preparationDays());
        assertEquals(Boolean.FALSE, p.freeShipping());
        assertEquals(Boolean.FALSE, p.shippingIllegalIran());
        assertEquals(Boolean.TRUE, p.shippingIllegalSameCity());
        assertTrue(p.detailLoaded());
        assertTrue(p.variantsDetailConfirmed());
        assertTrue(p.attributesDetailConfirmed());
        assertTrue(p.attributeGroupsDetailConfirmed());
        assertTrue(p.summaryDetailConfirmed());
        assertTrue(p.descriptionDetailConfirmed());
        assertTrue(p.inventoryDetailConfirmed());
        assertTrue(p.variantStockDetailConfirmed());
        assertTrue(p.canAddToCartDetailConfirmed());
        assertTrue(p.showableDetailConfirmed());
        assertTrue(p.availableDetailConfirmed());
        assertFalse(p.publishedDetailConfirmed());

        assertEquals(2, p.variants().size());
        ProductVariant first = p.variants().get(0);
        assertEquals(501L, first.id());
        assertEquals(4, first.stock());
        assertEquals(175_000L, first.price());
        assertEquals(195_000L, first.primaryPrice());
        assertEquals("SYN-303-A", first.sku());
        assertEquals(20_000L, first.discount().get("amount").asLong());
        assertEquals("synthetic-variant", first.discount().get("label").asText());
        assertEquals(2, first.properties().size());
        ProductVariant.PropertyValue color = first.properties().get(0);
        assertEquals(1L, color.property().id());
        assertEquals("Color", color.property().title());
        assertEquals(11L, color.value().id());
        assertEquals("Red", color.value().title());
        assertEquals("red", color.value().value());
        ProductVariant.PropertyValue size = first.properties().get(1);
        assertEquals(2L, size.property().id());
        assertEquals("Size", size.property().title());
        assertEquals(22L, size.value().id());
        assertEquals("Large", size.value().title());
        assertNull(size.value().value());

        ProductVariant second = p.variants().get(1);
        assertEquals(502L, second.id());
        assertEquals(0, second.stock());
        assertNull(second.price());
        assertNull(second.primaryPrice());
        assertNull(second.sku());
        assertNull(second.discount());
        assertTrue(second.properties().isEmpty());
    }

    @Test
    void missingAndNullFieldsRemainDistinguishableFromFalseAndZero() {
        respond("POST", "/v1/products/search", 200, "{}");
        respond("GET", "/v2/products", 200, """
                {"data":[
                  {"id":601,"title":"Missing optional fields","price":500},
                  {"id":602,"title":"Explicit null and false","price":0,"primary_price":null,
                   "discount":null,"published":null,"has_variation":null,"can_add_to_cart":false,
                   "inventory":0,"description":null,"is_showable":true,"is_available":true,
                   "has_selectable_variation":true}
                ]}
                """);
        HttpBasalamApi api = api(0, 2000);

        List<Product> list = api.searchProducts("synthetic", 2, 0);
        Product missing = list.get(0);
        assertEquals(500L, missing.price());
        assertNull(missing.primaryPrice());
        assertNull(missing.discount());
        assertNull(missing.published());
        assertNull(missing.hasVariation());
        assertNull(missing.canAddToCart());
        assertNull(missing.inventory());
        assertNull(missing.variants());
        assertNull(missing.published());
        // Fields documented only for detail responses stay unknown on list items.
        assertNull(missing.showable());
        assertNull(missing.available());
        assertNull(missing.hasSelectableVariation());
        assertNull(missing.attributes());
        assertNull(missing.attributeGroups());

        Product explicit = list.get(1);
        assertEquals(0L, explicit.price());
        assertNull(explicit.primaryPrice());
        assertNull(explicit.discount());
        assertEquals(Boolean.FALSE, explicit.canAddToCart());
        assertEquals(0, explicit.inventory());
        assertNull(explicit.published());
        assertNull(explicit.hasVariation());
        assertNull(explicit.showable());
        assertNull(explicit.available());
        assertNull(explicit.hasSelectableVariation());

        respond("GET", "/v1/products/603", 200, """
                {"id":603,"title":"Null detail fields","price":null,"primary_price":null,
                 "discount":null,"is_saleable":false,"is_showable":null,"is_available":false,
                 "can_add_to_cart":null,"has_selectable_variation":null,"published":true,
                 "has_variation":true,"variants":[
                   {"id":701,"properties":[]},
                   {"id":702,"stock":0,"properties":[]}
                 ]}
                """);
        Product detail = api.getProductDetails(603);
        assertNull(detail.price());
        assertNull(detail.primaryPrice());
        assertNull(detail.discount());
        assertNull(detail.vendorName());
        assertNull(detail.categoryTitle());
        assertEquals(Boolean.FALSE, detail.saleable());
        assertNull(detail.showable());
        assertEquals(Boolean.FALSE, detail.available());
        assertNull(detail.canAddToCart());
        assertNull(detail.hasSelectableVariation());
        // Fields documented only for list responses stay unknown on detail responses.
        assertNull(detail.published());
        assertNull(detail.hasVariation());
        assertEquals(2, detail.variants().size());
        assertNull(detail.variants().get(0).stock());
        assertEquals(0, detail.variants().get(1).stock());
        assertNull(detail.variantStock(), "missing variant stock makes the aggregate unknown");
        assertNull(detail.attributes());
        assertNull(detail.attributeGroups());
    }

    @Test
    void detailAttributesAndGroupsSkipIncompleteEntriesAndStayDetailOnly() {
        respond("POST", "/v1/products/search", 200, "{}");
        respond("GET", "/v2/products", 200, """
                {"data":[{"id":604,"title":"List with attributes","price":5000,
                  "attributes":[{"key":"list-key","value":"list-value"}],
                  "attribute_groups":[{"title":"list-group","attributes":[]}]}]}
                """);
        respond("GET", "/v1/products/605", 200, """
                {"id":605,"title":"Malformed attributes","price":5000,
                 "attributes":[
                   {"key":" ","value":"ignored"},
                   {"key":"valid","value":"  kept  "},
                   {"key":"missing-value"},
                   {"value":"missing-key"},
                   "not-an-object"
                 ],
                 "attribute_groups":[
                   {"title":"Valid group","attributes":[
                     {"id":1,"title":"متریال","value":"چرم","type":null,"selected_values":[],"required":false},
                     {"id":2,"title":"رنگ","value":null,"type":null,"selected_values":[
                       {"id":31,"title":"آبی","value":"blue","attribute_id":2}
                     ],"required":false},
                     {"id":3,"title":"بدون مقدار","value":null,"type":null,"selected_values":[],"required":false},
                     {"id":4,"title":null,"value":"ignored","type":null,"selected_values":[],"required":false}
                   ]},
                   {"title":null,"attributes":[]},
                   {"title":"Missing attributes"},
                   {"title":"Not array","attributes":"bad"}
                 ]}
                """);
        HttpBasalamApi api = api(0, 2000);

        Product list = api.searchProducts("synthetic", 1, 0).get(0);
        assertNull(list.attributes());
        assertNull(list.attributeGroups());

        Product detail = api.getProductDetails(605);
        assertEquals(1, detail.attributes().size());
        assertEquals("valid", detail.attributes().get(0).key());
        assertEquals("kept", detail.attributes().get(0).value());
        assertEquals(1, detail.attributeGroups().size());
        assertEquals("Valid group", detail.attributeGroups().get(0).title());
        assertEquals(2, detail.attributeGroups().get(0).attributes().size());
        assertEquals("متریال", detail.attributeGroups().get(0).attributes().get(0).key());
        assertEquals("چرم", detail.attributeGroups().get(0).attributes().get(0).value());
        assertEquals("رنگ", detail.attributeGroups().get(0).attributes().get(1).key());
        assertEquals("آبی", detail.attributeGroups().get(0).attributes().get(1).value());
    }

    @Test
    void searchAndListParseVariantsAndSearchParsesSelectableVariationWhileDetailOnlyFieldsStayNull() {
        respond("POST", "/v1/products/search", 200, """
                {"data":[{"id":611,"title":"Search product","price":5000,
                  "summary":"search summary","description":"search description",
                  "primary_price":6000,"discount":{"amount":1000},
                  "variants":[{"id":1,"stock":2,"price":5000,"primary_price":6000,"sku":"S-1",
                    "properties":[{"property":{"id":1,"title":"رنگ"},
                      "value":{"id":2,"title":"مشکی","value":"black"}}]}],
                  "has_selectable_variation":true,
                  "is_saleable":true,
                  "attributes":[{"key":"k","value":"v"}],
                  "attribute_groups":[{"title":"g","attributes":[]}]}]}
                """);
        respond("GET", "/v2/products", 200, """
                {"data":[{"id":612,"title":"List product","price":7000,
                  "variants":[{"id":2,"stock":4,"properties":[]}],
                  "has_selectable_variation":true,
                  "is_saleable":true,
                  "attributes":[{"key":"k","value":"v"}],
                  "attribute_groups":[{"title":"g","attributes":[]}]}],
                 "next_cursor":null}
                """);
        HttpBasalamApi api = api(0, 2000);

        Product search = api.searchProducts("synthetic", 1, 0).get(0);
        assertEquals(611L, search.id());
        assertEquals(1, search.variants().size());
        assertEquals(1L, search.variants().get(0).id());
        assertEquals(2, search.variants().get(0).stock());
        assertEquals(2, search.variantStock());
        assertEquals("رنگ", search.variants().get(0).properties().get(0).property().title());
        assertEquals(Boolean.TRUE, search.hasSelectableVariation());
        assertNull(search.saleable());
        assertNull(search.attributes());
        assertNull(search.attributeGroups());
        assertEquals("search summary", search.summary());
        assertEquals("search description", search.description());
        assertFalse(search.variantsDetailConfirmed());
        assertFalse(search.summaryDetailConfirmed());
        assertFalse(search.descriptionDetailConfirmed());
        assertEquals(6000L, search.primaryPrice());
        assertEquals(1000L, search.discount().get("amount").asLong());

        Product list = api.listProductsByCursor("synthetic", 1, 302).products().get(0);
        assertEquals(612L, list.id());
        assertEquals(1, list.variants().size());
        assertEquals(2L, list.variants().get(0).id());
        assertEquals(4, list.variants().get(0).stock());
        assertEquals(4, list.variantStock());
        assertNull(list.hasSelectableVariation());
        assertNull(list.saleable());
        assertNull(list.attributes());
        assertNull(list.attributeGroups());
        assertFalse(list.variantsDetailConfirmed());
    }

    @Test
    void detailAttributeUnitsAndSelectedValuesPrecedenceArePreserved() {
        respond("GET", "/v1/products/606", 200, """
                {"id":606,"title":"Attributes with units","price":5000,
                 "attributes":[
                   {"id":1,"key":"جنس","value":"پنبه"},
                   {"id":2,"key":"وزن","value":"500"}
                 ],
                 "attribute_groups":[
                   {"title":"مشخصات","attributes":[
                     {"id":11,"title":"وزن","value":"500","unit":"گرم","selected_values":[],"required":false},
                     {"id":12,"title":"ابعاد","value":null,"unit":null,"selected_values":[
                       {"id":101,"title":"کوچک","value":"small","attribute_id":12},
                       {"id":102,"title":"بزرگ","value":"large","attribute_id":12}
                     ],"required":false},
                     {"id":13,"title":"رنگ","value":null,"selected_values":[
                       {"id":103,"title":" ","value":"green","attribute_id":13},
                       {"id":104,"title":"آبی","value":"blue","attribute_id":13}
                     ],"required":false},
                     {"id":14,"title":"جنس","value":"چرم","unit":"نوع","selected_values":[
                       {"id":105,"title":"پارچه","value":"fabric","attribute_id":14}
                     ],"required":false},
                     {"id":15,"title":"بدون مقدار","value":null,"unit":"گرم","selected_values":[],"required":false}
                   ]}
                 ]}
                """);
        HttpBasalamApi api = api(0, 2000);

        Product detail = api.getProductDetails(606);

        assertEquals(2, detail.attributes().size());
        assertNull(detail.attributes().get(0).unit());
        assertNull(detail.attributes().get(1).unit());

        assertEquals(1, detail.attributeGroups().size());
        List<ProductAttribute> attrs = detail.attributeGroups().get(0).attributes();
        assertEquals(4, attrs.size());
        assertEquals("وزن", attrs.get(0).key());
        assertEquals("500", attrs.get(0).value());
        assertEquals("گرم", attrs.get(0).unit());
        assertEquals("ابعاد", attrs.get(1).key());
        assertEquals("کوچک، بزرگ", attrs.get(1).value());
        assertNull(attrs.get(1).unit());
        assertEquals("رنگ", attrs.get(2).key());
        assertEquals("green، آبی", attrs.get(2).value());
        assertNull(attrs.get(2).unit());
        assertEquals("جنس", attrs.get(3).key());
        assertEquals("چرم", attrs.get(3).value());
        assertEquals("نوع", attrs.get(3).unit());
    }

    @Test
    void detailNullEmptyAndMissingAttributesAndGroupsAreDistinguished() {
        respond("GET", "/v1/products/607", 200, """
                {"id":607,"title":"Null attributes","price":5000,
                 "attributes":null,"attribute_groups":null}
                """);
        respond("GET", "/v1/products/608", 200, """
                {"id":608,"title":"Empty attributes","price":5000,
                 "attributes":[],"attribute_groups":[]}
                """);
        respond("GET", "/v1/products/609", 200, """
                {"id":609,"title":"Missing attributes","price":5000}
                """);
        HttpBasalamApi api = api(0, 2000);

        Product explicitNull = api.getProductDetails(607);
        assertNull(explicitNull.attributes());
        assertNull(explicitNull.attributeGroups());

        Product explicitEmpty = api.getProductDetails(608);
        assertNotNull(explicitEmpty.attributes());
        assertTrue(explicitEmpty.attributes().isEmpty());
        assertNotNull(explicitEmpty.attributeGroups());
        assertTrue(explicitEmpty.attributeGroups().isEmpty());

        Product missing = api.getProductDetails(609);
        assertNull(missing.attributes());
        assertNull(missing.attributeGroups());
    }

    @Test
    void detailStringsAreBoundedAtParserLimitsWithoutPerFieldFlags() {
        respond("GET", "/v1/products/610", 200, """
                {"id":610,"title":"Long strings","price":5000,
                 "summary":"%s","description":"%s",
                 "attributes":[{"id":1,"key":"%s","value":"%s"}],
                 "attribute_groups":[{"title":"%s","attributes":[
                   {"id":11,"title":"%s","value":"%s","unit":"%s",
                    "selected_values":[],"required":false}
                 ]}]}
                """.formatted(
                "s".repeat(600), "d".repeat(2500),
                "k".repeat(200), "v".repeat(400),
                "g".repeat(200), "a".repeat(200), "b".repeat(400), "u".repeat(200)));
        HttpBasalamApi api = api(0, 2000);

        Product detail = api.getProductDetails(610);

        assertEquals(500, detail.summary().length());
        assertEquals(2000, detail.description().length());
        assertEquals(120, detail.attributes().get(0).key().length());
        assertEquals(300, detail.attributes().get(0).value().length());
        assertEquals(120, detail.attributeGroups().get(0).title().length());
        ProductAttribute grouped = detail.attributeGroups().get(0).attributes().get(0);
        assertEquals(120, grouped.key().length());
        assertEquals(300, grouped.value().length());
        assertEquals(120, grouped.unit().length());
    }

    @Test
    void invalidVendorAndCategoryTitlesParseAsNull() {
        respond("GET", "/v1/products/703", 200, """
                {"id":703,"title":"Invalid vendor and category titles","price":5000,
                 "vendor":{"id":43,"title":123},
                 "category":{"id":9,"title":"   "}}
                """);
        HttpBasalamApi api = api(0, 2000);

        Product detail = api.getProductDetails(703);
        assertNull(detail.vendorName());
        assertNull(detail.categoryTitle());
        assertEquals(43L, detail.vendorId());
    }

    @Test
    void mergeDetailPreservesListCategoryWhenParsedDetailCategoryIsNull() {
        respond("POST", "/v1/products/search", 200, "{}");
        respond("GET", "/v2/products", 200, """
                {"data":[{"id":701,"title":"List category product","price":120000,
                  "vendor":{"id":41,"title":"List Vendor"},
                  "category":{"id":7,"title":"List Category"}}]}
                """);
        respond("GET", "/v1/products/701", 200, """
                {"id":701,"title":"Detail with null category","price":110000,
                 "vendor":{"id":41,"title":"List Vendor"},"category":null}
                """);
        HttpBasalamApi api = api(0, 2000);

        Product listProduct = api.searchProducts("synthetic", 1, 0).get(0);
        Product detail = api.getProductDetails(701);
        assertNull(detail.categoryTitle());
        Product merged = listProduct.mergeDetail(detail);

        assertEquals("List Category", merged.categoryTitle());
        assertEquals("List Vendor", merged.vendorName());
    }

    @Test
    void mergeDetailPreservesListVendorWhenParsedDetailVendorIsMissing() {
        respond("POST", "/v1/products/search", 200, "{}");
        respond("GET", "/v2/products", 200, """
                {"data":[{"id":702,"title":"List vendor product","price":120000,
                  "vendor":{"id":42,"title":"List Vendor"},
                  "category":{"id":8,"title":"List Category"}}]}
                """);
        respond("GET", "/v1/products/702", 200, """
                {"id":702,"title":"Detail with missing vendor","price":110000,
                 "category":{"id":8,"title":"List Category"}}
                """);
        HttpBasalamApi api = api(0, 2000);

        Product listProduct = api.searchProducts("synthetic", 1, 0).get(0);
        Product detail = api.getProductDetails(702);
        assertNull(detail.vendorName());
        Product merged = listProduct.mergeDetail(detail);

        assertEquals("List Vendor", merged.vendorName());
        assertEquals("List Category", merged.categoryTitle());
    }

    @Test
    void parsedSearchAvailabilityIsNotDetailConfirmedAfterMergeWithSaleabilityOnlyDetail() {
        respond("POST", "/v1/products/search", 200, """
                {"products":[{"id":710,"title":"Search availability product","price":150000,
                  "inventory":5,"can_add_to_cart":true,"is_available":true,"published":true}]}
                """);
        respond("GET", "/v1/products/710", 200, """
                {"id":710,"title":"Search availability product","price":150000,
                 "is_saleable":true}
                """);
        HttpBasalamApi api = api(0, 2000);

        Product search = api.searchProductsPage("synthetic", 1, 0).products().get(0);
        assertEquals(5, search.inventory());
        assertEquals(Boolean.TRUE, search.canAddToCart());
        assertEquals(Boolean.TRUE, search.available());
        assertEquals(Boolean.TRUE, search.published());
        assertFalse(search.inventoryDetailConfirmed());
        assertFalse(search.variantStockDetailConfirmed());
        assertFalse(search.canAddToCartDetailConfirmed());
        assertFalse(search.showableDetailConfirmed());
        assertFalse(search.availableDetailConfirmed());
        assertFalse(search.publishedDetailConfirmed());

        Product detail = api.getProductDetails(710);
        assertEquals(Boolean.TRUE, detail.saleable());
        assertNull(detail.inventory());
        assertNull(detail.canAddToCart());
        assertNull(detail.available());
        assertNull(detail.published());
        assertFalse(detail.inventoryDetailConfirmed());
        assertFalse(detail.variantStockDetailConfirmed());
        assertFalse(detail.canAddToCartDetailConfirmed());
        assertFalse(detail.showableDetailConfirmed());
        assertFalse(detail.availableDetailConfirmed());
        assertFalse(detail.publishedDetailConfirmed());

        Product merged = search.mergeDetail(detail);
        assertEquals(Boolean.TRUE, merged.saleable());
        assertEquals(5, merged.inventory());
        assertEquals(Boolean.TRUE, merged.canAddToCart());
        assertEquals(Boolean.TRUE, merged.available());
        assertEquals(Boolean.TRUE, merged.published());
        assertFalse(merged.inventoryDetailConfirmed());
        assertFalse(merged.variantStockDetailConfirmed());
        assertFalse(merged.canAddToCartDetailConfirmed());
        assertFalse(merged.showableDetailConfirmed());
        assertFalse(merged.availableDetailConfirmed());
        assertFalse(merged.publishedDetailConfirmed());
    }

    @Test
    void privateVendorFieldsNeverEnterProductRepresentation() {
        respond("POST", "/v1/products/search", 200, "{}");
        respond("GET", "/v2/products", 200, fixture("synthetic_products_v2_private_vendor.json"));
        HttpBasalamApi api = api(0, 2000);

        Product listProduct = api.searchProducts("synthetic", 1, 0).get(0);
        assertEquals(401L, listProduct.id());
        assertEquals("Synthetic Private Vendor", listProduct.vendorName());
        assertEquals(40L, listProduct.vendorId());
        assertNoPrivateVendorSecrets(listProduct);

        respond("GET", "/v1/products/401", 200, """
                {"id":401,"title":"Synthetic Private Vendor Detail","price":99000,
                 "vendor":{"id":40,"title":"Synthetic Private Vendor",
                   "mobile":"09121112233","address":"Synthetic private address",
                   "sheba_number":"IR123456789012345678901234",
                   "sheba_owner":"Synthetic Sheba Owner",
                   "credit_card_number":"6037-0000-0000-0000",
                   "postal_code":"1234567890","email":"private-vendor@example.test",
                   "secondary_tel":"02100000000",
                   "legal_data":{"secret":"synthetic-legal-secret"}},
                 "is_saleable":true,"is_showable":true,"is_available":true,
                 "can_add_to_cart":true,"variants":[]}
                """);
        Product detailProduct = api.getProductDetails(401);
        assertEquals("Synthetic Private Vendor", detailProduct.vendorName());
        assertEquals(40L, detailProduct.vendorId());
        assertNoPrivateVendorSecrets(detailProduct);
    }

    private static void assertNoPrivateVendorSecrets(Product product) {
        String serialized = Json.write(product);
        for (String secret : List.of(
                "09121112233",
                "private-vendor@example.test",
                "IR123456789012345678901234",
                "6037-0000-0000-0000",
                "Synthetic private address",
                "Synthetic Sheba Owner",
                "1234567890",
                "02100000000",
                "synthetic-legal-secret")) {
            assertFalse(serialized.contains(secret), "private vendor field leaked: " + secret);
            assertFalse(product.toString().contains(secret), "private vendor field leaked: " + secret);
        }
    }

    @Test
    void parsesDetailsCategoriesShippingUserAndWallet() {
        respond("GET", "/v1/products/101", 200, fixture("product_detail.json"));
        respond("GET", "/v1/categories", 200, fixture("categories.json"));
        respond("GET", "/v1/shipping/profile-products/101/shipping-info", 200, fixture("shipping_info.json"));
        respond("GET", "/v1/users/me", 200, fixture("me.json"));
        respond("POST", "/v1/users/4242/balance", 200, fixture("balance.json"));
        HttpBasalamApi api = api(0, 2000);

        Product detail = api.getProductDetails(101);
        assertEquals(101L, detail.id());
        assertEquals(250_000L, detail.price());
        assertEquals(250_000L, detail.primaryPrice());
        assertNull(detail.discount());
        assertNotNull(detail.description());
        assertTrue(detail.detailLoaded());
        assertEquals(Boolean.TRUE, detail.saleable());
        assertEquals(Boolean.TRUE, detail.showable());
        assertEquals(Boolean.TRUE, detail.available());
        assertEquals(Boolean.FALSE, detail.hasSelectableVariation());
        assertEquals(Boolean.TRUE, detail.canAddToCart());
        assertTrue(detail.variants().isEmpty());
        assertNull(detail.variantStock());
        assertEquals(Boolean.FALSE, detail.shippingIllegalIran());
        assertEquals(2, detail.preparationDays());

        List<Category> categories = api.listCategories();
        assertEquals(1, categories.size());
        assertEquals("هدیه", categories.get(0).title());
        assertEquals("کارت هدیه", categories.get(0).children().get(0).title());

        ShippingInfo shipping = api.getShippingInfo(101);
        assertEquals(101L, shipping.productId());
        assertEquals(10L, shipping.vendorId());
        assertEquals("تهران", shipping.shippingZones().get(0).title());
        assertEquals(500_000L, shipping.freeShippingZones().get(0).threshold());

        assertEquals(4242L, api.getMe().id());
        assertEquals("کاربر نمونه", api.getMe().name());
        assertEquals(1_500_000L, api.getWalletBalance(4242).rawAmount());

        Recorded meRequest = requests.stream().filter(r -> r.path().equals("/v1/users/me")).findFirst().orElseThrow();
        assertEquals("GET", meRequest.method());
        assertEquals("/v1/users/me", meRequest.path());
        assertEquals("Bearer test-token-not-real", meRequest.auth());
        assertEquals("true", meRequest.withOutVendor());
        Recorded balanceRequest = requests.stream().filter(r -> r.path().equals("/v1/users/4242/balance")).findFirst().orElseThrow();
        JsonNode balanceBody = Json.parse(balanceRequest.body());
        assertTrue(balanceBody.get("filters").isArray());
        assertEquals(true, balanceBody.get("filters").get(0).get("cash").asBoolean());
        assertEquals(true, balanceBody.get("filters").get(0).get("customer").asBoolean());
        assertEquals(false, balanceBody.get("filters").get(0).get("vendor").asBoolean());
    }

    @Test
    void parsesInvoicesAndOrdersAndFailsClosedOnEmptyShape() {
        respond("GET", "/v1/invoices/unpaid", 200, fixture("invoices_unpaid.json"));
        respond("GET", "/v1/invoices/payable", 200, fixture("invoices_payable.json"));
        respond("GET", "/v1/customer-orders", 200, fixture("customer_orders.json"));
        HttpBasalamApi api = api(0, 2000);

        List<Invoice> unpaid = api.getUnpaidInvoices();
        assertEquals(1, unpaid.size());
        Invoice inv = unpaid.get(0);
        assertEquals(9001L, inv.id());
        assertEquals(275_000L, inv.amount());
        assertEquals("آدرس آزمایشی", inv.recipientAddress());
        assertEquals(25_000L, inv.shippingCost());
        assertEquals("unpaid", inv.status());
        assertTrue(inv.matchesProduct(101L));
        assertEquals("فنجان سرامیکی دست‌ساز", inv.items().get(0).title());

        assertEquals(1, api.getUnpaidInvoice(9001L).size());
        assertTrue(api.getUnpaidInvoice(9999L).isEmpty());

        List<Invoice> payable = api.getPayableInvoices();
        assertEquals(9002L, payable.get(0).id());
        assertEquals(300_000L, payable.get(0).amount());

        List<CustomerOrder> orders = api.getCustomerOrders();
        assertEquals(1, orders.size());
        CustomerOrder order = orders.get(0);
        assertEquals(5001L, order.id());
        assertTrue(order.isPaid());
        assertTrue(order.containsProduct(101L));
        assertEquals(275_000L, order.amount());

        // Undocumented {} response must fail closed instead of being treated as "no invoices".
        respond("GET", "/v1/invoices/unpaid", 200, "{}");
        BasalamException parse = assertThrows(BasalamException.class, api::getUnpaidInvoices);
        assertEquals(BasalamException.Kind.PARSE, parse.kind());
    }

    @Test
    void retriesOnlySafeReadsAndNeverRetriesPayment() {
        respond("GET", "/v1/categories", 500, "{\"detail\":\"boom\"}");
        respond("POST", "/v1/invoices/55/payments", 500, "{\"detail\":\"boom\"}");
        HttpBasalamApi api = api(1, 2000);

        BasalamException readError = assertThrows(BasalamException.class, api::listCategories);
        assertEquals(BasalamException.Kind.HTTP, readError.kind());
        assertEquals(500, readError.statusCode());
        assertEquals(2, hits.get("/v1/categories").get(), "safe read should be attempted twice (1 retry)");
        assertFalse(String.valueOf(readError.getMessage()).contains("test-token-not-real"));

        BasalamException payError = assertThrows(BasalamException.class,
                () -> api.createPayment(55L, "gateway", 12345L, "https://example.test/cb"));
        assertEquals(500, payError.statusCode());
        assertEquals(1, hits.get("/v1/invoices/55/payments").get(), "payment must never be retried");

        // Successful payment request shape.
        responders.put("POST /v1/invoices/55/payments",
                (ex, body) -> new Response(200, "{\"redirect_url\":\"https://pay.example.test/x\"}", 0));
        hits.remove("/v1/invoices/55/payments");
        PaymentCallResult result = api.createPayment(55L, "gateway", 12345L, "https://example.test/cb");
        assertEquals("https://pay.example.test/x", result.redirectUrl());
        assertEquals(1, hits.get("/v1/invoices/55/payments").get());
        Recorded payRequest = requests.stream()
                .filter(r -> r.path().equals("/v1/invoices/55/payments")).reduce((a, b) -> b).orElseThrow();
        JsonNode payBody = Json.parse(payRequest.body());
        assertEquals(12345L, payBody.get("pay_drivers").get("gateway").get("amount").asLong());
        assertEquals("https://example.test/cb", payBody.get("callback").asText());
        assertFalse(payBody.has("expenses"));
    }

    @Test
    void paymentTimeoutIsNotRetried() {
        responders.put("POST /v1/invoices/77/payments",
                (ex, body) -> new Response(200, "{\"redirect_url\":\"https://pay.example.test/late\"}", 700));
        HttpBasalamApi api = api(2, 150);

        BasalamException timeout = assertThrows(BasalamException.class,
                () -> api.createPayment(77L, "gateway", 1000L, "https://example.test/cb"));
        assertEquals(BasalamException.Kind.TIMEOUT, timeout.kind());
        assertEquals(1, hits.get("/v1/invoices/77/payments").get());
    }

    @Test
    void getMeSendsBearerAndOptionalHeaderAndParsesMinimalProfile() {
        respond("GET", "/v1/users/me", 200, """
                {"id":4242,"name":"کاربر نمونه","mobile":"09120000000","email":"secret@example.test"}
                """);
        HttpBasalamApi api = api(2, 2000);

        UserProfile me = api.getMe();

        assertEquals(4242L, me.id());
        assertEquals("کاربر نمونه", me.name());
        assertEquals(1, requests.size());
        Recorded request = requests.get(0);
        assertEquals("GET", request.method());
        assertEquals("/v1/users/me", request.path());
        assertNull(request.query());
        assertEquals("Bearer test-token-not-real", request.auth());
        assertEquals("true", request.withOutVendor());
        assertEquals("", request.body());
    }

    @Test
    void missingOrBlankAccessTokenFailsClosedBeforeNetwork() {
        respond("GET", "/v1/users/me", 200, fixture("me.json"));
        AppConfig config = TestData.config()
                .basalamBaseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .basalamToken("   ")
                .build();
        HttpBasalamApi api = new HttpBasalamApi(config);

        BasalamException meError = assertThrows(BasalamException.class, api::getMe);
        assertEquals(BasalamException.Kind.CONFIG, meError.kind());
        assertEquals(0, meError.statusCode());
        assertTrue(meError.getMessage().contains("BASALAM_ACCESS_TOKEN"));
        assertTrue(meError.getMessage().contains("BASALAM_TOKEN"));

        BasalamException balanceError = assertThrows(BasalamException.class, () -> api.getWalletBalance(4242L));
        assertEquals(BasalamException.Kind.CONFIG, balanceError.kind());
        assertTrue(requests.isEmpty());
        assertTrue(hits.isEmpty());
    }

    @Test
    void authFailureIsNotRetriedAndDoesNotLeakTokenRefreshTokenOrBody() {
        String access = "test-token-not-real";
        String refresh = "test-refresh-token-not-real";
        String body = "{\"http_status\":401,\"message\":\"Unauthorized " + access + " " + refresh
                + "\",\"errors\":[{\"code\":401,\"message\":\"bad credential\",\"fields\":[]}]}";
        respond("GET", "/v1/users/me", 401, body);
        HttpBasalamApi api = api(2, 2000, access, refresh);

        BasalamException auth = assertThrows(BasalamException.class, api::getMe);
        assertEquals(BasalamException.Kind.AUTH, auth.kind());
        assertEquals(401, auth.statusCode());
        assertEquals(1, hits.get("/v1/users/me").get());
        assertEquals(1, requests.size());
        assertEquals("/v1/users/me", requests.get(0).path());
        assertEquals("Bearer " + access, requests.get(0).auth());
        assertEquals("", requests.get(0).body());
        assertFalse(auth.getMessage().contains(access));
        assertFalse(auth.getMessage().contains(refresh));
        assertFalse(auth.getMessage().contains("bad credential"));
        assertFalse(auth.getMessage().contains("Unauthorized"));
    }

    @Test
    void forbiddenFailureIsNotRetriedAndMapsSafely() {
        String body = "{\"http_status\":403,\"message\":\"Forbidden test-token-not-real\","
                + "\"errors\":[{\"code\":403,\"message\":\"missing scope\",\"fields\":[]}]}";
        respond("GET", "/v1/users/me", 403, body);
        HttpBasalamApi api = api(2, 2000);

        BasalamException forbidden = assertThrows(BasalamException.class, api::getMe);
        assertEquals(BasalamException.Kind.FORBIDDEN, forbidden.kind());
        assertEquals(403, forbidden.statusCode());
        assertEquals(1, hits.get("/v1/users/me").get());
        assertFalse(forbidden.getMessage().contains("test-token-not-real"));
        assertFalse(forbidden.getMessage().contains("missing scope"));
    }

    @Test
    void httpAndValidationErrorsAreMappedSafelyWithoutRetry() {
        respond("GET", "/v1/users/me", 404, "{\"detail\":\"not found test-token-not-real\"}");
        HttpBasalamApi api = api(2, 2000);
        BasalamException notFound = assertThrows(BasalamException.class, api::getMe);
        assertEquals(BasalamException.Kind.HTTP, notFound.kind());
        assertEquals(404, notFound.statusCode());
        assertEquals(1, hits.get("/v1/users/me").get());
        assertFalse(notFound.getMessage().contains("test-token-not-real"));
        assertFalse(notFound.getMessage().contains("not found"));

        requests.clear();
        hits.clear();
        respond("GET", "/v1/users/me", 422,
                "{\"detail\":[{\"loc\":[\"header\",\"with-out-vendor\"],\"msg\":\"bad\",\"type\":\"value_error\"}]}");
        BasalamException validation = assertThrows(BasalamException.class, api::getMe);
        assertEquals(BasalamException.Kind.HTTP, validation.kind());
        assertEquals(422, validation.statusCode());
        assertEquals(1, hits.get("/v1/users/me").get());
        assertFalse(validation.getMessage().contains("test-token-not-real"));
        assertFalse(validation.getMessage().contains("value_error"));
    }

    @Test
    void invalidProfileResponsesFailWithParseErrorsAndNoSecrets() {
        HttpBasalamApi api = api(0, 2000);
        for (String invalid : List.of("{not-json", "{}", "[]", "{\"name\":\"no id\"}")) {
            requests.clear();
            hits.clear();
            respond("GET", "/v1/users/me", 200, invalid);
            BasalamException parse = assertThrows(BasalamException.class, api::getMe);
            assertEquals(BasalamException.Kind.PARSE, parse.kind());
            assertFalse(parse.getMessage().contains("test-token-not-real"));
        }
    }

    @Test
    void timeoutAndNetworkErrorsAreMappedSafely() {
        responders.put("GET /v1/users/me", (ex, body) -> new Response(200, fixture("me.json"), 500));
        HttpBasalamApi api = api(0, 150);
        BasalamException timeout = assertThrows(BasalamException.class, api::getMe);
        assertEquals(BasalamException.Kind.TIMEOUT, timeout.kind());
        assertFalse(timeout.getMessage().contains("test-token-not-real"));
        assertEquals(1, hits.get("/v1/users/me").get());

        AppConfig unreachable = TestData.config()
                .basalamBaseUrl("http://127.0.0.1:1")
                .basalamToken("test-token-not-real")
                .httpConnectTimeoutMs(200)
                .httpRequestTimeoutMs(200)
                .httpMaxRetries(0)
                .build();
        BasalamException network = assertThrows(BasalamException.class, new HttpBasalamApi(unreachable)::getMe);
        assertTrue(network.kind() == BasalamException.Kind.NETWORK || network.kind() == BasalamException.Kind.TIMEOUT);
        assertFalse(network.getMessage().contains("test-token-not-real"));
    }

    @Test
    void tokenWithLineBreakFailsClosedWithoutLeakingToken() {
        String broken = "fake-token\r\nInjected: yes";
        AppConfig config = TestData.config()
                .basalamBaseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .basalamToken(broken)
                .build();
        HttpBasalamApi api = new HttpBasalamApi(config);

        BasalamException error = assertThrows(BasalamException.class, api::getMe);
        assertEquals(BasalamException.Kind.CONFIG, error.kind());
        assertFalse(error.getMessage().contains("fake-token"));
        assertFalse(error.getMessage().contains("Injected"));
        assertTrue(requests.isEmpty());
    }

    @Test
    void detailUrlEnrichmentUsesAuthoritativeIdsQueryAndPreservesDetailData() {
        long id = 9001;
        respond("GET", "/v1/products/" + id, 200,
                detailJson(id, "Synthetic Enrichment Product", ""));
        respond("GET", "/v2/products", 200, """
                {"data":[{"id":9001,"name":"Synthetic Enrichment Product",
                  "vendor":{"identifier":"synthetic-vendor-9001"},
                  "url":"https://basalam.com/synthetic-vendor-9001/product/9001"}]}
                """);
        HttpBasalamApi api = api(0, 2000);

        Product p = api.getProductDetails(id);

        assertEquals("https://basalam.com/synthetic-vendor-9001/product/9001", p.productUrl());
        assertEquals(9001L, p.id());
        assertEquals("Synthetic Enrichment Product", p.title());
        assertEquals(180_000L, p.price());
        assertEquals(200_000L, p.primaryPrice());
        assertEquals(20_000L, p.discount().get("amount").asLong());
        assertEquals("Synthetic detail summary", p.summary());
        assertEquals("Synthetic detail description", p.description());
        assertEquals("https://example.test/synthetic/9001-md.jpg", p.imageUrl());
        assertEquals("Synthetic Vendor", p.vendorName());
        assertEquals(30L, p.vendorId());
        assertEquals("Synthetic Category", p.categoryTitle());
        assertEquals(4.7, p.rating());
        assertEquals(21, p.reviewCount());
        assertEquals(9, p.inventory());
        assertEquals(4, p.variantStock());
        assertEquals(Boolean.TRUE, p.canAddToCart());
        assertEquals(Boolean.TRUE, p.saleable());
        assertEquals(Boolean.FALSE, p.showable());
        assertEquals(Boolean.TRUE, p.available());
        assertNull(p.published());
        assertEquals(1, p.attributes().size());
        assertEquals(1, p.attributeGroups().size());
        assertEquals(1, p.variants().size());
        assertEquals(501L, p.variants().get(0).id());
        assertTrue(p.detailLoaded());
        assertTrue(p.variantsDetailConfirmed());
        assertTrue(p.attributesDetailConfirmed());
        assertTrue(p.attributeGroupsDetailConfirmed());
        assertTrue(p.summaryDetailConfirmed());
        assertTrue(p.descriptionDetailConfirmed());
        assertTrue(p.inventoryDetailConfirmed());
        assertTrue(p.variantStockDetailConfirmed());
        assertTrue(p.canAddToCartDetailConfirmed());
        assertTrue(p.showableDetailConfirmed());
        assertTrue(p.availableDetailConfirmed());
        assertFalse(p.publishedDetailConfirmed());

        assertEquals(1, hits.get("/v1/products/" + id).get());
        assertEquals(1, hits.get("/v2/products").get());
        Recorded enrichment = requests.stream()
                .filter(r -> r.path().equals("/v2/products"))
                .findFirst().orElseThrow();
        assertEquals("GET", enrichment.method());
        assertEquals("ids=9001", enrichment.query());
        assertEquals("Bearer test-token-not-real", enrichment.auth());
        assertEquals("application/json", enrichment.accept());
    }

    @Test
    void detailUrlEnrichmentLeavesUrlAbsentForEmptyMissingNullInvalidAndUnmatchedResponses() {
        long id = 9101;
        respond("GET", "/v1/products/" + id, 200,
                detailJson(id, "Synthetic Enrichment Product", ""));
        List<String> bodies = List.of(
                "{\"data\":[{\"id\":9101,\"name\":\"Synthetic Enrichment Product\"}]}",
                "{\"data\":[{\"id\":9101,\"url\":null}]}",
                "{\"data\":[]}",
                "{\"data\":[{\"id\":9999,\"url\":\"https://basalam.com/other-vendor/product/9999\"}]}",
                "{\"data\":[{\"url\":\"https://basalam.com/synthetic-vendor-9101/product/9101\"}]}",
                "{\"data\":[{\"id\":9101,\"url\":\"https://evil.example/synthetic-vendor-9101/product/9101\"}]}",
                "{\"data\":[{\"id\":9101,\"url\":\"https://basalam.com/synthetic-vendor-9101/product/9101\",}]}",
                "{\"unexpected\":\"shape\"}",
                "[]"
        );

        for (String body : bodies) {
            respond("GET", "/v2/products", 200, body);
            Product p = api(0, 2000).getProductDetails(id);

            assertNull(p.productUrl(), "unexpected URL for enrichment body: " + body);
            assertFalse(Json.write(p).contains("https://basalam.com"),
                    "product must not fabricate a URL for enrichment body: " + body);
            assertEquals(9101L, p.id());
            assertEquals("Synthetic Enrichment Product", p.title());
            assertEquals(9, p.inventory());
            assertEquals(Boolean.TRUE, p.saleable());
            assertTrue(p.detailLoaded());
            assertTrue(p.inventoryDetailConfirmed());
            assertTrue(p.variantsDetailConfirmed());
            assertTrue(p.attributesDetailConfirmed());
        }
    }

    @Test
    void detailUrlEnrichmentHttpFailureAndTimeoutKeepOriginalDetailNonFatal() {
        long id = 9201;
        respond("GET", "/v1/products/" + id, 200,
                detailJson(id, "Synthetic Timeout Product", ""));

        for (int status : List.of(404, 500, 503)) {
            respond("GET", "/v2/products", status, "{\"detail\":\"failure\"}");
            Product p = api(0, 100).getProductDetails(id);

            assertNull(p.productUrl(), "HTTP " + status + " must not fabricate a URL");
            assertEquals(9201L, p.id());
            assertEquals("Synthetic Timeout Product", p.title());
            assertEquals(9, p.inventory());
            assertEquals(Boolean.TRUE, p.saleable());
            assertTrue(p.detailLoaded());
        }

        responders.put("GET /v2/products", (ex, body) -> new Response(200, """
                {"data":[{"id":9201,"url":"https://basalam.com/late-vendor/product/9201"}]}
                """, 1000));
        Product timedOut = api(0, 500).getProductDetails(id);
        assertNull(timedOut.productUrl(), "timeout must not fabricate a URL");
        assertEquals(9201L, timedOut.id());
        assertEquals("Synthetic Timeout Product", timedOut.title());
        assertEquals(9, timedOut.inventory());
        assertEquals(Boolean.TRUE, timedOut.saleable());
        assertTrue(timedOut.detailLoaded());
        assertTrue(timedOut.variantsDetailConfirmed());
    }

    @Test
    void detailUrlEnrichmentPreservesExistingValidUrlWithoutExtraRequest() {
        long id = 9301;
        respond("GET", "/v1/products/" + id, 200,
                detailJson(id, "Existing URL Product",
                        "\"url\":\"https://basalam.com/existing-vendor/product/9301\","));
        respond("GET", "/v2/products", 200, """
                {"data":[{"id":9301,"url":"https://basalam.com/other-vendor/product/9301"}]}
                """);
        HttpBasalamApi api = api(0, 2000);

        Product p = api.getProductDetails(id);

        assertEquals("https://basalam.com/existing-vendor/product/9301", p.productUrl());
        assertEquals(1, hits.get("/v1/products/" + id).get());
        assertFalse(hits.containsKey("/v2/products"),
                "existing valid URL must not trigger an enrichment request");
    }

    @Test
    void enrichmentFailureDoesNotPreventOfflineRecommendationOrFabricateLink() {
        respond("POST", "/v1/products/search", 200, """
                {"products":[{"id":9501,"name":"Synthetic Fallback Product","price":120000,
                  "photo":"https://example.test/9501.jpg",
                  "vendor":{"id":95,"title":"Synthetic Vendor"},
                  "is_saleable":true,"inventory":3}]}
                """);
        respond("GET", "/v1/products/9501", 200, """
                {"id":9501,"title":"Synthetic Fallback Product","price":120000,
                 "photo":"https://example.test/9501.jpg",
                 "vendor":{"id":95,"title":"Synthetic Vendor"},
                 "category":{"id":9,"title":"Synthetic Category"},
                 "is_saleable":true,"is_showable":true,"is_available":true,
                 "can_add_to_cart":true,"inventory":3,
                 "has_selectable_variation":false,"variants":[]}
                """);
        respond("GET", "/v2/products", 500, "{\"detail\":\"enrichment failed\"}");
        AppConfig config = TestData.config()
                .basalamBaseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .basalamToken("test-token-not-real")
                .priceUnit(PriceUnit.RIAL)
                .httpMaxRetries(0)
                .httpRequestTimeoutMs(2000)
                .build();
        HttpBasalamApi api = new HttpBasalamApi(config);
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "محصول")));
            case 1 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 9501L)));
            case 2 -> FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("r1", "recommend", FakeLlmClient.args("products", List.of(
                            Map.of("product_id", 9501L, "reason", "گزینه مناسب")))));
            default -> FakeLlmClient.text("");
        });
        RecordingGateway gateway = new RecordingGateway(true);
        PaymentService paymentService = new PaymentService(config, gateway,
                new PaymentAttemptLog(tempDir.resolve("attempts-" + System.nanoTime() + ".log")));

        try (ShoppingAgent agent = new ShoppingAgent(config, llm, api, gateway, paymentService)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "یه محصول مناسب می‌خوام");

            assertEquals(AgentState.PRESENT, session.state,
                    "state=" + session.state + " msg=" + session.assistantMessage);
            assertEquals(1, session.recommendations.size());
            assertEquals(9501L, session.recommendations.get(0).productId());
            assertNull(session.candidates.get(9501L).productUrl());
            assertTrue(session.assistantMessage.contains("لینک مستقیم: در داده‌های فعلی در دسترس نیست"));
            assertTrue(session.assistantMessage.contains("Synthetic Fallback Product"));
            assertEquals(1, hits.get("/v2/products").get());
        }
    }

    private static String detailJson(long id, String title, String urlJsonField) {
        return """
                {"id":%d,"title":"%s",%s
                 "summary":"Synthetic detail summary","description":"Synthetic detail description",
                 "price":180000,"primary_price":200000,
                 "discount":{"amount":20000,"percent":10,"label":"synthetic-detail"},
                 "photo":{"id":3,"original":"https://example.test/synthetic/%d-original.jpg",
                   "md":"https://example.test/synthetic/%d-md.jpg"},
                 "vendor":{"id":30,"identifier":"synthetic-vendor-%d","title":"Synthetic Vendor"},
                 "category":{"id":7,"title":"Synthetic Category"},
                 "is_saleable":true,"is_showable":false,"is_available":true,
                 "can_add_to_cart":true,"inventory":9,
                 "has_selectable_variation":true,"is_free_shipping":false,
                 "shipping_data":{"illegal_for_iran":false,"illegal_for_same_city":true},
                 "rating":4.7,"review_count":21,"preparation_day":3,
                 "attributes":[{"id":11,"key":"جنس","value":"پنبه"}],
                 "attribute_groups":[{"title":"مشخصات","attributes":[
                   {"id":21,"title":"سایز","value":"بزرگ"}]}],
                 "variants":[{"id":501,"stock":4,"price":175000,"primary_price":195000,
                   "sku":"SYN-%d-A","discount":{"amount":20000},"properties":[]}]}
                """.formatted(id, title, urlJsonField, id, id, id, id);
    }
}
