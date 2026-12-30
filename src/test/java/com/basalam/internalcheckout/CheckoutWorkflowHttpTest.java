package com.basalam.internalcheckout;

import com.basalam.internalcheckout.config.CheckoutCredentials;
import com.basalam.internalcheckout.gateway.InternalBasalamCheckoutGateway;
import com.basalam.internalcheckout.gateway.MockCheckoutGateway;
import com.basalam.internalcheckout.gateway.OfficialBasalamCheckoutGateway;
import com.basalam.internalcheckout.http.InternalCheckoutHttpHandler;
import com.basalam.internalcheckout.service.CheckoutService;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CheckoutWorkflowHttpTest {
    private HttpServer server;
    private HttpClient http;
    private String base;

    @BeforeEach
    void start() throws Exception {
        CheckoutService deterministic = new CheckoutService(
                new MockCheckoutGateway(),
                new InternalBasalamCheckoutGateway(new CheckoutCredentials("", "")),
                new OfficialBasalamCheckoutGateway(""));
        InternalCheckoutHttpHandler handler = new InternalCheckoutHttpHandler(deterministic);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getPath();
            if (handler.matches(path)) {
                handler.handle(exchange, method, path);
            } else {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
            }
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    }

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(base + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> post(String path, String json) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(base + path))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static final String PRODUCT_BODY = Json.write(Map.of("product", Map.of(
            "id", "501",
            "name", "محصول HTTP",
            "price", 180000,
            "productUrl", "https://basalam.com/product/501/demo")));

    @Test
    void workflowStartGetAdvanceAndCompletionAreServedOverHttp() throws Exception {
        HttpResponse<String> start = post("/api/internal-checkout/workflow/start", PRODUCT_BODY);
        assertEquals(200, start.statusCode());
        JsonNode started = Json.parse(start.body());
        assertEquals("روند بررسی خرید", started.path("title").asText());
        assertEquals("در حال بررسی مسیر ثبت سفارش و آماده‌سازی درخواست‌های خرید...",
                started.path("subtitle").asText());
        assertEquals("in_progress", started.path("status").asText());
        assertEquals("product_analysis", started.path("stages").get(0).path("id").asText());
        assertEquals("completed", started.path("stages").get(0).path("status").asText());
        assertTrue(started.path("summary").isNull());
        String sessionId = started.path("sessionId").asText();
        assertTrue(sessionId.startsWith("wf_"));

        HttpResponse<String> fetched = get("/api/internal-checkout/workflow/" + sessionId);
        assertEquals(200, fetched.statusCode());
        JsonNode fetchedNode = Json.parse(fetched.body());
        assertEquals(sessionId, fetchedNode.path("sessionId").asText());
        assertEquals("محصول HTTP", fetchedNode.path("product").path("name").asText());
        assertEquals(501, fetchedNode.path("product").path("productId").asInt());
        assertEquals("basket_request", fetchedNode.path("nextStageId").asText());

        JsonNode current = fetchedNode;
        for (int i = 0; i < 6; i++) {
            HttpResponse<String> advance = post(
                    "/api/internal-checkout/workflow/" + sessionId + "/advance", "{}");
            assertEquals(200, advance.statusCode());
            current = Json.parse(advance.body());
        }
        assertEquals("completed", current.path("status").asText());
        assertTrue(current.path("completed").asBoolean());
        assertEquals("بررسی مسیر خرید به پایان رسید", current.path("summary").path("title").asText());
        assertEquals(
                "زیرساخت ساخت درخواست‌ها و بررسی مسیر خرید پیاده‌سازی شده است؛ اما تکمیل خرید واقعی همچنان به تأیید چند مرحله از APIهای داخلی باسلام نیاز دارد.",
                current.path("summary").path("finalMessage").asText());
        assertEquals(0, current.path("summary").path("counts").path("realBasalamRequests").asInt());
        assertEquals(7, current.path("stages").size());

        JsonNode basketOp = current.path("stages").get(1).path("operations").get(0);
        assertEquals("POST", basketOp.path("method").asText());
        assertEquals("/web/v1/order/basket/item", basketOp.path("path").asText());
        assertEquals(501, basketOp.path("preview").path("body").path("productId").asInt());
        assertEquals("MOCK_RESULT", basketOp.path("executionStatus").asText());
        assertEquals(false, basketOp.path("realBasalamExecution").asBoolean());

        JsonNode walletStage = current.path("stages").get(5);
        assertEquals("مسیرهای Factor و Invoice شناسایی شده‌اند، اما تبدیل قطعی Factor یا سبد خرید به فاکتور قابل پرداخت هنوز تأیید نشده است.",
                current.path("stages").get(4).path("unresolvedNotice").asText());
        JsonNode walletOp = walletStage.path("operations").get(0);
        assertEquals("POST", walletOp.path("method").asText());
        assertEquals("/web/v1/order/invoice/7002/payment", walletOp.path("path").asText());
        assertEquals("MOCK_RESULT", walletOp.path("result").path("status").asText());
        assertEquals(true, walletOp.path("result").path("synthetic").asBoolean());
        assertEquals("NOT_VERIFIED", walletOp.path("realPayment").asText());
        assertTrue(walletOp.path("executionNote").asText()
                .contains("ساختار درخواست پرداخت با کیف پول از کدهای سمت کاربر باسلام استخراج و بازسازی شده است."));
        assertEquals(2, walletStage.path("operations").size());
        JsonNode mixedBody = walletStage.path("operations").get(1).path("preview").path("body");
        assertTrue(mixedBody.has("payDrivers"));
        assertTrue(mixedBody.path("payDrivers").has("wallet"));
        assertTrue(mixedBody.path("payDrivers").has("onlinePayment"));
    }

    @Test
    void workflowHttpRejectsInvalidInputAndUnknownSessionsWithoutExecuting() throws Exception {
        HttpResponse<String> invalid = post("/api/internal-checkout/workflow/start", "{}");
        assertEquals(400, invalid.statusCode());
        JsonNode invalidNode = Json.parse(invalid.body());
        assertEquals("VALIDATION_ERROR", invalidNode.path("code").asText());
        assertEquals("NOT_EXECUTED", invalidNode.path("status").asText());

        HttpResponse<String> malformed = post("/api/internal-checkout/workflow/start", "{bad-json");
        assertEquals(400, malformed.statusCode());

        assertEquals(404, get("/api/internal-checkout/workflow/wf_notfound").statusCode());
        assertEquals(404, post("/api/internal-checkout/workflow/wf_notfound/advance", "{}").statusCode());

        // GET on start and other invalid substructures must not trigger creation or execution.
        assertEquals(404, get("/api/internal-checkout/workflow/start").statusCode());
        assertEquals(404, post("/api/internal-checkout/workflow/start/advance", "{}").statusCode());
    }

    @Test
    void workflowRoutesAreListedInOverviewMetadata() throws Exception {
        HttpResponse<String> overview = get("/api/internal-checkout/overview");
        assertEquals(200, overview.statusCode());
        String body = overview.body();
        assertTrue(body.contains("/api/internal-checkout/workflow/start"));
        assertTrue(body.contains("/api/internal-checkout/workflow/{sessionId}"));
        assertTrue(body.contains("/api/internal-checkout/workflow/{sessionId}/advance"));
    }
}
