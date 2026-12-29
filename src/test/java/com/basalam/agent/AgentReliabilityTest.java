package com.basalam.agent;

import com.basalam.basalam.BasalamApi;
import com.basalam.checkout.CheckoutGateway;
import com.basalam.checkout.CheckoutStart;
import com.basalam.checkout.PaymentAttemptLog;
import com.basalam.checkout.PaymentService;
import com.basalam.config.AppConfig;
import com.basalam.llm.LlmClient;
import com.basalam.llm.LlmMessage;
import com.basalam.llm.LlmRequest;
import com.basalam.llm.LlmResponse;
import com.basalam.llm.LlmToolCall;
import com.basalam.llm.LlmUsage;
import com.basalam.model.Product;
import com.basalam.support.FakeBasalamApi;
import com.basalam.support.FakeLlmClient;
import com.basalam.support.RecordingGateway;
import com.basalam.support.TestData;
import com.basalam.util.ErrorSanitizer;
import com.basalam.util.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Milestone 4 regression coverage for M3-AUDIT-001 (no I/O under the session lock,
 * conflicting operations rejected) and M3-AUDIT-004 (busy/claim lifecycle, failure-atomic
 * selection and checkout state).
 */
class AgentReliabilityTest {
    @TempDir
    Path tempDir;

    private ShoppingAgent agent(AppConfig config, LlmClient llm, BasalamApi api, CheckoutGateway gateway) {
        PaymentService paymentService = new PaymentService(config, gateway,
                new PaymentAttemptLog(tempDir.resolve("attempts-" + System.nanoTime() + ".log")));
        return new ShoppingAgent(config, llm, api, gateway, paymentService);
    }

    private static LlmResponse stop(String content) {
        return new LlmResponse(LlmMessage.assistant(content), new LlmUsage(1, 1, 2), "stop");
    }

