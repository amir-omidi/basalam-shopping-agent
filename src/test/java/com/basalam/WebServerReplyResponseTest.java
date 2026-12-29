package com.basalam;

import com.basalam.agent.AgentSession;
import com.basalam.agent.ShoppingAgent;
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
import com.basalam.util.Json;
import com.basalam.web.WebServer;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpPrincipal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Milestone 4.1 regression coverage for F2: conflict responses from /api/reply must
 * be written after releasing the session monitor so blocked response I/O cannot
 * stall /api/state polling.
 */
class WebServerReplyResponseTest {
    @TempDir
    Path tempDir;

    @Test
    void blockedReplyConflictResponseDoesNotBlockStatePolling() throws Exception {
        AppConfig config = TestData.config().port(0).build();
        FakeBasalamApi api = new FakeBasalamApi();
        FakeLlmClient llm = new FakeLlmClient((req, idx) ->
                new LlmResponse(LlmMessage.assistant("پایانی"), new LlmUsage(1, 1, 2), "stop"));
        RecordingGateway gateway = new RecordingGateway(true);
        PaymentService paymentService = new PaymentService(config, gateway,
                new PaymentAttemptLog(tempDir.resolve("reply-lock-attempts.log")));
        ShoppingAgent agent = new ShoppingAgent(config, llm, api, gateway, paymentService);
        WebServer webServer = new WebServer(agent, config);
        AgentSession session = agent.newSession();

        Field sessionsField = WebServer.class.getDeclaredField("sessions");
        sessionsField.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, AgentSession> sessions = (Map<String, AgentSession>) sessionsField.get(webServer);
        sessions.put(session.id, session);

        Method handleReply = WebServer.class.getDeclaredMethod("handleReply", HttpExchange.class);
        handleReply.setAccessible(true);

        String body = Json.write(Map.of("sessionId", session.id, "text", "جواب"));
        BlockingExchange exchange = new BlockingExchange(body);
        AtomicReference<Throwable> replyFailure = new AtomicReference<>();
        Thread replyThread = new Thread(() -> {
            try {
                handleReply.invoke(webServer, exchange);
            } catch (Throwable t) {
                replyFailure.set(t);
            }
        }, "blocked-reply-response");

        webServer.start();
        try {
            replyThread.start();
            assertTrue(exchange.writeEntered.await(5, TimeUnit.SECONDS),
                    "reply response write did not start");

            // While the 409 response write is blocked, /api/state must still acquire the
            // session monitor and return the session snapshot.
            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(2))
                    .build();
            HttpResponse<String> state = client.sendAsync(
                            HttpRequest.newBuilder(URI.create(
                                            "http://127.0.0.1:" + webServer.port()
                                                    + "/api/state?sessionId=" + session.id))
                                    .GET()
                                    .build(),
                            HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                    .get(2, TimeUnit.SECONDS);
            assertEquals(200, state.statusCode());
            JsonNode view = Json.parse(state.body());
            assertEquals("UNDERSTAND", view.path("state").asText());

            assertEquals(409, exchange.status);
            exchange.releaseWrite.countDown();
            replyThread.join(3000);
            assertTrue(!replyThread.isAlive(), "reply handler thread did not finish");
            assertNull(replyFailure.get());
            JsonNode error = Json.parse(exchange.responseText());
            assertEquals("در حال حاضر پرسشی در انتظار پاسخ نیست.", error.path("error").asText());
        } finally {
            exchange.releaseWrite.countDown();
            replyThread.join(3000);
            webServer.stop();
        }
    }

    private static final class BlockingExchange extends HttpExchange {
        final Headers requestHeaders = new Headers();
        final Headers responseHeaders = new Headers();
        final ByteArrayOutputStream responseBody = new ByteArrayOutputStream();
        final Map<String, Object> attributes = new HashMap<>();
        final CountDownLatch writeEntered = new CountDownLatch(1);
        final CountDownLatch releaseWrite = new CountDownLatch(1);
        final byte[] requestBody;
        volatile int status = -1;

        BlockingExchange(String requestJson) {
            this.requestBody = requestJson.getBytes(StandardCharsets.UTF_8);
        }

        String responseText() {
            return responseBody.toString(StandardCharsets.UTF_8);
        }

        @Override
        public Headers getRequestHeaders() {
            return requestHeaders;
        }

        @Override
        public Headers getResponseHeaders() {
            return responseHeaders;
        }

        @Override
        public URI getRequestURI() {
            return URI.create("/api/reply");
        }

        @Override
        public String getRequestMethod() {
            return "POST";
        }

        @Override
        public HttpContext getHttpContext() {
            return null;
        }

        @Override
        public void close() {
            // no-op for test exchange
        }

        @Override
        public InputStream getRequestBody() {
            return new ByteArrayInputStream(requestBody);
        }

        @Override
        public OutputStream getResponseBody() {
            return responseBody;
        }

        @Override
        public void sendResponseHeaders(int rCode, long responseLength) throws IOException {
            this.status = rCode;
            writeEntered.countDown();
            try {
                if (!releaseWrite.await(5, TimeUnit.SECONDS)) {
                    throw new IOException("timed out waiting to release response");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", e);
            }
        }

        @Override
        public InetSocketAddress getRemoteAddress() {
            return null;
        }

        @Override
        public int getResponseCode() {
            return status;
        }

        @Override
        public InetSocketAddress getLocalAddress() {
            return null;
        }

        @Override
        public String getProtocol() {
            return "HTTP/1.1";
        }

        @Override
        public Object getAttribute(String name) {
            return attributes.get(name);
        }

        @Override
        public void setAttribute(String name, Object value) {
            attributes.put(name, value);
        }

        @Override
        public void setStreams(InputStream i, OutputStream o) {
            // no-op
        }

        @Override
        public HttpPrincipal getPrincipal() {
            return null;
        }
    }
}
