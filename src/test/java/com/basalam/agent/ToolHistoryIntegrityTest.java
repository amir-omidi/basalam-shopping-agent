package com.basalam.agent;

import com.basalam.basalam.BasalamApi;
import com.basalam.basalam.BasalamException;
import com.basalam.checkout.CheckoutGateway;
import com.basalam.checkout.PaymentAttemptLog;
import com.basalam.checkout.PaymentService;
import com.basalam.config.AppConfig;
import com.basalam.llm.LlmMessage;
import com.basalam.llm.LlmResponse;
import com.basalam.llm.LlmToolCall;
import com.basalam.llm.LlmUsage;
import com.basalam.model.Product;
import com.basalam.support.FakeBasalamApi;
import com.basalam.support.FakeLlmClient;
import com.basalam.support.RecordingGateway;
import com.basalam.support.TestData;
import com.basalam.util.CancellationToken;
import com.basalam.util.ErrorSanitizer;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Milestone 4 regression coverage for M3-AUDIT-003: every assistant tool_calls message
 * must be closed by exactly one matching role=tool result, in original call order, for
 * every success/failure/interruption/deadline/rejection path.
 */
class ToolHistoryIntegrityTest {
    @TempDir
    Path tempDir;

    private ShoppingAgent agent(AppConfig config, FakeLlmClient llm, BasalamApi api) {
        CheckoutGateway gateway = new RecordingGateway(true);
        PaymentService paymentService = new PaymentService(config, gateway,
                new PaymentAttemptLog(tempDir.resolve("attempts-" + System.nanoTime() + ".log")));
        return new ShoppingAgent(config, llm, api, gateway, paymentService);
    }

