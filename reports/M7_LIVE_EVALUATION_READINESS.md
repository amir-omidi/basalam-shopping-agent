# M7 — Live Environment Readiness Audit

| | |
|---|---|
| **Date** | 2026-12-30 |
| **Milestone** | M7 — Live Environment Readiness Audit (pre-flight for the first controlled live evaluation) |
| **Status** | **Readiness audit complete for the inspected local state. Live LLM and Basalam behavior is unverified by design; no live requests were made.** |
| **Repository** | `C:\Users\Amirhossein\IdeaProjects\basalam-shopping-agent` |
| **Baseline** | `main`, HEAD `6f3cf1db10274c0c211ae6b356107bc42154aef5` (`feat: complete milestone 6 intelligent product selection`); working tree clean before this report was written. |
| **Constraints preserved** | No live LLM, Basalam, cart, checkout, order, or payment calls; no production code, tests, fixtures, configuration, dependencies, or Git history changed; no secrets printed, copied, or included in this report; no commit, branch change, reset, clean, stash, or revert. |

---

## 1. Verified Git Baseline and Working-Tree State

- Branch: `main`.
- HEAD: `6f3cf1db10274c0c211ae6b356107bc42154aef5` — `feat: complete milestone 6 intelligent product selection`.
- `git status --short`: empty (clean working tree, no staged changes) at audit start.
- Latest commit history inspected: `6f3cf1d` (M6), `dab9e4a` (M5), `8981005` (M4.1).
- `.env` exists in the repository root, is Git-ignored (`.gitignore` contains `.env` / `.env.*` with `!.env.example`), and is not tracked.
- Real process environment was checked against the `.env` keys: no current process environment variable overrides the `.env` values for the inspected keys. This is true for the audit shell only; a different shell/process could override `.env` because real environment variables take precedence in `AppConfig`.
- Offline build and help execution verified during this audit:
  - `mvn -o -q -DskipTests compile` → succeeded (`COMPILE_OK`).
  - `mvn -o -q compile exec:java "-Dexec.args=--help"` → printed usage only, no network call, no server started.
- Local port `8080` had no listener (`Get-NetTCPConnection -LocalPort 8080` returned nothing).
- No application server was started, and no `connectivity`, `auth-check`, `probe`, or live test was executed.
- This audit adds only `reports/M7_LIVE_EVALUATION_READINESS.md` and an M7 entry in `reports/log.md`.

---

## 2. LLM Readiness

### 2.1 Effective non-secret configuration (from `.env`)

| Setting | Effective value |
|---|---|
| `LLM_PROVIDER` | `freemodel` |
| `FREEMODEL_BASE_URL` | `https://freemodel.in/v1` |
| `FREEMODEL_MODEL` | `glm-5.3-flash` |
| `FREEMODEL_API_KEY` | **present** in `.env` (non-empty, no whitespace, `fm_` prefix); value not read into this report or printed |
| `LLM_API_KEY` | absent / empty (not used with `freemodel`) |
| `LLM_TIMEOUT_MS` | `60000` |
| `MAX_LLM_ROUNDS` | `6` |
| `MAX_TOOL_CALLS_PER_ROUND` | unset → default `8` |
| `MAX_CONCURRENT_TOOL_EXECUTIONS` | unset → default `5` |
| `TOOL_EXECUTION_QUEUE_CAPACITY` | unset → default `8` |
| `SEARCH_SOFT_DEADLINE_MS` | `45000` |
| `SEARCH_HARD_DEADLINE_MS` | `90000` |

### 2.2 Configuration loading and provider wiring (verified by static inspection)

