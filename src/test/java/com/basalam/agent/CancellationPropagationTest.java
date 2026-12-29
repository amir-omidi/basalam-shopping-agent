package com.basalam.agent;

import com.basalam.basalam.BasalamApi;
import com.basalam.basalam.BasalamException;
import com.basalam.basalam.HttpBasalamApi;
import com.basalam.checkout.CheckoutGateway;
import com.basalam.checkout.PaymentAttemptLog;
import com.basalam.checkout.PaymentService;
import com.basalam.config.AppConfig;
import com.basalam.llm.LlmException;
import com.basalam.llm.LlmMessage;
import com.basalam.llm.LlmResponse;
import com.basalam.llm.LlmUsage;
import com.basalam.support.FakeBasalamApi;
import com.basalam.support.FakeLlmClient;
import com.basalam.support.RecordingGateway;
import com.basalam.support.TestData;
import com.basalam.util.CancellationToken;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Milestone 4 regression coverage for M3-AUDIT-002: deadline/cancellation must reach
 * running tool tasks, queued tasks, caches and HTTP retry loops instead of only
 * abandoning result futures.
 */
class CancellationPropagationTest {
    @TempDir
    Path tempDir;

    private ShoppingAgent agent(AppConfig config, FakeLlmClient llm, BasalamApi api) {
        CheckoutGateway gateway = new RecordingGateway(true);
        PaymentService paymentService = new PaymentService(config, gateway,
                new PaymentAttemptLog(tempDir.resolve("attempts-" + System.nanoTime() + ".log")));
        return new ShoppingAgent(config, llm, api, gateway, paymentService);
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

    private static void respond(HttpExchange exchange, int status, String body) {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        try {
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        } catch (IOException ignored) {
            // Client may have cancelled/timed out.
        } finally {
            exchange.close();
        }
    }

    private static final class LocalServer implements AutoCloseable {
        final HttpServer server;
        final ExecutorService executor;
        final AtomicInteger hits = new AtomicInteger();

        LocalServer(HttpHandler handler) throws IOException {
            this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            this.executor = Executors.newCachedThreadPool(r -> {
                Thread t = new Thread(r, "test-local-http");
                t.setDaemon(true);
                return t;
            });
            this.server.setExecutor(executor);
            this.server.createContext("/", exchange -> {
                hits.incrementAndGet();
                handler.handle(exchange);
            });
            this.server.start();
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        @Override
        public void close() {
            server.stop(0);
            executor.shutdownNow();
        }
    }

    @Test
    void executorCancellationInterruptsRunningTaskAndSkipsQueuedTask() throws Exception {
        try (AgentToolExecutor executor = new AgentToolExecutor(1, 1)) {
            CountDownLatch firstStarted = new CountDownLatch(1);
            CountDownLatch releaseFirst = new CountDownLatch(1);
            AgentToolExecutor.Submission<String> first = executor.submit(() -> {
                firstStarted.countDown();
                try {
                    if (!releaseFirst.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("release timeout");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(e);
                }
                return "first-done";
            });
            assertTrue(firstStarted.await(5, TimeUnit.SECONDS));

            AtomicBoolean queuedRan = new AtomicBoolean();
            AgentToolExecutor.Submission<String> queued = executor.submit(() -> {
                queuedRan.set(true);
                return "queued-done";
            });
            assertTrue(queued.accepted());
            assertTrue(queued.future().cancel(true));
            assertTrue(queued.future().isCancelled());

            releaseFirst.countDown();
            assertEquals("first-done", first.future().get(5, TimeUnit.SECONDS));
            AgentToolExecutor.Submission<String> after = executor.submit(() -> "after-done");
            assertEquals("after-done", after.future().get(5, TimeUnit.SECONDS));
            assertFalse(queuedRan.get(), "cancelled queued task must never execute");

            CountDownLatch runningEntered = new CountDownLatch(1);
            CountDownLatch runningInterrupted = new CountDownLatch(1);
            AgentToolExecutor.Submission<String> running = executor.submit(() -> {
                runningEntered.countDown();
                try {
                    new CountDownLatch(1).await(5, TimeUnit.SECONDS);
                    return "too-late";
                } catch (InterruptedException e) {
                    runningInterrupted.countDown();
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(e);
                }
            });
            assertTrue(runningEntered.await(5, TimeUnit.SECONDS));
            assertTrue(running.future().cancel(true));
            assertTrue(runningInterrupted.await(5, TimeUnit.SECONDS),
                    "cancelling a running task must interrupt its worker");
            assertTrue(running.future().isCancelled());

            AgentToolExecutor.Submission<String> usable = executor.submit(() -> "usable");
            assertEquals("usable", usable.future().get(5, TimeUnit.SECONDS),
                    "executor must remain usable and must not leak interrupt status");
        }
    }

    @Test
    void preCancelledTokenNeverInvokesLoaderAndCacheRemainsUsable() throws Exception {
        try (AgentToolExecutor executor = new AgentToolExecutor(2, 2)) {
            SessionReadCache<String, String> cache = new SessionReadCache<>();
            CancellationToken cancelled = new CancellationToken(() -> 5_000L);
            cancelled.cancel();
            AtomicBoolean invoked = new AtomicBoolean();
            SessionReadCache.Loaded<String> pre = cache.getOrLoad(
                    "k", () -> {
                        invoked.set(true);
                        return "never";
                    }, v -> v, executor, cancelled);
            assertFalse(pre.scheduled());
            assertFalse(pre.reused());
            assertFalse(invoked.get());
            assertTrue(pre.future().isCompletedExceptionally());

            SessionReadCache.Loaded<String> normal = cache.getOrLoad(
                    "k", () -> "fresh", v -> v, executor, CancellationToken.none());
            assertTrue(normal.scheduled());
            assertEquals("fresh", normal.future().get(2, TimeUnit.SECONDS));
            SessionReadCache.Loaded<String> cached = cache.getOrLoad(
                    "k", () -> {
                        throw new AssertionError("completed cache entry must be reused");
                    }, v -> v, executor, CancellationToken.none());
            assertTrue(cached.reused());
            assertEquals("fresh", cached.future().get(2, TimeUnit.SECONDS));

            SessionReadCache<String, String> failureCache = new SessionReadCache<>();
            AtomicInteger attempts = new AtomicInteger();
            SessionReadCache.Loaded<String> failed = failureCache.getOrLoad(
                    "f", () -> {
                        if (attempts.getAndIncrement() == 0) {
                            throw new RuntimeException("boom");
                        }
                        return "recovered";
                    }, v -> v, executor, CancellationToken.none());
            try {
                failed.future().get(2, TimeUnit.SECONDS);
                fail("failed loader must not complete successfully");
            } catch (ExecutionException expected) {
                assertTrue(expected.getCause() instanceof RuntimeException);
            }
            SessionReadCache.Loaded<String> recovered = failureCache.getOrLoad(
                    "f", () -> "recovered", v -> v, executor, CancellationToken.none());
            assertEquals("recovered", recovered.future().get(2, TimeUnit.SECONDS));
            assertTrue(recovered.scheduled(), "failure must not leave an in-flight entry behind");
        }
    }

    @Test
    void cancellingCacheLoadInterruptsLoaderAndLateResultCannotBeCached() throws Exception {
        try (AgentToolExecutor executor = new AgentToolExecutor(2, 2)) {
            SessionReadCache<String, String> cache = new SessionReadCache<>();
            CountDownLatch entered = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            CountDownLatch interrupted = new CountDownLatch(1);
            AtomicInteger loads = new AtomicInteger();
            SessionReadCache.Loaded<String> inFlight = cache.getOrLoad(
                    "c", () -> {
                        int call = loads.incrementAndGet();
                        if (call == 1) {
                            entered.countDown();
                            try {
                                if (!release.await(5, TimeUnit.SECONDS)) {
                                    throw new IllegalStateException("release timeout");
                                }
                            } catch (InterruptedException e) {
                                interrupted.countDown();
                                Thread.currentThread().interrupt();
                            }
                            return "late-value";
                        }
                        return "fresh-value";
                    }, v -> v, executor, CancellationToken.none());
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            assertTrue(inFlight.future().cancel(true));
            assertTrue(interrupted.await(5, TimeUnit.SECONDS),
                    "cancelling the cache future must interrupt the running loader");
            assertTrue(inFlight.future().isCancelled());

            SessionReadCache.Loaded<String> second = cache.getOrLoad(
                    "c", () -> {
                        loads.incrementAndGet();
                        return "fresh-value";
                    }, v -> v, executor, CancellationToken.none());
            assertTrue(second.scheduled(), "cancelled in-flight entry must be removed");
            assertEquals("fresh-value", second.future().get(2, TimeUnit.SECONDS));
            assertEquals(2, loads.get());
            SessionReadCache.Loaded<String> cached = cache.getOrLoad(
                    "c", () -> "should-not-run", v -> v, executor, CancellationToken.none());
            assertTrue(cached.reused());
            assertEquals("fresh-value", cached.future().get(2, TimeUnit.SECONDS));

            SessionReadCache<String, String> tokenCache = new SessionReadCache<>();
            CancellationToken token = new CancellationToken(() -> 5_000L);
            CountDownLatch tokenEntered = new CountDownLatch(1);
            CountDownLatch tokenRelease = new CountDownLatch(1);
            SessionReadCache.Loaded<String> tokenLoad = tokenCache.getOrLoad(
                    "t", () -> {
                        tokenEntered.countDown();
                        try {
                            if (!tokenRelease.await(5, TimeUnit.SECONDS)) {
                                throw new IllegalStateException("release timeout");
                            }
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                        return "late-token-value";
                    }, v -> v, executor, token);
            assertTrue(tokenEntered.await(5, TimeUnit.SECONDS));
            token.cancel();
            tokenRelease.countDown();
            try {
                tokenLoad.future().get(2, TimeUnit.SECONDS);
                fail("late loader result after token cancellation must not complete the future");
            } catch (ExecutionException | CancellationException expected) {
                // expected
            }
            SessionReadCache.Loaded<String> afterCancel = tokenCache.getOrLoad(
                    "t", () -> "fresh-after-token", v -> v, executor, CancellationToken.none());
            assertEquals("fresh-after-token", afterCancel.future().get(2, TimeUnit.SECONDS));
            assertTrue(afterCancel.scheduled(), "cancelled token load must not populate the cache");
        }
    }

    @Test
    void hardDeadlineInterruptsLlmWorkerAndDoesNotStartAnotherRound() throws Exception {
        AppConfig config = TestData.config()
                .softDeadlineMs(100)
                .hardDeadlineMs(250)
                .llmTimeoutMs(5000)
                .build();
        FakeBasalamApi api = new FakeBasalamApi();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> {
            entered.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("release timeout");
                }
            } catch (InterruptedException e) {
                interrupted.countDown();
                Thread.currentThread().interrupt();
                throw new LlmException(0, "interrupted", "LLM request interrupted", e);
            }
            return new LlmResponse(LlmMessage.assistant("too late"), new LlmUsage(1, 1, 2), "stop");
        });
        try (ShoppingAgent agent = agent(config, llm, api)) {
            AgentSession session = agent.newSession();
            AtomicReference<Throwable> error = new AtomicReference<>();
            Thread worker = new Thread(() -> {
                try {
                    agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");
                } catch (Throwable t) {
                    error.set(t);
                }
            }, "agent-deadline-llm");
            long start = System.nanoTime();
            try {
                worker.start();
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                worker.join(3000);
            } finally {
                release.countDown();
            }
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertFalse(worker.isAlive(), "request loop must stop at the hard deadline");
            assertNull(error.get());
            assertTrue(elapsedMs < 2000, "deadline should cancel the LLM wait promptly, elapsed=" + elapsedMs);
            assertEquals(AgentState.PRESENT, session.state);
            assertFalse(session.busy);
            assertTrue(session.candidates.isEmpty());
            assertTrue(interrupted.await(3, TimeUnit.SECONDS),
                    "LLM worker thread must be interrupted when the deadline expires");
            assertEquals(1, llm.requests.size(), "no new LLM round may start after the deadline");
            assertFalse(llm.timeoutMs.isEmpty());
            long timeoutMs = llm.timeoutMs.get(0);
            assertTrue(timeoutMs > 0 && timeoutMs <= 260,
                    "LLM call must receive the remaining hard budget, got " + timeoutMs);
        }
    }

    @Test
    void httpRetryBackoffStopsAtDeadlineAndSendsNoPostDeadlineRequests() throws Exception {
        try (LocalServer server = new LocalServer(ex -> respond(ex, 500, "{\"detail\":\"fail\"}"))) {
            AppConfig config = TestData.config()
                    .basalamBaseUrl(server.baseUrl())
                    .basalamToken("test-token")
                    .httpMaxRetries(5)
                    .httpRequestTimeoutMs(2000)
                    .build();
            HttpBasalamApi api = new HttpBasalamApi(config);
            long startNanos = System.nanoTime();
            CancellationToken token = new CancellationToken(
                    () -> 120L - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos));
            long start = System.nanoTime();
            BasalamException error = assertThrows(BasalamException.class, () -> api.listCategories(token));
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertEquals(BasalamException.Kind.TIMEOUT, error.kind());
            assertTrue(elapsedMs < 1500,
                    "retry backoff must stop at the deadline instead of sleeping through all retries: "
                            + elapsedMs + "ms");
            int hits = server.hits.get();
            assertTrue(hits >= 1 && hits <= 2, "unexpected attempt count before deadline: " + hits);
            Thread.sleep(250);
            assertEquals(hits, server.hits.get(), "no retry may be sent after the deadline");
        }
    }

