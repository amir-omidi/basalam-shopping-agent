package com.basalam.internalcheckout.http;

import com.basalam.config.AppConfig;
import com.basalam.internalcheckout.config.CheckoutCredentials;
import com.basalam.internalcheckout.config.CheckoutEndpointRegistry;
import com.basalam.internalcheckout.domain.CheckoutExecutionMode;
import com.basalam.internalcheckout.domain.CheckoutUnsupportedException;
import com.basalam.internalcheckout.domain.CheckoutUnknownOperationException;
import com.basalam.internalcheckout.domain.CheckoutValidationException;
import com.basalam.internalcheckout.service.CheckoutRedactor;
import com.basalam.internalcheckout.service.CheckoutService;
import com.basalam.internalcheckout.workflow.CheckoutWorkflowService;
import com.basalam.internalcheckout.workflow.CheckoutWorkflowSessionNotFoundException;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal HTTP adapter for the isolated internal checkout module. Registered by WebServer with
 * one prefix delegation; no existing checkout endpoint or behavior is touched.
 */
public final class InternalCheckoutHttpHandler {
    public static final String PREFIX = "/api/internal-checkout/";
    private static final int MAX_BODY_BYTES = 64 * 1024;
    private final CheckoutService service;
    private final CheckoutWorkflowService workflowService;

    public InternalCheckoutHttpHandler(AppConfig config) {
        this(CheckoutService.production(config, CheckoutCredentials.fromEnvironment()));
    }

    public InternalCheckoutHttpHandler(CheckoutService service) {
        this.service = service;
        this.workflowService = new CheckoutWorkflowService(service);
    }

    public boolean matches(String path) {
        return path != null && path.startsWith(PREFIX);
    }

