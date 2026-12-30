# Internal Checkout UX Implementation Report

**Repository:** `basalam-shopping-agent`  
**Date:** 2026-12-31  
**Status:** Purchase-triggered workflow UX implemented and verified; real state-changing checkout execution and real payment remain disabled. No commit or push performed.  
**Evidence labels used throughout:** `VERIFIED FACT`, `SOURCE OBSERVATION`, `MOCK TESTED`, `LIVE READ-ONLY VERIFIED`, `INFERENCE`, `UNVERIFIED`, `BLOCKED`.

---

## 1. Executive Summary

The previous static internal-checkout dashboard was replaced with a backend-driven, purchase-triggered investigation experience named only **«روند بررسی خرید»**.

- **No startup checkout activity:** opening the site renders only the existing shopping experience. No checkout API call, workflow session, preview request, backend error, retry button, or polling is triggered until the user clicks **«خرید این محصول»**.
- **Purchase entry point:** the old placeholder message (`امکان خرید این محصول به‌زودی فعال می‌شود؛ ...`) and its `purchaseApi.ts` path were removed. Clicking «خرید این محصول» starts a fresh backend workflow session for the selected product, reveals the «روند بررسی خرید» section, scrolls it into view, and automatically advances all investigation stages one by one.
- **Backend-owned workflow:** `CheckoutWorkflowService` creates bounded in-memory sessions, selects the operations for each stage, calls the existing `CheckoutService` builders/mock gateway, and returns endpoint metadata, generated request JSON, mock or preview-only results, limitations, unresolved notices, and a backend-computed final summary. The frontend does not build payloads, success messages, counters, or conclusions.
- **Seven progressive stages:** product analysis, basket request preparation, shipping/address/delivery discovery, Factor investigation, payable Invoice investigation, wallet/mixed payment preparation, and official customer-order verification.
- **Honest execution semantics:** every operation card reports `realBasalamExecution=false`; mock operations are labeled `حالت Mock (شبیه‌سازی محلی)`; preview-only operations are labeled `فقط ساخت درخواست — اجرا نشد`; financial operations show `پرداخت واقعی: تأیید نشده`; all cards show `اجرای واقعی در باسلام: انجام نشد`.
- **Verification:** full backend suite passes (`362` tests, `0` failures, `0` errors, `2` credential-gated skips), frontend tests pass (`7` tests), TypeScript typecheck and production build pass, and a real Java backend + Vite + headless Chrome integration run verified zero startup/pre-purchase checkout calls, progressive rendering, backend/browser session equality, honest labels, and fresh second-product behavior.

---

## 2. Why the Previous UX Failed

The earlier implementation exposed the prior phase's technical module as a static, always-mounted dashboard. That caused several user-facing and behavioral problems:

1. **Checkout activity on page load:** `InternalCheckoutSection` mounted immediately and fetched backend metadata/previews when the site opened, even though the user had not started a purchase.
2. **Wrong naming and framing:** the section used the old title `مهندسی معکوس و زیرساخت خرید باسلام` and technical dashboard concepts instead of a user-facing purchase investigation.
3. **Placeholder purchase behavior:** clicking «خرید این محصول» only displayed a static unavailable notice through `purchaseApi.ts`; no purchase workflow started and no backend work was performed.
4. **No progressive purchase narrative:** backend previews and mock executions were not sequenced around the selected product, so the user could not see how product data became basket, shipping, Factor, Invoice, wallet, and order-verification requests.
5. **No product-scoped workflow state:** there was no backend session that owned stage order, selected operations, payload generation, final summary, or isolation between two consecutive products.
6. **Risk of technical overload:** exposing the full operation registry/dashboard and manual execution controls to normal users created an engineering console rather than a competition-ready purchase investigation experience.

The new design keeps the prior backend module as the source of truth, but hides its dashboard and exposes only the workflow that is triggered by the purchase button.

---

## 3. Scope and Safety Invariants

