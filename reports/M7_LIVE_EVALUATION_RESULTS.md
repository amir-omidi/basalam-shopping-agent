# M7 — Controlled Live Evaluation Results (First Scenario)

| | |
|---|---|
| **Date** | 2026-12-30 |
| **Milestone** | M7 — Controlled Live Evaluation (first read-only end-to-end scenario) |
| **Status** | **Executed. Verdict: FAIL** — FreeModel connectivity/tool calling and Basalam authentication succeeded, and the app/LLM flow ran read-only, but real Basalam product search failed with a sanitized `PARSE` error (`Basalam response shape could not be parsed.`), so no products, details, or recommendations were obtained. |
| **Repository** | `C:\Users\Amirhossein\IdeaProjects\basalam-shopping-agent` |
| **Baseline** | `main`, HEAD `6f3cf1db10274c0c211ae6b356107bc42154aef5`; working tree contained only the M7 readiness report and M7 log entry before this run. |
| **Scope preserved** | Read-only scenario only. No basket, checkout, order, payment, or other mutation operation was invoked. No production code, tests, fixtures, configuration, dependencies, or Git history was modified. No secret values were printed or included. |

---

## 1. Scenario Name and Exact Persian Input

- **Scenario:** M7 first controlled live end-to-end read-only shopping request.
- **Exact user input submitted through the actual application HTTP interface (`POST /api/request`):**

> یه ماگ سرامیکی با طرح گیمینگ می‌خوام؛ اگر چند گزینه مناسب پیدا کردی، از بینشون مقایسه کن و بهترین گزینه‌ها رو پیشنهاد بده.

- Submitted via `POST http://127.0.0.1:8080/api/request` with JSON body `{"text": "<exact input above>"}`.
- The session was polled only via `GET /api/state?sessionId=<sessionId>`. No other application endpoint was called. In particular, `/api/select`, `/api/refresh-checkout`, `/api/confirm`, and `/api/verify` were never invoked.

---

## 2. Pre-Execution Checks

| Check | Result |
|---|---|
| Branch / HEAD | `main` / `6f3cf1db10274c0c211ae6b356107bc42154aef5` |
| Existing working-tree changes | Preserved: ` M reports/log.md`, `?? reports/M7_LIVE_EVALUATION_READINESS.md` |
| `.env` used | Present, Git-ignored, loaded by `AppConfig`; no process environment override for inspected keys |
| `ENABLE_REAL_PAYMENT` | `false` |
| `MAX_PAYMENT_AMOUNT` | `0` |
| Real-payment configuration | Unavailable: `BASALAM_PAY_DRIVER` empty, `BASALAM_PAYMENT_CALLBACK` empty, `ENABLE_REAL_PAYMENT=false`, `MAX_PAYMENT_AMOUNT=0` |
| Checkout mode | `manual` (real API reads + manual link/instructions); startup reported real payment disabled/fail-closed |
| Port 8080 | Free before launch |
| WebServer contract inspected | `POST /api/request` with `{"text": "..."}` returns `{sessionId, state}`; `GET /api/state?sessionId=...` returns session view. Purchase endpoints identified and avoided. |
| Secrets | Only presence/length of keys/tokens inspected; no secret values printed or recorded |

No safety precondition failed.

---

## 3. Controlled Connectivity Checks

### 3.1 FreeModel connectivity (`connectivity`) — SUCCEEDED

Executed with the existing explicit check:

```text
mvn -o -q compile exec:java "-Dexec.args=connectivity"
```

Sanitized observed output:

```text
FreeModel connectivity check
Provider: freemodel
Base URL: https://freemodel.in/v1
Model: glm-5.3-flash
API key: configured (hidden)
GET /v1/models: HTTP 200, 6 models, selected model present: true
Chat completion: OK — response=OK
Usage: prompt_tokens=28 completion_tokens=3 total_tokens=31
Tool calling round 1: OK — name=ping id=call_15afcbd41c3e39a29f079d96 arguments={"value":"ok"}
Tool calling round 2: OK — response=Connectivity check succeeded (ok: true).
RESULT: FreeModel connectivity VERIFIED.
```

