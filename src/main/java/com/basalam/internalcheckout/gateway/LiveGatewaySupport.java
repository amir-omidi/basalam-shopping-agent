package com.basalam.internalcheckout.gateway;

import com.basalam.internalcheckout.domain.CheckoutEndpoint;
import com.basalam.internalcheckout.domain.CheckoutRequestPreview;
import com.basalam.internalcheckout.domain.GatewayResponse;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.TextNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/**
 * Shared guarded GET-only client for optional live read-only execution. The URL must exactly
 * start with the registry endpoint base+path, redirects are never followed, timeouts are fixed,
 * and there is no retry loop.
 */
final class LiveGatewaySupport {
    static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;

    private LiveGatewaySupport() {}

    static GatewayResponse get(CheckoutEndpoint endpoint, CheckoutRequestPreview preview,
                               Map<String, String> headers) {
        if (!"GET".equals(endpoint.method()) || !endpoint.liveExecutionAllowed() || endpoint.stateChanging()) {
            return GatewayResponse.liveFailure("LIVE_EXECUTION_DISABLED",
                    "LIVE_EXECUTION_DISABLED: فقط عملیات GET با طبقه‌بندی مثبت فقط‌خواندنی مجاز است.");
        }
        String expectedPrefix = endpoint.baseUrl() + preview.resolvedPath();
        if (preview.url() == null || !preview.url().startsWith(expectedPrefix)
                || preview.resolvedPath().contains("..")) {
            return GatewayResponse.liveFailure("URL_NOT_ALLOWED",
                    "آدرس درخواست با فهرست مجاز منطبق نیست.");
        }
        try {
            URI uri = URI.create(preview.url());
            URI expectedBase = URI.create(endpoint.baseUrl());
            String expectedHost = expectedBase.getHost();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getUserInfo() != null
                    || expectedHost == null || !expectedHost.equalsIgnoreCase(uri.getHost())
                    || expectedBase.getPort() != uri.getPort()
                    || !preview.resolvedPath().equals(uri.getRawPath())) {
                return GatewayResponse.liveFailure("URL_NOT_ALLOWED",
                        "میزبان، طرح یا مسیر آدرس با فهرست مجاز منطبق نیست.");
            }
            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(10))
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();
            HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                    .timeout(REQUEST_TIMEOUT)
                    .header("Accept", "application/json")
                    .GET();
            for (Map.Entry<String, String> h : headers.entrySet()) {
                if (h.getValue() != null && !h.getValue().isBlank()) {
                    builder.header(h.getKey(), h.getValue());
                }
            }
            HttpResponse<byte[]> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
            int status = response.statusCode();
            if (status >= 300 && status < 400) {
                return GatewayResponse.liveFailure("REDIRECT_BLOCKED",
                        "پاسخ تغییر مسیر (3xx) در حالت فقط‌خواندنی مجاز نیست و دنبال نشد.");
            }
            String contentType = response.headers().firstValue("Content-Type").orElse("");
            byte[] bytes = response.body() == null ? new byte[0] : response.body();
            if (bytes.length > MAX_RESPONSE_BYTES) {
                return GatewayResponse.liveFailure("RESPONSE_TOO_LARGE",
                        "پاسخ سرور از سقف مجاز بزرگ‌تر است.");
            }
            String raw = new String(bytes, StandardCharsets.UTF_8);
            JsonNode body;
            if (raw.isBlank()) {
                body = Json.MAPPER.createObjectNode();
            } else {
                try {
                    body = Json.parse(raw);
                } catch (IllegalArgumentException e) {
                    body = TextNode.valueOf(raw);
                }
            }
            return GatewayResponse.live(status, contentType, body);
        } catch (HttpTimeoutException e) {
            return GatewayResponse.liveFailure("TIMEOUT", "درخواست فقط‌خواندنی زنده به پایان مهلت رسید.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return GatewayResponse.liveFailure("INTERRUPTED", "درخواست فقط‌خواندنی زنده لغو شد.");
        } catch (IOException | IllegalArgumentException e) {
            return GatewayResponse.liveFailure("NETWORK", "ارتباط شبکه‌ای برای درخواست فقط‌خواندنی برقرار نشد.");
        }
    }
}