- `AppConfig.fromEnv()` loads `.env` first, then real environment variables override it.
- `LLM_PROVIDER` defaults to `freemodel`. For `freemodel`, the `FREEMODEL_*` variables are used; for `openai-compatible`, the `LLM_*` variables are used. `LlmProviders.create` rejects an unsupported provider.
- Startup warnings (`Main.printStartupWarnings`) print provider, model, base URL, and only whether the API key is `configured (hidden)` or `NOT CONFIGURED`; they never print the key. `AppConfig.toString()` redacts API keys and tokens.
- `Main` normal startup constructs the HTTP API client, LLM client, checkout gateway, payment service, agent, and local web server. **It performs no network calls during startup.**
- `LlmProviders.create` with `LLM_PROVIDER=freemodel` creates the OpenAI-compatible FreeModel client. The configured model and key are passed only to the configured provider client.

### 2.3 Request shape, tool calling, timeouts, and error handling (verified by static inspection)

- Requests go to `POST https://freemodel.in/v1/chat/completions` with `model`, serialized `messages`, `tools`, `tool_choice` (default `auto`), and optional `response_format`. Authentication uses `Authorization: Bearer <FREEMODEL_API_KEY>`.
- Message history supports `system`, `user`, `assistant` (including `content: null` and `tool_calls`), and `tool` messages with `tool_call_id`.
- Tool definitions are the typed agent tools; multiple tool calls in one assistant response are supported. Missing tool-call IDs are synthesized; duplicate explicit IDs are rejected; malformed responses/tool calls are validated.
- Connect/request timeouts are configured; the LLM request timeout is clamped to configured and remaining search-budget time.
- There is **no automatic LLM retry** and no silent provider/model fallback.
- Provider errors are categorized for 401, 402, 403, 404, 429, 5xx, and timeouts/network failures; API key / `Bearer` strings are redacted from error text, and raw provider response bodies are not attached to exceptions.
- The explicit `FreeModelConnectivityCheck` (`connectivity` subcommand) runs, only when invoked:
  - `GET /v1/models` (skipped if HTTP 403 scope denial),
  - a minimal chat completion,
  - a two-round `ping` tool-calling probe.
  It prints the selected model and base URL and redacted errors, not the API key. It is not called during normal startup.

### 2.4 LLM readiness verdict

- **Statically ready to launch:** provider/model/base URL/key presence are configured; client and tool-calling code paths compile and are covered by offline tests; startup needs no network.
- **Not live-verified:** reachability of `freemodel.in`, acceptance of `glm-5.3-flash`, quota/rate state, and actual tool-calling behavior of the live model are unverified because no live request was made.
- **Known live risk:** provider-side quota exhaustion (402), rate limiting (429), auth/scope errors (401/403), invalid model (404), or gateway timeouts would surface as sanitized `LlmException` errors. The app will not switch provider or model automatically.

---

## 3. Basalam Readiness

### 3.1 Effective non-secret configuration (from `.env`)

| Setting | Effective value |
|---|---|
| `BASALAM_BASE_URL` | `https://openapi.basalam.com` |
| `BASALAM_ACCESS_TOKEN` | **present** in `.env` (non-empty, no whitespace); value not read into this report or printed |
| `BASALAM_TOKEN` | absent / empty (legacy fallback unused) |
| `BASALAM_REFRESH_TOKEN` | **present** in `.env`, but loaded and **unused** (no refresh endpoint documented/implemented) |
| `BASALAM_PRICE_UNIT` | `UNKNOWN` |
| `CHECKOUT_MODE` | `manual` |
| `ENABLE_REAL_PAYMENT` | `false` |
| `MAX_PAYMENT_AMOUNT` | `0` |
| `BASALAM_PAY_DRIVER` | empty |
| `BASALAM_PAYMENT_CALLBACK` | empty |
| `HTTP_CONNECT_TIMEOUT_MS` | `10000` |
| `HTTP_REQUEST_TIMEOUT_MS` | `20000` |
| `HTTP_MAX_RETRIES` | `2` |
| `MAX_UNIQUE_PRODUCTS` | `100` |
| `COMPACT_RECORDS_LIMIT` | `20` |
| `MAX_DETAIL_FETCHES` | `5` |
| `MAX_RECOMMENDATIONS` | `3` |
| `PORT` | `8080` |
| `PAYMENT_LOG_PATH` | `payment-attempts.log` |