- Actual chat completion succeeded.
- Actual tool-calling behavior succeeded through the two-round `ping` probe.

### 3.2 Basalam authentication (`auth-check`) — SUCCEEDED

Executed with the existing explicit read-only check:

```text
mvn -o -q compile exec:java "-Dexec.args=auth-check"
```

Sanitized observed output:

```text
Basalam authentication check
Base URL: https://openapi.basalam.com
BASALAM_ACCESS_TOKEN: configured (hidden)
WARNING: BASALAM_REFRESH_TOKEN is configured but unused; token refresh is not implemented because the API documentation does not define a refresh endpoint.
GET /v1/users/me: OK (user id returned; omitted from this report)
RESULT: Basalam authentication VERIFIED.
```

- Actual read-only authenticated request to `GET /v1/users/me` succeeded.
- `probe` was not run. Gated live test suites were not run.

---

## 4. Application Startup and Scenario Execution

Normal startup command:

```text
mvn -o -q compile exec:java
```

Sanitized startup output:

```text
LLM provider: freemodel
LLM model: glm-5.3-flash
LLM base URL: https://freemodel.in/v1
LLM API key (FREEMODEL_API_KEY): configured (hidden)
WARNING: BASALAM_REFRESH_TOKEN is configured but unused; token refresh is not implemented because the API documentation does not define a refresh endpoint.
Real payment is disabled/fail-closed. Missing settings: ENABLE_REAL_PAYMENT=true, MAX_PAYMENT_AMOUNT, BASALAM_PAY_DRIVER, BASALAM_PAYMENT_CALLBACK
NOTE: BASALAM_PRICE_UNIT is not confirmed; amounts are shown without a Toman/Rial conversion.
Basalam shopping agent is running at http://127.0.0.1:8080
Checkout mode: manual (real API)
Real payment enabled: no (fail-closed)
Payment attempt log: C:\Users\Amirhossein\IdeaProjects\basalam-shopping-agent\payment-attempts.log
```

Scenario timing and state observations (from `/api/state` polling):

- `POST /api/request` returned HTTP 200 with initial state `UNDERSTAND`.
- Polling observed `SEARCH_LOOP` (`busy=true`) for approximately 26 seconds, then `PRESENT` (`busy=false`).
- `error` remained `null`; `awaitingUser` remained `false`.
- Usage grew across 6 LLM responses:
  - cumulative prompt tokens: `1937 → 3911 → 5920 → 7962 → 10041 → 12150`
  - cumulative completion tokens: `20 → 38 → 54 → 86 → 115 → 388`
  - final total: `promptTokens=12150`, `completionTokens=388`, `totalTokens=12538`
- Final progress list contained only:
  - `درخواست شما دریافت شد. در حال تحلیل و جست‌وجو...`
  - `محصول مناسبی پیدا نشد.`
- `recommendations` was empty `[]`.
- Final state: `PRESENT`.

---

## 5. Actual Tool Calls and Basalam Endpoints

### 5.1 Evidence limitation

The application's `/api/state` view exposes `progress`, `assistantMessage`, `recommendations`, `usage`, and checkout/state fields, but it does not expose a raw per-tool-call transcript or an HTTP request log. Failed search tool calls do not add a progress entry (progress entries are only added for successful searches/details). Therefore exact per-call arguments and exact call count cannot be reconstructed from the state API alone. The following distinguishes directly observed evidence from inference.

### 5.2 Actual tools invoked, in order