### Preserved safety behavior

- No real basket mutation, Factor creation/deletion, Invoice creation/deletion, payment initiation, wallet debit, Spend Credit consumption, arbitrary URL call, auth bypass, or token/cookie exposure.
- No new endpoint implementation duplicates an existing builder or endpoint registry entry. The workflow uses `CheckoutService` and the 39-operation allowlist unchanged.
- No database or global mutable singleton was added. Workflow sessions are in-memory, synchronized per session, bounded to `MAX_SESSIONS = 100`, and evicted oldest-first when full.
- Workflow operations are only `mock` or `preview_only`; no live execution route is called by the workflow.
- All request previews/results continue to pass through the existing redaction and allowlist layer.
- Existing `ShoppingAgent`, product selection, recommendation cards, history, and real/mock agent modes continue to work unchanged.

### Explicit non-goals remaining

- No real purchase is completed.
- No real payment or wallet debit is performed or claimed.
- Factor → payable Invoice conversion remains unconfirmed.
- Invoice/Factor → customer-order linkage remains unconfirmed.
- Live authenticated Basalam behavior remains `UNVERIFIED`.

---

## 4. Backend Workflow Architecture

### New backend components

| File | Responsibility |
|---|---|
| `src/main/java/com/basalam/internalcheckout/workflow/CheckoutWorkflowService.java` | Creates sessions, validates the selected product strictly, selects and executes one stage per `advance`, builds request previews via existing builders, runs mock executions where appropriate, emits honest metadata/limitations, and computes the final summary. |
| `src/main/java/com/basalam/internalcheckout/workflow/CheckoutWorkflowSessionNotFoundException.java` | Typed not-found failure for missing/invalid workflow session IDs. |
| `src/main/java/com/basalam/internalcheckout/http/InternalCheckoutHttpHandler.java` | Adds workflow routes under `/api/internal-checkout/workflow/...` and returns structured 400/404 errors. |
| `src/main/java/com/basalam/internalcheckout/service/CheckoutService.java` | Existing source of truth for builders/policy; `TITLE` and `SUBTITLE` updated to `روند بررسی خرید` and the new subtitle. Workflow routes are listed in `integrationSummary()`. |

### Workflow HTTP API

| Method | Route | Behavior |
|---|---|---|
| `POST` | `/api/internal-checkout/workflow/start` | Validates `{ "product": { ... } }`, creates a new session, runs stage 1 (`product_analysis`), and returns the session view with `nextStageId = "basket_request"`. |
| `GET` | `/api/internal-checkout/workflow/{sessionId}` | Returns the current session view without advancing it. |
| `POST` | `/api/internal-checkout/workflow/{sessionId}/advance` | Runs exactly one next stage and returns the updated view. Advancing a completed session is idempotent. |

Error behavior:

- Invalid/unknown product fields, invalid ID/quantity/variation/price, or ID/URL mismatch → HTTP `400` with `code = "VALIDATION_ERROR"` and `validationErrors`.
- Malformed or unknown session → HTTP `404` with `code = "WORKFLOW_SESSION_NOT_FOUND"`.
- Existing route/method/error handling remains intact.

### Session response shape

```json
{
  "sessionId": "wf_<uuid>",
  "workflow": "purchase-investigation",
  "title": "روند بررسی خرید",
  "subtitle": "در حال بررسی مسیر ثبت سفارش و آماده‌سازی درخواست‌های خرید...",
  "status": "in_progress | completed",
  "completed": false,
  "totalStages": 7,
  "completedStages": 1,
  "nextStageId": "basket_request",
  "product": {
    "id": "68084722",
    "productId": 68084722,
    "name": "...",
    "quantity": 1,
    "variationId": null,
    "price": 500000,
    "effectivePrice": 500000,
    "priceSource": "product.price"
  },
  "stages": [],
  "summary": null
}
```

### Product validation and normalization

