package com.basalam.basalam;

import com.basalam.config.AppConfig;
import com.basalam.model.Category;
import com.basalam.model.CustomerOrder;
import com.basalam.model.Invoice;
import com.basalam.model.InvoiceItem;
import com.basalam.model.PaymentCallResult;
import com.basalam.model.Product;
import com.basalam.model.ProductAttribute;
import com.basalam.model.ProductAttributeGroup;
import com.basalam.model.ProductVariant;
import com.basalam.model.ShippingInfo;
import com.basalam.model.UserProfile;
import com.basalam.model.WalletBalance;
import com.basalam.util.CancellationToken;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

public class HttpBasalamApi implements BasalamApi {
    private static final Set<String> CONTAINER_FIELDS = Set.of(
            "data", "products", "results", "items", "hits", "docs", "records", "list",
            "result", "content", "edges", "nodes", "source", "_source", "document", "product",
            "invoices", "unpaid_invoices", "payable_invoices", "orders", "customer_orders"
    );

    private final AppConfig config;
    private final HttpClient http;

    public HttpBasalamApi(AppConfig config) {
        this.config = config;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(config.httpConnectTimeoutMs))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /**
     * Single HTTP attempt seam used by tests to simulate transport failures/interruption
     * deterministically. Production always delegates to the JDK {@link HttpClient}.
     */
    protected HttpResponse<String> dispatch(HttpRequest request, HttpResponse.BodyHandler<String> handler)
            throws IOException, InterruptedException {
        return http.send(request, handler);
    }

    @Override
    public List<Product> searchProducts(String query, int rows, int start) {
        return searchProductsPage(query, rows, start, CancellationToken.none()).products();
    }

    @Override
    public List<Product> searchProducts(String query, int rows, int start, CancellationToken cancellation) {
        return searchProductsPage(query, rows, start, cancellation).products();
    }

    @Override
    public ProductSearchPage searchProductsPage(String query, int rows, int start) {
        return searchProductsPage(query, rows, start, CancellationToken.none());
    }

    @Override
    public ProductSearchPage searchProductsPage(String query, int rows, int start,
                                                CancellationToken cancellation) {
        CancellationToken token = cancellation == null ? CancellationToken.none() : cancellation;
        String q = validateSearchQuery(query);
        validateSearchRows(rows);
        validateSearchStart(start);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("q", q);
        body.put("rows", rows);
        body.put("start", start);
        String raw = send("POST", "/v1/products/search", null, Json.write(body), true, token);
        JsonNode root = parseStrict(raw);
        ParsedSearch parsed = parseSearchResponse(root);
        if (!parsed.products().isEmpty()) {
            return new ProductSearchPage(parsed.products(), null, false);
        }
        if (!parsed.validEmpty()) {
            throw new BasalamException(BasalamException.Kind.PARSE, "Unrecognized product search response");
        }
        if (!parsed.fallbackOnEmpty()) {
            // The observed POST /v1/products/search empty envelope is an explicit
            // {"products":[]} response; it is a legitimate empty search, not an
            // undocumented empty shape that needs listing fallback.
            return new ProductSearchPage(List.of(), null, false);
        }
        // The POST response schema is undocumented. Fall back only after a valid,
        // recognized empty response; malformed or unrecognized payloads fail closed.
        // GET /v2/products uses a product-ID cursor, never the search offset start.
        String queryString = listingQuery(q, rows, null);
        String fallbackRaw = send("GET", "/v2/products", queryString, null, true, token);
        JsonNode fallbackRoot = parseStrict(fallbackRaw);
        return parseCursorProductPage(fallbackRoot);
    }

    @Override
    public ProductSearchPage listProductsByCursor(String query, int rows, int cursor) {
        return listProductsByCursor(query, rows, cursor, CancellationToken.none());
    }

    @Override
    public ProductSearchPage listProductsByCursor(String query, int rows, int cursor,
                                                  CancellationToken cancellation) {
        CancellationToken token = cancellation == null ? CancellationToken.none() : cancellation;
        String q = validateSearchQuery(query);
        validateSearchRows(rows);
        validateCursor(cursor);
        String queryString = listingQuery(q, rows, cursor);
        String raw = send("GET", "/v2/products", queryString, null, true, token);
        JsonNode root = parseStrict(raw);
        return parseCursorProductPage(root);
    }

    private static String listingQuery(String q, int rows, Integer cursor) {
        String queryString = "product_title=" + urlEncode(q)
                + "&per_page=" + rows
                + "&sort=id:desc";
        return cursor == null ? queryString : queryString + "&cursor=" + urlEncode(Integer.toString(cursor));
    }

    private static void validateCursor(int cursor) {
        if (cursor <= 0) {
            throw new IllegalArgumentException("cursor must be a positive integer");
        }
    }

    private static String validateSearchQuery(String query) {
        if (query == null) {
            throw new IllegalArgumentException("query must be a non-empty string");
        }
        String q = query.strip();
        if (q.isEmpty()) {
            throw new IllegalArgumentException("query must be a non-empty string");
        }
        if (q.length() > 200) {
            throw new IllegalArgumentException("query must be at most 200 characters");
        }
        return q;
    }

    private static void validateSearchRows(int rows) {
        if (rows < 1 || rows > 50) {
            throw new IllegalArgumentException("rows must be between 1 and 50");
        }
    }

    private static void validateSearchStart(int start) {
        if (start < 0 || start > 1000) {
            throw new IllegalArgumentException("start must be between 0 and 1000");
        }
    }

    @Override
    public Product getProductDetails(long productId) {
        return getProductDetails(productId, CancellationToken.none());
    }

    @Override
    public Product getProductDetails(long productId, CancellationToken cancellation) {
        CancellationToken token = cancellation == null ? CancellationToken.none() : cancellation;
        String raw = send("GET", "/v1/products/" + productId, null, null, true, token);
        JsonNode node = parse(raw);
        Product parsed = parseProduct(node, ProductSource.DETAIL);
        if (parsed == null) {
            throw new BasalamException(BasalamException.Kind.PARSE, "Unrecognized product detail response");
        }
        Product detail = parsed.id() == productId ? parsed : copyWithId(parsed, productId);
        if (detail.productUrl() == null) {
            detail = detail.withResolvedProductUrl(resolveProductUrl(productId, token));
        }
        return detail;
    }