- **Connectivity check:** `ping` (round 1 and round 2) — confirmed by explicit connectivity output.
- **Scenario:** `search_products` was invoked across the LLM rounds. Evidence:
  - six LLM responses were made within `SEARCH_LOOP`;
  - the final assistant message reports multiple different searches (`«ماگ سرامیکی گیمینگ»، «ماگ گیمر»، «ماگ» و…`) all encountering errors;
  - an independent single diagnostic read-only search call (see §5.4) confirmed the Basalam search path returns a `PARSE` error, matching the assistant's report.
  - Exact search call count/order is not exposed by the state API; no successful search progress entries were recorded.
- `get_product_details`: **not invoked/observed** — no candidates existed, and no detail progress entries appeared.
- `list_categories`, `get_shipping_info`, `ask_user`, `recommend`: **not observed**.
- No payment or mutation tool exists in the tool catalog; none was invoked.

### 5.3 Actual Basalam endpoints called, in order

1. `GET /v1/users/me` — explicit `auth-check`; succeeded.
2. `POST /v1/products/search` — invoked by `search_products` during the scenario (multiple attempts by the LLM); each failed with sanitized `PARSE` category, so no products were returned and no fallback was triggered.
3. `POST /v1/products/search` — one post-scenario diagnostic read-only call using the production `HttpBasalamApi` to classify the sanitized error category (not used to feed or manufacture results for the agent); returned `kind=PARSE`, `status=0`, sanitized message `Basalam response shape could not be parsed.`, elapsed ~964 ms.

Not called: `GET /v2/products`, `GET /v1/products/{id}`, `GET /v1/categories`, `GET /v1/shipping/profile-products/{id}/shipping-info`, `/v1/users/{id}/balance`, `/v1/baskets`, `/v1/invoices/*`, `/v1/customer-orders*`, `POST /v1/invoices/{id}/payments`.

### 5.4 Search failure diagnostic

A single read-only diagnostic call was made with the existing production client (`HttpBasalamApi.searchProductsPage("ماگ", 5, 0)`) to determine the sanitized error category after the scenario produced no search results. It did not modify state and was not used to supply results to the agent.

Observed sanitized result:

```text
SEARCH_ERROR kind=PARSE status=0 sanitized=Basalam response shape could not be parsed. elapsedMs=964
```

- `kind=PARSE`, `status=0` means no HTTP status error was raised; failure occurred during strict JSON parsing or search-response shape recognition in `HttpBasalamApi`.
- Because `parseStrict`/`parseSearchResponse` failed closed, the documented `GET /v2/products` fallback was not called.
- No raw response body, token, or sensitive header was printed.

---

## 6. Evaluation Checklist

| # | Item | Observed result |
|---|---|---|
| 1 | Scenario name and exact Persian input | Recorded in §1. |
| 2 | FreeModel connectivity | **Succeeded**: `/v1/models` HTTP 200, chat completion OK, ping tool calling round 1 and 2 OK. |
| 3 | Actual tool calling | **Succeeded in connectivity check** (`ping`); in the scenario the LLM made tool calls and invoked `search_products` across rounds (reported multiple search queries), but searches failed at Basalam parsing. |
| 4 | Basalam authentication | **Succeeded**: `GET /v1/users/me` OK. |
| 5 | Actual tools invoked, in order | `ping` (connectivity); then `search_products` (scenario, multiple calls across 6 LLM rounds; exact count/order not exposed). No details/recommend. |
| 6 | Actual Basalam endpoints, in order | `GET /v1/users/me` → `POST /v1/products/search` (multiple, failed `PARSE`) → diagnostic `POST /v1/products/search` (`PARSE`). No other Basalam endpoint called. |
| 7 | Product search returned results | **No** — 0 products; search failed with `PARSE` (`Basalam response shape could not be parsed.`). |
| 8 | Product detail retrieval | **Not attempted/succeeded** — no search candidates; no detail progress entries. |
| 9 | Pagination / search refinement | LLM attempted search refinement with multiple different Persian queries, but no pagination/cursor/listing fallback occurred because search failed closed at parse stage; `GET /v2/products` was not called. |
| 10 | Limits respected | **Yes as observed**: 6 LLM rounds reached (`MAX_LLM_ROUNDS=6`); scenario ended in ~26s, within 45s/90s deadlines; no limit violation; product/detail/recommendation caps were not exercised because no candidates existed. No infinite retry. |
| 11 | Final answer in Persian | **Yes** — final `assistantMessage` is Persian and explicitly states no products could be seen and it will not invent them. |
| 12 | Recommendations grounded in evidence | **No recommendations** (`recommendations=[]`). The agent did not fabricate products; this is honest failure handling, but the intended recommendation task was not completed. |
| 13 | Prices, variants, availability, saleability | No product facts were returned or displayed; nothing was invented. `priceUnit=UNKNOWN`, `realPaymentEnabled=false`. |
| 14 | Errors/timeouts/unexpected/missing information | One concrete failure: Basalam `POST /v1/products/search` response parsing (`PARSE`) prevented product retrieval. No timeout observed. No raw tool-call trace exposed by state API. No live product evidence obtained. |