    public void handle(HttpExchange exchange, String method, String path) throws IOException {
        try {
            String sub = path.substring(PREFIX.length());
            if ("GET".equals(method)) {
                switch (sub) {
                    case "overview" -> sendJson(exchange, 200, service.overview());
                    case "endpoints" -> sendJson(exchange, 200, service.endpointsView());
                    case "capabilities" -> sendJson(exchange, 200, service.capabilitiesView());
                    case "architecture" -> sendJson(exchange, 200, service.architectureView());
                    case "research" -> sendJson(exchange, 200, service.researchView());
                    default -> {
                        if (sub.startsWith("workflow/") && sub.length() > "workflow/".length()
                                && !sub.substring("workflow/".length()).contains("/")) {
                            sendJson(exchange, 200, workflowService.get(sub.substring("workflow/".length())));
                        } else {
                            sendJson(exchange, 404, Map.of("error", "مسیر پیدا نشد."));
                        }
                    }
                }
                return;
            }
            if ("POST".equals(method)) {
                if ("workflow/start".equals(sub)) {
                    sendJson(exchange, 200, workflowService.start(readJsonBody(exchange)));
                    return;
                }
                if (sub.startsWith("workflow/") && sub.endsWith("/advance")) {
                    String sessionId = sub.substring("workflow/".length(), sub.length() - "/advance".length());
                    if (!sessionId.isBlank() && !sessionId.contains("/")) {
                        sendJson(exchange, 200, workflowService.advance(sessionId));
                        return;
                    }
                }
                switch (sub) {
                    case "preview" -> handlePreview(exchange);
                    case "mock-execute" -> handleExecute(exchange, CheckoutExecutionMode.MOCK, true);
                    case "execute" -> handleExecute(exchange, null, false);
                    case "live-read-only-execute" -> handleExecute(exchange, CheckoutExecutionMode.LIVE_READ_ONLY, true);
                    default -> sendJson(exchange, 404, Map.of("error", "مسیر پیدا نشد."));
                }
                return;
            }
            sendJson(exchange, 405, Map.of("error", "متد درخواست برای این مسیر مجاز نیست."));
        } catch (CheckoutValidationException e) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("error", CheckoutRedactor.redactText(e.getMessage()));
            out.put("code", "VALIDATION_ERROR");
            out.put("status", "NOT_EXECUTED");
            List<String> errors = new ArrayList<>();
            for (String err : e.validationErrors()) {
                if (errors.size() >= 30) break;
                errors.add(CheckoutRedactor.redactText(err));
            }
            out.put("validationErrors", errors);
            sendJson(exchange, 400, out);
        } catch (CheckoutWorkflowSessionNotFoundException e) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("error", CheckoutRedactor.redactText(e.getMessage()));
            out.put("code", "WORKFLOW_SESSION_NOT_FOUND");
            out.put("status", "NOT_EXECUTED");
            sendJson(exchange, 404, out);
        } catch (CheckoutUnknownOperationException e) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("error", CheckoutRedactor.redactText(e.getMessage()));
            out.put("code", "UNKNOWN_OPERATION");
            out.put("status", "NOT_EXECUTED");
            out.put("evidence", "BLOCKED");
            out.put("operation", CheckoutRedactor.redactText(e.operation()));
            sendJson(exchange, 400, out);
        } catch (CheckoutUnsupportedException e) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("error", CheckoutRedactor.redactText(e.getMessage()));
            out.put("code", "UNSUPPORTED_OPERATION");
            out.put("status", "NOT_EXECUTED");
            out.put("evidence", "BLOCKED");
            out.put("operation", CheckoutRedactor.redactText(e.operation()));
            sendJson(exchange, 422, out);
        } catch (IllegalArgumentException e) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("error", CheckoutRedactor.redactText(e.getMessage() == null || e.getMessage().isBlank()
                    ? "درخواست نامعتبر است." : e.getMessage()));
            out.put("code", "INVALID_REQUEST");
            out.put("status", "NOT_EXECUTED");
            sendJson(exchange, 400, out);
        } catch (Exception e) {
            sendJson(exchange, 500, Map.of("error", "خطای داخلی ماژول رخ داد.", "code", "INTERNAL_ERROR"));
        }
    }

    private void handlePreview(HttpExchange exchange) throws IOException {
        JsonNode body = readJsonBody(exchange);
        String operation = requireOperation(body);
        JsonNode input = inputField(body);
        sendJson(exchange, 200, service.preview(operation, input));
    }

    private void handleExecute(HttpExchange exchange, CheckoutExecutionMode forcedMode, boolean force)
            throws IOException {
        JsonNode body = readJsonBody(exchange);
        String operation = requireOperation(body);
        JsonNode input = inputField(body);
        CheckoutExecutionMode mode;
        if (force) {
            mode = forcedMode;
        } else {
            String rawMode = textField(body, "mode");
            try {
                mode = CheckoutExecutionMode.parse(rawMode);
            } catch (IllegalArgumentException e) {
                throw new CheckoutValidationException("حالت اجرا نامعتبر است.",
                        List.of("مقادیر مجاز mode: mock، live-read-only، live-state-changing (غیرفعال)."));
            }
        }
        String scenario = textField(body, "scenario");
        if (scenario != null && scenario.length() > 40) {
            throw new CheckoutValidationException("سناریوی mock نامعتبر است.",
                    List.of("مقدار scenario طولانی‌تر از حد مجاز است."));
        }
        sendJson(exchange, 200, service.execute(operation, mode, input, scenario));
    }

    private String requireOperation(JsonNode body) {
        String operation = textField(body, "operation");
        if (operation == null || operation.isBlank() || operation.length() > 120) {
            throw new CheckoutValidationException("شناسهٔ عملیات نامعتبر است.",
                    List.of("فیلد «operation» باید شناسهٔ متنی معتبر از فهرست مجاز باشد."));
        }
        operation = operation.trim();
        if (CheckoutEndpointRegistry.find(operation).isEmpty()) {
            throw new CheckoutUnknownOperationException(operation,
                    "عملیات ناشناخته است یا در فهرست مجاز ماژول وجود ندارد.");
        }
        return operation;
    }

    private JsonNode inputField(JsonNode body) {
        if (body == null || !body.has("input") || body.get("input").isNull()) {
            return Json.MAPPER.createObjectNode();
        }
        JsonNode input = body.get("input");
        if (!input.isObject()) {
            throw new CheckoutValidationException("ورودی درخواست معتبر نیست.",
                    List.of("فیلد «input» باید JSON object باشد."));
        }
        return input;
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
            JsonNode node = Json.parse(raw);
            if (node == null || !node.isObject()) {
                throw new IllegalArgumentException("بدنه درخواست باید JSON object باشد.");
            }
            return node;
        } catch (IllegalArgumentException e) {
            if (e.getMessage() != null && e.getMessage().startsWith("بدنه درخواست")) throw e;
            throw new IllegalArgumentException("JSON نامعتبر است.");
        }
    }

    private static String textField(JsonNode body, String field) {
        if (body == null) return null;
        JsonNode node = body.get(field);
        return node != null && node.isTextual() ? node.asText() : null;
    }

    private static void sendJson(HttpExchange exchange, int status, Object value) throws IOException {
        byte[] bytes = Json.write(value).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