The backend accepts only allowlisted product fields: `id`, `productId`, `name`, `quantity`, `variationId`, `price`, `priceLabel`, `description`, `sellerName`, `productUrl`, `imageUrl`.

- `productId` is resolved from explicit `productId`, `/product/{id}` in `productUrl`, or trailing digits in `id`; conflicting IDs are rejected.
- Quantity defaults to `1` and is bounded to `1..100`.
- Variation defaults to `null` and is preserved in request JSON.
- Numeric `price` is preferred; otherwise the price is parsed from a Persian/Latin `priceLabel`.
- If no price is available, a clearly noted synthetic fallback amount (`100,000` toman) is used only to construct investigation payloads.
- Product analysis notes are surfaced in the UI and technical stage details.

---

## 5. Seven Investigation Stages and Backend-Generated Operations

The workflow runs 15 operation cards across 7 stages. Each operation card contains `operationName`, `operationId`, `method`, `baseUrl`, `path`, `registeredPath`, `url`, `preview`, `result`, `executionMode`, `executionStatus`, `executionNote`, `evidence`, `builderStatus`, `testStatus`, `sideEffect`, `liveExecutionAllowed`, `liveExecutionStatus`, `realBasalamExecution`, `financialOperation`, optional `realPayment`, `limitations`, and `sourceReference`.

| # | Stage ID | Persian title | Operations | Execution semantics |
|---|---|---|---|---|
| 1 | `product_analysis` | تحلیل محصول انتخاب‌شده | No HTTP card; technical product values and notes | Completed locally |
| 2 | `basket_request` | آماده‌سازی درخواست سبد خرید | `POST /web/v1/order/basket/item` (`internal.basket.add-item`) | `mock` / `MOCK_RESULT`; real basket unchanged |
| 3 | `shipping_address` | بررسی ارسال، آدرس و روش تحویل | `GET /web/v1/order/shipping/rates` (mock), `POST /web/v1/order/shipping/rates/select`, `POST /web/v1/order/address/select`, `POST /web/v1/order/delivery/select` (preview-only) | 1 mock + 3 preview-only |
| 4 | `factor_request` | بررسی ساختار Factor | `POST /web/v1/order/factors`, `POST /web/v1/order/factors/items` | Preview-only; Factor is not automatically a payable Invoice |
| 5 | `payable_invoice` | بررسی Invoice قابل پرداخت | `GET /web/v1/order/invoice/payable` (mock), `GET /web/v1/order/invoice/unpaid`, `GET /web/v1/order/invoice/7002` (template `/web/v1/order/invoice/{id}`), `GET /web/v1/order/invoice/7002/payment-drivers` | 1 mock + 3 preview-only; required unresolved Factor/Invoice notice |
| 6 | `wallet_payment` | آماده‌سازی درخواست پرداخت کیف پول | `POST /web/v1/order/invoice/7002/payment` wallet payload (mock), mixed wallet + onlinePayment payload (preview-only) | Financial cards; `realPayment = "NOT_VERIFIED"` |
| 7 | `order_verification` | بررسی امکان تأیید سفارش | `GET /v1/customer-orders`, `GET /v1/customer-orders/8001` (template `/v1/customer-orders/{id}`) | `unverified`; no real order exists to verify |

Actual workflow summary counts from the implemented backend: `operationsPrepared = 15`, `mockExecutions = 4`, `previewOnlyOperations = 11`, `endpointsReferenced = 13`, `stagesCompleted = 6`, `stagesUnverified = 1`, `liveExecutions = 0`, `realBasalamRequests = 0`, `realBasketMutations = 0`, `realPayments = 0`.

### Required notices preserved

- Factor/Invoice stage (`unresolvedNotice`):
  > مسیرهای Factor و Invoice شناسایی شده‌اند، اما تبدیل قطعی Factor یا سبد خرید به فاکتور قابل پرداخت هنوز تأیید نشده است.
- Wallet stage:
  > ساختار درخواست پرداخت با کیف پول از کدهای سمت کاربر باسلام استخراج و بازسازی شده است.