### Final assistant message (Persian, verbatim)

> متأسفانه سرویس جستجوی باسلام در این لحظه با خطا مواجه شد و نتایجی برنگرداند — چند جستجوی متفاوت («ماگ سرامیکی گیمینگ»، «ماگ گیمر»، «ماگ» و…) را امتحان کردم اما همه با خطا مواجه شدند.
>
> در نتیجه فعلاً نمی‌توانم گزینه‌های واقعی از کاتالوگ را ببینم و چیزی پیشنهاد ندهم؛ چون طبق قواعدم نباید محصولی که واقعاً دیده و بررسی نکرده‌ام را invent کنم.
>
> پیشنهادم:
> - کمی بعد دوباره پیام بدهید تا جستجو را تکرار کنم.
> - اگر دوست دارید، در همین فاصله بگویید بودجه‌ی حداکثری‌تان چقدر است تا بعداً سریع‌تر بهترین گزینه‌ها را فیلتر و مقایسه کنم (مثلاً از بین ماگ‌های سه‌بعدی، چاپ طرح بازی، یا مدل‌های ساده‌تر).

---

## 7. Verdict

**FAIL**

Reasoning based on observed evidence:

- The read-only boundary was respected, connectivity checks passed, the app started with the intended fail-closed configuration, the real LLM completed six rounds and called tools, and the final answer was honest Persian failure handling without invented products.
- However, the intended end-to-end task was not completed: real Basalam product search returned a response that the application could not parse (`kind=PARSE`, sanitized message `Basalam response shape could not be parsed.`). As a result, no product candidates, no product details, and no evidence-grounded recommendations were produced.
- This is not `PASS` or `PASS WITH LIMITATIONS` because no recommendation grounded in actual returned product evidence was produced. It is not `BLOCKED` because both external services were reachable and authentication succeeded; the failure is in the application's handling/parsing of the real Basalam search response.

---

## 8. Concrete Defects and Limitations Observed

### 8.1 Genuine defect: real Basalam search response cannot be parsed

- **Observed behavior:** `POST /v1/products/search` calls during the scenario (and the single diagnostic call) failed with sanitized category `PARSE` / `Basalam response shape could not be parsed.` No products were returned; no fallback occurred. The LLM consequently exhausted its rounds and ended with an honest no-results answer.
- **Likely responsible code:** `com.basalam.basalam.HttpBasalamApi.searchProductsPage` (around lines 80–105), specifically `parseStrict` (lines 476–493) and/or `parseSearchResponse` (lines 527–553) failing to recognize the actual live response JSON shape. The exact branch (invalid JSON/trailing tokens vs. unrecognized object/array/container shape) was not distinguished because the raw body was intentionally not printed.
- **Impact on competition MVP:** The agent cannot retrieve live Basalam products at all for any shopping request, so live search, detail retrieval, comparison, and recommendation are blocked in practice. This is the highest-priority live-integration defect.
- **Not fixed during this run**, per instructions.

