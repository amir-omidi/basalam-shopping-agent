# Frontend–Backend Integration Master Plan

> **Status:** Historical audit / original specification. No purchasing code is implemented; Phase 1 search integration status is noted below.
> **Scope:** Connects the existing React frontend in `frontend/` to the existing Java 17 backend in `src/main/`.
> **Rule:** Items marked **NOT CURRENTLY IMPLEMENTED** are proposals only. Items marked **UNKNOWN — Requires further investigation** are not established by the current source code.
>
> **Implementation update (2026-12-30):** Phase 1 integration has now been implemented; see `reports/FRONTEND_BACKEND_INTEGRATION_REPORT.md`. Deltas from the historical audit below: real mode is the default; mock is explicit dev-only (`VITE_AGENT_MODE=mock` in dev) and is excluded from the production bundle; the real adapter calls `POST /api/request {text}` and polls `GET /api/state?sessionId=...`; backend `progress` strings are mapped to client-observed timeline events; recommendation/price/URL mapping is implemented; `awaitingUser` currently returns an explicit Persian error (reply UI remains unimplemented); no backend files or purchase endpoints were changed. The audit sections below are retained as historical context.

---

## 1. Executive Summary

### What exists today

| Area | Finding |
|---|---|
| Backend runtime | Plain Java 17 Maven application using Jackson and the JDK built-in `com.sun.net.httpserver.HttpServer`. No Spring, Hibernate, database, or agent framework. |
| Backend local HTTP server | **Exists.** Bound only to `127.0.0.1:${PORT}` (default `8080`). Serves both a legacy embedded web UI and a local JSON API. |
| Backend route count | **9 total HTTP routes:** 2 static UI routes (`GET /`, `GET /index.html`) + **7 `/api/*` routes** (`GET /api/state`, `POST /api/request`, `POST /api/reply`, `POST /api/select`, `POST /api/refresh-checkout`, `POST /api/confirm`, `POST /api/verify`). |
| Backend API style | **Asynchronous, session-based.** `POST /api/request` with `{ "text": "..." }` creates a session and immediately returns `{ "sessionId", "state" }`. The client polls `GET /api/state?sessionId=...` for progress and final recommendations. |
| Backend execution | `ShoppingAgent` runs an LLM tool loop (`search_products`, `list_categories`, `get_product_details`, `get_shipping_info`, `ask_user`, `recommend`) with code-enforced filtering, budgets, limits, and detail-confirmed saleability. Recommendations are returned through `view()` as `recommendations`. |
| Backend progress/events | `session.progress` is a list of Persian **strings** capped at 100 entries. There is **no structured event model, no event IDs/timestamps/statuses, and no SSE/WebSocket streaming**. |
| Frontend stack | React 19 + Vite 8 + TypeScript + Tailwind CSS 4. Single-page Persian RTL UI. |
| Frontend modes | Default is **mock** (`VITE_AGENT_MODE` unset or not `real`). Real mode currently targets a **different, non-existent contract**: `POST {VITE_API_BASE_URL}/shopping-requests` with `{ "query": "..." }` expecting `{ "products": [...], "events": [...] }`. |
| Frontend purchase | Per-product “خرید این محصول” button exists, but `PURCHASE_AVAILABLE = false` and `purchaseProduct()` is an isolated placeholder returning a Persian “coming soon” message. No purchase API is called. |

### Main integration gaps

1. **Endpoint and request-field mismatch:** frontend real mode calls `POST /api/shopping-requests` with `{query}`; backend has no such route and expects `POST /api/request` with `{text}`.
2. **Synchronous batch vs asynchronous session model:** frontend expects one response containing products and events; backend returns a `sessionId` immediately and requires polling `GET /api/state`.
3. **No structured events:** frontend expects `AgentEvent[]` with `id`, `type`, `message`, ISO `timestamp`, and `running/completed/failed` status; backend exposes only Persian progress strings.
4. **Product DTO mismatch:** backend recommendation fields (`title`, `priceRaw`, `priceDisplay`, `summary`, `vendor`, `productUrl`, `reason`, availability evidence, etc.) differ from frontend `RecommendedProduct` fields (`name`, `price`, `priceLabel`, `description`, `sellerName`, `productUrl`).
5. **Price-unit mismatch:** backend prices are raw Iranian rial integers and `priceDisplay` is labeled in ریال; frontend numeric `price` without `priceLabel` is documented and formatted as Toman.
6. **Clarification gap:** backend can pause with `awaitingUser=true` and expects `POST /api/reply`; frontend has no clarification/reply UI.
7. **Browser transport/CORS gap:** backend sends no CORS headers and handles no `OPTIONS`; `frontend/.env.example` suggests an absolute `http://localhost:8080/api` URL, which would be cross-origin from the Vite dev server. The Vite `/api` proxy to `http://127.0.0.1:8080` avoids this in local development.
8. **Purchase boundary:** backend internally contains checkout/payment endpoints and payment guards, but integration must not wire the frontend purchase button to them in this milestone.

### Recommended approach

**Phase 1 recommendation: implement a real-mode frontend adapter over the existing backend async API, using the Vite same-origin `/api` proxy.** No backend endpoint or purchase changes are required for the first integration:

1. `POST /api/request` with `{text: query}`.
2. Poll `GET /api/state?sessionId=...` until terminal state.
3. Synthesize `AgentEvent` objects from new `progress` strings for the existing timeline UI.
4. Map backend `recommendations` to frontend `RecommendedProduct` (using `priceDisplay` as `priceLabel`, never raw IRR as Toman).
5. Surface backend errors and handle `awaitingUser` explicitly (Phase 1 can report it as an unsupported clarification state; Phase 2 adds reply UI using existing `POST /api/reply`).

A structured-event extension and an optional `POST /api/shopping-requests` facade are documented below as **NOT CURRENTLY IMPLEMENTED** proposals, not prerequisites for Phase 1.

**Purchase remains disabled and out of scope for the integration phases.** No real payment setting should be enabled and no purchase endpoint should be connected until a separately approved purchasing milestone.

---

## 2. Scope, Method, and Status Legend

### Scope of this audit

- Source inspection of the Java backend (`src/main/java/com/basalam/**`, `src/main/resources/web/index.html`, `pom.xml`, configuration loading).
- Source inspection of the React frontend (`frontend/src/**`, `frontend/vite.config.ts`, `frontend/.env.example`, `frontend/package.json`, `frontend/README.md`).
- No production Java, TypeScript/React, config, dependency, test, or existing report files were modified.
- No new report other than this file was created. No commit was made.

### Status labels used in this document

| Label | Meaning |
|---|---|
| **CURRENTLY IMPLEMENTED** | Verified in current source code. |
| **NOT CURRENTLY IMPLEMENTED** | Proposed for future work; absent from current source code. |
| **UNKNOWN — Requires further investigation** | Cannot be concluded from source code alone; requires product decision, deployment information, or live verification. |

---

## 3. Backend Architecture

### 3.1 Technology and runtime

| Item | Current implementation |
|---|---|
| Language/runtime | Java 17 (`maven.compiler.release=17`) |
| Build | Maven (`pom.xml`) |
| Dependencies | `jackson-databind` 2.18.2; JUnit Jupiter 5.11.4 for tests only |
| HTTP server | JDK `com.sun.net.httpserver.HttpServer` |
| HTTP client (Basalam) | JDK `java.net.http.HttpClient` |
| HTTP client (LLM) | JDK `java.net.http.HttpClient` |
| Persistence | None (in-memory sessions and caches; local payment-attempt log file only) |
| Embedded UI | Single HTML file `src/main/resources/web/index.html` served at `/` and `/index.html` |

### 3.2 Component map

| Component | Path | Responsibility |
|---|---|---|
| Entry point | `src/main/java/com/basalam/Main.java` | Loads config, wires API/LLM/checkout/payment/agent/web server, supports CLI modes `probe`, `connectivity`, `auth-check`, `--help`. |
| Configuration | `config/AppConfig.java`, `config/DotEnv.java`, `config/PriceUnit.java` | Reads environment variables with `.env` fallback; real environment wins. Secrets are redacted in `toString()`. |
| Web server | `web/WebServer.java` | Loopback-only HTTP server, route dispatch, JSON body parsing, session map, request limits, security headers. |
| Agent state machine | `agent/AgentState.java`, `agent/AgentSession.java` | Valid state transitions, per-session history, progress, candidates, detailed products, recommendations, checkout/payment fields. |
| Agent orchestration | `agent/ShoppingAgent.java` | Request handling, clarification, search loop, tool execution, code filters, recommendation validation, selection/checkout/payment orchestration, `view()` JSON projection. |
| Tool contract | `agent/AgentToolCatalog.java`, `agent/AgentToolArguments.java`, `agent/AgentToolExecutor.java` | Allow-listed tool schemas, strict Java argument validation, bounded executor for read tools. |
| Session caches/deadline | `agent/SessionReadCache.java`, `agent/Deadline.java` | Per-session read caching with in-flight sharing; soft/hard deadline excluding user-wait time. |
| LLM layer | `llm/LlmClient.java`, `LlmProviders.java`, `OpenAiCompatibleLlmClient.java`, `FreeModelLlmClient.java`, `LlmRequest.java`, `LlmResponse.java`, `LlmMessage.java`, `LlmTool.java`, `LlmToolCall.java`, `LlmUsage.java` | Provider-independent chat/tool-calling interface; OpenAI-compatible HTTP client; FreeModel defaults. |
| Basalam API layer | `basalam/BasalamApi.java`, `HttpBasalamApi.java`, `AllowList.java`, `ProductUrl.java`, `ProductSearchPage.java`, `BasalamException.java` | Allow-listed Basalam HTTP calls, defensive parsing, URL validation, retries for safe reads. |
| Models | `model/Product.java`, `ProductVariant.java`, `ProductAttribute.java`, `ProductAttributeGroup.java`, `Category.java`, `ShippingInfo.java`, `Invoice.java`, `InvoiceItem.java`, `CustomerOrder.java`, `WalletBalance.java`, `UserProfile.java`, `PaymentCallResult.java` | Trimmed data records with nullable/evidence fields. |
| Checkout/payment | `checkout/CheckoutGateway.java`, `MockCheckoutGateway.java`, `ManualCheckoutGateway.java`, `PaymentService.java`, `PaymentAttemptLog.java`, `CheckoutStart.java`, `PaymentResult.java` | Simulated or manual-checkout gateway, confirmation binding, payment guards, append-only attempt log. |
| Utilities | `util/Json.java`, `ErrorSanitizer.java`, `BudgetParser.java`, `CancellationToken.java`, etc. | Jackson mapper, allowlisted sanitized errors, Persian/English budget parsing, cancellation. |
| Legacy UI | `src/main/resources/web/index.html` | Self-contained Persian RTL page that already uses the same `/api/*` endpoints via polling. |