- Final summary title:
  > بررسی مسیر خرید به پایان رسید
- Final summary message:
  > زیرساخت ساخت درخواست‌ها و بررسی مسیر خرید پیاده‌سازی شده است؛ اما تکمیل خرید واقعی همچنان به تأیید چند مرحله از APIهای داخلی باسلام نیاز دارد.

The section never ends with `بک‌اند داخلی خرید در دسترس نیست.`

---

## 6. Example Backend-Generated Payloads

The following shapes are produced by the existing builders via `CheckoutWorkflowService`; they are not assembled by the frontend.

### Basket request (mock)

For a selected product with `productId = P`, `quantity = 1`, no variation:

```json
{
  "method": "POST",
  "path": "/web/v1/order/basket/item",
  "query": { "light": "false" },
  "body": {
    "productId": P,
    "quantity": 1,
    "variationId": null
  }
}
```

Real integration example for the first mock product (`68084722`):

```json
{
  "productId": 68084722,
  "quantity": 1,
  "variationId": null
}
```

### Shipping/address/delivery previews

```json
{ "rateId": 801, "deliveryMethod": "post" }
```

```json
{ "addressId": 401 }
```

```json
{ "deliveryMethod": "post" }
```

### Factor add-items preview (snake_case)

```json
{
  "factorId": 9001,
  "type": "default",
  "items": [
    {
      "quantity": 1,
      "product_id": P,
      "variation_id": null
    }
  ]
}
```

### Wallet payment (mock, synthetic invoice ID `7002`)

The internal invoice payment builder initially creates `invoiceId`, and the source-observed wrapper removes it from the body and places it in the path:

```json
{
  "method": "POST",
  "path": "/web/v1/order/invoice/7002/payment",
  "body": {
    "payDrivers": {
      "wallet": { "amount": P }
    },
    "callback": "https://basalam.com/cart/payment/result"
  }
}
```

### Mixed wallet + online payment (preview-only)

```json
{
  "method": "POST",
  "path": "/web/v1/order/invoice/7002/payment",
  "body": {
    "payDrivers": {
      "wallet": { "amount": 0.5 * P },
      "onlinePayment": { "amount": 0.5 * P }
    },
    "callback": "https://basalam.com/cart/payment/result"
  }
}
```

The split uses integer floor division in the backend.

---

## 7. Frontend UX Redesign and Purchase Wiring

### Files changed or added

| File | Change |
|---|---|
| `frontend/src/services/internalCheckoutApi.ts` | Rewritten as a workflow-only client with types and `startPurchaseWorkflow`, `advancePurchaseWorkflow`, `getPurchaseWorkflow`; safe error mapping; no old dashboard clients. Sends only the selected product fields needed by the backend. |
| `frontend/src/hooks/useCheckoutWorkflow.ts` | New purchase-triggered orchestration hook. Idle on mount; on `start(product)` aborts any previous run, resets all stale state immediately, calls `start`, then sequentially calls `advance` while `!completed && nextStageId`; ignores aborted/stale responses. |
| `frontend/src/components/InternalCheckoutSection.tsx` | Rebuilt as «روند بررسی خرید» with product summary, progressive stage timeline, operation cards, method/path badges, always-visible generated JSON, expandable full preview/result details, explicit mock/preview-only/unverified labels, prominent unresolved notices, and backend-driven final summary. |
| `frontend/src/App.tsx` | Holds `useCheckoutWorkflow`, passes purchase product from `ProductGrid` to `checkoutWorkflow.start`, renders the section only when a purchase-triggered product exists, and scrolls it into view on each new run. |
| `frontend/src/components/ProductCard.tsx` | Removed placeholder `purchaseMessage` UI; purchase button directly invokes `onPurchase(product)`. |
| `frontend/src/components/ProductGrid.tsx` | Removed `purchaseNotices`; passes product only to `onPurchase`. |
| `frontend/src/hooks/useShoppingAgent.ts` | Removed `purchaseApi` imports, `purchaseNotices`, `requestPurchase`, and placeholder state. Existing shopping flow unchanged. |
| `frontend/src/services/purchaseApi.ts` | Deleted; it only returned the old unavailable placeholder message. |
| `frontend/src/components/InternalCheckoutSection.test.tsx` | Replaced old dashboard tests with workflow UI tests. |
| `frontend/src/App.test.tsx` | Added app-level integration tests for zero startup requests, purchase-triggered workflow rendering, honest labels, and fresh second-product workflow. |
| `frontend/src/test/checkoutFixtures.ts` | Test-only workflow fixtures and required Persian constants. |
| `frontend/src/test/setup.ts`, `frontend/vitest.config.ts`, `frontend/package.json`, `frontend/package-lock.json` | Vitest/jsdom testing setup and test script. |