### 3.2 Auth configuration and checks (verified by static inspection)

- `BASALAM_ACCESS_TOKEN` is canonical; legacy `BASALAM_TOKEN` is an empty fallback.
- Missing-token guard applies to authenticated user endpoints (`/v1/users/me`, wallet) before any HTTP call.
- `HttpBasalamApi` sends `Authorization: Bearer <token>` only when a token is present; line breaks in the header are rejected; redirects are never followed (`followRedirects(NEVER)`).
- The explicit read-only `auth-check` subcommand (`BasalamAuthCheck`) calls `GET /v1/users/me` with `with-out-vendor=true`, prints the user ID on success, and prints only a redacted failure otherwise. It is not called during normal startup.
- `BASALAM_REFRESH_TOKEN` is inert; an expired access token cannot be refreshed in-app. A 401 fails closed as `AUTH`.
- Startup in manual mode warns if the token is missing, but with the current `.env` a token is present (presence only, not live validity).

### 3.3 Allow-listed endpoints and contract alignment (verified against `reports/openai_document.json`)

The Basalam allowlist contains:

| Endpoint | Method | Role | OpenAPI / contract notes |
|---|---|---|---|
| `/v1/products/search` | `POST` | Search (read-only despite POST) | Request schema documented (`q`, `rows`, `start` plus optional filters). **200 response schema is empty/untyped**; parser is permissive. App sends exactly `{q, rows, start}`. |
| `/v2/products` | `GET` | Listing fallback / cursor continuation | `product_title`, `per_page`, `sort=id:desc`, optional `cursor` documented; response (`data`, `next_cursor`, `per_page`, `result_count`) documented. Parser requires only valid `data`/`next_cursor`; metadata is not validated as mandatory. Used once after a recognized empty search response, and for explicit LLM-chosen cursor pages only; never auto-crawls; `start` is never mapped to `cursor`. |
| `/v1/products/{id}` | `GET` | Product detail | Detail schema documents `is_saleable`, `attributes`, `attribute_groups`, variants, description, primary price, opaque `discount`, `has_selectable_variation`, summary. Detail-only fields stay `null` for search/list responses. |
| `/v1/categories` | `GET` | Categories | Nested category parsing implemented; live shape not verified. |
| `/v1/shipping/profile-products/{id}/shipping-info` | `GET` | Shipping info | Documented response `shipping_31211b_PublicProductZonesResponse`; parser reads `shipping_zones`, `free_shipping_zones`, and related fields; live shape not verified. |
| `/v1/users/me` | `GET` | Identity/auth check | `HTTPBearer` documented; read-only. |
| `/v1/users/{id}/balance` | `POST` | Wallet balance (read-only despite POST) | Parsed permissively; live shape not verified. |
| `/v1/baskets` | `GET` | Active basket | Called with `refresh=false`; response schema empty/untyped; parsed permissively; live shape not verified. |
| `/v1/invoices/unpaid` | `GET` | Unpaid/payable invoice read | Response shape partially documented; permissive parser. |
| `/v1/invoices/payable` | `GET` | Payable invoice read | Response shape partially documented; permissive parser. |
| `/v1/customer-orders` | `GET` | Customer orders read | Response shape partially documented; permissive parser. |
| `/v1/customer-orders/{id}` | `GET` | Customer order detail read | Response shape partially documented; permissive parser. |
| `/v1/invoices/{id}/payments` | `POST` | **Mutating payment** | Only write endpoint in the allowlist. Not an LLM tool. Called only by `ManualCheckoutGateway.pay` when `config.realPaymentReady()` is true; `safeRead=false` so no retry. |

No cart-add, order-create, or other write endpoint is allow-listed; none is documented in the OpenAPI document for those operations.