### 3.3 Runtime topology

```
Browser (legacy UI at http://127.0.0.1:8080/ or React app at :5173 with /api proxy)
        │ HTTP/JSON
        ▼
WebServer (JDK HttpServer, bound 127.0.0.1:${PORT:-8080})
  ├─ GET /, GET /index.html → embedded legacy HTML
  ├─ GET /api/state → ShoppingAgent.view(session)
  └─ POST /api/* → session operations, async executor tasks
        │
        ▼
ShoppingAgent (in-memory sessions, state machine, LLM tool loop)
  ├─ LlmClient → FreeModel / OpenAI-compatible endpoint
  ├─ BasalamApi → https://openapi.basalam.com (allow-listed endpoints)
  └─ CheckoutGateway / PaymentService (mock or manual; real payment fail-closed)
```

- The web server creates one `HttpServer` context `/` and dispatches manually.
- Requests are handled by a cached thread pool; session operations are guarded by per-session `busy` / `OperationClaim`.
- Sessions are stored in an in-memory `ConcurrentHashMap<String, AgentSession>`; server restart loses all sessions.
- The session map is bounded opportunistically: when size exceeds 50, idle sessions older than 30 minutes are removed down toward 30.
- The server binds to loopback only and has no user authentication; it relies on local-machine trust.

### 3.4 Key configuration defaults

| Variable | Default / behavior |
|---|---|
| `PORT` | `8080` |
| `CHECKOUT_MODE` | `manual` (`mock` enables simulated checkout and mock banner in legacy UI) |
| `ENABLE_REAL_PAYMENT` | `false` (fail-closed) |
| `MAX_PAYMENT_AMOUNT` | `0` (real payment not ready until positive) |
| `BASALAM_BASE_URL` | `https://openapi.basalam.com` |
| `BASALAM_ACCESS_TOKEN` | Canonical token; `BASALAM_TOKEN` is legacy fallback only when canonical is blank |
| `BASALAM_REFRESH_TOKEN` | Loaded but unused (no refresh endpoint documented/implemented) |
| `BASALAM_PRICE_UNIT` | Code default `RIAL`; `UNKNOWN` is upgraded to `RIAL` |
| `LLM_PROVIDER` | `freemodel`; supported values: `freemodel`, `openai-compatible` |
| `FREEMODEL_BASE_URL` | `https://freemodel.in/v1` |
| `FREEMODEL_MODEL` | `glm-5.3-flash` |
| `FREEMODEL_API_KEY` | Empty by default; required for LLM calls |
| `LLM_BASE_URL` / `LLM_API_KEY` / `LLM_MODEL` | Used when `LLM_PROVIDER=openai-compatible` |
| `MAX_LLM_ROUNDS` | `6` |
| `MAX_UNIQUE_PRODUCTS` | `100` |
| `COMPACT_RECORDS_LIMIT` | `20` |
| `MAX_DETAIL_FETCHES` | `5` (max 2 attempts per product) |
| `MAX_RECOMMENDATIONS` | `3` |
| `MAX_TOOL_CALLS_PER_ROUND` | `8` |
| `MAX_CONCURRENT_TOOL_EXECUTIONS` | `5` |
| `TOOL_EXECUTION_QUEUE_CAPACITY` | `8` |
| `SEARCH_SOFT_DEADLINE_MS` / `SEARCH_HARD_DEADLINE_MS` | `45000` / `90000` |
| `LLM_TIMEOUT_MS` | `60000` |
| `HTTP_CONNECT_TIMEOUT_MS` / `HTTP_REQUEST_TIMEOUT_MS` / `HTTP_MAX_RETRIES` | `10000` / `20000` / `2` |
| `BASALAM_PAY_DRIVER` / `BASALAM_PAYMENT_CALLBACK` | Empty; required for real payment readiness |
| `PAYMENT_LOG_PATH` | `payment-attempts.log` (mock mode uses `mock-payment-attempts.log`) |

---

## 4. Backend Execution Flow

### 4.1 Startup wiring (`Main.java`)

1. `AppConfig.fromEnv()` loads `.env` then overlays real environment variables.
2. `HttpBasalamApi(config)` creates the Basalam client.
3. `LlmProviders.create(config)` selects `FreeModelLlmClient` or `OpenAiCompatibleLlmClient`; unknown providers fail explicitly.
4. `CheckoutGateway` is `MockCheckoutGateway` in mock mode, otherwise `ManualCheckoutGateway`.
5. `PaymentAttemptLog`, `PaymentService`, and `ShoppingAgent` are constructed.
6. `WebServer` starts on `127.0.0.1:config.port`; a shutdown hook stops server/executor/agent.
7. Startup prints configuration warnings without printing secrets.

### 4.2 Search request lifecycle (current API)

1. Client sends `POST /api/request` with JSON `{ "text": "<user request>" }`.
2. `WebServer`:
   - reads at most 64 KB body; rejects malformed/non-object JSON with `400`;
   - requires non-blank `text` of at most 2000 characters, else `400`;
   - creates a new `AgentSession` and claims the session operation (if claim unavailable → `503`);
   - registers the session in the session map;
   - submits `agent.startNewRequest(session, text, claim)` to the executor;
   - immediately returns `200` with `{ "sessionId": "...", "state": "UNDERSTAND" }` (the state may already have advanced by response time).
3. Client polls `GET /api/state?sessionId=...`; missing/unknown session returns `404`.
4. Background `ShoppingAgent.startNewRequest`:
   - validates/strips request text;
   - resets session state (history, progress, candidates, recommendations, checkout fields, caches);
   - extracts budget in Toman with `BudgetParser` (code-side, not LLM);
   - adds initial Persian progress messages;
   - transitions to `SEARCH_LOOP` and runs `runSearchLoop`.
5. `runSearchLoop`:
   - enforces `MAX_LLM_ROUNDS` (default 6), soft/hard deadline, and cancellation token;
   - sends system prompt + session history + tool catalog to the LLM;
   - handles `finish_reason`: `tool_calls` executes tools; `stop` finalizes assistant text or recommendations; `length`, `content_filter`, and unknown reasons fail safely;
   - accumulates token usage.
6. Tool execution:
   - validates every tool name and JSON argument in Java (strict duplicate detection, unknown-field rejection, Persian checks, numeric ranges);
   - max 8 accepted tool calls per round; read tools execute on bounded shared executor; at most one control tool per round runs after read tools;
   - read tools: `search_products`, `list_categories`, `get_product_details`, `get_shipping_info`;
   - control tools: `ask_user`, `recommend`;
   - search results are filtered in code (dedupe, stock/availability, budget, unsaleable/unknown saleability handling) and capped;
   - `get_product_details` is capped at `MAX_DETAIL_FETCHES` total and 2 attempts per product; detail merges into candidate; detail-authoritative `is_saleable` controls saleability;
   - `ask_user` is allowed once; sets `awaitingUser=true`, `assistantMessage=question`, transitions to `UNDERSTAND`, pauses deadline, adds progress “در انتظار پاسخ...”; client must call `POST /api/reply` with `{sessionId, text}` to resume;
   - `recommend` is accepted only for candidate products whose details were fetched and whose documented `is_saleable=true`; reasons are validated/grounded; transitions to `PRESENT`.
7. Finalization:
   - if LLM stops with recommendations, state becomes `PRESENT` and assistant message is composed deterministically from recommendation data;
   - if limits/deadline/max rounds trigger `finishWithBestFound`, code selects up to `MAX_RECOMMENDATIONS` from detail-confirmed saleable candidates sorted by rating/review/price, or returns a no-results / unconfirmed-saleability message;
   - `FAILED` records a sanitized `error` message.
8. On completion, the operation claim is released and `busy` becomes `false`.
9. Client reads final state via `GET /api/state`; recommendations are in `recommendations`.

### 4.3 State machine

| State | Allowed next states | Meaning in search phase |
|---|---|---|
| `UNDERSTAND` | `UNDERSTAND`, `SEARCH_LOOP`, `PRESENT`, `FAILED` | Initial / waiting for clarification reply |
| `SEARCH_LOOP` | `SEARCH_LOOP`, `UNDERSTAND`, `PRESENT`, `FAILED` | LLM/tool search loop |
| `PRESENT` | `PRESENT`, `SELECTED`, `FAILED` | Recommendations ready; search terminal for frontend integration |
| `SELECTED` | `CHECKOUT`, `FAILED` | Product selected (checkout flow) |
| `CHECKOUT` | `CHECKOUT`, `CONFIRM_PAYMENT`, `FAILED` | Checkout instructions / invoice refresh |
| `CONFIRM_PAYMENT` | `CONFIRM_PAYMENT`, `CHECKOUT`, `PAY`, `FAILED` | Invoice confirmation prepared |
| `PAY` | `PAY`, `VERIFY`, `FAILED` | Payment attempt in progress |
| `VERIFY` | `VERIFY`, `DONE`, `FAILED` | Payment verification |
| `DONE` | none | Completed payment flow |
| `FAILED` | none | Terminal failure |