    private static LlmResponse toolCalls(LlmToolCall... calls) {
        return new LlmResponse(LlmMessage.assistantToolCalls(null, List.of(calls)),
                new LlmUsage(1, 1, 2), "tool_calls");
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting for latch");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted waiting for latch", e);
        }
    }

    private static Map<String, Object> viewWithin(ShoppingAgent agent, AgentSession session) throws Exception {
        CompletableFuture<Map<String, Object>> future = CompletableFuture.supplyAsync(() -> agent.view(session));
        return future.get(1500, TimeUnit.MILLISECONDS);
    }

    private static void awaitWorker(Thread worker) throws Exception {
        worker.join(5000);
        assertFalse(worker.isAlive(), "worker thread did not finish");
    }

    @Test
    void statePollingIsNotBlockedBySlowLlmCall() throws Exception {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> {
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
        CheckoutGateway gateway = new RecordingGateway(true);
        try (ShoppingAgent agent = agent(config, llm, api, gateway)) {
            AgentSession session = agent.newSession();
            AtomicReference<Throwable> error = new AtomicReference<>();
            Thread worker = new Thread(() -> {
                try {
                    agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");
                } catch (Throwable t) {
                    error.set(t);
                }
            }, "slow-llm");
            try {
                worker.start();
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                Map<String, Object> view = viewWithin(agent, session);
                assertEquals(true, view.get("busy"));
                assertEquals("SEARCH_LOOP", view.get("state"));
                assertTrue(session.busy);
            } finally {
                release.countDown();
            }
            awaitWorker(worker);
            assertNull(error.get());
            assertEquals(AgentState.PRESENT, session.state);
            assertFalse(session.busy);
        }
    }

    @Test
    void statePollingIsNotBlockedBySlowToolExecution() throws Exception {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب هدیه", 150_000L));
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        api.searchEntered = entered;
        api.searchRelease = release;
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> idx == 0
                ? toolCalls(FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")))
                : stop("پایانی"));
        CheckoutGateway gateway = new RecordingGateway(true);
        try (ShoppingAgent agent = agent(config, llm, api, gateway)) {
            AgentSession session = agent.newSession();
            AtomicReference<Throwable> error = new AtomicReference<>();
            Thread worker = new Thread(() -> {
                try {
                    agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");
                } catch (Throwable t) {
                    error.set(t);
                }
            }, "slow-tool");
            try {
                worker.start();
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                Map<String, Object> view = viewWithin(agent, session);
                assertEquals(true, view.get("busy"));
                assertEquals("SEARCH_LOOP", view.get("state"));
            } finally {
                release.countDown();
            }
            awaitWorker(worker);
            assertNull(error.get());
            assertEquals(AgentState.PRESENT, session.state);
            assertFalse(session.busy);
            assertEquals(1, session.candidates.size());
        }
    }

    @Test
    void statePollingIsNotBlockedBySlowCheckoutIo() throws Exception {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب هدیه", 150_000L));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> toolCalls(FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")));
            case 1 -> toolCalls(FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 1)));
            case 2 -> toolCalls(FakeLlmClient.call("r1", "recommend", FakeLlmClient.args("products",
                    List.of(Map.of("product_id", 1, "reason", "مناسب")))));
            default -> stop("پایانی");
        });
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        RecordingGateway gateway = new RecordingGateway(true) {
            @Override
            public com.basalam.model.Invoice loadInvoiceForProduct(Product product) {
                entered.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("release timeout");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("interrupted", e);
                }
                return super.loadInvoiceForProduct(product);
            }
        };
        try (ShoppingAgent agent = agent(config, llm, api, gateway)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");
            assertEquals(AgentState.PRESENT, session.state);
            AtomicReference<Throwable> error = new AtomicReference<>();
            Thread worker = new Thread(() -> {
                try {
                    agent.selectProduct(session, 1);
                } catch (Throwable t) {
                    error.set(t);
                }
            }, "slow-checkout");
            try {
                worker.start();
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                Map<String, Object> view = viewWithin(agent, session);
                assertEquals(true, view.get("busy"));
                assertEquals("CHECKOUT", view.get("state"));
                assertNotNull(view.get("selectedProduct"));
            } finally {
                release.countDown();
            }
            awaitWorker(worker);
            assertNull(error.get());
            assertEquals(AgentState.CONFIRM_PAYMENT, session.state);
            assertFalse(session.busy);
            assertNotNull(session.currentInvoice);
        }
    }

    @Test
    void conflictingOperationsAreRejectedWithoutResettingActiveSession() throws Exception {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> {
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
        CheckoutGateway gateway = new RecordingGateway(true);
        try (ShoppingAgent agent = agent(config, llm, api, gateway)) {
            AgentSession session = agent.newSession();
            AtomicReference<Throwable> error = new AtomicReference<>();
            Thread worker = new Thread(() -> {
                try {
                    agent.startNewRequest(session, "درخواست اول");
                } catch (Throwable t) {
                    error.set(t);
                }
            }, "active-request");
            try {
                worker.start();
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                assertTrue(session.busy);
                assertNull(agent.tryClaimOperation(session));
                assertThrows(IllegalStateException.class,
                        () -> agent.startNewRequest(session, "درخواست دوم"));
                assertThrows(IllegalStateException.class, () -> agent.selectProduct(session, 1));
                assertThrows(IllegalStateException.class, () -> agent.refreshCheckout(session));
                assertThrows(IllegalStateException.class, () -> agent.confirmPayment(session, "confirm"));
                assertThrows(IllegalStateException.class, () -> agent.verifyPayment(session));
                assertEquals(AgentState.SEARCH_LOOP, session.state);
                assertEquals("درخواست اول", session.originalRequest);
                assertEquals(1, session.history.size());
            } finally {
                release.countDown();
            }
            awaitWorker(worker);
            assertNull(error.get());
            assertEquals(AgentState.PRESENT, session.state);
            assertFalse(session.busy);
        }
    }

    @Test
    void resetAndUnrelatedReleaseDoNotClearActiveClaim() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> stop("پایانی"));
        CheckoutGateway gateway = new RecordingGateway(true);
        try (ShoppingAgent agent = agent(config, llm, api, gateway)) {
            AgentSession session = agent.newSession();
            ShoppingAgent.OperationClaim claim = agent.tryClaimOperation(session);
            assertNotNull(claim);
            assertTrue(session.busy);

            session.resetForNewRequest();
            assertTrue(session.busy, "reset must not clear the active operation claim");
            assertNull(agent.tryClaimOperation(session));

            AgentSession other = agent.newSession();
            ShoppingAgent.OperationClaim otherClaim = agent.tryClaimOperation(other);
            assertNotNull(otherClaim);
            agent.releaseOperation(otherClaim);
            agent.releaseOperation(null);
            assertTrue(session.busy, "releasing another session or null must not clear this claim");
            assertNull(agent.tryClaimOperation(session));

            agent.releaseOperation(claim);
            assertFalse(session.busy);
            ShoppingAgent.OperationClaim replacement = agent.tryClaimOperation(session);
            assertNotNull(replacement);
            agent.releaseOperation(claim);
            assertTrue(session.busy, "stale claim release must not clear a newer claim");
            agent.releaseOperation(replacement);
            assertFalse(session.busy);
        }
    }

    @Test
    void busyIsReleasedOnSuccessAndOnFailure() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        AtomicBoolean failLlm = new AtomicBoolean(true);
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> {
            if (failLlm.get()) {
                failLlm.set(false);
                throw new RuntimeException("C:\\secret\\path Bearer super-secret");
            }
            return stop("پایانی");
        });
        CheckoutGateway gateway = new RecordingGateway(true);
        try (ShoppingAgent agent = agent(config, llm, api, gateway)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "درخواست ناموفق");
            assertEquals(AgentState.FAILED, session.state);
            assertFalse(session.busy);
            assertNull(session.activeOperation);
            assertNotNull(session.error);
            assertFalse(Json.write(agent.view(session)).contains("super-secret"));
            assertFalse(Json.write(agent.view(session)).contains("C:\\\\secret"));

            // A new request on the same session is allowed after the failed operation released its claim.
            agent.startNewRequest(session, "درخواست موفق");
            assertEquals(AgentState.PRESENT, session.state);
            assertFalse(session.busy);
            assertNull(session.activeOperation);
        }
    }

    @Test
    void independentSessionsRunConcurrently() throws Exception {
        AppConfig config = TestData.config().maxConcurrentToolExecutions(4).build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchBarrier = new CyclicBarrier(2);
        Product first = TestData.product(1, "کتاب الف", 100_000L);
        Product second = TestData.product(2, "کتاب ب", 120_000L);
        api.searchResultsByQuery.put("الف", List.of(first));
        api.searchResultsByQuery.put("ب", List.of(second));
        LlmClient llm = new LlmClient() {
            @Override
            public LlmResponse chat(LlmRequest request) {
                return chat(request, 1000);
            }

            @Override
            public LlmResponse chat(LlmRequest request, long timeoutMs) {
                boolean hasToolResult = request.messages().stream()
                        .anyMatch(m -> "tool".equals(m.role()));
                if (hasToolResult) {
                    return stop("پایانی");
                }
                String user = request.messages().get(request.messages().size() - 1).content();
                String query = user.contains("الف") ? "الف" : "ب";
                return toolCalls(new LlmToolCall("s-" + query, "search_products",
                        Json.write(FakeLlmClient.args("q", query))));
            }
        };
        CheckoutGateway gateway = new RecordingGateway(true);
        try (ShoppingAgent agent = agent(config, llm, api, gateway)) {
            AgentSession sessionA = agent.newSession();
            AgentSession sessionB = agent.newSession();
            AtomicReference<Throwable> errorA = new AtomicReference<>();
            AtomicReference<Throwable> errorB = new AtomicReference<>();
            Thread a = new Thread(() -> {
                try {
                    agent.startNewRequest(sessionA, "کتاب الف");
                } catch (Throwable t) {
                    errorA.set(t);
                }
            }, "session-a");
            Thread b = new Thread(() -> {
                try {
                    agent.startNewRequest(sessionB, "کتاب ب");
                } catch (Throwable t) {
                    errorB.set(t);
                }
            }, "session-b");
            a.start();
            b.start();
            awaitWorker(a);
            awaitWorker(b);
            assertNull(errorA.get());
            assertNull(errorB.get());
            assertEquals(AgentState.PRESENT, sessionA.state);
            assertEquals(AgentState.PRESENT, sessionB.state);
            assertFalse(sessionA.busy);
            assertFalse(sessionB.busy);
            assertTrue(sessionA.candidates.containsKey(1L));
            assertFalse(sessionA.candidates.containsKey(2L));
            assertTrue(sessionB.candidates.containsKey(2L));
            assertFalse(sessionB.candidates.containsKey(1L));
            assertTrue(api.searchQueries.contains("الف"));
            assertTrue(api.searchQueries.contains("ب"));
        }
    }

    @Test
    void viewReturnsConsistentSnapshotsUnderConcurrentProgressUpdates() throws Exception {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> stop("پایانی"));
        CheckoutGateway gateway = new RecordingGateway(true);
        try (ShoppingAgent agent = agent(config, llm, api, gateway)) {
            AgentSession session = agent.newSession();
            session.addProgress("اولیه");
            @SuppressWarnings("unchecked")
            List<String> snapshot = (List<String>) agent.view(session).get("progress");
            snapshot.add("tampered");
            assertFalse(session.progress.contains("tampered"),
                    "view snapshot must be an independent copy");
            assertTrue(session.progress.contains("اولیه"));

            AtomicBoolean failed = new AtomicBoolean();
            AtomicReference<Throwable> error = new AtomicReference<>();
            Thread writer = new Thread(() -> {
                try {
                    for (int i = 0; i < 1500; i++) {
                        session.addProgress("گام " + i);
                        session.touch();
                    }
                } catch (Throwable t) {
                    failed.set(true);
                    error.set(t);
                }
            }, "progress-writer");
            writer.start();
            try {
                for (int i = 0; i < 300; i++) {
                    Map<String, Object> view = agent.view(session);
                    assertNotNull(view.get("state"));
                    assertNotNull(view.get("sessionId"));
                    List<?> progress = (List<?>) view.get("progress");
                    assertNotNull(progress);
                    assertTrue(progress.size() <= 100);
                }
            } finally {
                writer.join(5000);
            }
            assertFalse(writer.isAlive());
            assertFalse(failed.get(), "concurrent view/mutation failed: " + error.get());
        }
    }

    @Test
    void productSelectionFailureIsAtomicAndRetryable() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب هدیه", 150_000L));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> toolCalls(FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")));
            case 1 -> toolCalls(FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 1)));
            case 2 -> toolCalls(FakeLlmClient.call("r1", "recommend", FakeLlmClient.args("products",
                    List.of(Map.of("product_id", 1, "reason", "مناسب")))));
            default -> stop("پایانی");
        });
        AtomicBoolean failBegin = new AtomicBoolean(true);
        RecordingGateway gateway = new RecordingGateway(true) {
            @Override
            public CheckoutStart beginCheckout(Product product) {
                if (failBegin.get()) {
                    throw new RuntimeException("C:\\secret\\path Bearer selection-secret");
                }
                return super.beginCheckout(product);
            }
        };
        try (ShoppingAgent agent = agent(config, llm, api, gateway)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");
            assertEquals(AgentState.PRESENT, session.state);

            IllegalStateException failure = assertThrows(IllegalStateException.class,
                    () -> agent.selectProduct(session, 1));
            assertEquals(ErrorSanitizer.unexpectedCheckoutFailure(), failure.getMessage());
            assertEquals(AgentState.PRESENT, session.state);
            assertNull(session.selectedProduct);
            assertNull(session.checkoutStart);
            assertNull(session.currentInvoice);
            assertFalse(session.busy);
            assertNull(session.activeOperation);
            String viewJson = Json.write(agent.view(session));
            assertFalse(viewJson.contains("selection-secret"));
            assertFalse(viewJson.contains("C:\\\\secret"));

            failBegin.set(false);
            agent.selectProduct(session, 1);
            assertEquals(AgentState.CONFIRM_PAYMENT, session.state);
            assertNotNull(session.selectedProduct);
            assertEquals(1L, session.selectedProduct.id());
            assertNotNull(session.currentInvoice);
            assertFalse(session.busy);
        }
    }

    @Test
    void checkoutInitFailureClearsPartialInvoiceStateAndAllowsRetry() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب هدیه", 150_000L));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> toolCalls(FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")));
            case 1 -> toolCalls(FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 1)));
            case 2 -> toolCalls(FakeLlmClient.call("r1", "recommend", FakeLlmClient.args("products",
                    List.of(Map.of("product_id", 1, "reason", "مناسب")))));
            default -> stop("پایانی");
        });
        AtomicBoolean failInvoice = new AtomicBoolean(false);
        AtomicBoolean failBalance = new AtomicBoolean(false);
        RecordingGateway gateway = new RecordingGateway(true) {
            @Override
            public com.basalam.model.Invoice loadInvoiceForProduct(Product product) {
                if (failInvoice.get()) {
                    throw new RuntimeException("C:\\secret\\invoice Bearer invoice-secret");
                }
                return super.loadInvoiceForProduct(product);
            }

            @Override
            public com.basalam.model.WalletBalance loadWalletBalance() {
                if (failBalance.get()) {
                    throw new RuntimeException("C:\\secret\\wallet Bearer wallet-secret");
                }
                return super.loadWalletBalance();
            }
        };
        try (ShoppingAgent agent = agent(config, llm, api, gateway)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");
            agent.selectProduct(session, 1);
            assertEquals(AgentState.CONFIRM_PAYMENT, session.state);
            assertNotNull(session.currentInvoice);
            assertNotNull(session.walletBalance);
            assertNotNull(session.pendingConfirmation);

            failInvoice.set(true);
            agent.refreshCheckout(session);
            assertEquals(AgentState.CHECKOUT, session.state);
            assertNull(session.currentInvoice);
            assertNull(session.walletBalance);
            assertNull(session.pendingConfirmation);
            assertNull(session.paymentOutcome);
            assertEquals(ErrorSanitizer.unexpectedCheckoutFailure(), session.checkoutMessage);
            assertFalse(session.busy);
            String failedView = Json.write(agent.view(session));
            assertFalse(failedView.contains("invoice-secret"));
            assertFalse(failedView.contains("C:\\\\secret"));

            failInvoice.set(false);
            agent.refreshCheckout(session);
            assertEquals(AgentState.CONFIRM_PAYMENT, session.state);
            assertNotNull(session.currentInvoice);
            assertNotNull(session.walletBalance);
            assertNotNull(session.pendingConfirmation);

            failBalance.set(true);
            agent.refreshCheckout(session);
            assertEquals(AgentState.CHECKOUT, session.state);
            assertNull(session.currentInvoice);
            assertNull(session.walletBalance);
            assertNull(session.pendingConfirmation);
            assertNull(session.paymentOutcome);
            assertFalse(session.busy);
            assertFalse(Json.write(agent.view(session)).contains("wallet-secret"));

            failBalance.set(false);
            agent.refreshCheckout(session);
            assertEquals(AgentState.CONFIRM_PAYMENT, session.state);
            assertNotNull(session.currentInvoice);
            assertNotNull(session.pendingConfirmation);
            assertFalse(session.busy);
        }
    }
}