### 3.4 HTTP behavior and parsing (verified by static inspection)

- Timeouts: connect `HTTP_CONNECT_TIMEOUT_MS`, request `HTTP_REQUEST_TIMEOUT_MS`.
- Retries only for `safeRead` calls on 429/5xx, up to `HTTP_MAX_RETRIES` with backoff, respecting cancellation/deadlines. The payment mutation is never retried.
- Error mapping: 401 → `AUTH`, 403 → `FORBIDDEN`, other non-2xx → `HTTP`, plus `TIMEOUT`, `NETWORK`, `CANCEL`/interrupted handling, `PARSE`, `NOT_ALLOWED`, `CONFIG`. Error messages omit response bodies and tokens.
- Search parsing is permissive because the search 200 schema is undocumented; a recognized empty successful response triggers at most one bounded `GET /v2/products` fallback.
- Detail parsing is detail-only for `is_saleable`, `attributes`, and `attribute_groups`; invalid/partial attributes/groups are skipped; `discount` is passed through as an opaque JSON object.
- Invoice/order/basket/wallet/shipping response shapes have permissive fallbacks because the contract is empty or only partially documented.

### 3.5 Basalam readiness verdict

- **Statically ready:** base URL, access-token presence, allowlist, auth headers, timeouts, retry policy, and read-only search/detail paths are implemented and compile.
- **Not live-verified:** DNS/TLS/connectivity to `openapi.basalam.com`, token validity/scopes, actual search/detail/category/shipping response shapes, pagination/fallback behavior, and invoice/order/basket/wallet shapes.
- **Historical evidence (not current reachability):** `reports/PHASE0_REPORT.md` records that on 2026-12-28 all attempted `openapi.basalam.com` calls timed out at connect (`POST /v1/products/search`, `GET /v1/users/me`, `GET /v1/baskets`, `GET /v1/invoices/unpaid`, `GET /v1/invoices/payable`); wallet was skipped; no response shapes were verified then; `BASALAM_TOKEN` was not configured at that time. This audit did not re-test reachability.
- **Currency unit:** `BASALAM_PRICE_UNIT=UNKNOWN`; amounts are shown without Toman/Rial conversion and budget/price handling cannot rely on a confirmed unit. This should be confirmed before trusting budget-sensitive live results.

---

## 4. Safety and Cost Controls, and Concrete Risks

### 4.1 Verified controls

- **Search funnel and cost bounds:**
  - `MAX_LLM_ROUNDS=6` caps LLM loop rounds.
  - `MAX_TOOL_CALLS_PER_ROUND=8` caps tool calls accepted per round; excess calls receive a tool-limit error.
  - Shared bounded tool executor: `MAX_CONCURRENT_TOOL_EXECUTIONS=5`, `TOOL_EXECUTION_QUEUE_CAPACITY=8`; queue overflow returns an error rather than unbounded work.
  - `MAX_UNIQUE_PRODUCTS=100` distinct-product cap, checked before scheduling new uncached searches and again during apply/dedupe; repeated cached/in-flight calls do not consume new IDs, and results beyond the cap are not processed.
  - `COMPACT_RECORDS_LIMIT=20` compact records exposed to the LLM.
  - `MAX_DETAIL_FETCHES=5`; `MAX_RECOMMENDATIONS=3`.
  - Soft deadline `45000 ms` (finish with best found so far), hard deadline `90000 ms` (cancel search phase). User waiting time does not count. Cancellation propagates to HTTP waits and executor tasks.
  - Detail/category/shipping/search caches are per-session and cleared on session reset; cursor pages have distinct cache keys; errors/cancellations are not cached as success.