### 4.4 Existing checkout/payment flow (present in backend, out of scope for integration)

- `POST /api/select` synchronously calls `agent.selectProduct` (only allowed in `PRESENT` and only for recommended products), transitions through `SELECTED` to `CHECKOUT`, calls `CheckoutGateway.beginCheckout`, and returns full `view()`.
- `POST /api/refresh-checkout` loads unpaid invoice matching selected product and wallet balance, prepares a confirmation bound to session/invoice/amount, transitions to `CONFIRM_PAYMENT`.
- `POST /api/confirm` requires a valid `confirmationId`; re-reads invoice in manual mode and requires reconfirmation if id/amount changed; delegates to `PaymentService.confirm` with guards (real-payment switch, max amount, budget, attempt log, no automatic retry).
- `POST /api/verify` verifies paid status via read calls (`getUnpaidInvoice`, `getPayableInvoices`, `getCustomerOrders`) and transitions to `DONE` only when confirmed.
- In mock mode, checkout/invoice/payment are simulated with zero Basalam write calls.
- **Integration boundary:** none of these endpoints are called by the current React frontend, and they must not be connected in the frontend integration milestone.

---

## 5. Basalam API Integration

### 5.1 Client behavior

| Aspect | Current implementation (`HttpBasalamApi`) |
|---|---|
| Base URL | `BASALAM_BASE_URL`, default `https://openapi.basalam.com` |
| HTTP client | JDK `HttpClient`, connect timeout from config, `followRedirects(NEVER)` |
| Headers | `Accept: application/json`, `User-Agent: basalam-shopping-agent/1.0`, `Content-Type: application/json` for JSON body; `Authorization: Bearer <token>` when token configured |
| Token guard | Token with CR/LF rejected; authenticated operations require token; missing token fails with `CONFIG` before network call |
| Endpoint guard | Every request must match `AllowList` method + regex; otherwise `NOT_ALLOWED` |
| Retries | Only for `safeRead=true` requests: `HTTP_MAX_RETRIES` retries (default 2 extra attempts) on `429` or `5xx`, exponential backoff starting 150 ms; payment write is never retried |
| Timeouts | Per-attempt timeout is `min(HTTP_REQUEST_TIMEOUT_MS, remaining cancellation budget)` |
| Cancellation | `CancellationToken` checked before/after attempts and during backoff; interruption cancels |
| Error mapping | `401 → AUTH`, `403 → FORBIDDEN`, other non-2xx → `HTTP`; timeout → `TIMEOUT`; IO → `NETWORK`; JSON parse → `PARSE`; raw provider bodies are not attached to parse exceptions |
| Error exposure | `ErrorSanitizer` maps exceptions to allowlisted messages; raw exception text/secrets never returned in tool results or HTTP responses |

### 5.2 External Basalam endpoints in `AllowList` (13 rules)

| Method | Path pattern | Used by | Write? |
|---|---|---|---|
| `POST` | `/v1/products/search` | Search tool | No |
| `GET` | `/v2/products` | Listing fallback, cursor pagination, URL enrichment (`ids=`) | No |
| `GET` | `/v1/products/\d+` | Product details tool | No |
| `GET` | `/v1/categories` | Category tool | No |
| `GET` | `/v1/shipping/profile-products/\d+/shipping-info` | Shipping tool | No |
| `GET` | `/v1/users/me` | Manual checkout identity / auth-check | No |
| `POST` | `/v1/users/\d+/balance` | Wallet balance (read-only filter body) | No |
| `GET` | `/v1/baskets` | Active basket (checkout) | No |
| `GET` | `/v1/invoices/unpaid` | Checkout invoice lookup/verification | No |
| `GET` | `/v1/invoices/payable` | Payment verification | No |
| `GET` | `/v1/customer-orders` | Payment verification | No |
| `GET` | `/v1/customer-orders/\d+` | Allow-listed; no concrete `BasalamApi` method currently invokes this path | No |
| `POST` | `/v1/invoices/\d+/payments` | Manual real payment only | **Yes** |

Vendor/admin endpoints and `/expenses` are intentionally absent from the allow-list.

### 5.3 Search and product data flow

- **Primary search:** `POST /v1/products/search` with JSON body `{ "q", "rows", "start" }`.
  - `q` non-blank, max 200 chars; `rows` 1–50; `start` 0–1000.
  - Response shape is parsed defensively (`products` top-level array, nested containers, etc.); malformed/unrecognized responses fail closed with `PARSE`.
  - An explicit observed empty envelope `{ "products": [] }` is treated as a legitimate empty search (no fallback).
  - Other recognized-empty shapes trigger one bounded fallback page from `GET /v2/products`.
- **Listing/cursor fallback:** `GET /v2/products?product_title=<q>&per_page=<rows>&sort=id:desc[&cursor=<id>]`.
  - Uses product-ID cursor from `next_cursor`; cursor is never derived from `start`.
  - `parseCursorProductPage` expects object with `data` array/null and optional positive integral `next_cursor`.
- **Product details:** `GET /v1/products/{id}`.
  - Parses detail-only fields: `is_saleable`, description, summary, variants, attributes/attribute_groups, availability flags, primary price, discount, etc.
  - If detail has no valid product URL, performs best-effort `GET /v2/products?ids={id}` to resolve a URL from authoritative response; failures leave URL absent without failing request.
- **Product URL validation (`ProductUrl`):** accepts only absolute `http`/`https` URLs with host `basalam.com` or `www.basalam.com`, no userinfo, no explicit port, no whitespace/control characters, and a non-root path. Never constructs or repairs a product URL from id/title/slug. Free-text URLs that fail validation are replaced with `[لینک نامعتبر حذف شد]`.
- **Authenticated endpoints** (`getMe`, wallet, baskets, invoices, orders, payment) are implemented for backend checkout/payment and CLI auth-check, not used by the search/recommendation flow.

---

## 6. Backend Models and DTOs

### 6.1 Core domain models

| Model | Key fields / notes |
|---|---|
| `Product` | `id`, `title`, `price`, `primaryPrice`, `discount` (opaque JSON), `rating`, `reviewCount`, `inventory`, `variantStock`, `canAddToCart`, `saleable`, `showable`, `available`, `published`, `hasVariation`, `hasSelectableVariation`, `imageUrl`, `productUrl` (validated), `vendorName`, `vendorId`, `categoryTitle`, `preparationDays`, `freeShipping`, `shippingIllegalIran`, `shippingIllegalSameCity`, `summary`, `description`, `variants`, `attributes`, `attributeGroups`, plus `*DetailConfirmed` provenance flags and `detailLoaded`. Monetary values are raw API integers; nullable fields mean unknown/missing. |
| `Recommendation` | `(long productId, String reason)` — reason is Persian, one-line, grounded by `ShoppingAgent`. |
| `ProductVariant` | `id`, `stock`, `price`, `primaryPrice`, `sku`, `discount` (JSON), `properties` (`Property`/`Value` refs). |
| `ProductAttribute` | `key`, `value`, nullable `unit`. |
| `ProductAttributeGroup` | `title`, `attributes`. |
| `Category` | `id`, `title`, `children`. |
| `ShippingInfo` | `productId`, `vendorId`, `shippingZones` (`id`,`title`), `freeShippingZones` (`id`,`title`,`threshold`). |
| `Invoice` | `id`, `amount`, `items`, `recipientAddress`, `shippingCost`, `status`. |
| `InvoiceItem` | `productId`, `title`, `quantity`, `price`. |
| `CustomerOrder` | `id`, `amount`, `paidAt`, `productIds`. |
| `WalletBalance` | `rawAmount`. |
| `UserProfile` | `id`, `name`. |
| `PaymentCallResult` | `redirectUrl`, raw response. |

### 6.2 LLM DTOs

- `LlmMessage(role, content, toolCallId, toolCalls)` with factories `system`, `user`, `assistant`, `assistantToolCalls`, `tool`.
- `LlmRequest(messages, tools, responseFormat, toolChoice)`.
- `LlmResponse(message, usage, finishReason)`; `LlmUsage(promptTokens, completionTokens, totalTokens)`.
- `LlmTool(name, description, parameters)`; `LlmToolCall(id, name, argumentsJson)`.
- OpenAI-compatible serialization: messages as `role/content`, assistant tool calls as `tool_calls` with `function.name`/`function.arguments` strings, tool results with `tool_call_id`; tools as `{type:"function", function:{...}}`; `tool_choice` defaults `"auto"`.

### 6.3 `ShoppingAgent.view(session)` JSON shape (CURRENTLY IMPLEMENTED)

Root object returned by `GET /api/state`:

| Field | Type | Notes |
|---|---|---|
| `sessionId` | string | UUID session ID |
| `state` | string | `AgentState` name |
| `busy` | boolean | Operation in progress |
| `mockMode` | boolean | `CHECKOUT_MODE=mock` |
| `awaitingUser` | boolean | True when clarification question pending |
| `assistantMessage` | string \| null | Final message or clarification question |
| `error` | string \| null | Sanitized failure message |
| `progress` | string[] | Persian progress messages, max 100, oldest removed |
| `budgetToman` | number \| null | Budget parsed by code |
| `priceUnit` / `priceUnitLabel` | `"RIAL"` / `"ریال"` | Always rial in `view()` |
| `currency` / `currencyLabel` | `"IRR"` / `"ریال"` | Always rial in `view()` |
| `realPaymentEnabled` | boolean | `config.realPaymentReady()` |
| `missingPaymentSettings` | string[] | Missing real-payment settings |
| `usage` | object | `{promptTokens, completionTokens, totalTokens}` |
| `recommendations` | array | Recommendation view objects (below) |
| `selectedProduct` | object \| absent | Present only after selection; `id`, `title`, `priceRaw`, `priceDisplay`, `currency`, `currencyLabel`, `imageUrl`, `productUrl` |
| `checkout` | object | Always present; fields null/empty until checkout; includes `instructions`, `productLink`, `message`, optional `invoice`, `walletBalanceRaw/Display`, `confirmationId`, `confirmationExpiresAt`, `paymentMessage`, `redirectUrl`, `paymentOutcome` |

Recommendation object fields in `view()`:

| Field | Type | Notes |
|---|---|---|
| `id` | number | Basalam product ID |
| `title` | string | Product title |
| `priceRaw` | number \| null | Raw API price integer (IRR) |
| `priceDisplay` | string | Formatted rial display or `"نامشخص"` |
| `currency` / `currencyLabel` / `priceUnit` / `priceUnitLabel` | string | `"IRR"`, `"ریال"`, `"RIAL"`, `"ریال"` |
| `rating` / `reviewCount` | number \| null | If available |
| `reason` | string | Grounded Persian recommendation reason |
| `saleability` / `saleable` | string / boolean \| null | `confirmed_saleable` / `confirmed_unsaleable` / `unknown`; null unless detail |
| `detailLoaded` / `evidenceLevel` | boolean / string | `detail` vs `search` |
| `saleabilityEvidence` | string | Evidence description |
| `available` / `canAddToCart` / `showable` / `published` | boolean \| null | Detail-confirmed values |
| `inventory` / `variantStock` | number \| null | Detail-confirmed values |
| `availabilityEvidence` | string | Availability evidence description |
| `availability` | object | `saleability`, `saleable`, `source`, `confirmed`, `available`, `canAddToCart`, `showable`, `published`, `inventory`, `variantStock` |
| `imageUrl` | string \| null | Product image |
| `productUrl` | string \| null | Validated Basalam product URL or null |
| `vendor` / `vendorId` | string / number \| null | Seller info |
| `category` | string \| null | Category title |
| `freeShipping` / `preparationDays` | boolean / number \| null | Shipping-related facts |
| `shippingIllegalIran` / `shippingIllegalSameCity` | boolean \| null | Shipping restrictions |
| `shipping` | object | `preparationDays`, `freeShipping`, `illegalIran`, `illegalSameCity` |
| `summary` | string \| null | Detail-confirmed excerpt, max 600 chars; null if not confirmed |
| `attributes` / `attributeGroups` / `variants` | arrays | Detail-confirmed records; empty arrays if unconfirmed |
| `attributesEvidenceLevel` / `attributeGroupsEvidenceLevel` / `variantsEvidenceLevel` | string \| null | Evidence level |
| `attributesTruncated` / `attributeGroupsTruncated` / `variantsTruncated` | boolean (optional) | Present only when truncated |

> **Important:** `view()` exposes `summary` (bounded) but not full `description` for recommendations. Full `description` exists on `Product` internally and in detail tool output, but is not projected into `recommendations[]` in `view()`.

---

## 7. Backend HTTP API Inventory (Complete)

**Total routes: 9** (2 static UI + 7 `/api/*`). There is **no** `POST /api/shopping-requests`, no `/api/products`, no SSE endpoint, no WebSocket endpoint, no `OPTIONS` handler, and no CORS headers in `WebServer.java`.

### 7.1 Common behavior

| Aspect | Current behavior |
|---|---|
| Bind address | `127.0.0.1` only |
| Request body limit | 64 KB (`MAX_BODY_BYTES = 64 * 1024`) |
| JSON body parsing | Blank body treated as empty object; non-object/malformed JSON → `400` with `{error}` |
| Response headers | `Content-Type` (`application/json; charset=utf-8` or `text/html; charset=utf-8`), `Cache-Control: no-store`, `X-Content-Type-Options: nosniff`, `Content-Security-Policy` |
| Error shape | `{ "error": "<sanitized Persian message>" }` |
| Validation errors | `IllegalArgumentException` → `400` with `ErrorSanitizer.publicValidationMessage` |
| Unexpected errors | `500` with generic `"خطای داخلی سرور رخ داد."` |
| Status codes used | `200`, `400`, `404`, `409`, `500`, `503` |
| CORS | None: no `Access-Control-Allow-Origin`, no `OPTIONS` route. Direct cross-origin browser calls will fail preflight/read. |

### 7.2 Route table

| # | Method | Path | Type | Request | Response | Errors / notes |
|---|---|---|---|---|---|---|
| 1 | `GET` | `/` | Static UI | none | `200` legacy `index.html` | Serves embedded legacy page; in mock mode mock banner is pre-unhidden. |
| 2 | `GET` | `/index.html` | Static UI | none | `200` legacy `index.html` | Same as `/`. |
| 3 | `GET` | `/api/state` | API | Query `sessionId` | `200` full `agent.view(session)` JSON | `404` if `sessionId` missing/unknown. Polling endpoint. |
| 4 | `POST` | `/api/request` | API | `{ "text": string }` (1–2000 chars) | `200` `{ "sessionId": string, "state": string }` | `400` blank/too long/invalid body; `503` cannot claim/submit. Starts async agent run; poll `/api/state`. |
| 5 | `POST` | `/api/reply` | API | `{ "sessionId": string, "text": string }` (1–2000 chars) | `200` `{ "ok": true }` | `404` session not found; `400` invalid reply; `409` not awaiting question, deadline expired, or operation busy; `503` executor rejected. Resumes async search loop. |
| 6 | `POST` | `/api/select` | API | `{ "sessionId": string, "productId": number > 0 }` | `200` full `view()` JSON | `404` session not found; `400` invalid productId; `409` not in `PRESENT`, product not in recommendations, or operation busy. Synchronous; enters checkout flow. |
| 7 | `POST` | `/api/refresh-checkout` | API | `{ "sessionId": string }` | `200` `{ "ok": true }` | `404` session not found; `409` operation busy; async; failures recorded in checkout message/progress. |
| 8 | `POST` | `/api/confirm` | API | `{ "sessionId": string, "confirmationId": string }` | `200` `{ "ok": true }` | `404` session not found; `400` invalid/blank confirmationId (>200 chars); `409` operation busy; async payment attempt. |
| 9 | `POST` | `/api/verify` | API | `{ "sessionId": string }` | `200` `{ "ok": true }` | `404` session not found; `409` operation busy; async verification. |

### 7.3 Legacy UI usage (for reference)

`src/main/resources/web/index.html` already exercises all seven `/api/*` routes:

- `POST /api/request` with `{text}` and polling `GET /api/state?sessionId=...`;
- `POST /api/reply`, `/api/select`, `/api/refresh-checkout`, `/api/confirm`, `/api/verify`.

It renders `progress[]` strings directly, recommendations from `view().recommendations`, and checkout/payment panels based on `state` and `checkout`.

---

## 8. Frontend Architecture, Flow, Contracts, Mock Audit, and Config

### 8.1 Stack and structure

| Item | Current implementation |
|---|---|
| Framework | React 19, TypeScript, Vite 8, Tailwind CSS 4 |
| Dependencies | `react`, `react-dom`, `lucide-react`; dev: Vite, TypeScript, Tailwind plugin, React plugin, types |
| Scripts | `dev`, `build` (`tsc -b && vite build`), `typecheck` (`tsc -b`), `preview` |
| Entry | `frontend/src/main.tsx` → `App.tsx` |
| State hook | `frontend/src/hooks/useShoppingAgent.ts` |
| Services | `frontend/src/services/agentApi.ts` (mode selection + real contract), `mockAgent.ts` (mock adapter), `purchaseApi.ts` (placeholder purchase) |
| Types | `frontend/src/types/agent.ts` |
| Components | `SearchBar`, `ProductGrid`, `ProductCard`, `AgentActivity`, `AgentTimeline`, `ExecutionHistory` |
| Utilities | `frontend/src/utils/format.ts` (`formatPrice`, event time formatting, `isBasalamProductUrl`) |

### 8.2 UI flow

1. `App` renders `SearchBar`; user enters a query.
2. `useShoppingAgent.submit()`:
   - guards empty/in-flight;
   - aborts any previous request via `AbortController`;
   - sets `status='loading'`, clears events/products/error/purchase notices;
   - calls `submitShoppingRequest(query, { signal, onEvent })`.
3. `submitShoppingRequest` chooses mode via `getAgentMode()`:
   - `VITE_AGENT_MODE === 'real'` → `submitRealShoppingRequest`;
   - otherwise → `runMockShoppingRequest`.
4. During loading, `App` renders `AgentActivity` (live timeline) and a skeleton grid.
5. On success, hook stores `response.products`, replaces events if response has events, sets `status='completed'`.
6. On failure, hook stores error message, adds a synthetic `request_failed` event if no failed event exists, sets `status='failed'`.
7. On completion/failure with events, `ExecutionHistory` shows collapsible timeline with timestamps.
8. On completed, `ProductGrid` renders cards or “محصول مناسبی پیدا نشد” empty state.
9. Each `ProductCard` has:
   - image with error fallback;
   - title, formatted price or “قیمت نامشخص”, optional description, optional seller;
   - “مشاهده در باسلام” external link only if `isBasalamProductUrl(product.productUrl)`, otherwise “لینک محصول در دسترس نیست”;
   - per-product “خرید این محصول” button calling `onPurchase(product)` → `useShoppingAgent.requestPurchase` → `purchaseProduct(product)` placeholder;
   - per-product purchase notice keyed by `product.id`.

