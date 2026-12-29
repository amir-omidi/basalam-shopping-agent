package com.basalam.llm;

import com.basalam.config.AppConfig;
import com.basalam.support.TestData;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Milestone 4 regression coverage for the deadline-aware LLM client contract:
 * non-positive budgets and interrupted threads fail fast, the caller budget clamps
 * the HTTP transport timeout, and interruption is reported as code "interrupted".
 */
class LlmTimeoutContractTest {
    private static final LlmRequest REQUEST = new LlmRequest(
            List.of(LlmMessage.user("سلام")), List.of());

    private static AppConfig config(String baseUrl, long llmTimeoutMs) {
        return TestData.config()
                .llmBaseUrl(baseUrl)
                .llmApiKey("test-key-not-real")
                .llmModel("test-model")
                .llmTimeoutMs(llmTimeoutMs)
                .httpConnectTimeoutMs(500)
                .build();
    }

    private static void respondOk(com.sun.net.httpserver.HttpExchange exchange) {
        byte[] body = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"ok\"}}]}"
                .getBytes(StandardCharsets.UTF_8);
        try {
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        } catch (IOException ignored) {
            // Client may have timed out or been interrupted.
        } finally {
            exchange.close();
        }
    }

    @Test
    void rejectsNonPositiveTimeoutAndPreInterruptedThreadWithoutNetwork() {
        OpenAiCompatibleLlmClient client = new OpenAiCompatibleLlmClient(
                config("http://127.0.0.1:1/v1", 5000));

        LlmException zero = assertThrows(LlmException.class, () -> client.chat(REQUEST, 0));
        assertEquals(0, zero.statusCode());
        assertEquals("timeout", zero.errorCode());
        assertNotNull(zero.getMessage());
        assertTrue(zero.getMessage().contains("timed out"));

        LlmException negative = assertThrows(LlmException.class, () -> client.chat(REQUEST, -5));
        assertEquals(0, negative.statusCode());
        assertEquals("timeout", negative.errorCode());

        Thread.currentThread().interrupt();
        try {
            LlmException interrupted = assertThrows(LlmException.class, () -> client.chat(REQUEST, 1000));
            assertEquals(0, interrupted.statusCode());
            assertEquals("interrupted", interrupted.errorCode());
            assertNotNull(interrupted.getMessage());
            assertTrue(interrupted.getMessage().contains("interrupted"));
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void timeoutOverloadIsRequiredAbstractContractWithoutTimeoutIgnoringFallback() throws Exception {
        java.lang.reflect.Method method = LlmClient.class.getMethod("chat", LlmRequest.class, long.class);
        assertTrue(java.lang.reflect.Modifier.isAbstract(method.getModifiers()),
                "chat(request, timeoutMs) must remain required so no provider silently ignores the budget");
        assertFalse(method.isDefault(), "a default timeout overload would allow unbounded fallback");
    }

    @Test
    void callerTimeoutBudgetClampsSlowHttpRequest() throws Exception {
        CountDownLatch received = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ExecutorService executor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "test-slow-llm");
            t.setDaemon(true);
            return t;
        });
        server.setExecutor(executor);
        server.createContext("/v1/chat/completions", exchange -> {
            try (InputStream in = exchange.getRequestBody()) {
                in.readAllBytes();
            }
            received.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            respondOk(exchange);
        });
        server.start();
        try {
            AppConfig cfg = config("http://127.0.0.1:" + server.getAddress().getPort() + "/v1", 5000);
            OpenAiCompatibleLlmClient client = new OpenAiCompatibleLlmClient(cfg);
            long start = System.nanoTime();
            LlmException error = assertThrows(LlmException.class, () -> client.chat(REQUEST, 150));
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertTrue(received.await(2, TimeUnit.SECONDS), "request should have been sent");
            assertEquals("timeout", error.errorCode());
            assertEquals(0, error.statusCode());
            assertTrue(elapsedMs < 1500,
                    "caller timeout budget must clamp the 5s config timeout, elapsed=" + elapsedMs + "ms");
        } finally {
            release.countDown();
            server.stop(0);
            executor.shutdownNow();
        }
    }

    @Test
    void interruptionIsReportedAsInterruptedAndPreservesInterruptStatus() throws Exception {
        CountDownLatch received = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ExecutorService executor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "test-interrupt-llm");
            t.setDaemon(true);
            return t;
        });
        server.setExecutor(executor);
        server.createContext("/v1/chat/completions", exchange -> {
            try (InputStream in = exchange.getRequestBody()) {
                in.readAllBytes();
            }
            received.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            respondOk(exchange);
        });
        server.start();
        try {
            AppConfig cfg = config("http://127.0.0.1:" + server.getAddress().getPort() + "/v1", 5000);
            OpenAiCompatibleLlmClient client = new OpenAiCompatibleLlmClient(cfg);
            AtomicReference<Throwable> error = new AtomicReference<>();
            AtomicBoolean interruptPreserved = new AtomicBoolean();
            Thread worker = new Thread(() -> {
                try {
                    client.chat(REQUEST, 5000);
                } catch (Throwable t) {
                    error.set(t);
                } finally {
                    interruptPreserved.set(Thread.currentThread().isInterrupted());
                }
            }, "llm-interrupt-worker");
            worker.start();
            assertTrue(received.await(5, TimeUnit.SECONDS));
            long start = System.nanoTime();
            worker.interrupt();
            worker.join(3000);
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertFalse(worker.isAlive(), "interrupt should abort the waiting LLM call");
            assertTrue(elapsedMs < 2000, "interrupt should not wait for the long timeout: " + elapsedMs + "ms");
            assertNotNull(error.get());
            assertTrue(error.get() instanceof LlmException le && "interrupted".equals(le.errorCode()),
                    "expected interrupted LlmException, got " + error.get());
            assertTrue(interruptPreserved.get(), "interrupt status must be preserved for the caller");
        } finally {
            release.countDown();
            server.stop(0);
            executor.shutdownNow();
        }
    }
}