### 8.2 Evidence/observability limitations

- `/api/state` does not expose a raw tool-call transcript or Basalam HTTP request log; failed searches are not added to `progress`. Exact tool call arguments/order and exact count could not be directly captured from the running app. A single diagnostic call was needed to confirm the sanitized `PARSE` category.
- `BASALAM_PRICE_UNIT=UNKNOWN` was not exercised because no products were returned.
- No detail/shipping/category/pagination paths were exercised because search produced no candidates.
- The LLM used all 6 rounds and 12,538 tokens while repeatedly receiving search failures; a future fix should consider whether repeated identical failure handling is efficient, but the immediate blocker is search parsing.

---

## 9. Mutation Boundary and Cleanup Verification

- Local app endpoints invoked: `POST /api/request`, `GET /api/state` only.
- Forbidden endpoints not invoked: `/api/select`, `/api/refresh-checkout`, `/api/confirm`, `/api/verify`.
- Basalam read-only calls only: `GET /v1/users/me` (auth-check) and `POST /v1/products/search` (read-only search; scenario attempts + one diagnostic call).
- No basket, checkout, order, payment, or other write call was made.
- `payment-attempts.log` was not created (`Get-ChildItem` returned nothing).
- App process stopped; port `8080` confirmed free after stop.
- No production code, tests, fixtures, configuration, dependencies, or Git history changed.

---

## 10. Documentation Updated

- `reports/M7_LIVE_EVALUATION_RESULTS.md` (new)
- `reports/log.md` (M7 live evaluation entry appended)
- Prior `reports/M7_LIVE_EVALUATION_READINESS.md` preserved unchanged.

---

## 11. M7.1 Follow-up (2026-12-30) — Search Parser Fix and Live Re-evaluation

> This section is a separate follow-up. The historical M7 execution and its **FAIL** verdict in sections 1–10 remain unchanged.

- **Root cause fixed:** live `POST /v1/products/search` returns a top-level `products` array with `id` + `name` and camelCase/PascalCase fields, while the M7 parser required `id` + `title`; all live products were skipped and the response failed with sanitized `PARSE`.
- **Code changes:** `HttpBasalamApi` now recognizes explicit `products` envelopes (including explicit empty `products: []` without listing fallback), parses search `name`/camelCase/PascalCase aliases, object-shaped `rating`, and `MEDIUM`/`SMALL` photo keys. Search/list saleability remains unknown until detail; detail-only `is_saleable`/attributes behavior, cursor/offset separation, cache keys, caps, and fail-closed malformed handling are preserved. Deterministic regression tests and a sanitized synthetic fixture were added.
- **Live validation:** production `searchProductsPage("ماگ", 5, 0)` returned 6 parsed products (`fallback=false`); an impossible query returned explicit empty `products: []` with 0 products and no fallback. Full Maven test suite passed (285 tests, 0 failures, 0 errors, 2 skipped).
- **Original Persian scenario re-run:** via `POST /api/request` and `GET /api/state` only, state reached `PRESENT` in ~16.5s with `error=null`, 2 successful searches, 5 detail checks, and 3 `confirmed_saleable` recommendations grounded in real Basalam data; `payment-attempts.log` remained absent, no forbidden app endpoint or write operation was called, and port `8080` was freed after stop.
- **Follow-up verdict:** **PASS (read-only scenario completed with real LLM/API and evidence-grounded recommendations).**
- **Remaining limitation:** live `GET /v2/products?product_title=...` requires `vendor_ids` (HTTP 400 without it); legacy fallback remains intact for old empty shapes but is not live-reliable without a valid vendor scope, and no vendor ID is invented.
- **Details:** see `reports/M7_1_BASALAM_SEARCH_PARSER_FIX.md`. The M7 historical result remains **FAIL** as originally recorded.