### 8.3 Current frontend contracts (`frontend/src/types/agent.ts`)

```ts
export type AgentEventStatus = 'running' | 'completed' | 'failed';

export type AgentEvent = {
  id: string;
  type: string;
  message: string;
  timestamp: string; // ISO timestamp expected by UI formatting
  status: AgentEventStatus;
  metadata?: Record<string, unknown>;
};

export type RecommendedProduct = {
  id: string;
  name: string;
  description?: string;
  /** Numeric amount in Toman when `priceLabel` is not provided. */
  price?: number;
  /** Pre-formatted, localized price label (preferred when present). */
  priceLabel?: string;
  imageUrl?: string;
  /** Direct Basalam product URL. Never constructed or guessed by the frontend. */
  productUrl: string;
  sellerName?: string;
};

export type ShoppingResponse = {
  products: RecommendedProduct[];
  events: AgentEvent[];
};

export type AgentStatus = 'idle' | 'loading' | 'completed' | 'failed';
export type AgentMode = 'mock' | 'real';
```

### 8.4 Current real-mode adapter contract (`agentApi.ts`)

- `API_BASE_URL = (import.meta.env.VITE_API_BASE_URL ?? '/api').replace(/\/+$/, '')`.
- `getAgentMode()` returns `'real'` only when `VITE_AGENT_MODE === 'real'`; otherwise `'mock'`.
- `submitRealShoppingRequest`:
  - `POST ${API_BASE_URL}/shopping-requests` with JSON `{ "query": query }`, `Content-Type: application/json`, `Accept: application/json`, and `signal`;
  - network failure → Persian connection error;
  - non-OK → parses `{message}` or `{error}` if available, else generic status message;
  - parses JSON and requires object with array `products` and array `events`, else error;
  - filters events with `isValidEvent` (string `id`, `type`, `message`, `timestamp`; status in running/completed/failed);
  - normalizes products with `normalizeProduct` (requires string/number `id`, non-empty string `name`; optional description, finite numeric price, priceLabel, imageUrl, sellerName; `productUrl` kept only if `isBasalamProductUrl`, else empty string);
  - replays all events through `onEvent` at the end (comment notes future streaming could call as events arrive);
  - returns `{products, events}`.

**This contract is not implemented by the Java backend.**

### 8.5 Mock adapter audit (`mockAgent.ts`)

| Aspect | Current implementation |
|---|---|
| Trigger | Default mode (no backend required) |
| Steps | 8 sequential steps: `request_received`, `understanding`, `search_started`, `search_results`, `relevance_check`, `diversity_check`, `supplementary_search`, `final_selection` |
| Event behavior | Each step emits `status: 'running'` via `onEvent`, waits 240–480 ms, then emits same ID with `status: 'completed'`; completed events collected; 180 ms final pause |
| Event IDs | `${runId}-${index}`, `runId = mock-${Date.now()}-${++mockRunCounter}` |
| Timestamps | `new Date().toISOString()` at step start |
| Metadata | `{ mock: true }` |
| Product selection | Keyword normalization (Arabic/Persian yeh/kaf, ZWNJ, lowercase): mountain/parent/camping/nature → 3 mountain products; mother/perfume/women → 3 mother gifts; otherwise general 3 products |
| Mock data | Verified Basalam product URLs from repo reports; IDs prefixed `mock-`; prices sometimes numeric (Toman-style values) and/or `priceLabel` |
| UI labeling | `App` shows badge “حالت نمایشی — نتایج نمونه هستند” whenever `mode === 'mock'` and a request has been submitted |
| Purchase | Mock products use the same placeholder purchase handler; no purchase simulation |
| Abort | Checks `signal.aborted`; clears timers on abort and rejects with `AbortError` |

### 8.6 Configuration audit

| Setting | Current value/behavior |
|---|---|
| `VITE_AGENT_MODE` | `.env.example` sets `mock`; code defaults to mock unless exactly `real` |
| `VITE_API_BASE_URL` | Code default `/api`; `.env.example` shows `http://localhost:8080/api` |
| Vite dev proxy | `/api` → `http://127.0.0.1:8080`, `changeOrigin: true`; port `5173` |
| `.env` files | Root `.gitignore` ignores `.env` and `.env.*` except `.env.example`; no secrets should be exposed via `VITE_` vars |
| Backend serving frontend | Backend serves only legacy `web/index.html`; it does not serve the React `dist/` build |
| CORS | Backend has no CORS/OPTIONS support; absolute cross-origin `VITE_API_BASE_URL` will be blocked by browser |
| Host mismatch risk | `.env.example` uses `localhost` while backend binds `127.0.0.1`; on systems resolving `localhost` to IPv6 first, connection may fail. The Vite proxy targets `127.0.0.1` explicitly. |

### 8.7 Frontend validation and security behavior

- `isBasalamProductUrl` allows only `http`/`https`, host `basalam.com` or `www.basalam.com`, and non-root path. It never constructs/repairs URLs.
- `formatPrice` prefers non-blank `priceLabel`; otherwise formats numeric `price` with Persian digits and appends ` تومان`.
- Product images are rendered with `onError` fallback.
- React escapes text content; no `dangerouslySetInnerHTML` observed in frontend components.
- `purchaseApi.ts` contains only placeholder logic and never simulates a purchase.

---

## 9. Compatibility Matrix and Mismatches

| # | Dimension | Frontend expectation | Backend reality | Impact / mismatch | Direction |
|---|---|---|---|---|---|
| 1 | Mode/transport | `VITE_AGENT_MODE=real` calls `fetch` to `${VITE_API_BASE_URL}/shopping-requests` | Backend exposes `/api/request` + `/api/state`; no `/shopping-requests` | **Blocker:** real mode always gets `404` (or HTML/404) today | Frontend adapter or backend facade |
| 2 | Request body | `{ "query": string }` | `POST /api/request` requires `{ "text": string }` | **Blocker:** field name mismatch | Adapter sends `text` |
| 3 | Response lifecycle | One synchronous response `{products, events}` | Async session: `POST /api/request` returns `{sessionId, state}`; poll `/api/state` | **Blocker:** no products/events in initial response | Adapter polls |
| 4 | Progress/events | `AgentEvent[]` with `id`, `type`, `message`, ISO `timestamp`, `status` | `progress: string[]` (Persian, max 100), no ids/types/timestamps/statuses | **Major:** timeline cannot be populated directly | Synthesize in adapter or add backend events |
| 5 | Streaming | `onEvent` supported; mock emits live; real contract replays batch at end | No SSE/WebSocket; polling only | Live timeline during loading requires polling diff | Poll + diff in adapter |
| 6 | Terminal state | `status` completed/failed based on HTTP success/error | Search success is `state === "PRESENT"`; failure is `state === "FAILED"` + `error`; `awaitingUser` pauses in `UNDERSTAND` | Adapter must interpret states and `error` | Adapter state mapping |
| 7 | Clarification | No UI to ask/answer follow-up | `ask_user` can pause with `awaitingUser=true`, `assistantMessage=question`; resume via `POST /api/reply` | **Major:** some requests cannot complete without reply UI | Phase 2 frontend reply UI |
| 8 | Product ID | string | number (Long) | `normalizeProduct` accepts number and stringifies | Adapter maps `String(id)` |
| 9 | Product name | `name` | `title` | Field mismatch | Adapter maps `title → name` |
| 10 | Product description | `description?` | `summary` (detail-confirmed, max 600); full `description` not in `view()` recommendations | Field/availability mismatch | Adapter maps `summary → description`; full description optional later |
| 11 | Product price | numeric `price` documented as Toman if `priceLabel` absent; `priceLabel` preferred | `priceRaw` raw IRR integer; `priceDisplay` formatted ریال | **Critical:** mapping `priceRaw → price` would display rial number as Toman (10× error) | Map `priceDisplay → priceLabel`; leave `price` undefined unless unit conversion is explicitly approved |
| 12 | Product image | `imageUrl?` | `imageUrl` | Compatible | Direct mapping |
| 13 | Product URL | `productUrl` required string; validates Basalam host/path | `productUrl` validated or null | Backend stricter (no port/userinfo/whitespace); null possible | Map `productUrl ?? ''`; card handles unavailable link |
| 14 | Seller | `sellerName?` | `vendor` | Field mismatch | Map `vendor → sellerName` |
| 15 | Reason/rating/availability | Not in `RecommendedProduct` type | `reason`, `rating`, `reviewCount`, availability/saleability evidence present | Data currently unused by UI | Optional frontend type extension in later phase |
| 16 | Errors | Non-OK HTTP body `{message|error}` or generic; hook displays error | Errors `{error}` with Persian sanitized text; async failures appear in `state: FAILED` + `error` | Adapter must handle both HTTP errors and in-state failures | Adapter |
| 17 | CORS | Browser `fetch` from `localhost:5173` to absolute `http://localhost:8080/api` | No CORS headers, no OPTIONS; binds `127.0.0.1` | **Blocker** if absolute URL used cross-origin | Use Vite `/api` proxy in dev; same-origin proxy/serve in deployment |
| 18 | Cancellation | `AbortController` passed to fetch | No cancel endpoint; client abort only stops client requests | Backend task continues until completion/deadline | Document; adapter stops polling on abort |
| 19 | Session persistence | Not explicit; frontend assumes stateless request | In-memory sessions; restart/cleanup loses session; `GET /api/state` returns 404 | Refresh mid-run loses session unless sessionId stored | Accept for MVP; optional persistence later |
| 20 | Purchase | Per-product button, placeholder notice | Internal select/checkout/payment endpoints exist; frontend not wired | **Intentional boundary:** do not connect now | Keep placeholder; separate milestone |
| 21 | Mock/real isolation | Mock default and isolated; UI label only in mock | Backend `mockMode` relates to checkout mode, not search mock | Real frontend mode still talks to real backend search (needs LLM/Basalam) | Keep clear mode labeling; document requirements |

