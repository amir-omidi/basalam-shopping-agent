package com.basalam.web;

import com.basalam.agent.AgentSession;
import com.basalam.agent.AgentState;
import com.basalam.agent.ShoppingAgent;
import com.basalam.config.AppConfig;
import com.basalam.internalcheckout.http.InternalCheckoutHttpHandler;
import com.basalam.util.ErrorSanitizer;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * Local web UI served by the JDK built-in HttpServer, bound to 127.0.0.1 only.
 * All dynamic values are returned as JSON and inserted into the page with textContent
 * by the browser, so API/LLM/seller text is never interpreted as HTML.
 */
public class WebServer {
    private static final int MAX_BODY_BYTES = 64 * 1024;

    private final ShoppingAgent agent;
    private final AppConfig config;
    private final HttpServer server;
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final Map<String, AgentSession> sessions = new ConcurrentHashMap<>();
    private final String indexHtml;
    // Isolated internal-checkout module integration point (one prefix delegation).
    private final InternalCheckoutHttpHandler internalCheckout;

    public WebServer(ShoppingAgent agent, AppConfig config) {
        this.agent = agent;
        this.config = config;
        this.internalCheckout = new InternalCheckoutHttpHandler(config);
        String html = loadIndexHtml();
        if (config.mockMode()) {
            // The demo banner must be visible from the very first paint, not only after the first state poll.
            html = html.replace(
                    "<div id=\"mockBanner\" class=\"mock-banner\" hidden>",
                    "<div id=\"mockBanner\" class=\"mock-banner\">");
        }
        this.indexHtml = html;
        try {
            this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", config.port), 0);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot bind local web server to 127.0.0.1:" + config.port, e);
        }
        this.server.setExecutor(executor);
        this.server.createContext("/", this::handle);
    }

    public void start() {
        server.start();
    }

    public void stop() {
        server.stop(0);
        executor.shutdownNow();
        agent.close();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public String bindAddress() {
        return server.getAddress().getAddress().getHostAddress();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getPath();
            if (internalCheckout.matches(path)) {
                internalCheckout.handle(exchange, method, path);
                return;
            }
            if ("GET".equals(method) && ("/".equals(path) || "/index.html".equals(path))) {
                sendBytes(exchange, 200, "text/html; charset=utf-8", indexHtml.getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("GET".equals(method) && "/api/state".equals(path)) {
                handleState(exchange);
                return;
            }
            if ("POST".equals(method)) {
                switch (path) {
                    case "/api/request" -> handleNewRequest(exchange);
                    case "/api/reply" -> handleReply(exchange);
                    case "/api/select" -> handleSelect(exchange);
                    case "/api/refresh-checkout" -> handleRefreshCheckout(exchange);
                    case "/api/confirm" -> handleConfirm(exchange);
                    case "/api/verify" -> handleVerify(exchange);
                    default -> sendJson(exchange, 404, Map.of("error", "مسیر پیدا نشد."));
                }
                return;
            }
            sendJson(exchange, 404, Map.of("error", "مسیر پیدا نشد."));
        } catch (IllegalArgumentException e) {
            sendJson(exchange, 400, Map.of("error",
                    ErrorSanitizer.publicValidationMessage(e, "درخواست نامعتبر است.")));
        } catch (Exception e) {
            sendJson(exchange, 500, Map.of("error", ErrorSanitizer.publicServerError()));
        }
    }

    private void handleState(HttpExchange exchange) throws IOException {
        String sessionId = queryParam(exchange.getRequestURI().getRawQuery(), "sessionId");
        AgentSession session = sessionId == null ? null : sessions.get(sessionId);
        if (session == null) {
            sendJson(exchange, 404, Map.of("error", "نشست پیدا نشد."));
            return;
        }
        sendJson(exchange, 200, agent.view(session));
    }

    private void handleNewRequest(HttpExchange exchange) throws IOException {
        JsonNode body = readJsonBody(exchange);
        String text = textField(body, "text");
        if (text == null || text.isBlank()) {
            sendJson(exchange, 400, Map.of("error", "متن درخواست خالی است."));
            return;
        }
        if (text.length() > 2000) {
            sendJson(exchange, 400, Map.of("error", "متن درخواست بیش از حد طولانی است."));
            return;
        }
        AgentSession session = agent.newSession();
        ShoppingAgent.OperationClaim claim = agent.tryClaimOperation(session);
        if (claim == null) {
            sendJson(exchange, 503, Map.of("error", "امکان پردازش درخواست جدید وجود ندارد."));
            return;
        }
        sessions.put(session.id, session);
        // Keep the map bounded; old sessions are not reused for a new request.
        if (sessions.size() > 50) {
            sessions.entrySet().stream()
                    .filter(e -> !e.getValue().busy && System.currentTimeMillis() - e.getValue().updatedAtMs > 30 * 60 * 1000L)
                    .limit(sessions.size() - 30)
                    .map(Map.Entry::getKey)
                    .toList()
                    .forEach(sessions::remove);
        }
        try {
            executor.submit(() -> {
                try {
                    agent.startNewRequest(session, text, claim);
                } catch (RuntimeException e) {
                    agent.recordRequestAsyncFailure(session, claim, ErrorSanitizer.unexpectedRequestFailure());
                } finally {
                    agent.releaseOperation(claim);
                }
            });
        } catch (RejectedExecutionException e) {
            agent.releaseOperation(claim);
            sessions.remove(session.id, session);
            sendJson(exchange, 503, Map.of("error", "امکان پردازش درخواست جدید وجود ندارد."));
            return;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sessionId", session.id);
        out.put("state", session.state.name());
        sendJson(exchange, 200, out);
    }

    private void handleReply(HttpExchange exchange) throws IOException {
        JsonNode body = readJsonBody(exchange);
        AgentSession session = requireSession(body);
        if (session == null) {
            sendJson(exchange, 404, Map.of("error", "نشست پیدا نشد."));
            return;
        }
        String text = textField(body, "text");
        if (text == null || text.isBlank() || text.length() > 2000) {
            sendJson(exchange, 400, Map.of("error", "پاسخ نامعتبر است."));
            return;
        }
        ShoppingAgent.OperationClaim claim;
        String conflictError = null;
        synchronized (session) {
            if (!session.awaitingUser
                    || session.state != AgentState.UNDERSTAND
                    || session.pendingQuestionId == null
                    || session.pendingQuestionId.isBlank()) {
                conflictError = "در حال حاضر پرسشی در انتظار پاسخ نیست.";
                claim = null;
            } else if (session.deadline != null
                    && (session.deadline.softExpired() || session.deadline.hardExpired())) {
                conflictError = "مهلت پاسخ به این پرسش تمام شده است.";
                claim = null;
            } else {
                claim = agent.tryClaimOperation(session);
                if (claim == null) {
                    conflictError = "درخواست قبلی هنوز در حال پردازش است.";
                }
            }
        }
        if (conflictError != null) {
            sendJson(exchange, 409, Map.of("error", conflictError));
            return;
        }
        try {
            executor.submit(() -> {
                try {
                    agent.handleUserReply(session, text, claim);
                } catch (RuntimeException e) {
                    agent.recordRequestAsyncFailure(session, claim, ErrorSanitizer.unexpectedReplyFailure());
                } finally {
                    agent.releaseOperation(claim);
                }
            });
        } catch (RejectedExecutionException e) {
            agent.releaseOperation(claim);
            sendJson(exchange, 503, Map.of("error", "امکان پردازش درخواست جدید وجود ندارد."));
            return;
        }
        sendJson(exchange, 200, Map.of("ok", true));
    }

    private void handleSelect(HttpExchange exchange) throws IOException {
        JsonNode body = readJsonBody(exchange);
        AgentSession session = requireSession(body);
        if (session == null) {
            sendJson(exchange, 404, Map.of("error", "نشست پیدا نشد."));
            return;
        }
        JsonNode pidNode = body == null ? null : body.get("productId");
        if (pidNode == null || !pidNode.isIntegralNumber() || pidNode.asLong() <= 0) {
            sendJson(exchange, 400, Map.of("error", "شناسه محصول نامعتبر است."));
            return;
        }
        try {
            agent.selectProduct(session, pidNode.asLong());
        } catch (IllegalStateException | IllegalArgumentException e) {
            sendJson(exchange, 409, Map.of("error",
                    ErrorSanitizer.publicValidationMessage(new IllegalArgumentException(e.getMessage()),
                            "امکان انتخاب محصول در این مرحله نیست.")));
            return;
        }
        sendJson(exchange, 200, agent.view(session));
    }

    private void handleRefreshCheckout(HttpExchange exchange) throws IOException {
        JsonNode body = readJsonBody(exchange);
        AgentSession session = requireSession(body);
        if (session == null) {
            sendJson(exchange, 404, Map.of("error", "نشست پیدا نشد."));
            return;
        }
        ShoppingAgent.OperationClaim claim = agent.tryClaimOperation(session);
        if (claim == null) {
            sendJson(exchange, 409, Map.of("error", "درخواست قبلی هنوز در حال پردازش است."));
            return;
        }
        try {
            executor.submit(() -> {
                try {
                    agent.refreshCheckout(session, claim);
                } catch (RuntimeException e) {
                    agent.recordCheckoutAsyncFailure(session, claim, ErrorSanitizer.unexpectedCheckoutFailure());
                } finally {
                    agent.releaseOperation(claim);
                }
            });
        } catch (RejectedExecutionException e) {
            agent.releaseOperation(claim);
            sendJson(exchange, 503, Map.of("error", "امکان پردازش درخواست جدید وجود ندارد."));
            return;
        }
        sendJson(exchange, 200, Map.of("ok", true));
    }

    private void handleConfirm(HttpExchange exchange) throws IOException {
        JsonNode body = readJsonBody(exchange);
        AgentSession session = requireSession(body);
        if (session == null) {
            sendJson(exchange, 404, Map.of("error", "نشست پیدا نشد."));
            return;
        }
        String confirmationId = textField(body, "confirmationId");
        if (confirmationId == null || confirmationId.isBlank() || confirmationId.length() > 200) {
            sendJson(exchange, 400, Map.of("error", "تأییدیه نامعتبر است."));
            return;
        }
        ShoppingAgent.OperationClaim claim = agent.tryClaimOperation(session);
        if (claim == null) {
            sendJson(exchange, 409, Map.of("error", "درخواست قبلی هنوز در حال پردازش است."));
            return;
        }
        try {
            executor.submit(() -> {
                try {
                    agent.confirmPayment(session, confirmationId, claim);
                } catch (RuntimeException e) {
                    agent.recordPaymentAsyncFailure(session, claim, ErrorSanitizer.unexpectedPaymentFailure());
                } finally {
                    agent.releaseOperation(claim);
                }
            });
        } catch (RejectedExecutionException e) {
            agent.releaseOperation(claim);
            sendJson(exchange, 503, Map.of("error", "امکان پردازش درخواست جدید وجود ندارد."));
            return;
        }
        sendJson(exchange, 200, Map.of("ok", true));
    }

    private void handleVerify(HttpExchange exchange) throws IOException {
        JsonNode body = readJsonBody(exchange);
        AgentSession session = requireSession(body);
        if (session == null) {
            sendJson(exchange, 404, Map.of("error", "نشست پیدا نشد."));
            return;
        }
        ShoppingAgent.OperationClaim claim = agent.tryClaimOperation(session);
        if (claim == null) {
            sendJson(exchange, 409, Map.of("error", "درخواست قبلی هنوز در حال پردازش است."));
            return;
        }
        try {
            executor.submit(() -> {
                try {
                    agent.verifyPayment(session, claim);
                } catch (RuntimeException e) {
                    agent.recordPaymentAsyncFailure(session, claim, ErrorSanitizer.unexpectedPaymentVerificationFailure());
                } finally {
                    agent.releaseOperation(claim);
                }
            });
        } catch (RejectedExecutionException e) {
            agent.releaseOperation(claim);
            sendJson(exchange, 503, Map.of("error", "امکان پردازش درخواست جدید وجود ندارد."));
            return;
        }
        sendJson(exchange, 200, Map.of("ok", true));
    }

    private AgentSession requireSession(JsonNode body) {
        String sessionId = textField(body, "sessionId");
        if (sessionId == null || sessionId.isBlank()) {
            return null;
        }
        return sessions.get(sessionId);
    }

    private static JsonNode readJsonBody(HttpExchange exchange) throws IOException {
        try (InputStream in = exchange.getRequestBody()) {
            byte[] bytes = in.readNBytes(MAX_BODY_BYTES + 1);
            if (bytes.length > MAX_BODY_BYTES) {
                throw new IllegalArgumentException("بدنه درخواست بیش از حد بزرگ است.");
            }
            String raw = new String(bytes, StandardCharsets.UTF_8);
            if (raw.isBlank()) {
                return Json.MAPPER.createObjectNode();
            }
            JsonNode node = Json.MAPPER.readTree(raw);
            if (node == null || !node.isObject()) {
                throw new IllegalArgumentException("بدنه درخواست باید JSON object باشد.");
            }
            return node;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("JSON نامعتبر است.");
        }
    }

    private static String textField(JsonNode body, String field) {
        if (body == null) return null;
        JsonNode v = body.get(field);
        return v != null && v.isTextual() ? v.asText() : null;
    }

    private static String queryParam(String rawQuery, String name) {
        if (rawQuery == null || rawQuery.isBlank()) return null;
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            String key = eq < 0 ? pair : pair.substring(0, eq);
            if (URLDecoder.decode(key, StandardCharsets.UTF_8).equals(name)) {
                String value = eq < 0 ? "" : pair.substring(eq + 1);
                return URLDecoder.decode(value, StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private static void sendJson(HttpExchange exchange, int status, Object value) throws IOException {
        sendBytes(exchange, status, "application/json; charset=utf-8", Json.write(value).getBytes(StandardCharsets.UTF_8));
    }

    private static void sendBytes(HttpExchange exchange, int status, String contentType, byte[] bytes) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.getResponseHeaders().set("Content-Security-Policy",
                "default-src 'self'; img-src 'self' https: http: data:; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'; base-uri 'none'; frame-ancestors 'none'");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static String loadIndexHtml() {
        try (InputStream in = WebServer.class.getResourceAsStream("/web/index.html")) {
            if (in == null) {
                throw new IllegalStateException("Missing /web/index.html resource");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot load index.html", e);
        }
    }
}