### Startup and purchase behavior

1. **On site open:** `useCheckoutWorkflow` is in `idle` state. `App` renders no `InternalCheckoutSection` because `checkoutWorkflow.product` is `null`. There are no effects that fetch checkout data. The initial DOM contains neither «روند بررسی خرید» nor any retry/error panel nor any placeholder purchase notice.
2. **On search and product display:** existing `useShoppingAgent` behavior is preserved. No checkout request is made during search, polling, or product rendering.
3. **On «خرید این محصول» click:**
   - `ProductCard` calls `onPurchase(product)`.
   - `App` calls `checkoutWorkflow.start(product)`.
   - The hook increments `runId`, aborts any previous workflow request, clears the previous session/product results, sets phase `starting` with the new product, and calls `POST /api/internal-checkout/workflow/start`.
   - `App` renders the section under the product grid and calls `scrollIntoView({ behavior: 'smooth', block: 'start' })` on the new `runId`.
   - Once `start` returns stage 1, the hook repeatedly calls `POST .../advance` until the backend reports `completed=true` (6 advances after initial stage).
4. **On second product click:** the hook immediately aborts the previous run, resets `session` to `null` and `product` to the new product, and starts a new backend session. Old stages, final summary, and old payload JSON disappear; the backend session ID and product data are fresh.

### Visual and interaction details

- Section title is only **«روند بررسی خرید»** with subtitle **«در حال بررسی مسیر ثبت سفارش و آماده‌سازی درخواست‌های خرید...»**.
- Compact rounded cards match the existing white/line/brand-orange design language; RTL Persian layout is preserved.
- Stage states: `completed` (تکمیل شد), running/current pending stage (در حال بررسی...), `unverified` (نیازمند تأیید), and future pending stages hidden until reached.
- Each operation card displays:
  - operation name and backend operation ID;
  - HTTP method badge and endpoint path immediately visible (`dir="ltr"` for technical strings);
  - template path when the resolved path differs (e.g. `/web/v1/order/invoice/{id}`);
  - execution mode badge (`حالت Mock (شبیه‌سازی محلی)` or `فقط ساخت درخواست — اجرا نشد`);
  - evidence label, execution status, and honest real-execution/payment labels;
  - backend execution note and generated JSON body/query in a syntax-readable `<pre>`;
  - expandable `<details>` with full preview JSON, sanitized result, wrapper behavior, uncertainty, and limitations.
- Stage-level notices are shown in prominent amber panels; the Factor/Invoice and wallet source-sentence requirements are visible without expanding details.
- Final summary is rendered only when backend `summary` is present and uses backend title, achievements, limitations, counters, unresolved transitions, and `finalMessage` directly.
- Error state after a purchase-triggered failure is a compact alert with no retry/control buttons and no generic dashboard.

---

## 8. Tests and Verification

### Backend tests

Command: `mvn -q test` (full Maven suite)

Result: **362 tests, 0 failures, 0 errors, 2 skipped** (the 2 skipped tests are pre-existing credential-gated live tests).

