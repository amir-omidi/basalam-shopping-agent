package com.basalam.probe;

import com.basalam.basalam.AllowList;
import com.basalam.config.AppConfig;
import com.basalam.llm.LlmClient;
import com.basalam.llm.LlmMessage;
import com.basalam.llm.LlmRequest;
import com.basalam.llm.LlmResponse;
import com.basalam.llm.LlmTool;
import com.basalam.llm.LlmToolCall;
import com.basalam.llm.LlmProviders;
import com.basalam.util.Json;
import com.basalam.util.Redactor;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Phase 0 probe. Makes at most 12 allow-listed read calls against Basalam and saves
 * redacted samples as fixtures. It never prints or stores credentials.
 *
 * Run with: java -cp ... com.basalam.Main probe
 */
public final class Phase0Probe {
    private static final int MAX_CALLS = 12;
    private static final Path FIXTURE_DIR = Path.of("fixtures", "phase0");
    private static final Path REPORT_PATH = Path.of("reports", "PHASE0_REPORT.md");

    private final AppConfig config;
    private final HttpClient http;
    private final List<CallResult> results = new ArrayList<>();
    private int callCount;

    public Phase0Probe(AppConfig config) {
        this.config = config;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(config.httpConnectTimeoutMs))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    public static void main(String[] args) {
        Phase0Probe probe = new Phase0Probe(AppConfig.fromEnv());
        probe.run();
    }

    public void run() {
        try {
            Files.createDirectories(FIXTURE_DIR);
            Files.createDirectories(REPORT_PATH.getParent());
        } catch (IOException e) {
            throw new IllegalStateException("Cannot create output directories", e);
        }

        System.out.println("Phase 0 probe starting (max " + MAX_CALLS + " read calls).");
        System.out.println("Basalam access token configured: " + config.basalamTokenConfigured());
        System.out.println("Basalam base URL: " + config.basalamBaseUrl);
        for (String warning : config.basalamConfigWarnings()) {
            System.out.println("WARNING: " + warning);
        }
        if (!config.basalamTokenConfigured()) {
            System.out.println("WARNING: BASALAM_ACCESS_TOKEN is not set (legacy BASALAM_TOKEN fallback is also empty). "
                    + "Read-only public endpoints may still work, but user endpoints will fail with 401.");
        }

        JsonNode searchJson = call("01-search", "POST", "/v1/products/search", null,
                Json.write(Map.of("q", "هدیه", "rows", 3, "start", 0)), true);

        List<String> productIds = new ArrayList<>();
        List<String> priceSamples = new ArrayList<>();
        if (searchJson != null) {
            collectProductInfo(searchJson, productIds, priceSamples, 0);
        }
        String firstId = productIds.isEmpty() ? null : productIds.get(0);
        String secondId = productIds.size() > 1 ? productIds.get(1) : firstId;

        if (firstId != null) {
            call("02-product-details", "GET", "/v1/products/" + firstId, null, null, true);
            call("03-shipping-info", "GET", "/v1/shipping/profile-products/" + firstId + "/shipping-info", null, null, true);
        }
        JsonNode meJson = call("04-users-me", "GET", "/v1/users/me", null, null, true);
        String userId = meJson == null ? null : text(meJson, "id");
        if (userId != null && userId.matches("\\d+")) {
            call("05-wallet-balance", "POST", "/v1/users/" + userId + "/balance", null,
                    Json.write(Map.of("filters", List.of(Map.of(
                            "cash", true, "settleable", true, "vendor", false,
                            "customer", true, "gold", false, "salam_tamin", false
                    )))), true);
        } else {
            results.add(CallResult.skipped("05-wallet-balance", "skipped: user id from /v1/users/me is unavailable"));
        }
        call("06-baskets", "GET", "/v1/baskets", "refresh=false", null, true);
        call("07-invoices-unpaid", "GET", "/v1/invoices/unpaid", "page=1&per_page=20&sort=DESC", null, true);
        call("08-invoices-payable", "GET", "/v1/invoices/payable", "page=1&per_page=20", null, true);
        call("09-customer-orders", "GET", "/v1/customer-orders", "per_page=20&sort=paid_at:desc", null, true);

        LlmProbe llmProbe = probeLlm();
        writeReport(priceSamples, productIds, secondId, llmProbe);
        System.out.println("Phase 0 probe finished. Calls used: " + callCount + "/" + MAX_CALLS);
        System.out.println("Report: " + REPORT_PATH.toAbsolutePath());
        System.out.println("Fixtures: " + FIXTURE_DIR.toAbsolutePath());
    }