### 9.1 Explicit mismatches to resolve before real-mode verification

1. Replace `POST /shopping-requests {query}` with `POST /api/request {text}` + `GET /api/state?sessionId=...` polling (or add backend facade, not recommended first).
2. Add progress-to-`AgentEvent` synthesis (or backend structured events).
3. Map `priceDisplay → priceLabel`; do not map raw IRR to Toman `price`.
4. Map `title → name`, `summary → description`, `vendor → sellerName`, `productUrl ?? ''`.
5. Handle `awaitingUser` (fail clearly in Phase 1, add reply UI in Phase 2).
6. Use same-origin `/api` via Vite proxy; do not rely on absolute cross-origin URL without backend CORS.
7. Add client timeout/abort behavior; document that abort does not cancel server work.
8. Keep purchase placeholder disabled.

---

## 10. Event and Timeline Feasibility

### 10.1 What the frontend needs

- `AgentEvent` requires `id`, `type`, `message`, `timestamp` (ISO parseable by `Date`), `status` (`running`/`completed`/`failed`), optional `metadata`.
- `useShoppingAgent` updates events by `id` (replace existing entry or append), so a running event can later be replaced by a completed event with the same `id`.
- `AgentActivity` renders live timeline during `status === 'loading'`; `AgentTimeline` shows spinner/labels per status.
- `ExecutionHistory` renders timeline with formatted timestamps after completion/failure.

### 10.2 What the backend provides

- `AgentSession.progress` is `List<String>` of Persian messages, capped at 100; oldest removed when over cap.
- No event IDs, types, timestamps, statuses, or metadata.
- No streaming transport; state is observed only by polling `GET /api/state`.
- `assistantMessage` holds final message or clarification question; `busy` indicates operation in progress.

### 10.3 Options assessment

| Option | Feasible now? | How it works | Pros | Cons |
|---|---|---|---|---|
| **A. Frontend synthesis from polling `progress[]`** | **Yes, with current backend** | Poll `/api/state`; detect newly appended progress strings; emit synthetic `AgentEvent` with stable ID, type `progress`, observed ISO timestamp, status `completed`; optionally emit/replace a `running` event for the latest message while `busy` | No backend changes; works with existing API; timeline populates live during loading; reuses existing UI | Timestamps are client observation times, not true event times; no semantic event types or true per-step running/failed status; progress cap 100 can drop old messages; polling latency; no tool-level events |
| **B. Backend structured event log** | **NOT CURRENTLY IMPLEMENTED** | Add session event list with `{id,type,message,timestamp,status,metadata}`; project into `view().events`; keep `progress` for legacy UI | Accurate timestamps/status/types; stable contract; better history fidelity; no SSE needed | Requires backend model/agent/WebServer changes and tests; legacy UI compatibility must be preserved |
| **C. SSE/WebSocket streaming** | **NOT CURRENTLY IMPLEMENTED** | Push events as they occur | Lowest latency, true streaming | More complex server/client lifecycle, reconnect, proxy/HTTP server support; unnecessary for MVP |

### 10.4 Recommended event approach

- **Phase 1:** Option A in the frontend adapter. Keep `type: "progress"` (or a small deterministic mapping from progress index/phase if desired) and do not claim semantics the backend does not provide. Emit each new progress message once with a stable ID, call `onEvent` for each new event, and include `metadata: { source: "backend-progress", sessionId, progressIndex }`.
- **Phase 2/3 (optional):** Option B if accurate server timestamps, true `running`/`completed` statuses, and richer timeline semantics are required. Option C is not recommended as a first step.
- **Progress cap handling:** Because backend drops oldest entries past 100, the adapter should track the last observed snapshot and detect appended content (and handle prefix eviction) rather than blindly re-indexing `progress` by array position across polls.
- **State-to-event status:** Terminal backend failure (`state === "FAILED"` or `error` non-null) should emit a failed event or let the hook's error path add `request_failed`; do not fabricate success events.
- **Running indicator:** If the adapter emits a `running` event for the latest in-progress message, it must replace it with `completed` using the same `id` once superseded/terminal, matching the hook's replacement logic.

---

## 11. Product Mapping

### 11.1 Backend recommendation → frontend `RecommendedProduct`

| Frontend field | Backend source | Mapping rule | Notes |
|---|---|---|---|
| `id` | `recommendations[].id` | `String(id)` | `normalizeProduct` also accepts number, but explicit string is clearer. |
| `name` | `recommendations[].title` | `title` (fallback `''` would fail validation; skip if empty) | Frontend requires non-empty name. |
| `description` | `recommendations[].summary` | `summary ?? undefined` | `view()` exposes detail-confirmed summary only; full `description` is not projected. |
| `priceLabel` | `recommendations[].priceDisplay` | Pass through as string | Backend formats raw IRR with ریال; preferred by `formatPrice`. Treat `"نامشخص"` as label or omit if desired; do not invent numeric price. |
| `price` | `recommendations[].priceRaw` | **Do not map directly** | `priceRaw` is raw IRR integer; frontend numeric `price` means Toman. Mapping directly would misstate price by ~10×. Leave `price` undefined unless a unit conversion is explicitly approved and tested. |
| `imageUrl` | `recommendations[].imageUrl` | Pass through if non-null string | Optional in frontend; card has fallback. |
| `productUrl` | `recommendations[].productUrl` | `productUrl ?? ''` | Backend already validates; frontend validates again and shows unavailable link for empty/invalid. Never construct URL. |
| `sellerName` | `recommendations[].vendor` | `vendor ?? undefined` | Seller display only. |
| — | `recommendations[].reason` | Not currently mapped | Optional future UI field; do not discard silently if product requires showing reasons later. |
| — | `rating`, `reviewCount` | Not currently mapped | Optional future UI fields. |
| — | `saleability`, `saleable`, `availability`, `inventory`, `variantStock`, evidence fields | Not currently mapped | Recommendation is detail-confirmed saleable by backend invariant, but purchase is disabled; do not display purchase availability claims. |
| — | `attributes`, `attributeGroups`, `variants`, `shipping`, etc. | Not currently mapped | Available for future detail view; not needed for card MVP. |

### 11.2 URL validation parity

| Check | Backend `ProductUrl.validateOrNull` | Frontend `isBasalamProductUrl` |
|---|---|---|
| Scheme | `http`/`https` | `http`/`https` |
| Host | `basalam.com` or `www.basalam.com` | `basalam.com` or `www.basalam.com` |
| Path | Non-blank and not `/` | `pathname.length > 1` |
| Port | Rejects any explicit port | Allows port |
| Userinfo | Rejects | Allows (URL parser) |
| Whitespace/control | Rejects | Not explicitly checked |

Backend is stricter; frontend revalidation is defense-in-depth. If backend returns `null`, adapter must pass empty string (or omit) and never guess a URL.

### 11.3 Price/display expectations

- Real recommendations will display **ریال** labels from `priceDisplay`, whereas mock products use Toman-style labels. This is an intentional data-accuracy difference but a UX inconsistency to confirm with product owner.
- `formatPrice` returns `priceLabel` verbatim when present; the adapter must not strip/alter the rial label.
- `BASALAM_PRICE_UNIT` config exists, but `view()` hardcodes `PriceUnit.RIAL` labels. Whether this config inconsistency matters is **UNKNOWN — Requires further investigation**.

---

## 12. Simplest Integration Architecture

### 12.1 Recommended Phase 1 architecture (no backend changes)

```
React frontend (Vite dev server :5173)
  └─ agentApi.ts real adapter
       ├─ POST /api/request { text: query }
       │    → { sessionId, state }
       └─ poll GET /api/state?sessionId=...
            → view() JSON
            ├─ diff progress[] → synthesized AgentEvent[] → onEvent
            ├─ map recommendations → RecommendedProduct[]
            └─ terminal/error handling → ShoppingResponse or Error

Vite proxy: /api → http://127.0.0.1:8080 (same-origin from browser)
Java WebServer (:8080, loopback) → ShoppingAgent → Basalam/LLM
Purchase button → purchaseApi.ts placeholder (no API call)
```

**Why this is simplest:**

- Uses already-implemented backend endpoints and preserves backend session/state-machine semantics.
- Requires no Java endpoint, model, or payment changes and no new frontend dependencies.
- Fits the existing single frontend entry point `submitShoppingRequest` and the existing `onEvent` hook support.
- Avoids the CORS/OPTIONS gap in local development via the existing Vite proxy.
- Keeps mock mode untouched and purchase disabled.

### 12.2 Real-mode adapter algorithm (to be implemented in a later milestone)

1. **Validate query:** trim; if empty, reject/return without network (hook already guards).
2. **Start request:** `POST ${API_BASE_URL}/request` with `{ text: query }`, `Accept: application/json`, `Content-Type: application/json`, `signal`. Use `API_BASE_URL=/api` so the Vite proxy is same-origin.
3. **Handle start errors:** network failure → Persian connection error; non-OK → parse `{error|message}` and throw Persian/error message; require `sessionId` string in response.
4. **Poll state:** immediately then every ~500–800 ms (configurable constant) with `GET ${API_BASE_URL}/state?sessionId=${encodeURIComponent(sessionId)}`, `cache: "no-store"`, `signal`.
   - On `404`: session missing → throw error.
   - On non-OK: parse error body and throw.
   - On network error: retry a bounded number of times or fail clearly; respect `signal`.