- **LLM loop and tool safety:**
  - Every tool argument is validated against strict schemas (`additionalProperties=false`); unknown tools/arguments are rejected.
  - Only read-only/UI-control tools are exposed: `search_products`, `list_categories`, `get_product_details`, `get_shipping_info`, `ask_user`, `recommend`. Payment/write operations are not LLM tools.
  - `recommend` requires detail-confirmed `is_saleable=true`; unconfirmed/unknown/false saleability is rejected, and a rejected batch does not partially mutate recommendations.
  - Final assistant text only comes from a terminal `stop` response or controlled fallback/clarification text; intermediate `tool_calls` content is never presented as the final answer. Deterministic fallback recommends only detail-confirmed saleable candidates and otherwise returns an honest Persian message.
  - Prompt treats seller text (titles, descriptions, attributes, groups, variant properties) as untrusted data and requires uncertainty for missing fields.
- **Web/UI and session safety:**
  - Server binds `127.0.0.1` only.
  - Request body max 64 KB; user text max 2000 chars.
  - Per-session single-operation claim rejects concurrent conflicting operations (HTTP 409).
  - Session map prunes only idle sessions older than 30 minutes once the map exceeds 50 sessions.
  - Error responses are sanitized via `ErrorSanitizer`; CSP/no-store/nosniff headers are set.
- **Checkout/payment fail-closed state:**
  - `CHECKOUT_MODE=manual` selects `ManualCheckoutGateway` (real API reads + link/instructions), not mock.
  - `beginCheckout` only returns a product link and manual instructions; no write call.
  - `loadInvoiceForProduct` and `loadWalletBalance` are reads (`GET /v1/invoices/unpaid`, `/v1/invoices/payable`, `/v1/users/me`, `POST /v1/users/{id}/balance`).
  - The only write call is `createPayment` → `POST /v1/invoices/{id}/payments`, reachable only when `config.realPaymentReady()` is true.
  - Current config is fail-closed: `ENABLE_REAL_PAYMENT=false`, `MAX_PAYMENT_AMOUNT=0`, `BASALAM_PAY_DRIVER` empty, `BASALAM_PAYMENT_CALLBACK` empty. `PaymentService` additionally guards exact invoice/amount/product confirmation, 15-minute TTL, duplicate/blocking attempt log, positive amount and configured max/budget, removes confirmation before calling, logs the attempt before payment, and never auto-retries.
  - `/api/confirm` and `/api/verify` endpoints exist in manual mode, but real payment is rejected in the current configuration.
- **Secrets and logging:**
  - Startup prints no secret values; `AppConfig.toString()` redacts tokens/keys.
  - `BasalamAuthCheck` prints user ID on success and redacted failure, not token/raw profile.
  - `FreeModelConnectivityCheck` redacts API key/`Bearer` in errors and prints no key; it does print model/base URL and may print bounded sanitized provider error detail or model response content.
  - `HttpBasalamApi` does not attach Jackson exception messages (which can include response-body snippets) to parse errors; HTTP error messages omit response bodies/tokens.
  - `PaymentAttemptLog` stores no secrets or personal data.

### 4.2 Concrete risks and limitations