    private static LlmResponse response(String finishReason, String content, LlmToolCall... calls) {
        LlmMessage message = calls.length == 0
                ? LlmMessage.assistant(content)
                : LlmMessage.assistantToolCalls(content, List.of(calls));
        return new LlmResponse(message, new LlmUsage(10, 5, 15), finishReason);
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting for test latch");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted waiting for test latch", e);
        }
    }

    private static JsonNode toolResult(AgentSession session, String id) {
        for (LlmMessage m : session.history) {
            if ("tool".equals(m.role()) && id.equals(m.toolCallId())) {
                return Json.parse(m.content());
            }
        }
        throw new AssertionError("Missing tool result " + id);
    }

    /**
     * Walks history in order and verifies real pairing between assistant tool_call IDs and
     * subsequent tool result IDs (no orphan results, no missing results, same order).
     */
    private static void assertPairedHistory(AgentSession session, List<String> expectedAssistantIds) {
        List<String> pending = new ArrayList<>();
        List<String> assistantIds = new ArrayList<>();
        List<String> toolIds = new ArrayList<>();
        for (LlmMessage message : session.history) {
            if ("assistant".equals(message.role()) && !message.toolCalls().isEmpty()) {
                assertTrue(pending.isEmpty(),
                        "previous assistant tool_calls message is not closed before next one: " + pending);
                for (LlmToolCall call : message.toolCalls()) {
                    assertNotNull(call.id());
                    pending.add(call.id());
                    assistantIds.add(call.id());
                }
            } else if ("tool".equals(message.role())) {
                assertFalse(pending.isEmpty(), "orphan tool result without assistant tool_call: " + message.toolCallId());
                String expected = pending.remove(0);
                assertEquals(expected, message.toolCallId(), "tool result must match the next assistant tool_call id");
                assertNotNull(message.content());
                toolIds.add(message.toolCallId());
            }
        }
        assertTrue(pending.isEmpty(), "assistant tool_calls missing tool results: " + pending);
        assertEquals(expectedAssistantIds, assistantIds);
        assertEquals(expectedAssistantIds, toolIds);
    }

    @Test
    void successfulToolRoundKeepsAssistantAndToolIdsPaired() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب هدیه", 150_000L));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> response("tool_calls", null,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")),
                    FakeLlmClient.call("c1", "list_categories", FakeLlmClient.args()));
            default -> response("stop", "پایانی");
        });
        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(AgentState.PRESENT, session.state);
            assertFalse(session.busy);
            assertPairedHistory(session, List.of("s1", "c1"));
            assertFalse(toolResult(session, "s1").has("error"));
            assertEquals(1, toolResult(session, "s1").get("returned").asInt());
            assertFalse(toolResult(session, "c1").has("error"));
        }
    }

    @Test
    void toolErrorsAndPartialFailuresStillCloseEveryAssistantToolCall() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب هدیه", 150_000L));
        api.searchErrorsByCall.put(new FakeBasalamApi.SearchCall("خطا", 12, 0),
                new BasalamException(BasalamException.Kind.PARSE, "raw-body-secret-marker"));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> response("tool_calls", null,
                    FakeLlmClient.call("ok", "search_products", FakeLlmClient.args("q", "هدیه")),
                    FakeLlmClient.call("fail", "search_products", FakeLlmClient.args("q", "خطا")),
                    FakeLlmClient.call("unknown", "no_such_tool", FakeLlmClient.args()),
                    FakeLlmClient.call("bad", "search_products", FakeLlmClient.args("q", "not-persian")));
            default -> response("stop", "پایانی");
        });
        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(AgentState.PRESENT, session.state);
            assertPairedHistory(session, List.of("ok", "fail", "unknown", "bad"));
            assertFalse(toolResult(session, "ok").has("error"));
            assertEquals("Basalam response shape could not be parsed.",
                    toolResult(session, "fail").get("error").asText());
            assertTrue(toolResult(session, "unknown").get("error").asText().contains("Unknown tool"));
            assertTrue(toolResult(session, "bad").get("error").asText().contains("Persian"));
            assertFalse(Json.write(agent.view(session)).contains("raw-body-secret-marker"));
        }
    }

    @Test
    void preparationExceptionIsContainedAndHistoryRemainsPaired() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "کتاب هدیه", 150_000L));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> response("tool_calls", null,
                    FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")),
                    FakeLlmClient.call("prep-fail", "search_products", FakeLlmClient.args("q", "انفجار")),
                    FakeLlmClient.call("c1", "list_categories", FakeLlmClient.args()));
            default -> response("stop", "پایانی");
        });
        CheckoutGateway gateway = new RecordingGateway(true);
        PaymentService paymentService = new PaymentService(config, gateway,
                new PaymentAttemptLog(tempDir.resolve("prep-attempts.log")));
        ShoppingAgent agent = new ShoppingAgent(config, llm, api, gateway, paymentService) {
            @Override
            PreparedTool prepareTool(AgentSession session, LlmToolCall call, CancellationToken cancellation) {
                if ("prep-fail".equals(call.id())) {
                    throw new RuntimeException("secret C:\\path Bearer prep-secret");
                }
                return super.prepareTool(session, call, cancellation);
            }
        };
        try (agent) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");

            assertEquals(AgentState.PRESENT, session.state);
            assertPairedHistory(session, List.of("s1", "prep-fail", "c1"));
            assertFalse(toolResult(session, "s1").has("error"));
            assertEquals(ErrorSanitizer.toolError(new RuntimeException()), 
                    toolResult(session, "prep-fail").get("error").asText());
            assertFalse(toolResult(session, "c1").has("error"));
            assertEquals(List.of("هدیه"), List.copyOf(api.searchQueries));
            assertFalse(Json.write(agent.view(session)).contains("prep-secret"));
            assertFalse(Json.write(agent.view(session)).contains("C:\\path"));
        }
    }

    @Test
    void executorRejectionProducesControlledToolErrorWithoutOrphaningHistory() throws Exception {
        AppConfig config = TestData.config()
                .maxToolCallsPerRound(3)
                .maxConcurrentToolExecutions(1)
                .toolExecutionQueueCapacity(1)
                .build();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        FakeBasalamApi api = new FakeBasalamApi() {
            @Override
            public List<Product> searchProducts(String query, int rows, int start) {
                if ("بلوکه".equals(query)) {
                    entered.countDown();
                    try {
                        if (!release.await(5, TimeUnit.SECONDS)) {
                            throw new BasalamException(BasalamException.Kind.TIMEOUT, "release timeout");
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new BasalamException(BasalamException.Kind.TIMEOUT, "interrupted");
                    }
                }
                return super.searchProducts(query, rows, start);
            }
        };
        api.searchResults.add(TestData.product(1, "کتاب هدیه", 150_000L));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> response("tool_calls", null,
                    FakeLlmClient.call("b1", "search_products", FakeLlmClient.args("q", "بلوکه")),
                    FakeLlmClient.call("b2", "search_products", FakeLlmClient.args("q", "دوم")),
                    FakeLlmClient.call("b3", "search_products", FakeLlmClient.args("q", "سوم")));
            default -> response("stop", "پایانی");
        });
        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            AtomicReference<Throwable> workerError = new AtomicReference<>();
            Thread worker = new Thread(() -> {
                try {
                    agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");
                } catch (Throwable t) {
                    workerError.set(t);
                }
            }, "test-history-rejection");
            try {
                worker.start();
                awaitLatch(entered);
                long deadline = System.currentTimeMillis() + 3000;
                while (agent.toolExecutor().rejectedCount() == 0 && System.currentTimeMillis() < deadline) {
                    Thread.sleep(10);
                }
                assertEquals(1, agent.toolExecutor().rejectedCount());
                release.countDown();
                worker.join(3000);
            } finally {
                release.countDown();
            }
            assertFalse(worker.isAlive());
            assertEquals(null, workerError.get());
            assertEquals(AgentState.PRESENT, session.state);
            assertFalse(session.busy);
            assertPairedHistory(session, List.of("b1", "b2", "b3"));
            assertEquals(AgentToolExecutor.CAPACITY_ERROR,
                    toolResult(session, "b3").get("error").asText());
            assertFalse(toolResult(session, "b1").has("error"));
            assertFalse(toolResult(session, "b2").has("error"));
            assertFalse(agent.toolExecutor().isShutdown());
        }
    }

    @Test
    void deadlineExpiryClosesAllCallsInBatchWithDeadlineErrors() throws Exception {
        AppConfig config = TestData.config()
                .softDeadlineMs(200)
                .hardDeadlineMs(500)
                .maxConcurrentToolExecutions(2)
                .build();
        CountDownLatch entered = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(2);
        FakeBasalamApi api = new FakeBasalamApi() {
            @Override
            public List<Product> searchProducts(String query, int rows, int start) {
                entered.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) {
                        throw new BasalamException(BasalamException.Kind.TIMEOUT, "release timeout");
                    }
                } catch (InterruptedException e) {
                    interrupted.countDown();
                    Thread.currentThread().interrupt();
                    throw new BasalamException(BasalamException.Kind.TIMEOUT, "interrupted secret");
                }
                return super.searchProducts(query, rows, start);
            }
        };
        api.searchResults.add(TestData.product(1, "کتاب هدیه", 150_000L));
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> idx == 0
                ? response("tool_calls", null,
                FakeLlmClient.call("d1", "search_products", FakeLlmClient.args("q", "هدیه")),
                FakeLlmClient.call("d2", "search_products", FakeLlmClient.args("q", "کتاب")))
                : response("stop", "should not be called"));
        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            AtomicReference<Throwable> workerError = new AtomicReference<>();
            Thread worker = new Thread(() -> {
                try {
                    agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");
                } catch (Throwable t) {
                    workerError.set(t);
                }
            }, "test-history-deadline");
            try {
                worker.start();
                assertTrue(entered.await(3, TimeUnit.SECONDS));
                worker.join(3000);
            } finally {
                release.countDown();
            }
            assertFalse(worker.isAlive());
            assertEquals(null, workerError.get());
            assertEquals(AgentState.PRESENT, session.state);
            assertFalse(session.busy);
            assertTrue(session.candidates.isEmpty());
            assertPairedHistory(session, List.of("d1", "d2"));
            assertTrue(toolResult(session, "d1").get("error").asText().contains("deadline"));
            assertTrue(toolResult(session, "d2").get("error").asText().contains("deadline"));
            assertTrue(interrupted.await(3, TimeUnit.SECONDS),
                    "both running tool tasks should be interrupted at the hard deadline");
            assertEquals(1, llm.requests.size());
        }
    }

    @Test
    void interruptionDuringConcurrentBatchPreservesInterruptAndClosesHistory() throws Exception {
        AppConfig config = TestData.config()
                .maxConcurrentToolExecutions(2)
                .build();
        CountDownLatch entered = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(2);
        FakeBasalamApi api = new FakeBasalamApi() {
            @Override
            public List<Product> searchProducts(String query, int rows, int start) {
                entered.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) {
                        throw new BasalamException(BasalamException.Kind.TIMEOUT, "release timeout");
                    }
                } catch (InterruptedException e) {
                    interrupted.countDown();
                    Thread.currentThread().interrupt();
                    throw new BasalamException(BasalamException.Kind.TIMEOUT, "interrupted secret");
                }
                return super.searchProducts(query, rows, start);
            }
        };
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> {
            if (idx == 0) {
                return response("tool_calls", null,
                        FakeLlmClient.call("i1", "search_products", FakeLlmClient.args("q", "هدیه")),
                        FakeLlmClient.call("i2", "search_products", FakeLlmClient.args("q", "کتاب")));
            }
            throw new AssertionError("no second LLM round expected after interruption");
        });
        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            AtomicBoolean interruptedAfter = new AtomicBoolean(false);
            AtomicReference<Throwable> workerError = new AtomicReference<>();
            Thread worker = new Thread(() -> {
                try {
                    agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");
                } catch (Throwable t) {
                    workerError.set(t);
                } finally {
                    interruptedAfter.set(Thread.currentThread().isInterrupted());
                }
            }, "test-history-interrupt");
            try {
                worker.start();
                assertTrue(entered.await(3, TimeUnit.SECONDS));
                worker.interrupt();
                worker.join(3000);
            } finally {
                release.countDown();
            }
            assertFalse(worker.isAlive());
            assertEquals(null, workerError.get());
            assertTrue(interruptedAfter.get());
            assertEquals(AgentState.FAILED, session.state);
            assertEquals(ErrorSanitizer.interruptedRequestFailure(), session.error);
            assertFalse(session.busy);
            assertPairedHistory(session, List.of("i1", "i2"));
            assertEquals("tool execution interrupted.", toolResult(session, "i1").get("error").asText());
            assertEquals("tool execution interrupted.", toolResult(session, "i2").get("error").asText());
            assertTrue(interrupted.await(3, TimeUnit.SECONDS),
                    "both concurrent tool tasks should be interrupted on cancellation");
            assertFalse(Json.write(agent.view(session)).contains("interrupted secret"));
        }
    }
}