5. **Emit events from progress:** track emitted progress snapshot; for each newly appended message emit `AgentEvent` with stable ID (e.g. `${sessionId}-progress-${counter}`), `type: "progress"`, `message`, observed ISO `timestamp`, `status: "completed"`, `metadata: { source: "backend-progress", sessionId, progressIndex }`. Optionally emit a running event for the latest message while `busy` and replace it on completion. Call `onEvent` as events are detected so `AgentActivity` updates live.
6. **Clarification (`awaitingUser === true`):**
   - Phase 1 (no reply UI): stop polling and throw a clear Persian error containing `assistantMessage` (the clarifying question), or otherwise surface it; do not silently hang or pretend success.
   - Phase 2: expose question and a reply input; call existing `POST /api/reply` with `{ sessionId, text }`, then resume polling.
7. **Terminal search states:**
   - `state === "PRESENT"` (prefer `!busy` once stable): map `recommendations` to `RecommendedProduct[]`; return `{ products, events }`. Hook sets completed.
   - `state === "FAILED"` or `error` non-null: throw `Error(error || generic Persian failure)`; hook shows error and adds failed event.
   - `DONE`/checkout states are outside search integration; if encountered unexpectedly, treat as unsupported for this phase.
8. **Timeout/abort:** enforce a client-side timeout greater than backend hard deadline (e.g. 120 s; backend hard deadline default 90 s) and clear timers on terminal/abort. On `AbortSignal` abort, stop polling and reject with `AbortError`; note backend work is not cancelled server-side.
9. **Mapping:** apply Section 11 rules; preserve `priceDisplay` as `priceLabel`; validate/skip products without non-empty name; pass validated `productUrl` or `''`.
10. **Final events:** return all emitted events in chronological order; hook replaces events with response.events if non-empty.

### 12.3 Deployment/config implications

- **Local dev (recommended):** `VITE_AGENT_MODE=real`, `VITE_API_BASE_URL=/api` (or unset, since code default is `/api`); run backend on `127.0.0.1:8080` and Vite on `5173`; existing proxy handles `/api`.
- **Do not use** `VITE_API_BASE_URL=http://localhost:8080/api` from `.env.example` as-is for browser cross-origin calls: backend sends no CORS headers and no OPTIONS route; also `localhost` vs `127.0.0.1` host resolution may matter.
- **Production/preview:** serve built frontend and backend behind same origin (reverse proxy `/api` to Java server), or add CORS/same-origin support in a later backend change. Backend currently serves only legacy HTML, not React `dist/`.
- **Secrets:** frontend env must contain only `VITE_` non-secret settings; Basalam/LLM tokens stay in backend `.env`/environment.

### 12.4 Risks and limitations of Phase 1

| Risk/limitation | Mitigation/decision |
|---|---|
| Clarification requests cannot complete in Phase 1 | Fail clearly; schedule reply UI in Phase 2 |
| Events are synthetic progress strings, not semantic tool events | Accept for Phase 1; consider backend event log later |
| Polling latency and extra state responses | 500–800 ms interval; bounded timeout; small payloads |
| Client abort does not stop server job | Document; backend continues until completion/deadline; session may be cleaned up later |
| Session lost on backend restart | Adapter surfaces 404/error; user resubmits |
| Rial display differs from mock Toman display | Product decision; show backend rial label accurately |
| Direct cross-origin blocked | Enforce `/api` same-origin proxy/serving |
| Purchase button must stay inert | Keep `PURCHASE_AVAILABLE=false` and placeholder; no checkout calls |

---

## 13. Proposed API Contract (NOT CURRENTLY IMPLEMENTED)

> **NOT CURRENTLY IMPLEMENTED.** Everything in this section is a proposal for future work. The current backend implements only the 9 routes in Section 7; the current frontend real adapter calls the non-existent `/shopping-requests` contract in Section 8.4.

### 13.1 Phase 1 integration contract (adapter over existing endpoints)

This does not add backend routes; it specifies the client adapter behavior and normalized result. The **adapter is NOT CURRENTLY IMPLEMENTED**.

**Existing backend requests used by the proposed adapter (CURRENTLY IMPLEMENTED endpoints):**

```http
POST /api/request
Content-Type: application/json

{ "text": "خرید هدیه مادر با ۵۰۰ هزار تومان" }
```

```json
{ "sessionId": "uuid", "state": "UNDERSTAND" }
```

```http
GET /api/state?sessionId=uuid
```

Response: `ShoppingAgent.view(session)` JSON (Section 6.3).

**Proposed normalized frontend result (NOT CURRENTLY IMPLEMENTED by real adapter):**

```ts
// Existing frontend types; adapter must produce this shape.
type ShoppingResponse = {
  products: RecommendedProduct[];
  events: AgentEvent[];
};
```

Proposed real-adapter mapping:

```json
{
  "products": [
    {
      "id": "123456",
      "name": "عنوان محصول",
      "description": "خلاصهٔ تأییدشدهٔ جزئیات یا حذف‌شده",
      "priceLabel": "۴٬۸۰۰٬۰۰۰ ریال",
      "imageUrl": "https://...",
      "productUrl": "https://basalam.com/.../product/123456",
      "sellerName": "نام فروشنده"
    }
  ],
  "events": [
    {
      "id": "<sessionId>-progress-0",
      "type": "progress",
      "message": "درخواست شما دریافت شد. در حال تحلیل و جست‌وجو...",
      "timestamp": "2026-12-30T10:00:00.000Z",
      "status": "completed",
      "metadata": {
        "source": "backend-progress",
        "sessionId": "<sessionId>",
        "progressIndex": 0
      }
    }
  ]
}
```

Notes:
- `price` is intentionally omitted because `priceRaw` is IRR and the frontend treats numeric `price` as Toman; `priceLabel` carries the backend’s rial display.
- `timestamp` is the client observation time in Phase 1 synthesis, not a backend event timestamp.
- `events` are emitted incrementally through `onEvent` as progress grows, then returned in the final `ShoppingResponse`.

### 13.2 Optional backend extension: structured events in `GET /api/state` (NOT CURRENTLY IMPLEMENTED)

Proposed additive field on the existing `view()` response (legacy `progress` retained):

```json
{
  "sessionId": "uuid",
  "state": "PRESENT",
  "events": [
    {
      "id": "evt-1",
      "type": "request_received",
      "message": "درخواست شما دریافت شد. در حال تحلیل و جست‌وجو...",
      "timestamp": "2026-12-30T10:00:00.000Z",
      "status": "completed",
      "metadata": {}
    }
  ]
}
```

Proposed semantics (not implemented):
- `id`: stable per session event ID.
- `type`: stable event category (e.g. request received, search, detail check, recommendation ready, error); exact taxonomy to be agreed.
- `message`: user-safe Persian message.
- `timestamp`: server-side ISO-8601 instant.
- `status`: `running` / `completed` / `failed`; running event updated/replaced by ID on completion.
- `metadata`: optional non-sensitive fields (no prompts, secrets, personal data).
- `progress` remains for the legacy embedded UI; no removal of existing fields.
- No SSE/WebSocket is required for this extension; polling continues to work.

### 13.3 Optional backend facade: `POST /api/shopping-requests` (NOT CURRENTLY IMPLEMENTED; not recommended for Phase 1)

If a synchronous frontend-compatible contract is later required:

```http
POST /api/shopping-requests
Content-Type: application/json

{ "query": "متن درخواست" }
```

```json
{
  "products": [ /* RecommendedProduct[] */ ],
  "events": [ /* AgentEvent[] */ ]
}
```

Caveats (why not first):
- The agent is asynchronous and can take tens of seconds (soft 45 s / hard 90 s deadlines); a blocking request would delay response and lose live progress unless streaming is added.
- It would duplicate/wrap session lifecycle and require new backend tests while the existing session API already fits polling.
- The frontend already has an adapter seam; changing the adapter is smaller and lower risk.
- If implemented later, it should reuse `ShoppingAgent`/session logic and map events with accurate statuses rather than inventing a parallel pipeline.

### 13.4 Clarification contract (existing endpoints, frontend UI NOT CURRENTLY IMPLEMENTED)

- Backend currently exposes `awaitingUser`, `assistantMessage` (question), and `progress` containing the waiting message in `GET /api/state`.
- Reply uses existing `POST /api/reply` with `{ "sessionId": "...", "text": "..." }` → `{ "ok": true }`, then polling resumes.
- Proposed Phase 2 frontend: show `assistantMessage` as a question with an input; submit reply; keep existing events/products. This requires frontend state/UI changes, not a new backend endpoint.
- `pendingQuestion` / `pendingQuestionId` are internal session fields not projected in `view()`; frontend should rely on `assistantMessage` unless backend later adds a dedicated field (**NOT CURRENTLY IMPLEMENTED**).

---

## 14. Purchase Boundary

### 14.1 Current state

| Layer | Current behavior |
|---|---|
| Frontend UI | Each product card has “خرید این محصول” button; click calls `requestPurchase(product)` → `purchaseProduct(product)` placeholder. Notice keyed by `product.id`. No global purchase button. |
| Frontend purchase service | `PURCHASE_AVAILABLE = false`; `purchaseProduct` returns `{status: "unavailable", productId, message: "امکان خرید این محصول به‌زودی فعال می‌شود؛ ..."}`. No fetch/API call, no simulation of purchase. |
| Frontend product link | “مشاهده در باسلام” opens the validated Basalam product URL in a new tab; this is navigation only, not purchase. |
| Backend checkout/payment | `POST /api/select`, `/api/refresh-checkout`, `/api/confirm`, `/api/verify` exist and are used by legacy UI; `CHECKOUT_MODE=manual` default; real payment fail-closed unless `ENABLE_REAL_PAYMENT=true` plus max amount/driver/callback; mock mode simulates checkout with zero writes. |
| Backend recommendation invariant | Recommendations require detail-confirmed `is_saleable=true`; this is product eligibility evidence, not a purchase guarantee or checkout integration. |

