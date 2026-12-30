package com.basalam.internalcheckout;

import com.basalam.checkout.PaymentAttemptLog;
import com.basalam.checkout.PaymentService;
import com.basalam.config.AppConfig;
import com.basalam.agent.ShoppingAgent;
import com.basalam.internalcheckout.config.CheckoutCredentials;
import com.basalam.internalcheckout.gateway.InternalBasalamCheckoutGateway;
import com.basalam.internalcheckout.http.InternalCheckoutHttpHandler;
import com.basalam.internalcheckout.service.CheckoutService;
import com.basalam.support.FakeBasalamApi;
import com.basalam.support.FakeLlmClient;
import com.basalam.support.TestData;
import com.basalam.util.Json;
import com.basalam.web.WebServer;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InternalCheckoutHttpIntegrationTest {
    @TempDir
    Path tempDir;

    private HttpServer handlerServer;
    private HttpClient http;
    private String handlerBase;
    private WebServer webServer;
    private String webBase;

    @BeforeEach
    void start() throws Exception {
        CheckoutService deterministic = new CheckoutService(
                new com.basalam.internalcheckout.gateway.MockCheckoutGateway(),
                new InternalBasalamCheckoutGateway(new CheckoutCredentials("", "")),
                new com.basalam.internalcheckout.gateway.OfficialBasalamCheckoutGateway(""));
        InternalCheckoutHttpHandler handler = new InternalCheckoutHttpHandler(deterministic);
        handlerServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        handlerServer.createContext("/", exchange -> {
            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getPath();
            if (handler.matches(path)) {
                handler.handle(exchange, method, path);
            } else {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
            }
        });
        handlerServer.start();
        handlerBase = "http://127.0.0.1:" + handlerServer.getAddress().getPort();
        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

        AppConfig config = TestData.config().port(0).build();
        FakeBasalamApi api = new FakeBasalamApi();
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> FakeLlmClient.toolCalls(10, 5,
                FakeLlmClient.call("r", "recommend", FakeLlmClient.args("products", List.of()))));
        com.basalam.checkout.MockCheckoutGateway legacyGateway = new com.basalam.checkout.MockCheckoutGateway();
        PaymentService paymentService = new PaymentService(config, legacyGateway,
                new PaymentAttemptLog(tempDir.resolve("attempts.log")));
        ShoppingAgent agent = new ShoppingAgent(config, llm, api, legacyGateway, paymentService);
        webServer = new WebServer(agent, config);
        webServer.start();
        webBase = "http://127.0.0.1:" + webServer.port();
    }

    @AfterEach
    void stop() {
        if (handlerServer != null) handlerServer.stop(0);
        if (webServer != null) webServer.stop();
    }

    private HttpResponse<String> get(String base, String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(base + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> post(String base, String path, String json) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(base + path))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> post(String path, Object body) throws Exception {
        return post(handlerBase, path, Json.write(body));
    }

    @Test
    void allOverviewAndMetadataRoutesReturnBackendOwnedData() throws Exception {
        HttpResponse<String> overview = get(handlerBase, "/api/internal-checkout/overview");
        assertEquals(200, overview.statusCode());
        JsonNode ov = Json.parse(overview.body());
        assertEquals("روند بررسی خرید", ov.path("title").asText());
        assertEquals("در حال بررسی مسیر ثبت سفارش و آماده‌سازی درخواست‌های خرید...", ov.path("subtitle").asText());
        assertEquals("mock", ov.path("defaultExecutionMode").asText());
        assertEquals(39, ov.path("counters").path("totalEndpoints").asInt());
        assertEquals(34, ov.path("counters").path("builderSupported").asInt());
        assertEquals(5, ov.path("counters").path("unsupportedOperations").asInt());
        assertEquals(false, ov.path("safety").path("liveStateChangingEnabled").asBoolean());
        assertEquals("LIVE_EXECUTION_DISABLED", ov.path("safety").path("liveStateChangingResult").asText());
        assertTrue(overview.body().contains("LIVE READ-ONLY VERIFIED"));

        JsonNode endpoints = Json.parse(get(handlerBase, "/api/internal-checkout/endpoints").body());
        assertEquals(39, endpoints.path("count").asInt());
        assertEquals(39, endpoints.path("endpoints").size());
        for (JsonNode endpoint : endpoints.path("endpoints")) {
            for (String field : new String[]{"id", "category", "method", "path", "purpose", "evidence",
                    "implementationStatus", "testStatus", "sideEffect", "liveExecutionAllowed",
                    "builderSupported", "limitation", "sourceReference", "inputFields", "sampleInput",
                    "executionEligibility"}) {
                assertTrue(endpoint.has(field), endpoint.path("id").asText() + " missing " + field);
            }
            assertFalse(endpoint.path("executionEligibility").path("liveStateChanging").asBoolean());
            assertTrue(endpoint.path("sourceReference").asText().length() > 0);
        }

        JsonNode capabilities = Json.parse(get(handlerBase, "/api/internal-checkout/capabilities").body());
        assertEquals(false, capabilities.path("liveStateChangingSupported").asBoolean());
        assertEquals("LIVE_EXECUTION_DISABLED", capabilities.path("stateChangingPolicy").asText());
        assertEquals(5, capabilities.path("unsupportedOperations").size());
        assertTrue(capabilities.path("walletBranches").size() >= 5);
        assertEquals(39, capabilities.path("capabilities").size());

        JsonNode architecture = Json.parse(get(handlerBase, "/api/internal-checkout/architecture").body());
        assertEquals(6, architecture.path("stages").size());
        assertEquals(4, architecture.path("unresolvedTransitions").size());
        assertTrue(architecture.toString().contains("factor_to_payable_invoice"));
        assertEquals(3, architecture.path("paymentComparisons").size());
        assertTrue(architecture.path("paymentComparisons").toString().contains("official_invoice_payment"));
        assertEquals(7, architecture.path("distinctions").size());

        JsonNode research = Json.parse(get(handlerBase, "/api/internal-checkout/research").body());
        assertEquals(5, research.path("findings").size());
        assertTrue(research.toString().contains("LIVE_EXECUTION_DISABLED"));
        assertTrue(research.toString().contains("Spend Credit"));
    }

    @Test
    void previewEndpointValidatesAndNeverAcceptsArbitraryUrlOrMethod() throws Exception {
        JsonNode request = Json.parse("""
                {"operation":"internal.basket.add-item",
                 "input":{"productId":10001,"quantity":2,"variationId":20001,"light":false},
                 "url":"https://evil.example/steal","method":"DELETE"}
                """);
        HttpResponse<String> response = post("/api/internal-checkout/preview", request);
        assertEquals(200, response.statusCode());
        JsonNode preview = Json.parse(response.body());
        assertEquals("internal.basket.add-item", preview.path("operation").asText());
        assertEquals("POST", preview.path("method").asText());
        assertEquals("https://services.basalam.com/web/v1/order/basket/item?light=false", preview.path("url").asText());
        assertEquals(10001, preview.path("body").path("productId").asLong());
        assertFalse(response.body().contains("evil.example"));
        assertTrue(preview.path("headersDescription").path("Authorization").asText().contains("[REDACTED]"));
        assertFalse(response.body().contains("Bearer mock"));
    }

    @Test
    void previewValidationUnknownAndUnsupportedErrorsAreExplicit() throws Exception {
        HttpResponse<String> invalid = post("/api/internal-checkout/preview",
                Map.of("operation", "internal.basket.add-item", "input", Map.of("productId", -5)));
        assertEquals(400, invalid.statusCode());
        JsonNode invalidBody = Json.parse(invalid.body());
        assertEquals("VALIDATION_ERROR", invalidBody.path("code").asText());
        assertEquals("NOT_EXECUTED", invalidBody.path("status").asText());
        assertTrue(invalidBody.path("validationErrors").size() >= 1);

        HttpResponse<String> unknown = post("/api/internal-checkout/preview",
                Map.of("operation", "https://evil.example/x", "input", Map.of()));
        assertEquals(400, unknown.statusCode());
        assertEquals("UNKNOWN_OPERATION", Json.parse(unknown.body()).path("code").asText());

        HttpResponse<String> unsupported = post("/api/internal-checkout/preview",
                Map.of("operation", "internal.address.create", "input", Map.of()));
        assertEquals(422, unsupported.statusCode());
        JsonNode unsupportedBody = Json.parse(unsupported.body());
        assertEquals("UNSUPPORTED_OPERATION", unsupportedBody.path("code").asText());
        assertEquals("NOT_EXECUTED", unsupportedBody.path("status").asText());
        assertEquals("BLOCKED", unsupportedBody.path("evidence").asText());

        HttpResponse<String> malformed = post(handlerBase, "/api/internal-checkout/preview", "{not-json");
        assertEquals(400, malformed.statusCode());
        assertEquals("INVALID_REQUEST", Json.parse(malformed.body()).path("code").asText());

        HttpResponse<String> missing = post(handlerBase, "/api/internal-checkout/preview", "{}");
        assertEquals(400, missing.statusCode());
        assertEquals("VALIDATION_ERROR", Json.parse(missing.body()).path("code").asText());
    }

    @Test
    void mockExecuteSupportsSuccessFailureUnknownAndDefaultMode() throws Exception {
        HttpResponse<String> success = post("/api/internal-checkout/mock-execute",
                Map.of("operation", "internal.basket.add-item",
                        "input", Map.of("productId", 10001, "quantity", 1, "light", false)));
        assertEquals(200, success.statusCode());
        JsonNode successBody = Json.parse(success.body());
        assertEquals("MOCK_RESULT", successBody.path("status").asText());
        assertEquals("mock", successBody.path("mode").asText());
        assertEquals("MOCK TESTED", successBody.path("evidence").asText());
        assertTrue(successBody.path("synthetic").asBoolean());
        assertFalse(successBody.path("unknownResponseStructure").asBoolean());

        HttpResponse<String> failure = post("/api/internal-checkout/mock-execute",
                Map.of("operation", "internal.basket.read", "input", Map.of(), "scenario", "http-error"));
        assertEquals("MOCK_FAILURE", Json.parse(failure.body()).path("status").asText());

        HttpResponse<String> unknown = post("/api/internal-checkout/mock-execute",
                Map.of("operation", "internal.basket.read", "input", Map.of(), "scenario", "unknown-response"));
        JsonNode unknownBody = Json.parse(unknown.body());
        assertEquals("MOCK_RESULT", unknownBody.path("status").asText());
        assertTrue(unknownBody.path("unknownResponseStructure").asBoolean());

        HttpResponse<String> defaultExecute = post("/api/internal-checkout/execute",
                Map.of("operation", "internal.basket.read", "input", Map.of()));
        assertEquals(200, defaultExecute.statusCode());
        JsonNode defaultBody = Json.parse(defaultExecute.body());
        assertEquals("MOCK_RESULT", defaultBody.path("status").asText());
        assertEquals("mock", defaultBody.path("mode").asText());
    }

    @Test
    void liveWriteAndPostBalanceAreBlockedWithNoBypass() throws Exception {
        for (String operation : new String[]{
                "internal.basket.add-item", "internal.factor.payment", "internal.invoice.payment",
                "official.invoice.payment", "official.wallet.spend-credit", "official.wallet.balance"}) {
            JsonNode endpoint = null;
            JsonNode sample = null;
            JsonNode endpoints = Json.parse(get(handlerBase, "/api/internal-checkout/endpoints").body());
            for (JsonNode candidate : endpoints.path("endpoints")) {
                if (operation.equals(candidate.path("id").asText())) {
                    endpoint = candidate;
                    sample = candidate.path("sampleInput");
                    break;
                }
            }
            assertNotNull(endpoint, operation);
            HttpResponse<String> viaExecute = post("/api/internal-checkout/execute",
                    Map.of("operation", operation, "mode", "live-state-changing", "input", sample));
            JsonNode body = Json.parse(viaExecute.body());
            assertEquals("LIVE_EXECUTION_DISABLED", body.path("status").asText(), operation);
            assertEquals("BLOCKED", body.path("evidence").asText(), operation);
            assertFalse(body.path("executed").asBoolean(), operation);

            HttpResponse<String> viaReadOnly = post("/api/internal-checkout/live-read-only-execute",
                    Map.of("operation", operation, "input", sample));
            JsonNode readOnlyBody = Json.parse(viaReadOnly.body());
            assertEquals("LIVE_EXECUTION_DISABLED", readOnlyBody.path("status").asText(), operation);
            assertFalse(readOnlyBody.path("executed").asBoolean(), operation);
        }
    }

    @Test
    void liveReadOnlyMissingCredentialsSkipsWithZeroNetwork() throws Exception {
        for (String operation : new String[]{"internal.basket.read", "official.basket.read"}) {
            JsonNode sample = Json.parse("{}");
            HttpResponse<String> response = post("/api/internal-checkout/live-read-only-execute",
                    Map.of("operation", operation, "input", sample));
            assertEquals(200, response.statusCode());
            JsonNode body = Json.parse(response.body());
            assertEquals("SKIPPED_MISSING_CREDENTIALS", body.path("status").asText(), operation);
            assertEquals("UNVERIFIED", body.path("evidence").asText(), operation);
            assertFalse(body.path("executed").asBoolean(), operation);
            assertFalse(body.path("synthetic").asBoolean(), operation);
        }
    }

    @Test
    void unsupportedOperationExecutionReturnsNotExecutedWhileMockFailureCanBeSimulated() throws Exception {
        JsonNode unsupported = Json.parse(post("/api/internal-checkout/mock-execute",
                Map.of("operation", "internal.factor.method", "input", Map.of())).body());
        assertEquals("NOT_EXECUTED", unsupported.path("status").asText());
        assertEquals("BLOCKED", unsupported.path("evidence").asText());
        assertTrue(unsupported.path("message").asText().startsWith("UNSUPPORTED_OPERATION"));

        HttpResponse<String> badMode = post("/api/internal-checkout/execute",
                Map.of("operation", "internal.basket.read", "mode", "not-a-mode", "input", Map.of()));
        assertEquals(400, badMode.statusCode());
        assertEquals("VALIDATION_ERROR", Json.parse(badMode.body()).path("code").asText());

        HttpResponse<String> wrongMethod = http.send(HttpRequest.newBuilder(
                        URI.create(handlerBase + "/api/internal-checkout/overview"))
                        .PUT(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertEquals(405, wrongMethod.statusCode());

        HttpResponse<String> unknownRoute = get(handlerBase, "/api/internal-checkout/nope");
        assertEquals(404, unknownRoute.statusCode());
    }

    @Test
    void existingLegacyDashboardRouteIsUnchangedAndCheckoutRoutesAreDelegatedByWebServer() throws Exception {
        HttpResponse<String> legacy = get(webBase, "/");
        assertEquals(200, legacy.statusCode());
        assertTrue(legacy.body().contains("dir=\"rtl\""));

        HttpResponse<String> overview = get(webBase, "/api/internal-checkout/overview");
        assertEquals(200, overview.statusCode());
        assertEquals(39, Json.parse(overview.body()).path("counters").path("totalEndpoints").asInt());

        HttpResponse<String> preview = post(webBase, "/api/internal-checkout/preview",
                Json.write(Map.of("operation", "official.wallet.balance",
                        "input", Map.of("userId", 123, "filters", List.of(Map.of("cash", true))))));
        assertEquals(200, preview.statusCode());
        JsonNode previewBody = Json.parse(preview.body());
        assertEquals("POST", previewBody.path("method").asText());
        assertEquals("https://openapi.basalam.com/v1/users/123/balance", previewBody.path("url").asText());
        assertFalse(previewBody.path("liveReadOnlyAllowed").asBoolean());

        HttpResponse<String> mock = post(webBase, "/api/internal-checkout/mock-execute",
                Json.write(Map.of("operation", "internal.basket.read", "input", Map.of())));
        assertEquals(200, mock.statusCode());
        assertEquals("MOCK_RESULT", Json.parse(mock.body()).path("status").asText());
    }
}