    private JsonNode call(String name, String method, String path, String query, String body, boolean safeRead) {
        if (!AllowList.isAllowed(method, path)) {
            results.add(CallResult.skipped(name, "not allow-listed"));
            return null;
        }
        if (callCount >= MAX_CALLS) {
            results.add(CallResult.skipped(name, "call budget exhausted"));
            return null;
        }
        callCount++;
        long start = System.nanoTime();
        try {
            URI uri = URI.create(config.basalamBaseUrl + path + (query == null || query.isBlank() ? "" : "?" + query));
            HttpRequest.Builder rb = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofMillis(config.httpRequestTimeoutMs))
                    .header("Accept", "application/json")
                    .header("User-Agent", "basalam-shopping-agent-phase0-probe/1.0");
            if (!config.basalamToken.isBlank()) {
                rb.header("Authorization", "Bearer " + config.basalamToken);
            }
            if (body != null) {
                rb.header("Content-Type", "application/json");
                rb.method(method, HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
            } else {
                rb.method(method, HttpRequest.BodyPublishers.noBody());
            }
            HttpResponse<String> response = http.send(rb.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            long ms = (System.nanoTime() - start) / 1_000_000L;
            int status = response.statusCode();
            String raw = response.body() == null ? "" : response.body();
            JsonNode parsed = null;
            if (!raw.isBlank()) {
                try {
                    parsed = Json.MAPPER.readTree(raw);
                } catch (IOException ignored) {
                    parsed = null;
                }
            }
            String shape = shapeSummary(parsed, raw);
            String error = null;
            if (status < 200 || status >= 300) {
                error = "HTTP " + status;
            } else if (parsed == null) {
                error = "response is not JSON";
            } else {
                saveFixture(name, parsed);
            }
            CallResult result = new CallResult(name, method + " " + path, status, ms, shape, error, false);
            results.add(result);
            System.out.println("  " + name + ": " + (error == null ? "ok" : error) + " (" + ms + " ms)");
            return parsed;
        } catch (Exception e) {
            long ms = (System.nanoTime() - start) / 1_000_000L;
            String kind = e.getClass().getSimpleName();
            String msg = e.getMessage() == null ? "" : e.getMessage();
            CallResult result = new CallResult(name, method + " " + path, 0, ms,
                    "no response", kind + (msg.isBlank() ? "" : ": " + msg), false);
            results.add(result);
            System.out.println("  " + name + ": FAILED " + kind + " (" + ms + " ms)");
            return null;
        }
    }

    private void saveFixture(String name, JsonNode json) {
        try {
            JsonNode redacted = Redactor.redact(json);
            Files.writeString(FIXTURE_DIR.resolve(name + ".json"),
                    Json.MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(redacted) + "\n",
                    StandardCharsets.UTF_8);
        } catch (IOException e) {
            results.add(CallResult.skipped(name + "-save", "could not save fixture"));
        }
    }

    private LlmProbe probeLlm() {
        if (!config.llmConfigured()) {
            return new LlmProbe("not_verified",
                    "LLM is not fully configured. Missing: " + String.join(", ", config.missingLlmVariables()), 0, null);
        }
        long start = System.nanoTime();
        try {
            LlmClient client = LlmProviders.create(config);
            LlmTool tool = new LlmTool("probe_echo",
                    "Probe tool. Call it with value 'ok' when asked.",
                    Map.of("type", "object",
                            "properties", Map.of("value", Map.of("type", "string")),
                            "required", List.of("value"),
                            "additionalProperties", false));
            LlmResponse response = client.chat(new LlmRequest(
                    List.of(LlmMessage.system("You are a tool-calling probe. Call the provided tool exactly once."),
                            LlmMessage.user("Call probe_echo with value ok.")),
                    List.of(tool)));
            long ms = (System.nanoTime() - start) / 1_000_000L;
            List<LlmToolCall> calls = response.message().toolCalls();
            if (calls.isEmpty()) {
                return new LlmProbe("no_tool_call", "Provider responded but did not return tool_calls.", ms, null);
            }
            return new LlmProbe("supported", "Provider returned tool call: " + calls.get(0).name(), ms, calls.get(0).name());
        } catch (Exception e) {
            long ms = (System.nanoTime() - start) / 1_000_000L;
            return new LlmProbe("failed", e.getClass().getSimpleName() + ": " + (e.getMessage() == null ? "" : e.getMessage()), ms, null);
        }
    }

    private void writeReport(List<String> priceSamples, List<String> productIds, String secondId, LlmProbe llm) {
        StringBuilder md = new StringBuilder();
        md.append("# گزارش فاز ۰ — بررسی API باسلام\n\n");
        md.append("- زمان اجرا: ").append(Instant.now()).append("\n");
        md.append("- آدرس پایه: `").append(config.basalamBaseUrl).append("`\n");
        md.append("- `BASALAM_ACCESS_TOKEN` (یا fallback قدیمی `BASALAM_TOKEN`) تنظیم شده: ").append(config.basalamTokenConfigured() ? "بله" : "خیر").append("\n");
        md.append("- تعداد فراخوانی‌های انجام‌شده: ").append(callCount).append(" از حداکثر ").append(MAX_CALLS).append("\n");
        md.append("- واحد پول پیکربندی‌شده: `").append(config.priceUnit.name()).append("`\n\n");

        md.append("## نتیجه کلی\n\n");
        long ok = results.stream().filter(r -> r.status >= 200 && r.status < 300 && r.error == null).count();
        long failed = results.stream().filter(r -> r.error != null && !r.skipped).count();
        if (ok == 0) {
            md.append("**هیچ فراخوانی موفقی انجام نشد.** این گزارش صادقانه وضعیت فعلی محیط را نشان می‌دهد و ");
            md.append("هیچ شکلی از پاسخ API حدس زده نشده است. تا زمانی که پاسخ واقعی دریافت نشود، ");
            md.append("شکل پاسخ جست‌وجو، فاکتورها، سبد خرید و واحد پول تأیید نشده باقی می‌ماند.\n\n");
        } else {
            md.append("تعداد موفق: ").append(ok).append(" — تعداد ناموفق: ").append(failed).append("\n\n");
        }

        md.append("## فراخوانی‌ها\n\n");
        md.append("| مرحله | درخواست | وضعیت | زمان (ms) | خلاصه شکل پاسخ / خطا |\n");
        md.append("|---|---|---|---|---|\n");
        for (CallResult r : results) {
            md.append("| ").append(r.name).append(" | `").append(r.request).append("` | ")
                    .append(r.skipped ? "رد شد" : (r.status > 0 ? r.status : "خطا")).append(" | ")
                    .append(r.ms).append(" | ").append(escapeCell(r.error != null ? r.error : r.shape)).append(" |\n");
        }
        md.append("\n");

        md.append("## شکل پاسخ جست‌وجو و واحد پول\n\n");
        if (priceSamples.isEmpty()) {
            md.append("- پاسخ جست‌وجو دریافت نشد؛ شکل پاسخ و واحد پول **تأیید نشده** است.\n");
            md.append("- برای مقایسه قیمت، پس از دسترسی به API دو لینک محصول و قیمت خام آن‌ها اینجا ثبت می‌شود.\n\n");
        } else {
            md.append("نمونه‌های قیمت خام برای مقایسه با وب‌سایت:\n\n");
            for (String s : priceSamples) {
                md.append("- ").append(s).append("\n");
            }
            md.append("\n");
        }

        md.append("## احراز هویت و دسترسی‌ها\n\n");
        md.append("- نتیجه `/v1/users/me`: ").append(statusOf("04-users-me")).append("\n");
        md.append("- نتیجه کیف پول: ").append(statusOf("05-wallet-balance")).append("\n");
        md.append("- نتیجه فاکتورهای پرداخت‌نشده: ").append(statusOf("07-invoices-unpaid")).append("\n");
        md.append("- نتیجه فاکتورهای قابل پرداخت: ").append(statusOf("08-invoices-payable")).append("\n");
        md.append("- نتیجه سفارش‌های مشتری: ").append(statusOf("09-customer-orders")).append("\n");
        md.append("- دسترسی `customer.order.read` و `customer.wallet.read` تنها زمانی قابل تأیید است که توکن معتبر تنظیم شود.\n\n");

        md.append("## سبد خرید و فاکتورها\n\n");
        md.append("- سبد خرید: ").append(shapeOf("06-baskets")).append("\n");
        md.append("- فاکتور پرداخت‌نشده: ").append(shapeOf("07-invoices-unpaid")).append("\n");
        md.append("- فاکتور قابل پرداخت: ").append(shapeOf("08-invoices-payable")).append("\n");
        md.append("- در صورت موفقیت، نمونه‌های پاک‌سازی‌شده در `fixtures/phase0/` ذخیره می‌شوند.\n\n");

        md.append("## قابلیت Tool Calling مدل زبانی\n\n");
        md.append("- وضعیت: `").append(llm.status).append("`\n");
        md.append("- توضیح: ").append(llm.message).append("\n");
        md.append("- زمان پاسخ: ").append(llm.ms).append(" ms\n\n");

        md.append("## طراحی پیشنهادی (پس از تأیید فاز ۰)\n\n");
        md.append("1. جست‌وجو با ابزارهای تایپ‌دار و اعتبارسنجی آرگومان‌ها؛ حذف کالاهای ناموجود، گران‌تر از بودجه، غیرقابل‌فروش و تکراری در کد؛ سقف ۱۰۰ محصول یکتا و حدود ۲۰ رکورد فشرده برای LLM.\n");
        md.append("2. دریافت جزئیات حداکثر ۵ محصول و پیشنهاد حداکثر ۳ محصول با دلیل فارسی؛ مهلت نرم ۴۵ ثانیه و سخت ۹۰ ثانیه بدون احتساب انتظار کاربر.\n");
        md.append("3. پرداخت فقط پس از کلیک تأیید کاربر و بسته به شناسه و مبلغ دقیق فاکتور؛ پرداخت واقعی به‌صورت پیش‌فرض خاموش و در نبود تنظیمات تأییدشده مسدود است.\n");
        md.append("4. حالت نمایشی پیش‌فرض برای دمو بدون هیچ فراخوانی نوشتنی.\n\n");
        md.append("## وضعیت فاز ۰\n\n");
        md.append("- **تأیید فاز ۰ نیازمند اجرای مجدد این probe با `BASALAM_ACCESS_TOKEN` معتبر (یا fallback قدیمی `BASALAM_TOKEN`) و دسترسی شبکه به `openapi.basalam.com` است.**\n");
        md.append("- تا آن زمان، پرداخت واقعی عمداً fail-closed است و هیچ endpoint حدس‌زده‌شده‌ای استفاده نمی‌شود.\n");

        try {
            Files.writeString(REPORT_PATH, md.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot write Phase 0 report", e);
        }
    }

    private String statusOf(String name) {
        for (CallResult r : results) {
            if (r.name.equals(name)) {
                if (r.skipped) return "رد شد (" + r.error + ")";
                if (r.error != null) return "ناموفق (" + r.error + ")";
                return "موفق HTTP " + r.status;
            }
        }
        return "اجرا نشد";
    }

    private String shapeOf(String name) {
        for (CallResult r : results) {
            if (r.name.equals(name)) {
                if (r.error != null) return "نامشخص — " + r.error;
                return r.shape;
            }
        }
        return "اجرا نشد";
    }

    private static String shapeSummary(JsonNode node, String raw) {
        if (node == null) {
            return "non-JSON response (" + (raw == null ? 0 : raw.length()) + " chars)";
        }
        if (node.isObject()) {
            List<String> keys = new ArrayList<>();
            node.fieldNames().forEachRemaining(keys::add);
            return "object keys=" + keys;
        }
        if (node.isArray()) {
            String first = node.isEmpty() ? "empty" : (node.get(0).isObject() ? "object" : node.get(0).getNodeType().toString());
            return "array size=" + node.size() + " first=" + first;
        }
        return node.getNodeType().toString();
    }

    private static void collectProductInfo(JsonNode node, List<String> ids, List<String> samples, int depth) {
        if (node == null || depth > 6) return;
        if (node.isArray()) {
            for (JsonNode child : node) collectProductInfo(child, ids, samples, depth + 1);
            return;
        }
        if (!node.isObject()) return;
        if (node.hasNonNull("id") && (node.hasNonNull("title") || node.hasNonNull("name")) && node.hasNonNull("price")) {
            String id = node.get("id").asText();
            if (!ids.contains(id)) {
                ids.add(id);
                String url = node.hasNonNull("url") ? node.get("url").asText() : "(no url field)";
                samples.add("id=" + id + " | price=" + node.get("price").asText()
                        + " | primary_price=" + (node.hasNonNull("primary_price") ? node.get("primary_price").asText() : "null")
                        + " | url=" + url);
            }
            if (samples.size() >= 2) return;
        }
        for (JsonNode child : node) {
            collectProductInfo(child, ids, samples, depth + 1);
            if (samples.size() >= 2) return;
        }
    }

    private static String text(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) return null;
        JsonNode v = node.get(field);
        return v.isValueNode() ? v.asText() : null;
    }

    private static String escapeCell(String s) {
        if (s == null) return "";
        return s.replace("|", "\\|").replace("\n", " ");
    }

    private record CallResult(String name, String request, int status, long ms, String shape, String error, boolean skipped) {
        static CallResult skipped(String name, String reason) {
            return new CallResult(name, "-", 0, 0, "", reason, true);
        }
    }

    private record LlmProbe(String status, String message, long ms, String toolName) {}
}
