package com.basalam;

import com.basalam.agent.AgentSession;
import com.basalam.agent.ShoppingAgent;
import com.basalam.checkout.CheckoutGateway;
import com.basalam.checkout.PaymentAttemptLog;
import com.basalam.checkout.PaymentService;
import com.basalam.config.AppConfig;
import com.basalam.llm.LlmMessage;
import com.basalam.llm.LlmResponse;
import com.basalam.llm.LlmUsage;
import com.basalam.support.FakeBasalamApi;
import com.basalam.support.FakeLlmClient;
import com.basalam.support.RecordingGateway;
import com.basalam.support.TestData;
import com.basalam.util.ErrorSanitizer;
import com.basalam.util.Json;
import com.basalam.web.WebServer;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Milestone 4 regression coverage for M3-AUDIT-004: HTTP busy/claim lifecycle,
 * conflicting request rejection, sanitized async failures and submission rejection rollback.
 */
class WebServerLifecycleTest {
    @TempDir
    Path tempDir;

    private WebServer server;
    private String base;
    private HttpClient http;

    @BeforeEach
    void initHttp() {
        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop();
            server = null;
        }
    }

    private void start(WebServer webServer) {
        this.server = webServer;
        webServer.start();
        this.base = "http://127.0.0.1:" + webServer.port();
    }

    private ShoppingAgent agent(AppConfig config, FakeLlmClient llm, FakeBasalamApi api,
                                CheckoutGateway gateway) {
        PaymentService paymentService = new PaymentService(config, gateway,
                new PaymentAttemptLog(tempDir.resolve("attempts-" + System.nanoTime() + ".log")));
        return new ShoppingAgent(config, llm, api, gateway, paymentService);
    }

    private static LlmResponse stop(String content) {
        return new LlmResponse(LlmMessage.assistant(content), new LlmUsage(1, 1, 2), "stop");
    }

    private static FakeLlmClient slowLlm(CountDownLatch entered, CountDownLatch release) {
        return new FakeLlmClient((req, idx) -> {
            entered.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("release timeout");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted", e);
            }
            return stop("پایانی");
        });
    }

    private static FakeLlmClient productFlowLlm() {
        return new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> new LlmResponse(LlmMessage.assistantToolCalls(null, List.of(
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")))),
                    new LlmUsage(1, 1, 2), "tool_calls");
            case 1 -> new LlmResponse(LlmMessage.assistantToolCalls(null, List.of(
                    FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 1)))),
                    new LlmUsage(1, 1, 2), "tool_calls");
            case 2 -> new LlmResponse(LlmMessage.assistantToolCalls(null, List.of(
                    FakeLlmClient.call("r1", "recommend", FakeLlmClient.args("products",
                            List.of(Map.of("product_id", 1, "reason", "مناسب")))))),
                    new LlmUsage(1, 1, 2), "tool_calls");
            default -> stop("پایانی");
        });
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

    private JsonNode state(String sessionId) throws Exception {
        HttpResponse<String> res = get("/api/state?sessionId=" + sessionId);
        assertEquals(200, res.statusCode());
        return Json.parse(res.body());
    }

    private JsonNode awaitView(String sessionId, Predicate<JsonNode> predicate, long timeoutMs)
            throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        JsonNode last = null;
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> res = get("/api/state?sessionId=" + sessionId);
            assertEquals(200, res.statusCode());
            last = Json.parse(res.body());
            if (predicate.test(last)) {
                return last;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Timed out waiting for session view, last=" + last);
    }

    private JsonNode awaitState(String sessionId, String expectedState, long timeoutMs) throws Exception {
        return awaitView(sessionId,
                view -> expectedState.equals(view.path("state").asText()) && !view.path("busy").asBoolean(),
                timeoutMs);
    }

    @Test
    void busyIsClaimedBeforeAsyncWorkAndConflictingOperationsReturn409() throws Exception {
        AppConfig config = TestData.config().port(0).build();
        FakeBasalamApi api = new FakeBasalamApi();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ShoppingAgent agent = agent(config, slowLlm(entered, release), api, new RecordingGateway(true));
        start(new WebServer(agent, config));

        String sessionId;
        try {
            HttpResponse<String> created = post("/api/request", Map.of("text", "هدیه"));
            assertEquals(200, created.statusCode());
            sessionId = Json.parse(created.body()).get("sessionId").asText();
            assertTrue(entered.await(5, TimeUnit.SECONDS));

            // The claim is visible as busy while the async LLM call is still blocked.
            JsonNode active = state(sessionId);
            assertTrue(active.path("busy").asBoolean());
            assertEquals("SEARCH_LOOP", active.path("state").asText());

            assertEquals(409, post("/api/select",
                    Map.of("sessionId", sessionId, "productId", 1)).statusCode());
            assertEquals(409, post("/api/refresh-checkout",
                    Map.of("sessionId", sessionId)).statusCode());
            assertEquals(409, post("/api/confirm",
                    Map.of("sessionId", sessionId, "confirmationId", "x")).statusCode());
            assertEquals(409, post("/api/verify", Map.of("sessionId", sessionId)).statusCode());
            assertEquals(409, post("/api/reply",
                    Map.of("sessionId", sessionId, "text", "جواب")).statusCode());
        } finally {
            release.countDown();
        }

        JsonNode presented = awaitState(sessionId, "PRESENT", 5000);
        assertFalse(presented.path("busy").asBoolean());

        // After release, a new request can be submitted and processed normally.
        HttpResponse<String> second = post("/api/request", Map.of("text", "دوباره"));
        assertEquals(200, second.statusCode());
        String secondId = Json.parse(second.body()).get("sessionId").asText();
        JsonNode secondPresented = awaitState(secondId, "PRESENT", 5000);
        assertFalse(secondPresented.path("busy").asBoolean());
    }

    @Test
    void asyncRequestFailureIsSanitizedAndReleasesBusy() throws Exception {
        AppConfig config = TestData.config().port(0).build();
        FakeBasalamApi api = new FakeBasalamApi();
        CheckoutGateway gateway = new RecordingGateway(true);
        PaymentService paymentService = new PaymentService(config, gateway,
                new PaymentAttemptLog(tempDir.resolve("request-failure-attempts.log")));
        ShoppingAgent agent = new ShoppingAgent(config,
                new FakeLlmClient((req, idx) -> stop("پایانی")), api, gateway, paymentService) {
            @Override
            public void startNewRequest(AgentSession session, String userText, OperationClaim claim) {
                throw new RuntimeException("C:\\secret\\path Bearer request-secret");
            }
        };
        start(new WebServer(agent, config));

        HttpResponse<String> created = post("/api/request", Map.of("text", "هدیه"));
        assertEquals(200, created.statusCode());
        String sessionId = Json.parse(created.body()).get("sessionId").asText();
        JsonNode failed = awaitState(sessionId, "FAILED", 3000);
        assertFalse(failed.path("busy").asBoolean());
        assertEquals(ErrorSanitizer.unexpectedRequestFailure(), failed.path("error").asText());

        HttpResponse<String> raw = get("/api/state?sessionId=" + sessionId);
        assertFalse(raw.body().contains("request-secret"));
        assertFalse(raw.body().contains("C:\\\\secret"));
        assertFalse(raw.body().contains("Bearer"));
    }

    @Test
    void checkoutAndPaymentAsyncFailuresAreSanitizedAndReleaseClaim() throws Exception {
        AppConfig config = TestData.config().port(0).build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب هدیه", 150_000L));
        CheckoutGateway gateway = new RecordingGateway(true);
        PaymentService paymentService = new PaymentService(config, gateway,
                new PaymentAttemptLog(tempDir.resolve("async-failure-attempts.log")));
        ShoppingAgent agent = new ShoppingAgent(config, productFlowLlm(), api, gateway, paymentService) {
            @Override
            public void refreshCheckout(AgentSession session, OperationClaim claim) {
                throw new RuntimeException("C:\\secret\\checkout Bearer checkout-secret");
            }

            @Override
            public void confirmPayment(AgentSession session, String confirmationId, OperationClaim claim) {
                throw new RuntimeException("C:\\secret\\payment Bearer payment-secret");
            }
        };
        start(new WebServer(agent, config));

        HttpResponse<String> created = post("/api/request", Map.of("text", "هدیه تا ۲۰۰ هزار تومان"));
        assertEquals(200, created.statusCode());
        String sessionId = Json.parse(created.body()).get("sessionId").asText();
        awaitState(sessionId, "PRESENT", 5000);

        HttpResponse<String> selected = post("/api/select", Map.of("sessionId", sessionId, "productId", 1));
        assertEquals(200, selected.statusCode());
        JsonNode selectedView = Json.parse(selected.body());
        assertEquals("CONFIRM_PAYMENT", selectedView.path("state").asText());
        String confirmationId = selectedView.path("checkout").path("confirmationId").asText();
        assertFalse(confirmationId.isBlank());

        HttpResponse<String> refresh = post("/api/refresh-checkout", Map.of("sessionId", sessionId));
        assertEquals(200, refresh.statusCode());
        JsonNode refreshed = awaitView(sessionId,
                view -> !view.path("busy").asBoolean()
                        && ErrorSanitizer.unexpectedCheckoutFailure()
                        .equals(view.path("checkout").path("message").asText()),
                3000);
        assertFalse(refreshed.path("busy").asBoolean());
        String refreshRaw = get("/api/state?sessionId=" + sessionId).body();
        assertFalse(refreshRaw.contains("checkout-secret"));
        assertFalse(refreshRaw.contains("C:\\\\secret"));
        // Claim was released after the async failure, so another refresh is accepted (not 409).
        assertEquals(200, post("/api/refresh-checkout", Map.of("sessionId", sessionId)).statusCode());
        awaitView(sessionId, view -> !view.path("busy").asBoolean(), 3000);

        HttpResponse<String> confirm = post("/api/confirm",
                Map.of("sessionId", sessionId, "confirmationId", confirmationId));
        assertEquals(200, confirm.statusCode());
        JsonNode paymentFailed = awaitView(sessionId,
                view -> !view.path("busy").asBoolean()
                        && ErrorSanitizer.unexpectedPaymentFailure()
                        .equals(view.path("checkout").path("paymentMessage").asText()),
                3000);
        assertFalse(paymentFailed.path("busy").asBoolean());
        String paymentRaw = get("/api/state?sessionId=" + sessionId).body();
        assertFalse(paymentRaw.contains("payment-secret"));
        assertFalse(paymentRaw.contains("C:\\\\secret"));
        assertEquals(200, post("/api/confirm",
                Map.of("sessionId", sessionId, "confirmationId", confirmationId)).statusCode());
        awaitView(sessionId, view -> !view.path("busy").asBoolean(), 3000);
    }

    @Test
    void rejectedAsyncSubmissionRollsBackClaimAndSessionRegistration() throws Exception {
        AppConfig config = TestData.config().port(0).build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب هدیه", 150_000L));
        CheckoutGateway gateway = new RecordingGateway(true);
        PaymentService paymentService = new PaymentService(config, gateway,
                new PaymentAttemptLog(tempDir.resolve("rejection-attempts.log")));
        AtomicReference<AgentSession> claimedSession = new AtomicReference<>();
        ShoppingAgent agent = new ShoppingAgent(config, productFlowLlm(), api, gateway, paymentService) {
            @Override
            public OperationClaim tryClaimOperation(AgentSession session) {
                OperationClaim claim = super.tryClaimOperation(session);
                if (claim != null) {
                    claimedSession.set(session);
                }
                return claim;
            }
        };

        WebServer webServer = new WebServer(agent, config);
        Field executorField = WebServer.class.getDeclaredField("executor");
        executorField.setAccessible(true);
        ExecutorService originalExecutor = (ExecutorService) executorField.get(webServer);
        RejectingExecutor rejecting = new RejectingExecutor(originalExecutor);
        executorField.set(webServer, rejecting);

        Field sessionsField = WebServer.class.getDeclaredField("sessions");
        sessionsField.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, AgentSession> sessions = (Map<String, AgentSession>) sessionsField.get(webServer);
        start(webServer);

        rejecting.rejectNext.set(true);
        HttpResponse<String> rejected = post("/api/request", Map.of("text", "هدیه"));
        assertEquals(503, rejected.statusCode());
        AgentSession rejectedSession = claimedSession.get();
        assertNotNull(rejectedSession);
        assertFalse(rejectedSession.busy, "rejected submission must release busy");
        ShoppingAgent.OperationClaim probe = agent.tryClaimOperation(rejectedSession);
        assertNotNull(probe, "rejected submission must release its claim");
        agent.releaseOperation(probe);
        assertTrue(sessions.isEmpty(), "rejected session must not stay registered");

        rejecting.rejectNext.set(false);
        HttpResponse<String> created = post("/api/request", Map.of("text", "هدیه تا ۲۰۰ هزار تومان"));
        assertEquals(200, created.statusCode());
        String sessionId = Json.parse(created.body()).get("sessionId").asText();
        awaitState(sessionId, "PRESENT", 5000);
        HttpResponse<String> selected = post("/api/select", Map.of("sessionId", sessionId, "productId", 1));
        assertEquals(200, selected.statusCode());
        String confirmationId = Json.parse(selected.body()).path("checkout").path("confirmationId").asText();
        assertFalse(confirmationId.isBlank());
        awaitView(sessionId, view -> !view.path("busy").asBoolean(), 3000);

        rejecting.rejectNext.set(true);
        HttpResponse<String> rejectedConfirm = post("/api/confirm",
                Map.of("sessionId", sessionId, "confirmationId", confirmationId));
        assertEquals(503, rejectedConfirm.statusCode());
        JsonNode afterReject = state(sessionId);
        assertFalse(afterReject.path("busy").asBoolean(), "rejected confirm must release busy");
        assertEquals("CONFIRM_PAYMENT", afterReject.path("state").asText());
        assertTrue(afterReject.path("checkout").path("paymentOutcome").isNull()
                || afterReject.path("checkout").path("paymentOutcome").isMissingNode());
        assertTrue(sessions.containsKey(sessionId), "existing session must remain registered");

        rejecting.rejectNext.set(false);
        HttpResponse<String> confirmed = post("/api/confirm",
                Map.of("sessionId", sessionId, "confirmationId", confirmationId));
        assertEquals(200, confirmed.statusCode());
        JsonNode done = awaitState(sessionId, "DONE", 5000);
        assertEquals("PAID", done.path("checkout").path("paymentOutcome").asText());
    }

    /**
     * Delegating executor used to inject deterministic RejectedExecutionException on the
     * WebServer async submission path while keeping the HTTP listener's own executor alive.
     */
    private static final class RejectingExecutor extends AbstractExecutorService {
        private final ExecutorService delegate;
        final java.util.concurrent.atomic.AtomicBoolean rejectNext =
                new java.util.concurrent.atomic.AtomicBoolean();

        RejectingExecutor(ExecutorService delegate) {
            this.delegate = delegate;
        }

        @Override
        public void execute(Runnable command) {
            if (rejectNext.get()) {
                throw new RejectedExecutionException("test rejection");
            }
            delegate.execute(command);
        }

        @Override
        public void shutdown() {
            delegate.shutdown();
        }

        @Override
        public List<Runnable> shutdownNow() {
            return delegate.shutdownNow();
        }

        @Override
        public boolean isShutdown() {
            return delegate.isShutdown();
        }

        @Override
        public boolean isTerminated() {
            return delegate.isTerminated();
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
            return delegate.awaitTermination(timeout, unit);
        }
    }
}