New workflow coverage:

- `CheckoutWorkflowServiceTest` — **4 tests**
  - strict product input validation (missing/wrong body, unknown fields, invalid IDs, quantity/variation bounds, URL/ID mismatch);
  - all 7 stages, 15 operation cards, backend builder payloads, mock/preview-only semantics, shipping/address/delivery, Factor semantics, Invoice paths/notices, wallet and mixed payloads, `realPayment=NOT_VERIFIED`, official order verification, and final summary counts/messages;
  - idempotent `advance` after completion and unknown-session rejection;
  - fresh second-product workflow with no stale product data.
- `CheckoutWorkflowHttpTest` — **3 tests**
  - `POST /workflow/start` and `GET /workflow/{id}`;
  - sequential `POST .../advance` to completion and validation errors;
  - `404 WORKFLOW_SESSION_NOT_FOUND` for malformed/unknown sessions.
- Existing internal-checkout tests (`CheckoutRegistryAndBuilderTest`, `CheckoutServiceTest`, `InternalCheckoutHttpIntegrationTest`) continue to pass; overview title/subtitle assertions were updated to the new naming.

### Frontend tests

Command: `npm test`

Result: **2 test files, 7 tests passed**.

Coverage:

- `InternalCheckoutSection.test.tsx` (4 tests):
  - required section title/subtitle and starting state with zero fetch calls;
  - progressive stages based on `completedStages`/`nextStageId` and running-stage indicator;
  - product technical values and basket endpoint/JSON/mock labels visible without clicks;
  - all 7 completed stages, Factor/Invoice notice, wallet endpoint/source sentence/mock label/payload without `invoiceId`, mixed online payment preview, unverified order stage, expandable JSON details, backend final summary, and no old title/false success/old unavailable message;
  - compact error state without dashboard controls.
- `App.test.tsx` (3 tests):
  - opening site makes zero fetch calls, shows no checkout section/backend error/placeholder;
  - search does not call internal checkout; clicking purchase starts workflow, sends expected product payload, runs 6 advances, renders backend JSON/endpoints/mock/no-real-execution labels/wallet source sentence/final summary, and never calls old dashboard routes;
  - clicking a second product starts a new session with fresh product data, no stale product name or summary while pending, and new payload product ID without the first product ID.

### Typecheck and production build

- `npm run typecheck`: passed.
- `npm run build`: passed (`vite v8.4.6`, production assets generated successfully).

### Real Java backend + Vite + headless Chrome integration

Environment used:

- Real Java `Main` server on isolated `127.0.0.1:18080` with `CHECKOUT_MODE=mock` (no live credentials used).
- Vite dev server with temporary proxy config to `127.0.0.1:18080` and `VITE_AGENT_MODE=mock` for deterministic recommendation display; workflow requests went to the real Java backend.
- Headless Chrome driven via CDP; temporary proxy config and processes were removed/stopped after the run.
- Isolated ports were used because port `8080` was occupied by an unrelated pre-existing process.

Verified results:

- Startup `/api/internal-checkout` request count: **0**.
- Pre-purchase `/api/internal-checkout` request count after search and recommendation render: **0**.
- First purchase selected mock product `68084722`:
  - 1 `POST .../workflow/start` + 6 `POST .../workflow/{sessionId}/advance` calls;
  - 7 stages and 15 operation cards rendered;
  - 4 mock-mode labels, 15 «اجرای واقعی در باسلام: انجام نشد» labels, 2 «پرداخت واقعی: تأیید نشده» labels, 11 preview-only labels;
  - basket payload rendered `productId: 68084722`, `quantity: 1`, `variationId: null`;
  - direct `GET http://127.0.0.1:18080/api/internal-checkout/workflow/{sessionId}` response was deep-equal to the final browser network response;
  - final summary title/message matched the backend constants; no old title, no old placeholder, no false purchase/payment success text, and no unavailable-backend final message.