1. **Live service reachability is unverified.** No current live LLM or Basalam call has been made. The prior Phase 0 probe saw connect timeouts to Basalam; FreeModel reachability is entirely untested live.
2. **Live LLM tool-calling quality is unverified.** The model may fail to emit valid tool calls, emit malformed arguments, choose poor queries, ignore tool descriptions, or stop prematurely. Invalid calls are rejected safely but can waste rounds/cost.
3. **Search response shape is undocumented.** `POST /v1/products/search` has an empty 200 schema; the permissive parser and `GET /v2/products` fallback are based on documentation for the listing endpoint, not on observed live search responses. Live search may return a different shape and yield empty/parsed-empty results.
4. **Basalam authenticated and transactional shapes are partially undocumented.** `/v1/baskets`, invoices, orders, wallet, and payment responses have empty or partial schemas and permissive parsers; live verification is needed before relying on checkout/invoice matching.
5. **Currency unit is unknown.** `BASALAM_PRICE_UNIT=UNKNOWN`; live prices cannot be safely interpreted as Toman or Rial, and budget filtering may behave differently than a user expects until the unit is confirmed.
6. **Token lifecycle:** `BASALAM_ACCESS_TOKEN` validity is unverified; `BASALAM_REFRESH_TOKEN` is unused and no refresh endpoint is implemented, so token expiry requires manual replacement.
7. **Provider cost/quota:** LLM calls are bounded by 6 rounds, 8 tool calls/round, 90s hard deadline, and no retry, but a live session can still make multiple real LLM calls and up to 100 distinct-product searches plus detail/shipping reads. Provider 402/429 errors are possible.
8. **Explicit diagnostic commands are real network calls.** `connectivity`, `auth-check`, and especially `probe` must only be run deliberately. `probe` makes up to 12 read calls and writes/overwrites `reports/PHASE0_REPORT.md`; it should not be run as part of the first minimal scenario. `connectivity` may print bounded provider error detail or model response content (with secrets redacted).
9. **Local UI has no authentication.** Protection is loopback binding only; any local process/user able to reach `127.0.0.1:8080` could interact with the UI/API. Do not expose the port beyond loopback.
10. **Manual checkout endpoints exist in the UI.** Although payment is fail-closed, the UI still exposes select/refresh-checkout/confirm/verify controls; the first live scenario must stop before using them to guarantee no mutation path is exercised.
11. **Environment override risk:** because real environment variables win over `.env`, launching from a shell with different `LLM_PROVIDER`, `CHECKOUT_MODE`, `ENABLE_REAL_PAYMENT`, or token variables could change behavior. Verify startup output (which shows non-secret provider/model/checkout/payment status) before submitting a request.
12. **Real payment is not ready** and is out of scope for the first live scenario; do not enable `ENABLE_REAL_PAYMENT` or set `MAX_PAYMENT_AMOUNT`/pay driver/callback for this evaluation.

---

## 5. Read-Only Live Operations Available

### 5.1 Available through the agent UI/LLM flow (no writes)

- `search_products` → `POST /v1/products/search` (and at most one `GET /v2/products` fallback, or explicit LLM cursor page).
- `get_product_details` → `GET /v1/products/{id}` (bounded by `MAX_DETAIL_FETCHES=5`, cached per session).
- `list_categories` → `GET /v1/categories`.
- `get_shipping_info` → `GET /v1/shipping/profile-products/{id}/shipping-info`.
- `ask_user` and `recommend` are local agent/UI operations (no Basalam write).
- Final Persian recommendation output and UI state/progress (`GET /api/state`) are local.

### 5.2 Available through explicit read-only checks (only when deliberately invoked)

- `connectivity`: real FreeModel `/v1/models` (unless 403), minimal chat completion, and two-round tool-calling probe. Real LLM calls.
- `auth-check`: real `GET /v1/users/me` with `with-out-vendor=true`. Real Basalam read.
- Read-only Basalam endpoints present in code/allowlist for later checkout verification: `/v1/users/{id}/balance` (read-only POST), `/v1/baskets?refresh=false`, `/v1/invoices/unpaid`, `/v1/invoices/payable`, `/v1/customer-orders`, `/v1/customer-orders/{id}`. These are not needed for the first minimal search-only scenario.

### 5.3 Mutating operations (not part of first scenario; currently fail-closed)

- `POST /v1/invoices/{id}/payments` via `ManualCheckoutGateway.pay` / `PaymentService`, only if real payment is fully configured. Currently disabled (`ENABLE_REAL_PAYMENT=false`, `MAX_PAYMENT_AMOUNT=0`, empty pay driver/callback).
- No add-to-cart, order-creation, or other write endpoint is implemented or allow-listed.
- UI actions `/api/select`, `/api/refresh-checkout`, `/api/confirm`, `/api/verify` should be avoided during the first search-only live scenario.

---

## 6. Blockers Before the First Live Scenario

No code or configuration defect blocks a controlled read-only first run, but the following gates must be satisfied first:

1. **Explicit approval for live network calls.** None have been made yet; the first live step must be explicitly authorized.
2. **FreeModel preflight must pass.** Run the explicit `connectivity` check (after approval) and confirm chat completion succeeds and the model performs the two-round `ping` tool-calling probe. If it fails (auth, quota 402, rate 429, model 404, timeout, or no tool calls), stop before the UI scenario.
3. **Basalam connectivity/auth preflight must pass.** Run `auth-check` (after approval) and confirm `GET /v1/users/me` succeeds. If it fails or times out (as in the historical Phase 0 probe), resolve network/token/scope issues before the UI scenario.
4. **Confirm or explicitly accept currency-unit uncertainty.** `BASALAM_PRICE_UNIT=UNKNOWN`; either confirm the unit or avoid budget-dependent conclusions in the first run.
5. **Keep real payment fail-closed and avoid mutation controls.** Verify startup prints `Checkout mode: manual (real API)` and `Real payment enabled: no (fail-closed)`, and do not use select/refresh-checkout/confirm/verify/pay.
6. **Confirm launch environment.** Launch from a shell where no overriding LLM/Basalam/payment variables are set; verify startup output matches the intended non-secret configuration. Confirm port `8080` is free (currently verified free).

---

## 7. Exact Recommended First-Run Procedure

This procedure is **read-only**: it uses real LLM and real Basalam search/detail reads only and stops before any selection, checkout, confirmation, or payment action.

### Step 0 — Preconditions (no network)

1. Confirm working tree and baseline:
   - `git status --short` (expect only the M7 report/log if still uncommitted).
   - Confirm `.env` exists and remains Git-ignored; never print its secret values.
2. Confirm port `8080` is free and no stale app process is running.
3. Keep `.env` unchanged: `CHECKOUT_MODE=manual`, `ENABLE_REAL_PAYMENT=false`, `MAX_PAYMENT_AMOUNT=0`, `BASALAM_PAY_DRIVER`/`BASALAM_PAYMENT_CALLBACK` empty, `BASALAM_PRICE_UNIT=UNKNOWN`.

### Step 1 — Optional explicit read-only service preflights (real network; only after approval)

Run these separately and capture only redacted output:

```powershell
mvn -o -q compile exec:java "-Dexec.args=connectivity"
mvn -o -q compile exec:java "-Dexec.args=auth-check"
```

- `connectivity` must succeed (including tool-calling probe); `auth-check` must print a user ID without token leakage.
- If either fails, **stop** and diagnose; do not proceed to the UI scenario.
- Do **not** run `probe` (it makes up to 12 calls and rewrites `reports/PHASE0_REPORT.md`).
- Do **not** run gated live tests (`RUN_BASALAM_LIVE_TEST`, `RUN_FREEMODEL_LIVE_TEST`) for this minimal scenario.

### Step 2 — Start the app with the current `.env`

```powershell
mvn -o -q compile exec:java
```

Verify startup output contains:

- `LLM provider: freemodel`
- `LLM model: glm-5.3-flash`
- `LLM base URL: https://freemodel.in/v1`
- `LLM API key (FREEMODEL_API_KEY): configured (hidden)`
- `Real payment is disabled/fail-closed. Missing settings: ...`
- `NOTE: BASALAM_PRICE_UNIT is not confirmed; amounts are shown without a Toman/Rial conversion.`
- `Basalam shopping agent is running at http://127.0.0.1:8080`
- `Checkout mode: manual (real API)`
- `Real payment enabled: no (fail-closed)`

If any non-secret startup line differs (for example real payment appears enabled or the provider/model is unexpected), stop and fix the launch environment first.

### Step 3 — Open the local UI

- Open `http://127.0.0.1:8080` in the local browser. Keep it loopback-only; do not expose the port.

### Step 4 — Submit one simple Persian read-only shopping request

Use a simple, non-budget-constrained product request to avoid relying on the unconfirmed currency unit, for example:

- «یک ماگ سرامیکی ساده پیشنهاد بده»
- or «یک دفترچه یادداشت ساده معرفی کن»

Do not include personal data. Submit once and let the request complete.

### Step 5 — Observe the real flow

Confirm in the UI/progress and server logs:

1. The real LLM responds and emits at least one `search_products` tool call with a Persian query.
2. The real Basalam `POST /v1/products/search` call succeeds (or the documented empty-response fallback behavior is observed), and product candidates are parsed.
3. If the LLM chooses, bounded `get_product_details` (`GET /v1/products/{id}`) calls succeed and enrich candidates; any `get_shipping_info`/`list_categories` calls are also read-only.
4. The final output is a Persian recommendation/answer with reasons, grounded in returned data, respecting detail-confirmed `is_saleable=true` for recommendations and honest uncertainty where fields are missing.
5. No error indicates a credential/contract problem that requires stopping (e.g., 401/403 auth failures, timeouts, malformed search/detail shapes). Capture only redacted/sanitized error summaries if reporting failures.

### Step 6 — Stop without mutating

- Do **not** click select, refresh checkout, confirm, verify, or pay; do not call `/api/select`, `/api/refresh-checkout`, `/api/confirm`, `/api/verify`, or any payment path.
- Stop the app (`Ctrl+C`).
- Confirm no `payment-attempts.log` was created or changed by this read-only flow.
- Run `git status --short` to confirm no tracked files changed; check no unexpected files were created (apart from expected logs/reports if any).

### Step 7 — Record results

- Record timing, number of LLM rounds/tool calls, observed Basalam endpoints, and sanitized outcomes (no secrets, tokens, or raw personal data) for the first live evaluation report.
- If the run fails at any step, record the sanitized failure and do not broaden the scenario until the blocker is resolved.

---

## 8. Explicitly Unverified Items

The following were **not** verified in this audit and must not be assumed:

1. Current network reachability, TLS, or latency of `https://freemodel.in/v1` and `https://openapi.basalam.com`.
2. Validity, expiry, and scopes of `FREEMODEL_API_KEY` and `BASALAM_ACCESS_TOKEN`.
3. That `glm-5.3-flash` is currently available on FreeModel and supports the required OpenAI-compatible tool-calling flow.
4. Live LLM behavior: tool selection, argument validity, Persian query quality, number of rounds, and final Persian recommendation quality.
5. Live Basalam `POST /v1/products/search` response shape (undocumented 200 schema) and whether the parser yields expected candidates.
6. Live `GET /v2/products` fallback/cursor response shape and behavior.
7. Live `GET /v1/products/{id}` detail shape for `is_saleable`, `attributes`, `attribute_groups`, variants, `discount`, and price fields.
8. Live `GET /v1/categories` and `GET /v1/shipping/profile-products/{id}/shipping-info` response shapes.
9. Live `/v1/users/me`, wallet balance, basket, unpaid/payable invoice, and customer-order response shapes and auth/scope results.
10. The actual currency unit of product, invoice, and wallet amounts (`BASALAM_PRICE_UNIT=UNKNOWN`).
11. Whether the current access token can be used for authenticated endpoints without refresh, and behavior on token expiry.
12. Any live payment behavior; real payment is currently disabled/fail-closed and was not exercised or verified.
13. Whether any live test or diagnostic command was run: none were run during this audit.

---

## 9. Audit Verification Summary

- Offline compile: `mvn -o -q -DskipTests compile` → succeeded.
- Offline help: `mvn -o -q compile exec:java "-Dexec.args=--help"` → usage printed only.
- No live LLM, Basalam, cart, checkout, order, or payment requests made.
- No production code, tests, fixtures, configuration, dependencies, or Git history modified by this audit.
- Only report artifacts added/updated: `reports/M7_LIVE_EVALUATION_READINESS.md` and the M7 entry in `reports/log.md`.
