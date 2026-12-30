package com.basalam;

import com.basalam.agent.AgentSession;
import com.basalam.agent.ShoppingAgent;
import com.basalam.checkout.MockCheckoutGateway;
import com.basalam.checkout.PaymentAttemptLog;
import com.basalam.checkout.PaymentService;
import com.basalam.config.AppConfig;
import com.basalam.model.Product;
import com.basalam.support.FakeBasalamApi;
import com.basalam.support.FakeLlmClient;
import com.basalam.support.TestData;
import com.basalam.util.Json;
import com.basalam.web.WebServer;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WebServerTest {
    @TempDir
    Path tempDir;

    private WebServer server;
    private String base;
    private HttpClient http;

    @BeforeEach
    void start() {
        AppConfig config = TestData.config().port(0).build();
        Product product = Product.builder()
                .id(1)
                .title("<script>alert('x')</script> هدیه")
                .price(200_000L)
                .rating(4.5)
                .reviewCount(3)
                .inventory(4)
                .canAddToCart(true)
                .saleable(true)
                .imageUrl("https://example.test/p.jpg")
                .productUrl("https://basalam.com/p/1")
                .vendorName("<b>فروشنده</b>")
                .build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(product);
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> {
            if (idx == 0) {
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("s", "search_products", FakeLlmClient.args("q", "هدیه")));
            }
            if (idx == 1) {
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("d", "get_product_details", FakeLlmClient.args("product_id", 1)));
            }
            return FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("r", "recommend", FakeLlmClient.args("products", List.of(
                            Map.of("product_id", 1, "reason", "<img src=x onerror=alert(1)> گزینه خوب")))));
        });
        MockCheckoutGateway gateway = new MockCheckoutGateway();
        PaymentService paymentService = new PaymentService(config, gateway,
                new PaymentAttemptLog(tempDir.resolve("web-attempts.log")));
        ShoppingAgent agent = new ShoppingAgent(config, llm, api, gateway, paymentService);
        server = new WebServer(agent, config);
        server.start();
        base = "http://127.0.0.1:" + server.port();
        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    }

    @AfterEach
    void stop() {
        if (server != null) server.stop();
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(base + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> post(String path, Object body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(base + path))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(Json.write(body), StandardCharsets.UTF_8))
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private JsonNode awaitState(String sessionId, String expected, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        JsonNode last = null;
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> res = get("/api/state?sessionId=" + sessionId);
            assertEquals(200, res.statusCode());
            last = Json.parse(res.body());
            if (expected.equals(last.path("state").asText()) && !last.path("busy").asBoolean()) {
                return last;
            }
            Thread.sleep(40);
        }
        throw new AssertionError("Timed out waiting for state " + expected + ", last=" + last);
    }

    @Test
    void bindsLoopbackOnlyAndServesPersianRtlPageWithMockBanner() throws Exception {
        assertEquals("127.0.0.1", server.bindAddress());
        HttpResponse<String> res = get("/");
        assertEquals(200, res.statusCode());
        String html = res.body();
        assertTrue(html.contains("dir=\"rtl\""));
        assertTrue(html.contains("lang=\"fa\""));
        assertTrue(html.contains("حالت نمایشی — خرید واقعی انجام نمی‌شود"));
        assertTrue(html.contains("<div id=\"mockBanner\" class=\"mock-banner\">"),
                "mock banner must be visible immediately in mock mode");
        assertTrue(html.contains("textContent"));
        assertTrue(html.contains("safeUrl"));
        assertTrue(html.contains("safeProductUrl"));
        // Dynamic API/LLM text is never embedded into the static HTML.
        assertFalse(html.contains("<script>alert('x')</script>"));
        assertEquals("nosniff", res.headers().firstValue("X-Content-Type-Options").orElse(""));
        assertTrue(res.headers().firstValue("Content-Security-Policy").orElse("").contains("default-src 'self'"));
    }

    @Test
    void fullMockFlowThroughHttpApiAndJsonTextIsNotHtml() throws Exception {
        HttpResponse<String> empty = post("/api/request", Map.of("text", "  "));
        assertEquals(400, empty.statusCode());

        HttpResponse<String> created = post("/api/request", Map.of("text", "هدیه با ۵۰۰ هزار تومان"));
        assertEquals(200, created.statusCode());
        String sessionId = Json.parse(created.body()).get("sessionId").asText();

        JsonNode presented = awaitState(sessionId, "PRESENT", 5000);
        assertEquals(true, presented.get("mockMode").asBoolean());
        assertEquals(1, presented.get("recommendations").size());
        // The raw seller/LLM strings are returned as JSON data (the browser inserts them with textContent).
        assertEquals("<script>alert('x')</script> هدیه", presented.get("recommendations").get(0).get("title").asText());
        String reason = presented.get("recommendations").get(0).get("reason").asText();
        assertFalse(reason.contains("<img"), "markup reason must be rejected and replaced");
        assertTrue(reason.contains("ریال"), "rejected reason must use the grounded rial fallback");

        HttpResponse<String> reply = post("/api/reply", Map.of("sessionId", sessionId, "text", "پاسخ اضافه"));
        assertEquals(409, reply.statusCode());

        HttpResponse<String> selected = post("/api/select", Map.of("sessionId", sessionId, "productId", 1));
        assertEquals(200, selected.statusCode());
        JsonNode selectedView = Json.parse(selected.body());
        assertEquals("CONFIRM_PAYMENT", selectedView.get("state").asText());
        String confirmationId = selectedView.path("checkout").path("confirmationId").asText();
        assertFalse(confirmationId.isBlank());

        HttpResponse<String> confirmed = post("/api/confirm",
                Map.of("sessionId", sessionId, "confirmationId", confirmationId));
        assertEquals(200, confirmed.statusCode());
        JsonNode done = awaitState(sessionId, "DONE", 5000);
        assertEquals("PAID", done.path("checkout").path("paymentOutcome").asText());
        assertEquals(true, done.path("checkout").path("invoice").path("id").isNumber());
    }

    @Test
    void rejectsInvalidRequestsAndUnknownSessions() throws Exception {
        assertEquals(404, get("/api/state?sessionId=missing").statusCode());
        assertEquals(404, post("/api/select", Map.of("sessionId", "missing", "productId", 1)).statusCode());
        HttpResponse<String> badBody = http.send(HttpRequest.newBuilder(URI.create(base + "/api/request"))
                        .POST(HttpRequest.BodyPublishers.ofString("{not-json"))
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertNotEquals(200, badBody.statusCode());
        assertEquals(404, get("/nope").statusCode());
    }
}