- Second purchase selected mock product `60189880`:
  - fresh session ID, 6 advances, new product ID in basket JSON;
  - first product name and first product ID were absent from the DOM/payload;
  - final browser session again deep-equal to direct backend `GET`.
- Basalam API hosts contacted by the browser (`services.basalam.com`, `openapi.basalam.com`): **0**.
- No workflow operation reported `realBasalamExecution=true`.

---

## 9. Limitations and Unverified Areas

- No authenticated Basalam internal session/cookie/bearer or official token was used. No live Basalam request was made in this phase.
- Live response shapes and live endpoint behavior remain `UNVERIFIED`.
- Real basket mutation, Factor creation, Invoice creation, wallet debit, payment completion, settlement, and customer-order creation were not performed and remain `BLOCKED`/`UNVERIFIED`.
- Factor → payable Invoice conversion remains unconfirmed; no endpoint was invented.
- Invoice/Factor → customer-order linkage remains unconfirmed.
- Official wallet driver key, Spend Credit marketplace semantics, and payment callback outcomes remain `UNVERIFIED`.
- The synthetic invoice ID (`7002`), Factor ID (`9001`), address/rate/delivery sample IDs, and fallback price (when no price is available) are explicitly surfaced as synthetic/sample values used only to construct request structures.

---

## 10. Files Changed / Added

### Existing files modified

- `src/main/java/com/basalam/internalcheckout/service/CheckoutService.java` (title/subtitle naming and integration summary workflow routes)
- `src/main/java/com/basalam/internalcheckout/http/InternalCheckoutHttpHandler.java` (workflow routes/errors)
- `src/main/java/com/basalam/web/WebServer.java` (minimal internal-checkout prefix delegation from prior integration)
- `src/test/java/com/basalam/internalcheckout/CheckoutServiceTest.java` (updated overview title/subtitle expectations)
- `src/test/java/com/basalam/internalcheckout/InternalCheckoutHttpIntegrationTest.java` (updated overview title/subtitle expectations)
- `frontend/src/App.tsx`
- `frontend/src/components/ProductCard.tsx`
- `frontend/src/components/ProductGrid.tsx`
- `frontend/src/hooks/useShoppingAgent.ts`
- `frontend/src/services/internalCheckoutApi.ts` (rewritten from dashboard client to workflow client)
- `frontend/src/components/InternalCheckoutSection.tsx` (rewritten UX)
- `frontend/package.json`, `frontend/package-lock.json` (test dependencies/script)

### Files deleted

- `frontend/src/services/purchaseApi.ts`

### Files added

- `src/main/java/com/basalam/internalcheckout/workflow/CheckoutWorkflowService.java`
- `src/main/java/com/basalam/internalcheckout/workflow/CheckoutWorkflowSessionNotFoundException.java`
- `src/test/java/com/basalam/internalcheckout/CheckoutWorkflowServiceTest.java`
- `src/test/java/com/basalam/internalcheckout/CheckoutWorkflowHttpTest.java`
- `frontend/src/hooks/useCheckoutWorkflow.ts`
- `frontend/src/App.test.tsx`
- `frontend/src/test/checkoutFixtures.ts`
- `frontend/src/test/setup.ts`
- `frontend/vitest.config.ts`
- `reports/INTERNAL_CHECKOUT_UX_IMPLEMENTATION_REPORT.md` (this report)

The prior-phase isolated module files under `src/main/java/com/basalam/internalcheckout/`, prior tests under `src/test/java/com/basalam/internalcheckout/`, prior research artifacts under `reports/` and `research-lab/`, and `reports/INTERNAL_CHECKOUT_IMPLEMENTATION_REPORT.md` were preserved; only the workflow and UX requirements above were added/changed.

---

## 11. Git State

- Verification used temporary processes and a temporary Vite proxy config that were removed/stopped afterward.
- No commit, push, or branch operation was performed.
- All implementation changes remain uncommitted in the working tree as requested.