    /**
     * Best-effort internal URL enrichment for an already discovered product. The URL comes only
     * from the documented {@code GET /v2/products} response; any transport, HTTP, timeout, parse,
     * empty, or non-matching response leaves the product URL absent without failing the request.
     */
    private String resolveProductUrl(long productId, CancellationToken token) {
        try {
            String raw = send("GET", "/v2/products", "ids=" + productId, null, true, token);
            JsonNode root = parseStrict(raw);
            if (!root.isObject()) {
                return null;
            }
            JsonNode data = root.get("data");
            if (data == null || !data.isArray()) {
                return null;
            }
            for (JsonNode item : data) {
                if (item == null || !item.isObject()) {
                    continue;
                }
                Long id = longFieldOrNull(item, "id");
                if (id == null || id.longValue() != productId) {
                    continue;
                }
                return ProductUrl.validateOrNull(textOrNull(item, "url"));
            }
            return null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    @Override
    public List<Category> listCategories() {
        return listCategories(CancellationToken.none());
    }

    @Override
    public List<Category> listCategories(CancellationToken cancellation) {
        CancellationToken token = cancellation == null ? CancellationToken.none() : cancellation;
        String raw = send("GET", "/v1/categories", null, null, true, token);
        JsonNode root = parse(raw);
        JsonNode data = root.isArray() ? root : root.path("data");
        List<Category> out = new ArrayList<>();
        if (data.isArray()) {
            for (JsonNode n : data) {
                Category c = parseCategory(n);
                if (c != null) out.add(c);
            }
        }
        return out;
    }

    @Override
    public ShippingInfo getShippingInfo(long productId) {
        return getShippingInfo(productId, CancellationToken.none());
    }

    @Override
    public ShippingInfo getShippingInfo(long productId, CancellationToken cancellation) {
        CancellationToken token = cancellation == null ? CancellationToken.none() : cancellation;
        String raw = send("GET", "/v1/shipping/profile-products/" + productId + "/shipping-info", null, null, true, token);
        JsonNode root = parse(raw);
        List<ShippingInfo.Zone> zones = new ArrayList<>();
        for (JsonNode z : root.path("shipping_zones")) {
            if (z.isObject()) {
                zones.add(new ShippingInfo.Zone(longField(z, "id", 0), text(z, "title")));
            }
        }
        List<ShippingInfo.FreeZone> freeZones = new ArrayList<>();
        for (JsonNode z : root.path("free_shipping_zones")) {
            if (z.isObject()) {
                freeZones.add(new ShippingInfo.FreeZone(longField(z, "id", 0), text(z, "title"), longFieldOrNull(z, "threshold")));
            }
        }
        return new ShippingInfo(
                longField(root, "product_id", productId),
                longField(root, "vendor_id", 0),
                zones,
                freeZones
        );
    }

    @Override
    public UserProfile getMe() {
        requireAccessToken("GET /v1/users/me");
        // GET /v1/users/me is the documented HTTPBearer identity endpoint. The optional
        // with-out-vendor header is documented as a boolean; preserve the existing true value.
        String raw = send("GET", "/v1/users/me", null, null, true, Map.of("with-out-vendor", "true"));
        JsonNode root = parse(raw);
        if (!root.isObject()) {
            throw new BasalamException(BasalamException.Kind.PARSE, "User profile response is not a JSON object");
        }
        long id = longField(root, "id", 0);
        if (id <= 0) {
            throw new BasalamException(BasalamException.Kind.PARSE, "User profile has no id");
        }
        return new UserProfile(id, text(root, "name"));
    }

    @Override
    public WalletBalance getWalletBalance(long userId) {
        requireAccessToken("POST /v1/users/" + userId + "/balance");
        String raw = send("POST", "/v1/users/" + userId + "/balance", null, Json.write(balanceFilterBody()), true);
        JsonNode root = parse(raw);
        Long amount = findFirstNumber(root);
        if (amount == null) {
            throw new BasalamException(BasalamException.Kind.PARSE, "Wallet balance response has no number");
        }
        return new WalletBalance(amount);
    }

    @Override
    public JsonNode getActiveBasket() {
        String raw = send("GET", "/v1/baskets", "refresh=false", null, true);
        return parse(raw);
    }

    @Override
    public List<Invoice> getUnpaidInvoices() {
        String raw = send("GET", "/v1/invoices/unpaid", "page=1&per_page=20&sort=DESC", null, true);
        return parseInvoices(parse(raw));
    }

    @Override
    public List<Invoice> getUnpaidInvoice(long invoiceId) {
        String raw = send("GET", "/v1/invoices/unpaid", "invoice_id=" + invoiceId + "&page=1&per_page=20&sort=DESC", null, true);
        List<Invoice> out = new ArrayList<>();
        for (Invoice inv : parseInvoices(parse(raw))) {
            if (inv.id() == invoiceId) {
                out.add(inv);
            }
        }
        return out;
    }

    @Override
    public List<Invoice> getPayableInvoices() {
        String raw = send("GET", "/v1/invoices/payable", "page=1&per_page=20", null, true);
        return parseInvoices(parse(raw));
    }

    @Override
    public List<CustomerOrder> getCustomerOrders() {
        String raw = send("GET", "/v1/customer-orders", "per_page=20&sort=" + urlEncode("paid_at:desc"), null, true);
        JsonNode root = parse(raw);
        JsonNode data = root.isArray() ? root : root.path("data");
        List<CustomerOrder> out = new ArrayList<>();
        if (data.isArray()) {
            for (JsonNode order : data) {
                CustomerOrder parsed = parseCustomerOrder(order);
                if (parsed != null) out.add(parsed);
            }
        }
        return out;
    }

    @Override
    public PaymentCallResult createPayment(long invoiceId, String driver, long amount, String callback) {
        Map<String, Object> body = new LinkedHashMap<>();
        Map<String, Object> driverBody = new LinkedHashMap<>();
        driverBody.put("amount", amount);
        body.put("pay_drivers", Map.of(driver, driverBody));
        body.put("callback", callback);
        String raw = send("POST", "/v1/invoices/" + invoiceId + "/payments", null, Json.write(body), false);
        JsonNode root = parseOrNull(raw);
        return new PaymentCallResult(extractRedirectUrl(root), raw);
    }

    private String send(String method, String path, String query, String jsonBody, boolean safeRead) {
        return send(method, path, query, jsonBody, safeRead, Map.of(), CancellationToken.none());
    }

    private String send(String method, String path, String query, String jsonBody, boolean safeRead,
                        CancellationToken cancellation) {
        return send(method, path, query, jsonBody, safeRead, Map.of(), cancellation);
    }

    private String send(String method, String path, String query, String jsonBody, boolean safeRead, Map<String, String> extraHeaders) {
        return send(method, path, query, jsonBody, safeRead, extraHeaders, CancellationToken.none());
    }

    private String send(String method, String path, String query, String jsonBody, boolean safeRead,
                        Map<String, String> extraHeaders, CancellationToken cancellation) {
        CancellationToken token = cancellation == null ? CancellationToken.none() : cancellation;
        if (!AllowList.isAllowed(method, path)) {
            throw new BasalamException(BasalamException.Kind.NOT_ALLOWED, "Endpoint is not allow-listed: " + method + " " + path);
        }
        URI uri = URI.create(config.basalamBaseUrl + path + (query == null || query.isBlank() ? "" : "?" + query));
        int attempts = safeRead ? Math.max(1, config.httpMaxRetries + 1) : 1;
        BasalamException last = null;
        for (int attempt = 0; attempt < attempts; attempt++) {
            if (token.isCancelled() || Thread.currentThread().isInterrupted()) {
                throw cancelledRequest(method, path);
            }
            long remainingBudgetMs = token.remainingMs();
            long attemptTimeoutMs = config.httpRequestTimeoutMs;
            if (remainingBudgetMs != Long.MAX_VALUE) {
                attemptTimeoutMs = Math.min(attemptTimeoutMs, remainingBudgetMs);
            }
            if (attemptTimeoutMs <= 0) {
                throw cancelledRequest(method, path);
            }
            try {
                HttpRequest.Builder rb = HttpRequest.newBuilder(uri)
                        .timeout(Duration.ofMillis(Math.max(1L, attemptTimeoutMs)))
                        .header("Accept", "application/json")
                        .header("User-Agent", "basalam-shopping-agent/1.0");
                if (!config.basalamToken.isBlank()) {
                    if (config.basalamToken.indexOf('\r') >= 0 || config.basalamToken.indexOf('\n') >= 0) {
                        throw new BasalamException(BasalamException.Kind.CONFIG,
                                "Basalam access token contains invalid line-break characters");
                    }
                    rb.header("Authorization", "Bearer " + config.basalamToken);
                }
                for (Map.Entry<String, String> h : extraHeaders.entrySet()) {
                    rb.header(h.getKey(), h.getValue());
                }
                if (jsonBody != null) {
                    rb.header("Content-Type", "application/json");
                    rb.method(method, HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));
                } else {
                    rb.method(method, HttpRequest.BodyPublishers.noBody());
                }
                HttpResponse<String> response = dispatch(rb.build(),
                        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (token.isCancelled() || Thread.currentThread().isInterrupted()) {
                    throw cancelledRequest(method, path);
                }
                int status = response.statusCode();
                if (status >= 200 && status < 300) {
                    return response.body() == null ? "" : response.body();
                }
                BasalamException.Kind kind = status == 401 ? BasalamException.Kind.AUTH
                        : status == 403 ? BasalamException.Kind.FORBIDDEN
                        : BasalamException.Kind.HTTP;
                last = new BasalamException(kind, status, "Basalam HTTP " + status + " for " + method + " " + path);
                boolean retryable = safeRead && (status == 429 || status >= 500);
                if (!retryable) {
                    throw last;
                }
            } catch (HttpTimeoutException e) {
                last = new BasalamException(BasalamException.Kind.TIMEOUT, "Basalam request timed out: " + method + " " + path, e);
            } catch (IOException e) {
                if (Thread.currentThread().isInterrupted()) {
                    throw cancelledRequest(method, path);
                }
                last = new BasalamException(BasalamException.Kind.NETWORK, "Basalam network error: " + method + " " + path, e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw cancelledRequest(method, path);
            }
            if (attempt + 1 < attempts) {
                if (token.isCancelled()) {
                    throw cancelledRequest(method, path);
                }
                if (!sleepBackoff(attempt, token)) {
                    throw cancelledRequest(method, path);
                }
                if (token.isCancelled()) {
                    throw cancelledRequest(method, path);
                }
            }
        }
        if (token.isCancelled() || Thread.currentThread().isInterrupted()) {
            throw cancelledRequest(method, path);
        }
        throw last == null ? new BasalamException(BasalamException.Kind.NETWORK, "Basalam request failed") : last;
    }

    private static BasalamException cancelledRequest(String method, String path) {
        return new BasalamException(BasalamException.Kind.TIMEOUT,
                "Basalam request cancelled or deadline reached: " + method + " " + path);
    }

    private void requireAccessToken(String operation) {
        if (config.basalamToken == null || config.basalamToken.isBlank()) {
            throw new BasalamException(BasalamException.Kind.CONFIG,
                    "Basalam access token is not configured; set BASALAM_ACCESS_TOKEN "
                            + "(legacy BASALAM_TOKEN fallback is also empty) before calling " + operation);
        }
        if (config.basalamToken.indexOf('\r') >= 0 || config.basalamToken.indexOf('\n') >= 0) {
            throw new BasalamException(BasalamException.Kind.CONFIG,
                    "Basalam access token contains invalid line-break characters");
        }
    }

    private static boolean sleepBackoff(int attempt, CancellationToken token) {
        long waitMs = 150L * (1L << Math.min(attempt, 4));
        long budget = token.remainingMs();
        if (budget != Long.MAX_VALUE) {
            waitMs = Math.min(waitMs, budget);
        }
        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(0L, waitMs));
        try {
            while (true) {
                if (token.isCancelled()) {
                    return false;
                }
                long remainingNanos = deadlineNanos - System.nanoTime();
                if (remainingNanos <= 0) {
                    return !token.isCancelled();
                }
                long sleepMs = Math.max(1L, Math.min(50L, TimeUnit.NANOSECONDS.toMillis(remainingNanos)));
                Thread.sleep(sleepMs);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static JsonNode parse(String raw) {
        try {
            JsonNode node = Json.MAPPER.readTree(raw == null || raw.isBlank() ? "{}" : raw);
            if (node == null) {
                throw new BasalamException(BasalamException.Kind.PARSE, "Empty JSON response");
            }
            return node;
        } catch (IOException e) {
            // Do not attach the Jackson exception as a cause: its message can include
            // a snippet of the response body, which may contain sensitive profile data.
            throw new BasalamException(BasalamException.Kind.PARSE, "Invalid JSON response from Basalam");
        }
    }

    private static JsonNode parseStrict(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BasalamException(BasalamException.Kind.PARSE, "Empty JSON response from Basalam");
        }
        try {
            JsonNode node = Json.MAPPER.reader()
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readTree(raw);
            if (node == null || node.isMissingNode()) {
                throw new BasalamException(BasalamException.Kind.PARSE, "Empty JSON response from Basalam");
            }
            return node;
        } catch (IOException e) {
            // Do not attach the Jackson exception as a cause: its message can include
            // a snippet of the response body, which may contain sensitive data.
            throw new BasalamException(BasalamException.Kind.PARSE, "Invalid JSON response from Basalam");
        }
    }

    private static JsonNode parseOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Json.MAPPER.readTree(raw);
        } catch (IOException e) {
            return null;
        }
    }

    private record ParsedSearch(List<Product> products, boolean validEmpty, boolean fallbackOnEmpty) {
        static ParsedSearch products(List<Product> products) {
            return new ParsedSearch(products, false, false);
        }

        static ParsedSearch empty(boolean fallbackOnEmpty) {
            return new ParsedSearch(List.of(), true, fallbackOnEmpty);
        }

        static ParsedSearch unrecognized() {
            return new ParsedSearch(List.of(), false, false);
        }
    }

    private static final class ProductScan {
        final List<Product> products = new ArrayList<>();
        boolean recognizedEmpty;
        boolean invalidContainer;
        boolean invalidProduct;
    }

    private static ParsedSearch parseSearchResponse(JsonNode root) {
        if (root == null || root.isNull()) {
            return ParsedSearch.unrecognized();
        }
        if (root.isArray()) {
            if (root.isEmpty()) {
                return ParsedSearch.empty(true);
            }
            ProductScan scan = new ProductScan();
            scanProducts(root, scan, 1);
            return scan.products.isEmpty() ? ParsedSearch.unrecognized() : ParsedSearch.products(scan.products);
        }
        if (root.isObject()) {
            if (root.isEmpty()) {
                return ParsedSearch.empty(true);
            }
            JsonNode productsNode = root.get("products");
            if (productsNode != null && productsNode.isArray()) {
                if (productsNode.isEmpty()) {
                    // Observed live POST /v1/products/search shape: the product
                    // collection is the top-level "products" array, and an empty
                    // search returns products:[] (usually with meta.count=0).
                    return ParsedSearch.empty(false);
                }
                ProductScan scan = new ProductScan();
                scanProducts(productsNode, scan, 1);
                return scan.products.isEmpty()
                        ? ParsedSearch.unrecognized()
                        : ParsedSearch.products(scan.products);
            }
            ProductScan scan = new ProductScan();
            scanProducts(root, scan, 0);
            if (!scan.products.isEmpty()) {
                return ParsedSearch.products(scan.products);
            }
            if (scan.recognizedEmpty && !scan.invalidContainer && !scan.invalidProduct) {
                return ParsedSearch.empty(true);
            }
        }
        return ParsedSearch.unrecognized();
    }

    private static void scanProducts(JsonNode node, ProductScan scan, int depth) {
        if (node == null || depth > 6 || scan.products.size() >= 200) {
            return;
        }
        if (node.isArray()) {
            if (node.isEmpty()) {
                scan.recognizedEmpty = true;
                return;
            }
            for (JsonNode child : node) {
                if (looksLikeProduct(child, ProductSource.SEARCH)) {
                    Product p = parseProduct(child, ProductSource.SEARCH);
                    if (p != null) {
                        scan.products.add(p);
                    } else {
                        scan.invalidProduct = true;
                    }
                } else {
                    scanProducts(child, scan, depth + 1);
                }
            }
            return;
        }
        if (node.isObject()) {
            if (depth > 0 && looksLikeProduct(node, ProductSource.SEARCH)) {
                Product p = parseProduct(node, ProductSource.SEARCH);
                if (p != null) {
                    scan.products.add(p);
                } else {
                    scan.invalidProduct = true;
                }
                return;
            }
            for (String field : CONTAINER_FIELDS) {
                if (node.has(field)) {
                    JsonNode child = node.get(field);
                    if (child.isArray() || child.isObject()) {
                        if (child.isArray() && child.isEmpty()) {
                            scan.recognizedEmpty = true;
                        }
                        scanProducts(child, scan, depth + 1);
                    } else {
                        scan.invalidContainer = true;
                    }
                }
            }
        }
    }

    /**
     * Parses one bounded {@code GET /v2/products} listing page. The returned {@code fallback}
     * flag is true for both initial fallback and explicit cursor-continuation pages.
     */
    private static ProductSearchPage parseCursorProductPage(JsonNode root) {
        if (root == null || !root.isObject()) {
            throw new BasalamException(BasalamException.Kind.PARSE, "Unrecognized product list response");
        }
        if (!root.has("data")) {
            throw new BasalamException(BasalamException.Kind.PARSE, "Unrecognized product list response");
        }
        JsonNode data = root.get("data");
        if (data == null || !(data.isArray() || data.isNull())) {
            throw new BasalamException(BasalamException.Kind.PARSE, "Unrecognized product list response");
        }
        Integer nextCursor = parseNextCursor(root);
        if (data.isNull() || data.isEmpty()) {
            return new ProductSearchPage(List.of(), nextCursor, true);
        }
        List<Product> out = new ArrayList<>();
        for (JsonNode item : data) {
            if (!looksLikeProduct(item, ProductSource.LIST)) {
                continue;
            }
            Product p = parseProduct(item, ProductSource.LIST);
            if (p != null) {
                out.add(p);
            }
        }
        if (out.isEmpty()) {
            throw new BasalamException(BasalamException.Kind.PARSE, "Unrecognized product list response");
        }
        return new ProductSearchPage(out, nextCursor, true);
    }

    private static Integer parseNextCursor(JsonNode root) {
        JsonNode cursor = root.get("next_cursor");
        if (cursor == null || cursor.isNull()) {
            return null;
        }
        if (!cursor.isIntegralNumber() || !cursor.canConvertToInt()
                || cursor.intValue() <= 0) {
            throw new BasalamException(BasalamException.Kind.PARSE, "Unrecognized product list response");
        }
        return cursor.intValue();
    }

    private static boolean looksLikeProduct(JsonNode node, ProductSource source) {
        if (node == null || !node.isObject()) return false;
        if (!node.hasNonNull("id")) return false;
        if (node.hasNonNull("title")) return true;
        // GET /v2/products and detail responses use "title"; the observed
        // POST /v1/products/search product shape uses "name".
        return source == ProductSource.SEARCH && node.hasNonNull("name");
    }

    private enum ProductSource {
        SEARCH, LIST, DETAIL
    }

    private static Product parseProduct(JsonNode node, ProductSource source) {
        if (node == null || !node.isObject()) {
            return null;
        }
        long id = longField(node, "id", 0);
        if (id <= 0) {
            return null;
        }
        String title = text(node, "title");
        if (title.isBlank()) {
            title = text(node, "name");
        }
        JsonNode vendor = node.path("vendor");
        JsonNode category = node.path("category");
        JsonNode shippingData = node.path("shipping_data");
        JsonNode variantsNode = node.path("variants");
        List<ProductVariant> variants = parseVariants(variantsNode);
        Integer variantStock = null;
        if (variantsNode.isArray() && !variantsNode.isEmpty()) {
            long sum = 0;
            boolean complete = true;
            for (JsonNode v : variantsNode) {
                Integer stock = v.isObject() ? intFieldOrNull(v, "stock") : null;
                if (stock == null) {
                    complete = false;
                    break;
                }
                sum += stock;
            }
            if (complete) {
                variantStock = (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, sum));
            }
        }
        // Detail-only availability fields are not present in list/entity schemas.
        // is_saleable is documented only on ReadProductResponse, so list/search records
        // keep it unknown (null) even if an undocumented payload happens to include it.
        boolean listSource = source == ProductSource.LIST;
        boolean detailSource = source == ProductSource.DETAIL;
        List<ProductAttribute> attributes = detailSource ? parseAttributes(node.path("attributes")) : null;
        List<ProductAttributeGroup> attributeGroups = detailSource ? parseAttributeGroups(node.path("attribute_groups")) : null;
        Boolean saleable = detailSource ? boolField(node, "is_saleable") : null;
        Long primaryPrice = firstLong(node, "primary_price", "primaryPrice");
        String summary = trim(textOrNull(node, "summary"), 500);
        String description = trim(textOrNull(node, "description"), 2000);
        String vendorName = firstTextOrNull(vendor, "title", "name");
        String categoryTitle = textOrNull(category, "title");
        if (categoryTitle == null) {
            categoryTitle = textOrNull(node, "categoryTitle");
        }
        Integer inventory = firstIntOrNull(node, "inventory", "stock");
        Boolean canAddToCart = firstBool(node, "can_add_to_cart", "canAddToCart");
        Boolean showable = listSource ? null : firstBool(node, "is_showable", "IsShowable");
        Boolean available = listSource ? null : firstBool(node, "is_available", "IsAvailable");
        Boolean published = detailSource ? null : boolField(node, "published");
        return Product.builder()
                .id(id)
                .title(title)
                .price(longFieldOrNull(node, "price"))
                .primaryPrice(primaryPrice)
                .discount(discountField(node))
                .rating(ratingValue(node))
                .reviewCount(reviewCountValue(node))
                .inventory(inventory)
                .variantStock(variantStock)
                .canAddToCart(canAddToCart)
                .saleable(saleable)
                .showable(showable)
                .available(available)
                .published(published)
                .hasVariation(detailSource ? null : firstBool(node, "has_variation", "hasVariation"))
                .hasSelectableVariation(listSource ? null : firstBool(node, "has_selectable_variation", "hasSelectableVariation"))
                .imageUrl(photoUrl(node))
                .productUrl(ProductUrl.validateOrNull(textOrNull(node, "url")))
                .vendorName(vendorName)
                .vendorId(longFieldOrNull(vendor, "id"))
                .categoryTitle(categoryTitle)
                .preparationDays(firstIntOrNull(node, "preparation_day", "preparationDays"))
                .freeShipping(firstBool(node, "is_free_shipping", "isFreeShipping"))
                .shippingIllegalIran(shippingData.isObject() ? boolField(shippingData, "illegal_for_iran") : null)
                .shippingIllegalSameCity(shippingData.isObject() ? boolField(shippingData, "illegal_for_same_city") : null)
                .summary(summary)
                .description(description)
                .variants(variants)
                .attributes(attributes)
                .attributeGroups(attributeGroups)
                .variantsDetailConfirmed(detailSource && variants != null)
                .attributesDetailConfirmed(detailSource && attributes != null)
                .attributeGroupsDetailConfirmed(detailSource && attributeGroups != null)
                .summaryDetailConfirmed(detailSource && summary != null)
                .descriptionDetailConfirmed(detailSource && description != null)
                .inventoryDetailConfirmed(detailSource && inventory != null)
                .variantStockDetailConfirmed(detailSource && variantStock != null)
                .canAddToCartDetailConfirmed(detailSource && canAddToCart != null)
                .showableDetailConfirmed(detailSource && showable != null)
                .availableDetailConfirmed(detailSource && available != null)
                .publishedDetailConfirmed(detailSource && published != null)
                .detailLoaded(detailSource)
                .build();
    }

    private static Double ratingValue(JsonNode node) {
        JsonNode rating = node.path("rating");
        if (rating.isObject()) {
            JsonNode average = rating.path("average");
            if (average.isNumber()) return average.asDouble();
            if (average.isTextual()) {
                try {
                    return Double.parseDouble(average.asText());
                } catch (NumberFormatException ignored) {
                    return null;
                }
            }
            return null;
        }
        return doubleField(node, "rating");
    }

    private static Integer reviewCountValue(JsonNode node) {
        Integer reviewCount = intFieldOrNull(node, "review_count");
        if (reviewCount != null) return reviewCount;
        JsonNode rating = node.path("rating");
        return rating.isObject() ? intFieldOrNull(rating, "count") : null;
    }

    /**
     * Parses documented flat attributes (core_a74ad8_NewAttributeResponse). Only detail
     * responses carry this field; incomplete entries are skipped rather than invented.
     */
    private static List<ProductAttribute> parseAttributes(JsonNode attributesNode) {
        if (attributesNode == null || !attributesNode.isArray()) {
            return null;
        }
        List<ProductAttribute> out = new ArrayList<>();
        for (JsonNode a : attributesNode) {
            if (!a.isObject()) {
                continue;
            }
            String key = trim(textOrNull(a, "key"), 120);
            String value = trim(textOrNull(a, "value"), 300);
            if (key == null || value == null) {
                continue;
            }
            out.add(new ProductAttribute(key, value));
        }
        return out;
    }

    /**
     * Parses documented attribute groups (core_a74ad8_AttributeGroupResponse /
     * core_a74ad8_AttributeResponse). A group attribute's value is its documented
     * {@code value}, or the titles/values of documented {@code selected_values} when
     * {@code value} is absent. Within selected values a non-blank title is preferred,
     * otherwise the raw {@code value} is used. Missing values are not guessed. The documented
     * nullable {@code unit} is preserved and bounded without normalization.
     */
    private static List<ProductAttributeGroup> parseAttributeGroups(JsonNode groupsNode) {
        if (groupsNode == null || !groupsNode.isArray()) {
            return null;
        }
        List<ProductAttributeGroup> out = new ArrayList<>();
        for (JsonNode group : groupsNode) {
            if (!group.isObject()) {
                continue;
            }
            String title = trim(textOrNull(group, "title"), 120);
            JsonNode attrsNode = group.path("attributes");
            if (title == null || !attrsNode.isArray()) {
                continue;
            }
            List<ProductAttribute> attrs = new ArrayList<>();
            for (JsonNode a : attrsNode) {
                if (!a.isObject()) {
                    continue;
                }
                String key = trim(textOrNull(a, "title"), 120);
                String value = attributeValue(a);
                String unit = trim(textOrNull(a, "unit"), 120);
                if (key == null || value == null) {
                    continue;
                }
                attrs.add(new ProductAttribute(key, value, unit));
            }
            out.add(new ProductAttributeGroup(title, attrs));
        }
        return out;
    }

    private static String attributeValue(JsonNode attributeNode) {
        // Documented direct value takes precedence over selected_values.
        String direct = trim(textOrNull(attributeNode, "value"), 300);
        if (direct != null) {
            return direct;
        }
        JsonNode selected = attributeNode.path("selected_values");
        if (!selected.isArray()) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        for (JsonNode value : selected) {
            if (!value.isObject()) {
                continue;
            }
            String title = trim(textOrNull(value, "title"), 120);
            String raw = trim(textOrNull(value, "value"), 120);
            String chosen = title != null ? title : raw;
            if (chosen != null) {
                parts.add(chosen);
            }
        }
        return parts.isEmpty() ? null : trim(String.join("، ", parts), 300);
    }

    private static List<ProductVariant> parseVariants(JsonNode variantsNode) {
        if (variantsNode == null || !variantsNode.isArray()) {
            return null;
        }
        List<ProductVariant> out = new ArrayList<>();
        for (JsonNode v : variantsNode) {
            if (!v.isObject()) {
                continue;
            }
            out.add(new ProductVariant(
                    longFieldOrNull(v, "id"),
                    intFieldOrNull(v, "stock"),
                    longFieldOrNull(v, "price"),
                    longFieldOrNull(v, "primary_price"),
                    textOrNull(v, "sku"),
                    discountField(v),
                    parseVariantProperties(v.path("properties"))
            ));
        }
        return out;
    }

    private static List<ProductVariant.PropertyValue> parseVariantProperties(JsonNode propertiesNode) {
        if (propertiesNode == null || !propertiesNode.isArray()) {
            return null;
        }
        List<ProductVariant.PropertyValue> out = new ArrayList<>();
        for (JsonNode pairNode : propertiesNode) {
            if (!pairNode.isObject()) {
                continue;
            }
            JsonNode propertyNode = pairNode.path("property");
            JsonNode valueNode = pairNode.path("value");
            ProductVariant.Property property = null;
            if (propertyNode.isObject()) {
                property = new ProductVariant.Property(
                        longFieldOrNull(propertyNode, "id"),
                        textOrNull(propertyNode, "title")
                );
            }
            ProductVariant.Value value = null;
            if (valueNode.isObject()) {
                value = new ProductVariant.Value(
                        longFieldOrNull(valueNode, "id"),
                        textOrNull(valueNode, "title"),
                        textOrNull(valueNode, "value")
                );
            }
            out.add(new ProductVariant.PropertyValue(property, value));
        }
        return out;
    }

    private static JsonNode discountField(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        JsonNode discount = node.get("discount");
        // The documented Discount schema is an untyped object or null.
        return discount != null && discount.isObject() ? discount.deepCopy() : null;
    }

    private static Product copyWithId(Product p, long id) {
        return Product.builder()
                .id(id).title(p.title()).price(p.price()).primaryPrice(p.primaryPrice())
                .discount(p.discount()).rating(p.rating()).reviewCount(p.reviewCount())
                .inventory(p.inventory()).variantStock(p.variantStock())
                .canAddToCart(p.canAddToCart()).saleable(p.saleable())
                .showable(p.showable()).available(p.available()).published(p.published())
                .hasVariation(p.hasVariation()).hasSelectableVariation(p.hasSelectableVariation())
                .imageUrl(p.imageUrl()).productUrl(p.productUrl()).vendorName(p.vendorName())
                .vendorId(p.vendorId()).categoryTitle(p.categoryTitle())
                .preparationDays(p.preparationDays()).freeShipping(p.freeShipping())
                .shippingIllegalIran(p.shippingIllegalIran())
                .shippingIllegalSameCity(p.shippingIllegalSameCity()).summary(p.summary())
                .description(p.description()).variants(p.variants())
                .attributes(p.attributes()).attributeGroups(p.attributeGroups())
                .variantsDetailConfirmed(p.variantsDetailConfirmed())
                .attributesDetailConfirmed(p.attributesDetailConfirmed())
                .attributeGroupsDetailConfirmed(p.attributeGroupsDetailConfirmed())
                .summaryDetailConfirmed(p.summaryDetailConfirmed())
                .descriptionDetailConfirmed(p.descriptionDetailConfirmed())
                .inventoryDetailConfirmed(p.inventoryDetailConfirmed())
                .variantStockDetailConfirmed(p.variantStockDetailConfirmed())
                .canAddToCartDetailConfirmed(p.canAddToCartDetailConfirmed())
                .showableDetailConfirmed(p.showableDetailConfirmed())
                .availableDetailConfirmed(p.availableDetailConfirmed())
                .publishedDetailConfirmed(p.publishedDetailConfirmed())
                .detailLoaded(p.detailLoaded()).build();
    }

    private static String photoUrl(JsonNode node) {
        JsonNode photo = node.path("photo");
        String fromPhoto = photoUrlFromNode(photo);
        if (fromPhoto != null) return fromPhoto;
        JsonNode photos = node.path("photos");
        if (photos.isArray()) {
            for (JsonNode p : photos) {
                String u = photoUrlFromNode(p);
                if (u != null) return u;
            }
        }
        return null;
    }

    private static String photoUrlFromNode(JsonNode photo) {
        if (photo == null || photo.isMissingNode() || photo.isNull()) return null;
        if (photo.isTextual()) return photo.asText();
        if (photo.isObject()) {
            for (String key : List.of("md", "MEDIUM", "lg", "sm", "SMALL", "original", "xs", "url")) {
                if (photo.hasNonNull(key) && photo.get(key).isTextual()) {
                    return photo.get(key).asText();
                }
            }
        }
        return null;
    }

    private static Category parseCategory(JsonNode node) {
        if (node == null || !node.isObject()) return null;
        long id = longField(node, "id", 0);
        if (id <= 0) return null;
        List<Category> children = new ArrayList<>();
        JsonNode ch = node.path("children");
        if (ch.isArray()) {
            for (JsonNode c : ch) {
                Category parsed = parseCategory(c);
                if (parsed != null) children.add(parsed);
            }
        }
        return new Category(id, text(node, "title"), children);
    }

    private static List<Invoice> parseInvoices(JsonNode root) {
        List<Invoice> out = new ArrayList<>();
        if (root == null || root.isNull()) {
            return out;
        }
        if (root.isArray()) {
            for (JsonNode n : root) addInvoiceNode(n, out);
            return out;
        }
        if (root.isObject()) {
            if (looksLikeInvoice(root)) {
                addInvoiceNode(root, out);
                return out;
            }
            boolean foundArray = false;
            for (String field : List.of("data", "invoices", "unpaid_invoices", "payable_invoices", "results", "items", "records", "list")) {
                if (root.has(field)) {
                    JsonNode arr = root.get(field);
                    if (arr.isArray()) {
                        foundArray = true;
                        for (JsonNode n : arr) addInvoiceNode(n, out);
                    } else if (arr.isObject() && !arr.isEmpty()) {
                        // Some undocumented responses nest the list one level deeper.
                        List<Invoice> nested = parseInvoices(arr);
                        if (!nested.isEmpty()) {
                            foundArray = true;
                            out.addAll(nested);
                        }
                    }
                }
            }
            if (foundArray) return out;
            if (root.isEmpty()) {
                throw new BasalamException(BasalamException.Kind.PARSE, "Invoice response is an empty object; shape not confirmed by Phase 0");
            }
            throw new BasalamException(BasalamException.Kind.PARSE, "Unrecognized invoice response shape");
        }
        throw new BasalamException(BasalamException.Kind.PARSE, "Unrecognized invoice response");
    }

    private static void addInvoiceNode(JsonNode n, List<Invoice> out) {
        if (n == null) return;
        JsonNode candidate = n;
        if (n.isObject() && !looksLikeInvoice(n)) {
            for (String wrapper : List.of("invoice", "data")) {
                if (n.has(wrapper) && n.get(wrapper).isObject()) {
                    candidate = n.get(wrapper);
                    break;
                }
            }
        }
        Invoice inv = parseInvoice(candidate);
        if (inv != null) out.add(inv);
    }

    private static boolean looksLikeInvoice(JsonNode node) {
        if (node == null || !node.isObject()) return false;
        boolean hasId = node.hasNonNull("id") || node.hasNonNull("invoice_id") || node.hasNonNull("invoiceId");
        boolean hasMoney = node.hasNonNull("amount") || node.hasNonNull("payable_amount") || node.hasNonNull("final_amount")
                || node.hasNonNull("total_amount") || node.hasNonNull("total") || node.hasNonNull("price");
        boolean hasItems = node.has("items") || node.has("products") || node.has("invoice_items")
                || node.has("basket_items") || node.has("lines") || node.has("order_items");
        return hasId && (hasMoney || hasItems);
    }

    private static Invoice parseInvoice(JsonNode node) {
        if (node == null || !node.isObject()) return null;
        long id = longField(node, "id", longField(node, "invoice_id", longField(node, "invoiceId", 0)));
        if (id <= 0) return null;
        Long amount = firstLong(node, "amount", "payable_amount", "final_amount", "total_amount", "total", "price");
        List<InvoiceItem> items = new ArrayList<>();
        for (String field : List.of("items", "products", "invoice_items", "basket_items", "lines", "order_items")) {
            JsonNode arr = node.path(field);
            if (arr.isArray()) {
                for (JsonNode it : arr) {
                    InvoiceItem item = parseInvoiceItem(it);
                    if (item != null) items.add(item);
                }
                if (!items.isEmpty()) break;
            }
        }
        String recipient = findRecipientAddress(node);
        Long shippingCost = firstLong(node, "shipping_cost", "shippingCost", "delivery_cost");
        String status = invoiceStatus(node);
        return new Invoice(id, amount, items, recipient, shippingCost, status);
    }

    private static InvoiceItem parseInvoiceItem(JsonNode node) {
        if (node == null || !node.isObject()) return null;
        JsonNode product = node.path("product");
        Long productId = longFieldOrNull(node, "product_id");
        if (productId == null) productId = longFieldOrNull(product, "id");
        if (productId == null) productId = longFieldOrNull(node, "id");
        String title = text(node, "title");
        if (title.isBlank()) title = text(node, "name");
        if (title.isBlank()) title = text(product, "title");
        if (title.isBlank()) title = text(product, "name");
        Long price = firstLong(node, "price", "unit_price", "amount");
        Integer quantity = intFieldOrNull(node, "quantity");
        if (productId == null && title.isBlank()) return null;
        return new InvoiceItem(productId, title, quantity, price);
    }

    private static String findRecipientAddress(JsonNode node) {
        for (String key : List.of("postal_address", "address")) {
            if (node.hasNonNull(key) && node.get(key).isTextual()) return node.get(key).asText();
        }
        for (String path : List.of("recipient", "customer.recipient")) {
            JsonNode r = node.path(path);
            if (r.isObject()) {
                String addr = text(r, "postal_address");
                if (!addr.isBlank()) return addr;
                addr = text(r, "address");
                if (!addr.isBlank()) return addr;
            }
        }
        return null;
    }

    private static String invoiceStatus(JsonNode node) {
        JsonNode status = node.path("status");
        if (status.isTextual()) return status.asText();
        if (status.isObject()) {
            String t = text(status, "title");
            if (!t.isBlank()) return t;
            t = text(status, "name");
            if (!t.isBlank()) return t;
        }
        String state = text(node, "state");
        return state.isBlank() ? null : state;
    }

    private static CustomerOrder parseCustomerOrder(JsonNode node) {
        if (node == null || !node.isObject()) return null;
        long id = longField(node, "id", 0);
        if (id <= 0) return null;
        Long amount = firstLong(node, "amount", "total_amount", "total");
        String paidAt = textOrNull(node, "paid_at");
        List<Long> productIds = new ArrayList<>();
        JsonNode parcels = node.path("parcels");
        if (parcels.isArray()) {
            for (JsonNode parcel : parcels) {
                JsonNode items = parcel.path("items");
                if (items.isArray()) {
                    for (JsonNode item : items) {
                        Long pid = longFieldOrNull(item, "product_id");
                        if (pid == null) pid = longFieldOrNull(item.path("product"), "id");
                        if (pid != null) productIds.add(pid);
                    }
                }
            }
        }
        JsonNode items = node.path("items");
        if (items.isArray()) {
            for (JsonNode item : items) {
                Long pid = longFieldOrNull(item, "product_id");
                if (pid == null) pid = longFieldOrNull(item.path("product"), "id");
                if (pid != null) productIds.add(pid);
            }
        }
        return new CustomerOrder(id, amount, paidAt, productIds);
    }

    private static Long findFirstNumber(JsonNode node) {
        if (node == null) return null;
        if (node.isNumber()) return node.asLong();
        if (node.isArray()) {
            for (JsonNode child : node) {
                Long n = findFirstNumber(child);
                if (n != null) return n;
            }
        }
        if (node.isObject()) {
            for (String key : List.of("balance", "amount", "cash", "value")) {
                if (node.has(key)) {
                    Long n = findFirstNumber(node.get(key));
                    if (n != null) return n;
                }
            }
            for (JsonNode child : node) {
                Long n = findFirstNumber(child);
                if (n != null) return n;
            }
        }
        return null;
    }

    private static String extractRedirectUrl(JsonNode node) {
        if (node == null || node.isNull()) return null;
        if (node.isObject()) {
            for (String key : List.of("redirect_url", "redirectUrl", "pay_url", "payment_url", "paymentUrl", "url", "link")) {
                JsonNode v = node.path(key);
                if (v.isTextual() && isHttpUrl(v.asText())) return v.asText();
            }
            for (JsonNode child : node) {
                String url = extractRedirectUrl(child);
                if (url != null) return url;
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                String url = extractRedirectUrl(child);
                if (url != null) return url;
            }
        }
        return null;
    }

    private static boolean isHttpUrl(String value) {
        return value != null && (value.startsWith("http://") || value.startsWith("https://"));
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String text(JsonNode node, String field) {
        if (node == null || !node.isObject()) return "";
        JsonNode v = node.path(field);
        return v.isTextual() ? v.asText() : "";
    }

    private static String textOrNull(JsonNode node, String field) {
        if (node == null || !node.isObject()) return null;
        JsonNode v = node.path(field);
        return v.isTextual() && !v.asText().isBlank() ? v.asText() : null;
    }

    private static long longField(JsonNode node, String field, long fallback) {
        Long v = longFieldOrNull(node, field);
        return v == null ? fallback : v;
    }

    private static Long longFieldOrNull(JsonNode node, String field) {
        if (node == null || !node.isObject()) return null;
        JsonNode v = node.path(field);
        if (v.isNumber()) return v.asLong();
        if (v.isTextual() && v.asText().matches("-?\\d+")) {
            try {
                return Long.parseLong(v.asText());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static Long firstLong(JsonNode node, String... fields) {
        for (String field : fields) {
            Long v = longFieldOrNull(node, field);
            if (v != null) return v;
        }
        return null;
    }

    private static Integer firstIntOrNull(JsonNode node, String... fields) {
        for (String field : fields) {
            Integer v = intFieldOrNull(node, field);
            if (v != null) return v;
        }
        return null;
    }

    private static Boolean firstBool(JsonNode node, String... fields) {
        for (String field : fields) {
            Boolean v = boolField(node, field);
            if (v != null) return v;
        }
        return null;
    }

    private static String firstTextOrNull(JsonNode node, String... fields) {
        for (String field : fields) {
            String v = textOrNull(node, field);
            if (v != null) return v;
        }
        return null;
    }

    private static int intField(JsonNode node, String field, int fallback) {
        Integer v = intFieldOrNull(node, field);
        return v == null ? fallback : v;
    }

    private static Integer intFieldOrNull(JsonNode node, String field) {
        Long v = longFieldOrNull(node, field);
        if (v == null) return null;
        if (v > Integer.MAX_VALUE) return Integer.MAX_VALUE;
        if (v < Integer.MIN_VALUE) return Integer.MIN_VALUE;
        return v.intValue();
    }

    private static Double doubleField(JsonNode node, String field) {
        if (node == null || !node.isObject()) return null;
        JsonNode v = node.path(field);
        if (v.isNumber()) return v.asDouble();
        if (v.isTextual()) {
            try {
                return Double.parseDouble(v.asText());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static Boolean boolField(JsonNode node, String field) {
        if (node == null || !node.isObject()) return null;
        JsonNode v = node.path(field);
        if (v.isBoolean()) return v.asBoolean();
        if (v.isTextual()) {
            if (v.asText().equalsIgnoreCase("true")) return true;
            if (v.asText().equalsIgnoreCase("false")) return false;
        }
        return null;
    }

    private static String trim(String value, int max) {
        if (value == null) return null;
        String v = value.strip();
        return v.length() <= max ? v : v.substring(0, max);
    }
}