### 14.2 Integration boundary for this milestone

1. **Do not connect** the frontend purchase button to `/api/select` or any checkout/payment endpoint.
2. **Do not enable** real payment settings or expose payment tokens/settings to the browser.
3. **Do not implement** any new purchase endpoint or purchase state in frontend as part of search integration.
4. Keep `PURCHASE_AVAILABLE=false` and the isolated placeholder behavior intact.
5. Document in UI/verification that purchase is intentionally unavailable; only product discovery/recommendations are integrated.

### 14.3 Future purchase milestone prerequisites (separate approval required)

- Explicit product-selection UX and user confirmation flow bound to backend session/invoice/confirmation guards.
- Review of manual checkout requirements (user adds to cart/creates unpaid order externally; backend reads matching invoice) and real-payment safety settings.
- Decision on whether/how to expose checkout states and payment confirmation in the React UI without weakening backend guards.
- CORS/same-origin/session persistence/auth considerations for checkout endpoints.
- Dedicated tests and manual verification; no purchase work in the search-integration phases.

---

## 15. Verification Checklist

### 15.1 Verification of this audit/report milestone

- [x] Audited actual Java and React source files (not class names/README assumptions).
- [x] Confirmed actual backend route inventory: 9 total (2 static + 7 `/api/*`).
- [x] Confirmed no `POST /api/shopping-requests` exists in backend.
- [x] Confirmed frontend real contract differs from backend and purchase is placeholder-only.
- [x] Only created `reports/FRONTEND_BACKEND_INTEGRATION_MASTER_PLAN.md`.
- [x] No Java, TypeScript/React, config, dependency, test, or existing report files modified.
- [x] No commit made.

### 15.2 Future implementation verification (for later milestones; not executed now)

**Static checks:**
- `cd frontend && npm run typecheck`
- `cd frontend && npm run build`
- `mvn test` (if any backend change is later made; Phase 1 requires no backend change)

**Mock regression:**
- Default mock mode still shows mock badge, 8-step live timeline, mock products, empty state, per-product placeholder purchase notices, and no network calls.

**Real-mode integration (backend running with valid LLM/Basalam config):**
- `VITE_AGENT_MODE=real`, `VITE_API_BASE_URL=/api`; Vite proxy reaches `127.0.0.1:8080`.
- Submit Persian request → `POST /api/request` with `text` → sessionId → polling starts.
- Live timeline updates from progress messages; timestamps render; no duplicate/missing events under normal (<100 progress) runs.
- Completed recommendations render with correct Persian title, rial `priceDisplay` label, image fallback, seller, validated Basalam link; no numeric Toman mislabeling.
- No recommendations → completed empty state “محصول مناسبی پیدا نشد”.
- Backend failure (`state: FAILED` / `error`) and backend down/network failure show Persian error and failed event; no infinite polling.
- Clarification case (`awaitingUser`) is handled explicitly (Phase 1 clear error or Phase 2 reply UI); no hang.
- Abort/new request stops old polling and ignores stale responses (requestId guard in hook).
- `GET /api/state` 404 (backend restart/session eviction) surfaces error.
- Browser network tab shows same-origin `/api/*` calls; no CORS errors; no secrets/tokens in frontend bundle or requests.
- Purchase click still shows placeholder notice; no request to `/api/select`, `/api/refresh-checkout`, `/api/confirm`, or `/api/verify`.

**Git/scope check:**
- `git status --short` shows only intended files for the future milestone; no accidental report/config/test edits.

---

## 16. Unknowns — Requires further investigation

1. **Live LLM/Basalam availability:** README reports FreeModel/Basalam live connectivity not verified in the build environment; current live behavior/latency/error rates are **UNKNOWN — Requires further investigation**.
2. **Typical progress volume:** whether real requests ever exceed the 100-entry progress cap (causing oldest-message eviction) is **UNKNOWN — Requires further investigation**.
3. **Deployment topology:** whether production will use same-origin reverse proxy, backend serving built React assets, or backend CORS support is **UNKNOWN — Requires further investigation**.
4. **Price presentation decision:** whether the product should display backend rial labels as-is (recommended for accuracy) or convert to Toman with explicit UX/labeling is **UNKNOWN — Requires further investigation**.
5. **Description content:** whether cards should show detail-confirmed `summary` only or backend should expose full `description` in `view()` is **UNKNOWN — Requires further investigation**.
6. **Clarification UX scope:** whether Phase 1 may reject clarification-required requests or must include reply UI immediately is a product decision **UNKNOWN — Requires further investigation**.
7. **Additional product metadata in UI:** whether `reason`, `rating`, `reviewCount`, availability evidence, variants/attributes should be displayed in cards or a detail view is **UNKNOWN — Requires further investigation**.
8. **Structured events requirement:** whether synthetic progress events are sufficient for acceptance or server-timestamped structured events (Section 13.2) are required is **UNKNOWN — Requires further investigation**.
9. **Session persistence/cleanup expectations:** retention/eviction behavior across restarts and concurrent users in real use is **UNKNOWN — Requires further investigation** (current code is in-memory with opportunistic cleanup).
10. **`BASALAM_PRICE_UNIT` vs hardcoded RIAL in `view()`:** config supports `RIAL|TOMAN|UNKNOWN`, but `view()` always labels RIAL; whether this is intentional final behavior or an inconsistency is **UNKNOWN — Requires further investigation**.
11. **`GET /v1/customer-orders/{id}` allow-list rule:** present in `AllowList` but no `BasalamApi` method currently invokes it; whether it is reserved for future verification is **UNKNOWN — Requires further investigation**.
12. **Purchase integration requirements:** manual vs mock checkout expectations, real payment readiness, and whether React UI will replace legacy checkout UI are **UNKNOWN — Requires further investigation**; explicitly deferred to a separate milestone.

---

## 17. Implementation Roadmap (at end)

> This roadmap is planning only; no code is changed by this report. Each phase ends with verification and explicit scope review.

| Phase | Goal | Scope / likely files | Exit criteria |
|---|---|---|---|
| **Phase 0 — Decisions & freeze** | Confirm integration decisions before coding | Product/engineering decisions: Phase 1 event synthesis accepted; price label policy (rial); Phase 1 clarification behavior; same-origin `/api` proxy; purchase remains disabled. No code. | Decisions recorded; no open blocker for Phase 1. |
| **Phase 1 — Real adapter over existing async API** | Connect frontend real mode to existing backend search/recommendation flow with no backend changes | `frontend/src/services/agentApi.ts` (and/or new adapter module), possibly small type additions if needed; reuse `types/agent.ts`, `useShoppingAgent.ts`; update `frontend/README.md`/`.env.example` guidance only if approved (not in this report). Implement: `POST /api/request {text}`, poll `/api/state`, progress→events synthesis, product mapping (`priceDisplay→priceLabel`, `title→name`, `summary→description`, `vendor→sellerName`, `productUrl ?? ''`), error/timeout/abort handling, `awaitingUser` explicit handling, no purchase changes. | `npm run typecheck` + `npm run build` pass; mock regression passes; real-mode manual verification passes with backend; no backend/config/test changes required; purchase still placeholder; git diff limited to intended frontend files. |
| **Phase 2 — Clarification & UX parity** | Support backend’s one clarifying question and polish real-mode UX | Frontend: reply UI for `awaitingUser` using `assistantMessage` + `POST /api/reply {sessionId,text}`, resume polling; optional display of `reason`/rating/availability if approved; deployment guidance for same-origin serving/proxy. Backend only if a dedicated question field is desired (**NOT CURRENTLY IMPLEMENTED**). | Clarification request completes end-to-end; timeline/history correct; errors and abort still clean; no purchase wiring. |
| **Phase 3 — Optional backend structured events** | Improve timeline fidelity if Phase 1 synthetic events are insufficient | Backend (only if approved): add structured event list to `AgentSession`/`ShoppingAgent.view()` and tests; keep `progress` for legacy UI. Frontend consumes `events` when present, falls back to synthesis. Optional `POST /api/shopping-requests` facade only if separately justified. | Existing backend tests + new tests pass; legacy UI unaffected; frontend timeline uses accurate server timestamps/statuses; no breaking change to existing `/api/state` fields. |
| **Phase 4 — Separate purchase milestone (future, not part of this integration)** | Wire product selection/checkout/payment safely if approved later | Explicitly separate approval and design: frontend selection/confirmation UI, backend checkout/payment endpoints and guards review, real-payment gating, manual checkout instructions, safety tests. Must not be started as part of Phases 1–3. | Dedicated purchase plan, safety review, and tests; real payment remains fail-closed until explicitly enabled and verified. |

### Phase 1 task checklist (when implementation is later approved)

1. Implement real-mode adapter using existing `/api/request` + `/api/state` polling through same-origin `/api`.
2. Add progress→event synthesis with stable IDs and hook-compatible `onEvent` updates.
3. Map recommendations to `RecommendedProduct` with correct rial labeling and URL handling.
4. Handle `state === PRESENT`, `state === FAILED`/`error`, `awaitingUser` (explicit Phase 1 behavior), HTTP 4xx/5xx, network failure, abort, and client timeout.
5. Keep mock adapter isolated and default; keep mock badge behavior.
6. Keep `purchaseApi.ts` placeholder and `PURCHASE_AVAILABLE=false`; verify no checkout/payment endpoint is called.
7. Run `npm run typecheck`, `npm run build`, mock manual checks, and real-mode manual checks against a configured backend.
8. Confirm only intended frontend files changed; no backend/config/test/report modifications unless separately approved; no commit unless requested.

---

*End of master plan.*
