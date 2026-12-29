package com.basalam;

import com.basalam.basalam.BasalamException;
import com.basalam.basalam.HttpBasalamApi;
import com.basalam.config.AppConfig;
import com.basalam.config.PriceUnit;
import com.basalam.model.Category;
import com.basalam.model.CustomerOrder;
import com.basalam.model.Invoice;
import com.basalam.model.PaymentCallResult;
import com.basalam.model.Product;
import com.basalam.model.ShippingInfo;
import com.basalam.model.UserProfile;
import com.basalam.support.TestData;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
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

        for (String emptyBody : List.of("{}", "[]", "{\"data\":[]}", "{\"products\":[]}")) {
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
        assertTrue(detail.detailLoaded());
        assertEquals(Boolean.TRUE, detail.saleable());
        assertEquals(Boolean.TRUE, detail.canAddToCart());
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
}