    @Test
    void explicitCancellationStopsRetriesAndPreCancelledTokenSendsNothing() throws Exception {
        CountDownLatch firstHit = new CountDownLatch(1);
        try (LocalServer server = new LocalServer(ex -> {
            firstHit.countDown();
            respond(ex, 500, "{\"detail\":\"fail\"}");
        })) {
            AppConfig config = TestData.config()
                    .basalamBaseUrl(server.baseUrl())
                    .basalamToken("test-token")
                    .httpMaxRetries(5)
                    .httpRequestTimeoutMs(2000)
                    .build();
            HttpBasalamApi api = new HttpBasalamApi(config);

            CancellationToken preCancelled = new CancellationToken(() -> 5_000L);
            preCancelled.cancel();
            BasalamException preError = assertThrows(BasalamException.class,
                    () -> api.listCategories(preCancelled));
            assertEquals(BasalamException.Kind.TIMEOUT, preError.kind());
            assertEquals(0, server.hits.get(), "pre-cancelled call must not perform HTTP I/O");

            CancellationToken token = new CancellationToken(() -> 10_000L);
            Thread canceller = new Thread(() -> {
                awaitLatch(firstHit);
                try {
                    Thread.sleep(40);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                token.cancel();
            }, "cancel-during-backoff");
            canceller.start();
            long start = System.nanoTime();
            BasalamException error = assertThrows(BasalamException.class, () -> api.listCategories(token));
            canceller.join(2000);
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertEquals(BasalamException.Kind.TIMEOUT, error.kind());
            assertTrue(token.isExplicitlyCancelled());
            assertTrue(elapsedMs < 1500, "cancellation must stop retry backoff promptly, elapsed=" + elapsedMs);
            int hits = server.hits.get();
            assertTrue(hits >= 1 && hits <= 2, "unexpected attempt count after cancel: " + hits);
            Thread.sleep(250);
            assertEquals(hits, server.hits.get(), "no retry may be sent after explicit cancellation");
        }
    }

    @Test
    void interruptStopsRetryBackoffAndPreservesInterruptStatus() throws Exception {
        CountDownLatch firstHit = new CountDownLatch(1);
        try (LocalServer server = new LocalServer(ex -> {
            firstHit.countDown();
            respond(ex, 500, "{\"detail\":\"fail\"}");
        })) {
            AppConfig config = TestData.config()
                    .basalamBaseUrl(server.baseUrl())
                    .basalamToken("test-token")
                    .httpMaxRetries(5)
                    .httpRequestTimeoutMs(2000)
                    .build();
            HttpBasalamApi api = new HttpBasalamApi(config);
            CancellationToken token = new CancellationToken(() -> 10_000L);
            AtomicReference<Throwable> error = new AtomicReference<>();
            AtomicBoolean interruptPreserved = new AtomicBoolean();
            Thread worker = new Thread(() -> {
                try {
                    api.listCategories(token);
                } catch (Throwable t) {
                    error.set(t);
                } finally {
                    interruptPreserved.set(Thread.currentThread().isInterrupted());
                }
            }, "http-interrupt-backoff");
            worker.start();
            assertTrue(firstHit.await(5, TimeUnit.SECONDS));
            Thread.sleep(40);
            long start = System.nanoTime();
            worker.interrupt();
            worker.join(3000);
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertFalse(worker.isAlive(), "interrupt must abort retry backoff");
            assertTrue(elapsedMs < 1500, "interrupt must not wait for remaining retries: " + elapsedMs + "ms");
            assertNotNull(error.get());
            assertTrue(error.get() instanceof BasalamException be && be.kind() == BasalamException.Kind.TIMEOUT,
                    "cancelled request must map to TIMEOUT, got " + error.get());
            assertTrue(interruptPreserved.get(), "interrupt status must be preserved");
            int hits = server.hits.get();
            Thread.sleep(250);
            assertEquals(hits, server.hits.get(), "no retry may be sent after interruption");
        }
    }
}
