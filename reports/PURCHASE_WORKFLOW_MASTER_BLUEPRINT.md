# Purchase Workflow Master Blueprint

**Repository:** `basalam-shopping-agent`  
**Date:** 2026-12-30  
**Status:** Research / architecture blueprint only — no production code, configuration, tests, or fixtures were modified.  
**Primary question:** Can the agent complete a real Basalam-wallet purchase from the «خرید این محصول» click to a verified paid customer order?  
**Primary sources:** `reports/openai_document.json` (OpenAPI 3.1.0, 122 paths / 167 operations / 403 schemas), `reports/API_REPORT.md`, source code under `src/main/java/com/basalam/`, frontend under `frontend/src/`, and existing tests/fixtures under `src/test/`.

---

## 1. Executive Summary

The repository already contains a well-guarded **manual** checkout/payment pipeline, but it does **not** contain an end-to-end purchase workflow that starts from the «خرید این محصول» click.

**Short answer**

| Question | Answer |
|---|---|
| Can the «خرید این محصول» click currently start a real purchase? | **No.** The frontend purchase handler is a hard-coded placeholder (`PURCHASE_AVAILABLE = false`) that returns "coming soon" (`frontend/src/services/purchaseApi.ts`). The backend `ShoppingAgent` checkout path exists, but it is not wired to that button. |
| Is the Basalam-wallet payment mechanism verified? | **No.** The only documented invoice-payment call is `POST /v1/invoices/{invoice_id}/payments`, which takes a `pay_drivers` map keyed by a driver name. The OpenAPI spec does **not** document the valid driver keys (including whether a wallet driver exists) and does **not** document the 200 response body. `BASALAM_PAY_DRIVER` is a mandatory blank-by-default setting; no value in the repo is verified. |
| Is an end-to-end real purchase achievable **today** with documented APIs? | **No.** Two mandatory capabilities are **UNAVAILABLE** in the documented API: (a) adding a product to a basket / creating an invoice (checkout), and (b) a documented, verified wallet-driver payment for that invoice. Authentication token acquisition is also absent. |
| Is the agent's state machine/lifecycle capable of driving a purchase if those gaps were closed? | **Partially yes.** The `AgentState` machine (`UNDERSTAND → SEARCH_LOOP → PRESENT → SELECTED → CHECKOUT → CONFIRM_PAYMENT → PAY → VERIFY → DONE/FAILED`) and `PaymentService` guards (explicit amount confirmation, max amount, budget, local attempt log, no auto-retry, read-only verification) are structurally sound. The lifecycle is **achievable only after** the checkout/order-creation and wallet-payment-driver mechanisms are verified with Basalam and the placeholder frontend button is wired to the backend. |
| Blockers | (1) No cart-add / basket-mutation / order-or-invoice-creation endpoint; (2) no verified wallet `pay_driver` key or documented payment response/redirect contract; (3) no login/token endpoint — a user token must be supplied externally; (4) undocumented response shapes for basket/invoice/payment endpoints (200 = `{}`); (5) frontend button is disconnected from the backend checkout API. |
| Production files modified? | **No.** Only this new report file was created. |
| Commit created? | **No.** |

**Bottom line:** today the maximum safe implementation is the existing **manual** flow — the user adds/orders on basalam.com, then the agent reads unpaid/payable invoices, matches the product, asks the user to confirm the exact invoice and amount, calls the single guarded `POST /v1/invoices/{id}/payments` with a configured driver, and verifies via read-only order/invoice checks. It must remain fail-closed until the wallet driver and checkout gap are verified. The Mock gateway (`MockCheckoutGateway`, `CHECKOUT_MODE=mock`) simulates everything and must never be presented as a real purchase.

---

## 2. Scope, Method, and Evidence Rules

### 2.1 Scope
- **In scope:** analysis of the purchase path from the UI purchase button through search/selection, checkout, invoice lookup, confirmation, payment initiation, and post-payment verification.
- **Out of scope:** implementing changes, modifying configs/tests/fixtures, creating commits, or contacting Basalam.
- **Deliverable:** this single Markdown file at `reports/PURCHASE_WORKFLOW_MASTER_BLUEPRINT.md`.

### 2.2 Classification vocabulary (used consistently)

| Label | Meaning |
|---|---|
| **VERIFIED** | Confirmed by the OpenAPI spec (`reports/openai_document.json`) or by existing, non-simulated source code paths and test fixtures where noted. Spec-verified means the endpoint/method/parameters/schema are documented — it does **not** mean a live call was made or succeeded. |
| **IMPLEMENTED** | Present in production source code of this repository. Not the same as VERIFIED: code may call an endpoint whose real-world behavior is unverified, or rely on undocumented response shapes. |
| **PARTIALLY IMPLEMENTED** | Some layers exist (e.g., backend backend method exists, but no UI wiring, or parser written against an undocumented shape). |
| **PROPOSED** | Recommended design not yet built. |
| **UNVERIFIED** | No documented contract and/or no recorded successful live evidence; must not be treated as working. |
| **UNAVAILABLE** | No documented endpoint/capability exists in the Basalam API spec. |

**Evidence rules applied throughout this document**
1. NEVER treat **IMPLEMENTED** as **VERIFIED**.
2. Never invent endpoints, query parameters, body fields, driver names, or response fields.
3. Any endpoint whose 200 response schema is `{}` in the spec is marked **UNVERIFIED** for its response shape even if the request shape is documented.
4. HTTP 200 is **never** assumed to mean payment success; success requires read-back verification of a paid customer order.
5. A wallet payment means the user's actual Basalam wallet; no external gateway, simulated wallet, or manual "mark as paid" is acceptable.
6. Explicit user confirmation of the **exact invoice ID and final amount** is mandatory before any payment POST.
7. Financial POSTs (`POST /v1/invoices/{id}/payments`) are **never retried automatically**.

---

## 3. System Overview (As-Is)

- **Runtime:** Java 17 Maven application; JDK `HttpServer` (`com.basalam.web.WebServer`); no Spring.
- **Packages:** `com.basalam.{agent, basalam, checkout, config, llm, model, probe, util, web}`.
- **Frontend:** React + Vite + TypeScript under `frontend/src/`.
- **LLM search loop:** `ShoppingAgent` drives read-only product search/detail tools, then presents recommendations. No payment/purchase tool is exposed to the LLM tool catalog (`reports/M7_LIVE_EVALUATION_RESULTS.md`: "No payment or mutation tool exists in the tool catalog").
- **Checkout/payment seam:** `CheckoutGateway` interface with two implementations:
  - `ManualCheckoutGateway` — real API reads + single guarded invoice payment call; requires the user to create an unpaid order manually on basalam.com.
  - `MockCheckoutGateway` — simulates cart, invoice, wallet balance, and payment with zero write API calls.
- **Payment guards:** `PaymentService` + `PaymentAttemptLog` (append-only local file), confirmation TTL 15 minutes, max amount, budget, duplicate guard, read-only verification.
- **Two backend access paths:** `HttpBasalamApi` (allow-listed HTTP calls) and the in-memory `WebServer` routes (`/api/state`, `/api/request`, `/api/reply`, `/api/select`, `/api/refresh-checkout`, `/api/confirm`, `/api/verify`), bound to `127.0.0.1`.

---

## 4. Frontend Purchase Entry Point

**Current reality: the button is a placeholder.**

- `frontend/src/components/ProductCard.tsx` renders the purchase action (`onClick={() => onPurchase(product)}`, around lines 106–128) and displays `purchaseMessage`.
- `frontend/src/App.tsx` wires `onPurchase={(product) => { void requestPurchase(product); }}` from `useShoppingAgent`.
- `frontend/src/hooks/useShoppingAgent.ts` imports `PURCHASE_AVAILABLE` and `purchaseProduct` from `purchaseApi`.
- `frontend/src/services/purchaseApi.ts`:
  - `export const PURCHASE_AVAILABLE = false;`
  - `purchaseProduct(product)` always returns `{ status: 'unavailable', ..., message: 'امکان خرید این محصول به‌زودی فعال می‌شود؛ ...' }`.
  - Comment states: "Purchase is not implemented in the Java backend yet… Until then it never simulates or claims a purchase."

**Consequence:** Clicking «خرید این محصول» cannot select the product in the agent, cannot start checkout, and cannot reach `/api/select` / `/api/refresh-checkout` / `/api/confirm`. The backend checkout routes exist but the frontend does not call them.

**Classification**

| Item | Classification |
|---|---|
| Purchase button rendered on product card | **IMPLEMENTED** (UI only) |
| Click initiates selection → checkout → confirmation | **UNAVAILABLE / NOT IMPLEMENTED** (placeholder returns "unavailable") |
| Frontend purchase API client (`purchaseApi.ts`) | **PROPOSED seam** — currently a stub |
| Backend `/api/select`, `/api/refresh-checkout`, `/api/confirm`, `/api/verify` routes | **IMPLEMENTED** (server-side, unauthenticated local routes) |

---

## 5. Backend Agent Lifecycle & State Machine

`AgentState` (`src/main/java/com/basalam/agent/AgentState.java`) defines the only permitted transitions:

```
UNDERSTAND     -> {UNDERSTAND, SEARCH_LOOP, PRESENT, FAILED}
SEARCH_LOOP    -> {SEARCH_LOOP, UNDERSTAND, PRESENT, FAILED}
PRESENT        -> {PRESENT, SELECTED, FAILED}
SELECTED       -> {CHECKOUT, FAILED}
CHECKOUT       -> {CHECKOUT, CONFIRM_PAYMENT, FAILED}
CONFIRM_PAYMENT-> {CONFIRM_PAYMENT, CHECKOUT, PAY, FAILED}
PAY            -> {PAY, VERIFY, FAILED}
VERIFY         -> {VERIFY, DONE, FAILED}
DONE / FAILED  -> terminal
```

Relevant session fields (`AgentSession.java`): `selectedProduct`, `checkoutStart`, `currentInvoice`, `walletBalance`, `pendingConfirmation`, `paymentOutcome`, `checkoutMessage`, `paymentMessage`, `redirectUrl`, `paymentStarted`, `paymentCompleted`. `resetForNewRequest()` clears the full history, including confirmation and selection.

**Key implementation behavior (`ShoppingAgent.java`)**
- `selectProductInternal` (lines 225–278): only allowed in `PRESENT` and only for a recommended product. Calls `gateway.beginCheckout(product)`, transitions `PRESENT → SELECTED → CHECKOUT`. In real mode it tells the user to add the product to basket and place an order **without paying**; in mock mode it immediately refreshes checkout.
- `refreshCheckoutInternal` (lines 297–355): only in `CHECKOUT` or `CONFIRM_PAYMENT`. Reads invoice via `gateway.loadInvoiceForProduct(product)` and wallet balance via `gateway.loadWalletBalance()`, prepares a `PendingConfirmation`, and moves to `CONFIRM_PAYMENT` (or stays). On failure, clears invoice/confirmation and stays/goes back to `CHECKOUT`.
- `confirmPaymentInternal` (lines 386–519): requires state `CONFIRM_PAYMENT`, a matching `confirmationId`, and `!paymentStarted && !paymentCompleted`. In real mode it **re-reads the invoice** before paying; if invoice ID or amount changed it rejects and requires a new confirmation. Calls `PaymentService.confirm(...)`; transitions `CONFIRM_PAYMENT → PAY`, then on outcome:
  - `PAID` → `VERIFY → DONE`
  - `PENDING_REDIRECT` → `VERIFY` (stores `redirectUrl`)
  - `UNVERIFIED` → `VERIFY` (may store redirect URL; message says payment will not be retried)
  - `FAILED` → `FAILED`
  - `REJECTED_EXPIRED` / `REJECTED_NEEDS_RECONFIRMATION` → stay/re-prepare confirmation
  - `REJECTED_DUPLICATE` / `REJECTED_DISABLED` / `REJECTED_LIMIT` → message, no state change
- `verifyPaymentInternal` (lines 544–577): only in `VERIFY`; calls `paymentService.verify(...)` (read-only); on `PAID` sets `paymentCompleted` and transitions to `DONE`.

**Classification:** state machine and session guard logic are **IMPLEMENTED** and **VERIFIED by code inspection/tests**; the purchase entry wiring and the real checkout capability are **not** available end-to-end.

### 5.1 Mermaid state machine (as implemented + proposed wiring)

```mermaid
stateDiagram-v2
    [*] --> UNDERSTAND
    UNDERSTAND --> UNDERSTAND
    UNDERSTAND --> SEARCH_LOOP
    UNDERSTAND --> PRESENT
    UNDERSTAND --> FAILED
    SEARCH_LOOP --> SEARCH_LOOP
    SEARCH_LOOP --> UNDERSTAND
    SEARCH_LOOP --> PRESENT
    SEARCH_LOOP --> FAILED
    PRESENT --> PRESENT
    PRESENT --> SELECTED
    PRESENT --> FAILED
    SELECTED --> CHECKOUT
    SELECTED --> FAILED
    CHECKOUT --> CHECKOUT
    CHECKOUT --> CONFIRM_PAYMENT : invoice + wallet read
    CHECKOUT --> FAILED
    CONFIRM_PAYMENT --> CONFIRM_PAYMENT : invoice changed / confirmation expired
    CONFIRM_PAYMENT --> CHECKOUT : re-read invoice failure
    CONFIRM_PAYMENT --> PAY : explicit user confirm (exact id + amount)
    CONFIRM_PAYMENT --> FAILED
    PAY --> PAY
    PAY --> VERIFY : request returned / timeout / redirect
    PAY --> FAILED
    VERIFY --> VERIFY : read-only status check
    VERIFY --> DONE : paid order read-back verified
    VERIFY --> FAILED
    DONE --> [*]
    FAILED --> [*]

    note right of SELECTED
        Frontend «خرید این محصول» currently does NOT
        call /api/select (placeholder returns unavailable).
        Real mode also requires user to create an unpaid
        invoice on basalam.com (no basket/order write API).
    end note
    note right of CONFIRM_PAYMENT
        Wallet pay_driver key is UNVERIFIED.
        Payment must use the user's real Basalam wallet
        only; no mock/external gateway.
    end note
```

---

## 6. Existing Checkout & Payment Architecture

### 6.1 `CheckoutGateway` (`src/main/java/com/basalam/checkout/CheckoutGateway.java`)
Methods: `isMock()`, `beginCheckout(Product)`, `loadInvoiceForProduct(Product)`, `loadWalletBalance()`, `pay(Invoice, Product)`, `verifyPaid(Invoice, Product, long notBeforeMs)`.
Contract: `pay` "performs the payment write (if any)… must never retry automatically"; `verifyPaid` "must return true only when a read confirms it… orders paid before `notBeforeMs` are not accepted."

### 6.2 `ManualCheckoutGateway` (real API path)
```java
// header comment (lines 20-23):
// Real-API checkout helper. Basalam exposes no cart/order creation endpoint, so the user
// adds the product and creates an unpaid order manually; the agent then reads invoices.
```
- `beginCheckout` (lines 39–47): returns instructions telling the user to add the product to the basket on basalam.com, place the order **without paying**, then press «بررسی فاکتورها»; includes product link when valid.
- `loadInvoiceForProduct` (lines 50–91): calls `api.getUnpaidInvoices()` and `api.getPayableInvoices()` in parallel, matches by `invoice.matchesProduct(product.id())`, rejects missing/non-positive amount. Throws explicit "invoice response shape must be confirmed in Phase 0" errors when unreadable/empty.
- `loadWalletBalance` (lines 94–101): `api.getMe().id()` then `api.getWalletBalance(userId)`.
- `pay` (lines 104–124): fails if `!config.realPaymentReady()` or amount ≤ 0; calls `api.createPayment(invoice.id(), config.payDriver, invoice.amount(), config.paymentCallback)`. If response has a redirect URL, returns `PaymentResult.redirect(...)`; otherwise returns `PaymentResult.success("payment request sent; awaiting readable confirmation from Basalam")`. On timeout/network returns `PaymentResult.unknown(...)` — no retry. Other errors return `PaymentResult.failed(...)`.
- `verifyPaid` (lines 127–162): `getUnpaidInvoice(invoice.id())` must not contain the invoice; `getPayableInvoices()` must not contain it; then `getCustomerOrders()` must contain an order where `order.isPaid()`, `order.containsProduct(product.id())`, amount matches invoice amount (when both non-null), and `paid_at` is not more than 5 minutes older than `notBeforeMs`. Any exception → `false`.

### 6.3 `MockCheckoutGateway` (demo path)
Header: "Demo checkout: simulates cart, order and wallet payment with zero write API calls." Simulated wallet balance `1_000_000_000`, simulated invoice IDs starting at `900_000`, `pay` simulates success, `verifyPaid` simulated. **Never** acceptable as evidence of a real purchase.

### 6.4 `PaymentService` (`src/main/java/com/basalam/checkout/PaymentService.java`)
Header: "Enforces payment guards: confirmation bound to exact invoice+amount, real-payment switch, max amount, budget, local attempt log and no automatic retry."
- Confirmation TTL: `15 * 60 * 1000L` ms.
- `prepareConfirmation(sessionId, product, invoice)` — binds confirmation to session + exact invoice/amount/product.
- `confirm(...)` — validates confirmation ID/TTL/invoice/product, real-payment readiness, max amount, budget, duplicate attempt log; removes confirmation so it cannot be reused concurrently; invokes the caller's pre-pay callback (state → PAY) before any write/log; writes local attempt log **BEFORE** any payment call; invokes gateway `pay`; never retries automatically after exception/timeout; maps result to `PAID`, `PENDING_REDIRECT`, `UNVERIFIED`, `FAILED`, or `REJECTED_*`.
- `verify(...)` (lines 210–234): "Read-only verification path, used after a redirect or timeout. Never calls pay again." Checks gateway `verifyPaid`; requires a minimum elapsed interval since last attempt (`lastAttemptStartMs`).
- `PaymentAttemptLog`: append-only JSONL file (`payment-attempts.log`); statuses `ATTEMPT_STARTED`, `CALL_RETURNED`, `PENDING_REDIRECT`, `SUCCESS`, `FAILED`, `UNKNOWN`, `UNVERIFIED`; `BLOCKING` set includes `STARTED`, `CALL_RETURNED`, `PENDING_REDIRECT`, `SUCCESS`, `UNKNOWN`, `UNVERIFIED`; `hasBlockingAttempt(invoiceId)` prevents duplicate payment for an invoice.

**Classification:** guards, state transitions, attempt log, and no-retry behavior are **IMPLEMENTED** and covered by tests (`PaymentFlowTest`, `ManualCheckoutGatewayTest`). Real wallet payment remains **UNVERIFIED**.

---

## 7. Existing Implementation vs Documentation Matrix

| Capability | In code? | In spec? | Honest classification |
|---|---|---|---|
| Product search (`POST /v1/products/search`) | Yes | Yes (response undocumented historically, live-observed shape in parser) | **IMPLEMENTED**; request path **VERIFIED**, response shape captured empirically — not an invoice/payment concern |
| Product details (`GET /v1/products/{id}`) | Yes | Yes, rich `ReadProductResponse` | **VERIFIED** + **IMPLEMENTED** |
| Categories (`GET /v1/categories`) | Yes | Yes | **VERIFIED** + **IMPLEMENTED** |
| Shipping info (`GET /v1/shipping/profile-products/{id}/shipping-info`) | Yes | Yes, `PublicProductZonesResponse` | **VERIFIED** + **IMPLEMENTED** |
| Current user (`GET /v1/users/me`, HTTPBearer) | Yes | Yes | **VERIFIED** + **IMPLEMENTED** |
| Wallet balance (`POST /v1/users/{id}/balance`, HTTPBearer) | Yes | Yes (`array<integer>`) | **VERIFIED** (request) + **IMPLEMENTED**; unit/semantics **UNVERIFIED** |
| Active basket read (`GET /v1/baskets`) | Yes (`getActiveBasket`) | Yes, 200 schema `{}` | Request **VERIFIED**; response **UNVERIFIED**; read-only |
| Add to basket / update basket | **No** | **No endpoint** | **UNAVAILABLE** |
| Create order / invoice (checkout) | **No** | **No endpoint** | **UNAVAILABLE** |
| Unpaid invoices (`GET /v1/invoices/unpaid`) | Yes | Yes, 200 schema `{}` | Request **VERIFIED**; response **UNVERIFIED** (parser relies on fixture-assumed shape) |
| Payable invoices (`GET /v1/invoices/payable`, `page`+`per_page` required) | Yes | Yes, 200 schema `{}` | Request **VERIFIED**; response **UNVERIFIED** |
| Invoice payment initiation (`POST /v1/invoices/{id}/payments`) | Yes (`createPayment`, `safeRead=false`) | Yes, request body documented; 200 schema `{}` | Request **VERIFIED**; response + driver semantics **UNVERIFIED**; **IMPLEMENTED** behind fail-closed flags |
| Payment callbacks (`GET/POST /v1/payments/{id}/callbacks`) | No | Yes, 200 schema `{}` | **UNVERIFIED**; not implemented |
| Wallet transactions (`GET /v1/users/{id}/transactions`) | No | Yes, `HistoryPaginationResponse` | **VERIFIED** (spec), not implemented |
| Wallet expenses/spend (`POST /v1/users/{id}/expenses`, etc.) | No (intentionally excluded from allow-list) | Yes, HTTPBearer | **VERIFIED** as endpoint but **not documented as invoice payment** — do not substitute |
| Customer orders list/detail (`GET /v1/customer-orders`, `/{id}`) | List yes; detail allow-listed but unused | Yes, documented schemas + 401/403/422 | **VERIFIED** + **IMPLEMENTED** (list) |
| Appstore Pay endpoints (`/v1/pay/*`, `X-Gateway-Secret`) | No | Yes, separate developer gateway | **VERIFIED** as different product; **NOT applicable** to shopping invoice payment |
| Frontend purchase click wiring | Placeholder only | n/a | **UNAVAILABLE / stub** |
| Mock checkout & simulated wallet | Yes | n/a | **IMPLEMENTED** (demo only; not a real purchase) |

---

## 8. Verified Basalam API Capabilities (Evidence Table)

Columns are exactly as required. "Verified Response" describes what the OpenAPI spec documents, not what has been observed live; where the spec has an empty schema, the response is marked UNVERIFIED.

| Capability | HTTP Method | Endpoint | Verified Request | Verified Response | Existing Implementation | Evidence | Confidence |
|---|---|---|---|---|---|---|---|
| Current user identity | GET | `/v1/users/me` | `HTTPBearer`; optional header `with-out-vendor` (bool); no body | `PrivateUserResponse` with `id`, `name`, … (spec schema) | `HttpBasalamApi.getMe()` sends `with-out-vendor: true`; `ManualCheckoutGateway` uses `id` as wallet `user_id` | `reports/openai_document.json`; `reports/API_REPORT.md` §2.6; `HttpBasalamApi.java:276-281` | High (request/spec) |
| Wallet balance | POST | `/v1/users/{user_id}/balance` | Path `user_id` int; `HTTPBearer`; body `{filters: [BalanceFilter{cash?, settleable?, vendor=true, customer=true, gold=true, salam_tamin=true}]}` | `array<integer>` parallel to filters; unit **UNVERIFIED** | `HttpBasalamApi.getWalletBalance(userId)` sends cash/settleable/vendor/customer/gold/salam_tamin filters; parser reads first integer (fixture `balance.json` is `[1500000]`) | `reports/openai_document.json` (`wallet_402c5a_BalanceFilter`); `HttpBasalamApi.java:293-303`; `src/test/resources/fixtures/balance.json` | Request High; semantics/unit Low-Medium |
| Active basket read | GET | `/v1/baskets` | Query `refresh` bool default false; `source_page` enum `basket|address|checkout`; no security declared | **200 schema `{}` — UNVERIFIED** | `HttpBasalamApi.getActiveBasket()` calls with `refresh=false`; not used in purchase path | `reports/openai_document.json`; `reports/API_REPORT.md` §2.7; `HttpBasalamApi.java:305-308` | Request High; response Low/UNVERIFIED |
| Basket product status | GET | `/v1/baskets/products/{product_id}/status` | Path `product_id` | **200 schema `{}` — UNVERIFIED** | Not implemented | `reports/openai_document.json`; `reports/API_REPORT.md` §2.7 | Low |
| Add any product to basket | — | **NO ENDPOINT** | — | — | Not implemented; **no legitimate way in documented API** | Spec has only `GET /v1/baskets*`; `reports/API_REPORT.md` §2.7/§2.8 ("Checkout: create order/invoice from basket — NOT FOUND"); `ManualCheckoutGateway.java:20-23` | High (absence) |
| Unpaid / saleable / payable invoices | GET | `/v1/invoices/unpaid` | Query `invoice_id` int optional; `status` enum `saleable|payable|unpaid`; `page` default 1; `per_page` default 20; `sort` `ASC|DESC` default `DESC`; no security declared | **200 schema `{}` — UNVERIFIED** (parser assumes array of invoice objects with `id`, `amount`, `status`, `postal_address`, `shipping_cost`, `items[].product_id/title/quantity/price`) | `getUnpaidInvoices()` → `page=1&per_page=20&sort=DESC`; `getUnpaidInvoice(id)` → `invoice_id=<id>&...`; used by `ManualCheckoutGateway.loadInvoiceForProduct` and `verifyPaid` | `reports/openai_document.json`; `reports/API_REPORT.md` §2.8; `HttpBasalamApi.java:311-333`; fixtures `invoices_unpaid.json`, `invoices_payable.json` (test fixtures only, not live-verified) | Request High; response shape Medium/UNVERIFIED |
| Payable invoices | GET | `/v1/invoices/payable` | Query `page` int **required**, `per_page` int **required**; no security declared | **200 schema `{}` — UNVERIFIED** | `getPayableInvoices()` → `page=1&per_page=20`; used in invoice match and verification | `reports/openai_document.json`; `reports/API_REPORT.md` §2.8; `HttpBasalamApi.java:329-333`; fixture `invoices_payable.json` | Request High; response Medium/UNVERIFIED |
| Create invoice / order from basket | — | **NO ENDPOINT** | — | — | Not implemented | `reports/API_REPORT.md` §2.8; `ManualCheckoutGateway.java:20-23`; spec path inventory | High (absence) |
| Create invoice payment | POST | `/v1/invoices/{invoice_id}/payments` | Path `invoice_id` int; body `CreatePaymentRequestModel` with required `pay_drivers` map `string -> {amount:int>=0, option_code?:string(2..50)}` and `callback` string; optional `option_code`, `national_id`, `pay_for_pro_subscription=false`; no security declared | **200 schema `{}` — UNVERIFIED**; driver key names, redirect/payment_id fields, error semantics undocumented | `HttpBasalamApi.createPayment(invoiceId, driver, amount, callback)` sends body under `BASALAM_PAY_DRIVER` / `BASALAM_PAYMENT_CALLBACK`; `safeRead=false` (single attempt, no retry); `extractRedirectUrl` opportunistically checks `redirect_url`, `redirectUrl`, `pay_url`, `payment_url`, `paymentUrl`, `url`, `link` | `reports/openai_document.json` (`order_70a17f_PaymentDriver`, `..._CreatePaymentRequestModel`); `reports/API_REPORT.md` §2.8; `HttpBasalamApi.java:350-359`; `ManualCheckoutGateway.java:104-124` | Request High; response/wallet driver UNVERIFIED |
| Payment callback | GET / POST | `/v1/payments/{payment_id}/callbacks` | Path `payment_id` int; query `callback` string **required**; no security declared | **200 schema `{}` — UNVERIFIED** | Not implemented | `reports/openai_document.json`; `reports/API_REPORT.md` §2.8 | Low/UNVERIFIED |
| Wallet transaction history | GET | `/v1/users/{user_id}/transactions` | Path `user_id`; `HTTPBearer`; pagination params | `HistoryPaginationResponse` (documented) | Not implemented | `reports/openai_document.json`; `reports/API_REPORT.md` §2.9 | Request/response spec High; not exercised |
| Wallet spend credit (expenses) | POST | `/v1/users/{user_id}/expenses` | `HTTPBearer`; body `{reason_id, reference_id>0, amount>0, description, types, settleable, references, first_spent_from_cash}` | `SpendResponse {id, amount, reference_id, items[], references[]}` (documented) | Deliberately **excluded** from `AllowList`; not documented as invoice payment | `reports/openai_document.json`; `reports/API_REPORT.md` §2.9; `AllowList.java` comment | Endpoint High; use for invoice payment **Low / prohibited by policy** |
| Lookup/rollback expense by reference | GET/DELETE | `/v1/users/{user_id}/expenses/by-ref/{reason_id}/{reference_id}`; `/expenses/{expense_id}` | `HTTPBearer` | Documented schemas | Not implemented | `reports/openai_document.json`; `reports/API_REPORT.md` §2.9 | High (endpoint) |
| Customer orders list | GET | `/v1/customer-orders` | Many filters (`ids`, `customer_ids`, `vendor_ids`, `product_ids`, `coupon_code`, `items.title[like]`, `parcels.statuses`, `customer_name[like]`, `paid_at[gte|lte]`, `parcels.estimate_send_at[gte|lte]`, `sort` default `paid_at:desc`, `per_page` max 30 default 10, cursor); 401/403/422 documented; requires `customer.order.read` per description | `OrdersResponse {data, next_cursor, previous_cursor}` | `getCustomerOrders()` → `per_page=20&sort=paid_at:desc`; used in `verifyPaid` | `reports/openai_document.json`; `reports/API_REPORT.md` §2.10; `HttpBasalamApi.java:335-341`; fixture `customer_orders.json` | High (spec); live evidence not recorded for payment flow |
| Customer order detail | GET | `/v1/customer-orders/{order_id}` | Path `order_id`; documented 401/403/422 | `OrderResponse {id, hash_id, amount_drivers, amount, has_credit, bnpl_amount, installment_amount, coupon(s), coupon_discount, credit_amount, paid_at, created_at, customer, parcels, service_fee, pro_subscription_id, pro_subscription_amount}` | Allow-listed (`GET /v1/customer-orders/\d+`) but not called by current gateway; `amount_drivers` includes `gateway, credit, salampay, other, total` | `reports/openai_document.json`; `reports/API_REPORT.md` §2.10; `AllowList.java` | High (spec) |
| Product detail | GET | `/v1/products/{product_id}` | Path `product_id` | `ReadProductResponse` (`id`, `title`, `price`, `inventory`, `is_saleable`, `is_showable`, `is_available`, `primary_price`, `variants`, `has_selectable_variation`, `can_add_to_cart`, `shipping_data`, `free_shipping`, …); 404 possible | Implemented (`getProductDetails`); used by search loop to confirm saleability | `reports/openai_document.json`; `reports/API_REPORT.md` §2.3; `HttpBasalamApi.java:172-180` | High |
| Product variation lookup | GET | `/v1/products/{product_id}/variations/{variation_id}` | **Only PATCH documented; no GET in spec** | — | Variations come from product detail `variants` instead | `reports/openai_document.json`; `reports/API_REPORT.md` §2.3 | High (absence of GET) |
| Shipping info for product | GET | `/v1/shipping/profile-products/{product_id}/shipping-info` | Path `product_id` | `PublicProductZonesResponse {product_id, vendor_id, shipping_zones, free_shipping_zones}` | Implemented (`getShippingInfo`) | `reports/openai_document.json`; `HttpBasalamApi.java:246-254` | High |
| Appstore Pay pre-transaction / methods / inquiry | POST/GET | `/v1/pay/pre-transactions`, `/v1/pay/methods`, `/v1/pay/transactions`, `/v1/pay/transactions/{hash_id}/inquiry` | `APIKeyHeader` (`authorization` = API key) plus `X-Gateway-Secret` header; Appstore developer gateway | Documented resources (`PreTransactionResource`, etc.); `payment_method` may suggest `wallet` on that pay page | Not implemented; **not the shopping-invoice payment mechanism** | `reports/openai_document.json`; `reports/API_REPORT.md` §2.13 | High (that it is a separate gateway) |
| Login / token acquisition | — | **NO ENDPOINT** | — | — | Token supplied externally via config/env | `reports/API_REPORT.md` §2.6/§3 "NOT FOUND"; `reports/BASALAM_API_AUDIT.md` | High (absence) |

**Note on the evidence table:** No live end-to-end purchase call is recorded in this repository. `reports/PHASE0_REPORT.md` (2026-12-28) states no live calls succeeded (all timeouts; `BASALAM_TOKEN` was not set). `reports/M7_LIVE_EVALUATION_RESULTS.md` confirms its scope was read-only and that no basket/checkout/order/payment call was made, with `ENABLE_REAL_PAYMENT=false`, `BASALAM_PAY_DRIVER` empty, `BASALAM_PAYMENT_CALLBACK` empty. Invoice/payment fixtures under `src/test/resources/fixtures/` are **test fixtures**, not live captures.

---

## 9. Endpoint Classification Table (Purchase-Relevant Inventory)

| Endpoint / Capability | Method | Classification | Reason |
|---|---|---|---|
| `GET /v1/users/me` | GET | **VERIFIED + IMPLEMENTED** | Documented HTTPBearer, implemented and used |
| `POST /v1/users/{user_id}/balance` | POST | **VERIFIED (request) + IMPLEMENTED** | Documented HTTPBearer; parser/unit semantics UNVERIFIED |
| `GET /v1/baskets` | GET | **VERIFIED (path) / UNVERIFIED (response)** | Read-only; 200 schema empty; not used for purchase |
| `GET /v1/baskets/products/{product_id}/status` | GET | **VERIFIED (path) / UNVERIFIED (response)** | Not implemented |
| Cart add / basket mutation | — | **UNAVAILABLE** | No endpoint in spec |
| `GET /v1/invoices/unpaid` | GET | **VERIFIED (request) / UNVERIFIED (response)** | Implemented with fixture-assumed shape |
| `GET /v1/invoices/payable` | GET | **VERIFIED (request) / UNVERIFIED (response)** | Implemented with required pagination |
| Order / invoice creation (checkout) | — | **UNAVAILABLE** | No endpoint in spec; manual user step required |
| `POST /v1/invoices/{invoice_id}/payments` | POST | **IMPLEMENTED (guarded) / PARTIALLY VERIFIED (request only)** | Request schema documented; response schema empty; wallet driver key UNVERIFIED; fail-closed behind env flags |
| `GET /v1/payments/{payment_id}/callbacks` | GET | **VERIFIED (path) / UNVERIFIED (response)** | Not implemented |
| `POST /v1/payments/{payment_id}/callbacks` | POST | **VERIFIED (path) / UNVERIFIED (response)** | Not implemented |
| `GET /v1/customer-orders` | GET | **VERIFIED + IMPLEMENTED** | Documented schema; used for verification |
| `GET /v1/customer-orders/{order_id}` | GET | **VERIFIED** | Allow-listed, not yet consumed |
| `GET /v1/users/{user_id}/transactions` | GET | **VERIFIED** | HTTPBearer; not implemented |
| `POST /v1/users/{user_id}/expenses` and `/expenses*` | POST/GET/DELETE | **VERIFIED (endpoint) / PROHIBITED as invoice-payment substitute** | Not documented as invoice payment; excluded from allow-list |
| `/v1/pay/*` (Appstore) | POST/GET | **VERIFIED (separate gateway) / NOT APPLICABLE** | Requires API key + gateway secret; developer app store payments |
| Frontend purchase handler | — | **UNAVAILABLE (placeholder)** | Returns `status: 'unavailable'`; `PURCHASE_AVAILABLE=false` |
| Mock checkout gateway | — | **IMPLEMENTED (demo only)** | Simulates wallet; never real evidence of purchase |
| Checkout/confirm/verify WebServer routes | POST/GET | **IMPLEMENTED** | Local server routes; no auth/CSRF; frontend purchase button not wired |

---

## 10. Wallet Balance & Identity Evidence

- Identity comes from `GET /v1/users/me` (`HTTPBearer`), response schema `core_a74ad8_PrivateUserResponse` with `id`. The path parameter `user_id` for wallet calls is inferred to equal that `id`; the spec does not explicitly say so (`reports/API_REPORT.md` §2.9).
- Balance is fetched with `POST /v1/users/{user_id}/balance` and a filter array. `wallet_402c5a_BalanceFilter` fields: `cash`, `settleable`, `vendor` (default true), `customer` (default true), `gold` (default true), `salam_tamin` (default true). Response is `array<integer>`, one integer per filter, but ordering/unit is **not documented**.
- `HttpBasalamApi.balanceFilterBody()` sends all six filters (cash, settleable, vendor, customer, gold, salam_tamin). `WalletBalance` model parses the array; test fixture is `[1500000]`.
- The **currency unit** for product, invoice, and wallet amounts is not documented in the spec for shopping/payment operations (only shipping-config and Appstore Payment explicitly state Rial). The application internally labels prices as Rial and displays Toman (`PriceUnit.RIAL`, `priceUnitLabel`), and `AppConfig`/`PaymentService` treat `MAX_PAYMENT_AMOUNT` and budget in Toman. **This unit mapping is implementation convention, not API-verified.**
- There is **no endpoint to top up the wallet** and no endpoint to verify a wallet debit tied to invoice payment directly (except later reading `transactions` history, which is not implemented).

**Verdict:** balance **read** is implemented and request-verified; balance **use for payment** is not a separate call — it must happen through `POST /v1/invoices/{id}/payments` with the correct `pay_driver`. Whether the "customer" wallet balance filter and that driver correspond is **UNVERIFIED**.

---

## 11. Basket / Cart Mechanism Analysis

**Documented endpoints in the `Order` tag (all legacy v2, 200 schema `{}`):**
1. `GET /v1/baskets` — active basket read (`refresh`, `source_page`).
2. `GET /v1/baskets/products/{product_id}/status` — product variation status read.
3. `GET /v1/invoices/unpaid`.
4. `GET /v1/invoices/payable`.
5. `POST /v1/invoices/{invoice_id}/payments`.
6. `GET`/`POST /v1/payments/{payment_id}/callbacks`.

There is **no** `POST /v1/baskets`, no basket item add/update/delete, and no checkout/order-creation endpoint anywhere in the 122 documented paths. `GET /v1/baskets` cannot mutate state.

**Conclusion**
- Programmatic cart building and invoice/order creation from the «خرید این محصول» click are **UNAVAILABLE** via the documented public API.
- The only currently legitimate path to obtain a payable invoice is the existing `ManualCheckoutGateway` design: the user opens the Basalam product page (link validated by `ProductUrl.validateOrNull`), adds the product to the basket on basalam.com, and creates an order **without paying**. Then the agent reads `/v1/invoices/unpaid` and `/v1/invoices/payable` and matches the product.
- This manual step is a **hard blocker** for a one-click purchase. A web-only/undocumented internal checkout flow is not acceptable as VERIFIED; it would be UNVERIFIED and against the evidence rules unless officially documented/confirmed by Basalam.

**Classification:** basket read **VERIFIED (path)**; cart mutation & invoice creation **UNAVAILABLE**; the manual workaround is **IMPLEMENTED**.

---

## 12. Invoice Discovery & Matching Analysis

**Implementation (`ManualCheckoutGateway.loadInvoiceForProduct`)**
- Reads unpaid and payable invoice lists (both page 1, per_page 20) concurrently.
- Collects all invoices; finds one where `invoice.matchesProduct(product.id())` (product ID matched against invoice items).
- Rejects an invoice with null/non-positive amount with an explicit Phase-0-shape warning.
- If nothing matches: throws "no unpaid invoice found for this product…" mentioning response-shape confirmation; includes partial read error if one of the two list calls failed.
- `getUnpaidInvoice(invoiceId)` is used in verification to check the specific invoice is no longer unpaid.

**Parser assumptions (`HttpBasalamApi` + `Invoice` model)**
- The spec gives no response schema for either invoice endpoint. The parser and fixtures assume an array of objects with fields: `id`, `amount`, `status`, `postal_address`, `shipping_cost`, `items[] {product_id, title, quantity, price}`.
- These assumptions are consistent with test fixtures (`invoices_unpaid.json` → id 9001, amount 275000; `invoices_payable.json` → id 9002, amount 300000) and with `ManualCheckoutGatewayTest`, but they are **not verified** against live API documentation or a recorded live response.

**Risks**
- Actual response shape may differ (envelope object, different field names, pagination), causing parse failures or wrong amounts.
- Pagination: only page 1 of 20 is read; with many invoices a matching one could be missed. `getUnpaidInvoices` also sends `status` omitted/all; `sort=DESC`.
- Product matching relies on items' `product_id`; variants are not matched by variation ID.
- Invoice amount is trusted as final payable amount, but whether it includes shipping/coupon/discount/credit is not documented. The user must confirm the final amount shown by the agent that came from the invoice `amount`.

**Classification:** invoice read **IMPLEMENTED + PARTIALLY VERIFIED (request)**; response/matching fields **UNVERIFIED**; invoice creation **UNAVAILABLE**.

---

## 13. Invoice Payment Initiation Analysis

**Documented request (`POST /v1/invoices/{invoice_id}/payments`)**
- Path: `invoice_id` integer (required).
- Body (`CreatePaymentRequestModel`):
  - `pay_drivers` (required): map `string -> PaymentDriver { amount*: integer >= 0, option_code?: string (2–50 chars) }`.
  - `callback` (required): string.
  - `option_code` (optional): string 2–50 chars.
  - `national_id` (optional): string.
  - `pay_for_pro_subscription` (optional boolean, default false).
- Security: none declared in the operation; no global security. Whether a bearer token is required in practice is **UNKNOWN** (like most Order endpoints). The wallet endpoints do declare `HTTPBearer`, so the client currently sends its access token on all calls (`HttpBasalamApi.send` adds bearer when configured).
- Responses: `200` with schema `{}` (undocumented), `422` with `{message, errors[{location, message, type}]}`. No `401/403` documented. No idempotency header/key documented. No description; no statement that a paid invoice rejects a second payment.

**Undocumented critical unknowns**
1. **Valid `pay_drivers` keys** — spec only says `order_70a17f_PaymentDriver` has `amount` and `option_code`; the map key (driver name) is unconstrained in schema and no enum/list is provided. Whether keys like `wallet`, `credit`, `gateway` exist is **UNVERIFIED**.
2. **Meaning of `option_code`** — not documented; possibly gateway-specific option.
3. **`callback` semantics** — a return URL presumably, but no format/allow-list/handling documented.
4. **Response body** — even on 200, the schema is empty. The implementation guesses a redirect URL via `extractRedirectUrl` checking common keys (`redirect_url`, `redirectUrl`, `pay_url`, `payment_url`, `paymentUrl`, `url`, `link`), which is a guess, not a verified contract. There is no documented `payment_id` to call `/v1/payments/{payment_id}/callbacks`.
5. **Amount rules** — whether `pay_drivers.<driver>.amount` must equal the invoice total; currency unit; whether partial/mixed drivers are allowed. UNVERIFIED.
6. **Wallet debit behavior** — whether a wallet driver debits the customer wallet immediately and returns success, or redirects, or requires a callback. UNVERIFIED.
7. **Error/duplicate behavior** — whether a repeated payment POST is rejected or double-charges. UNVERIFIED; no idempotency guarantee.

**Implementation (`HttpBasalamApi.createPayment`)**
```java
body.put("pay_drivers", Map.of(driver, driverBody)); // key = config.payDriver; value {amount, option_code?}
body.put("callback", callback);
send("POST", "/v1/invoices/" + invoiceId + "/payments", null, Json.write(body), false);
```
- `safeRead=false` → `attempts = 1`; retries never happen on this financial POST.
- `ManualCheckoutGateway.pay` requires `config.realPaymentReady()` (ENABLE_REAL_PAYMENT=true, MAX_PAYMENT_AMOUNT>0, BASALAM_PAY_DRIVER non-blank, BASALAM_PAYMENT_CALLBACK non-blank); otherwise returns `PaymentResult.failed` before calling the API.
- A response containing a redirect URL yields `PENDING_REDIRECT` (user is sent to the link, then clicks verify). Otherwise the implementation returns `PaymentResult.success("payment request sent; awaiting readable confirmation")`, which `PaymentService` maps carefully (see §15) rather than blindly treating 200 as paid.
- Timeout/network exception → `UNKNOWN`/`UNVERIFIED` outcome, no automatic retry, verify-only path.

**Classification:** endpoint/request **VERIFIED (spec)**; payment initiation **IMPLEMENTED** behind fail-closed flags; wallet-driver and response contract **UNVERIFIED**.

---

## 14. Wallet Payment Mechanism Verdict (Primary Question)

**There is no verified wallet-payment mechanism in the documented Basalam API as of the available evidence.**

What exists:
- `POST /v1/invoices/{invoice_id}/payments` with a generic `pay_drivers` map — request shape known, but **no driver key names documented**, so attributing a specific key to "customer Basalam wallet" is unverified.
- Wallet balance/history/expense endpoints under `/v1/users/{user_id}/...` (`HTTPBearer`). The `expenses` endpoint ("Spend Credit") is **not documented as an invoice payment mechanism**; using it to "pay" an order would be an invented workflow and is intentionally excluded from the allow-list.
- Appstore `/v1/pay/*` mentions a `payment_method` value `"wallet"` on a separate developer pay page — this is **not** the shopping-cart invoice payment flow and requires an Appstore API key + gateway secret. It cannot be used to pay a Basalam shopping invoice and must not be conflated with it.

**What would count as verified (needed before enabling real wallet payment):**
1. Official confirmation/documentation of the exact `pay_drivers` key for the customer's Basalam wallet (and `option_code` semantics, if required).
2. Confirmation that this driver debits the user's actual Basalam wallet for the invoice amount, with no external gateway redirect or at least a documented wallet path.
3. A documented response contract (paid synchronously vs redirect URL vs payment_id/callback) and how to distinguish success/pending/failure without guessing.
4. Confirmation of duplicate-payment rejection/idempotency behavior and amount/currency unit.
5. A recorded, approved sandbox/test transaction showing a paid customer order with the wallet debit (both read back via `GET /v1/customer-orders` and, if possible, `GET /v1/users/{id}/transactions`), before any production use.

Until then: the wallet-pay flow MUST remain disabled (`ENABLE_REAL_PAYMENT=false` by default; `BASALAM_PAY_DRIVER` empty → `realPaymentReady()` false), and the system must never fall back to a mock wallet or ask the user to use another gateway while claiming it is a Basalam-wallet purchase.

**Verdict table**

| Sub-question | Verdict | Classification |
|---|---|---|
| Endpoint that initiates invoice payment exists | Yes: `POST /v1/invoices/{id}/payments` | **VERIFIED** (request) / **IMPLEMENTED** |
| Documented wallet driver key | **No** | **UNVERIFIED** |
| Documented success/redirect response | **No** (200 schema `{}`) | **UNVERIFIED** |
| Wallet balance readable | Yes (`POST /v1/users/{id}/balance`) | **VERIFIED + IMPLEMENTED** |
| Wallet spend as invoice payment | **No** (not documented; prohibited as substitute) | **UNAVAILABLE / DO NOT USE** |
| Complete real wallet purchase today | **No** | Blocked by checkout gap + wallet driver verification |

---

## 15. Payment Confirmation & Verification Logic

### 15.1 Pre-payment confirmation (IMPLEMENTED)
- After invoice lookup, `refreshCheckoutInternal` calls `paymentService.prepareConfirmation(session.id, product, invoice)` and shows the exact invoice ID, amount, product, and wallet balance in `CONFIRM_PAYMENT`.
- Confirmation is a random ID bound to session + invoice ID + amount + product ID, with a **15-minute TTL**.
- `confirmPayment` requires the exact `confirmationId`; in real mode it **re-reads the invoice** just before paying; if `id` or `amount` changed, it creates a new confirmation and refuses to pay until the user confirms again. If the re-read fails, payment is rejected and the user is asked to re-check.
- The `PaymentService.confirm` guard chain also enforces real-payment settings, `MAX_PAYMENT_AMOUNT` (Toman convention), optional session budget, and duplicate-attempt blocking.
- Timing-safe/one-shot: pending confirmation is removed before the write so it cannot be reused concurrently; `session.paymentStarted`/`paymentCompleted` prevent a second attempt in the same session; the attempt log prevents repeats across sessions/restarts for the same invoice.

### 15.2 Payment call semantics (IMPLEMENTED)
- Exactly one `POST /v1/invoices/{id}/payments` call per confirmed confirmation ID. No retry on timeout/network error/5xx.
- Local attempt log entries are written before and after the call (`ATTEMPT_STARTED`, `CALL_RETURNED`, `PENDING_REDIRECT`, `SUCCESS`, `FAILED`, `UNKNOWN`, `UNVERIFIED`).
- A **200 response is not accepted as proof of payment**. If no redirect URL is parsed, the outcome is still verified through reads (see §15.3) — the gateway's "success" message says "payment request sent; awaiting readable confirmation from Basalam". `PaymentService.verify` is the only path that can yield `PAID` after a redirect or timeout, and it is strictly read-only.

### 15.3 Verified paid order requirement (IMPLEMENTED)
`ManualCheckoutGateway.verifyPaid(invoice, product, notBeforeMs)` returns true only if all hold:
1. `GET /v1/invoices/unpaid?invoice_id=<id>` no longer returns that invoice.
2. `GET /v1/invoices/payable?page=1&per_page=20` no longer returns that invoice.
3. `GET /v1/customer-orders?per_page=20&sort=paid_at:desc` returns an order that:
   - `isPaid()` is true (`paid_at` present/parseable? — implementation parses `paid_at` to `Instant`; order considered paid when `paid_at` present),
   - `containsProduct(product.id())` is true (matched through `parcels[].items[].product_id`),
   - `order.amount` equals the confirmed `invoice.amount` when both are non-null,
   - `paid_at` is not more than 5 minutes older than the attempt start (`paid_at + 5min >= notBeforeMs`).
4. Any read error → `false` (fail-closed).

**Limits/gaps**
- `verifyPaid` depends on the same undocumented invoice response shape; if the invoice parser silently fails to parse items, the invoice might not be found in the lists even when unpaid (false positive risk for "absent" checks). The code's verification requires the order check too, which mitigates this, but the order `amount` matching would fail if amounts differ (e.g., coupons/credit).
- `GET /v1/customer-orders` is checked only with page 1, `per_page=20`, default filters; an older paid order outside the first page or delayed indexing could cause false negatives (safe but requires user retry of *verification*, never payment).
- `OrderResponse.amount_drivers` exists in the documented schema and could strengthen verification (e.g., confirm wallet/credit breakdown), but current implementation doesn't use the order detail endpoint.
- Wallet transaction reconciliation (`GET /v1/users/{id}/transactions`) is not implemented; `main_reference_id`/`references` could later corroborate the debit.

**Classification:** confirmation, duplicate guard, no-retry, and read-back verification are **IMPLEMENTED**; the live reliability of these reads and the exact wallet linkage are **UNVERIFIED**.

---

## 16. Failure Modes, Timeouts, and Duplicate-Payment Guard

| Scenario | Current handling | Classification/quality |
|---|---|---|
| Network timeout or connection error on `POST .../payments` | `ManualCheckoutGateway` returns `PaymentResult.unknown` → `UNVERIFIED`; `HttpBasalamApi` does not retry (`safeRead=false`); attempt log marks `UNKNOWN`; user must use read-only verify. | **IMPLEMENTED**, correct fail-closed behavior |
| HTTP 5xx / 429 on payment POST | No retry (retryable condition requires `safeRead`); error mapped via `BasalamException` to failed (non-timeout) outcome; verify still available. | **IMPLEMENTED** |
| Payment returns 200 with no redirect and no parseable URL | Treated as "request sent, awaiting confirmation", not paid; `PaymentService` verifies by reads before `PAID`/`DONE`. | **IMPLEMENTED** (mitigates wrong assumption that HTTP 200 = paid) |
| Payment returns redirect URL | `PENDING_REDIRECT`; URL stored and shown in session; state `VERIFY`; user returns and clicks verify; read-only verification decides. | **IMPLEMENTED**, but redirect field is guessed from undocumented response → **UNVERIFIED** contract |
| Invoice ID or amount changes between preview and confirm | Real-mode pre-pay re-read detects change and requires a fresh confirmation; payment not sent. | **IMPLEMENTED** |
| Confirmation replay / reuse / wrong ID | Pending confirmation single-use, removed before write; session `paymentStarted` blocks repeats; wrong ID rejected. | **IMPLEMENTED** |
| Duplicate attempt after timeout/restart for same invoice | `PaymentAttemptLog.hasBlockingAttempt(invoiceId)` blocks if prior status in `STARTED/CALL_RETURNED/PENDING_REDIRECT/SUCCESS/UNKNOWN/UNVERIFIED`; only `FAILED` is non-blocking. | **IMPLEMENTED** |
| Verification reads fail (network/permission) | `verifyPaid` catches all and returns false; user gets non-paid message; no payment retry triggered. | **IMPLEMENTED** |
| Token missing/invalid | `requireAccessToken` throws before call; payment config fail-closed; invoice reads surface error. | **IMPLEMENTED** |
| Real payment disabled/incomplete env | `ManualCheckoutGateway.pay` returns failed; UI shows missing settings list (`ENABLE_REAL_PAYMENT=true`, `MAX_PAYMENT_AMOUNT`, `BASALAM_PAY_DRIVER`, `BASALAM_PAYMENT_CALLBACK`). | **IMPLEMENTED** |
| Success but `customer-orders` not yet updated (eventual consistency) | Verify returns false; user can re-verify (no re-pay). No documented SLA for order visibility. | Risk: **UNVERIFIED** timing; mitigation: re-read only, never auto-retry pay |
| 200 paid but wallet not actually debited (driver wrong) | Not detectable today unless wallet transactions/balance are checked; wrong driver name could cause gateway redirect or failure. | **UNVERIFIED**; strengthen verification with balance/transactions/order `amount_drivers` once contract verified |
| Parse failure of invoice list | `loadInvoiceForProduct` throws explicit "shape must be confirmed" errors; verify might falsely consider invoice absent, but order check still required. | Risk: shape **UNVERIFIED** |
| Multiple invoices for same product in page 1 | Picks the first matching invoice in combined unpaid+payable order; user confirms exact ID/amount before payment, but could confuse. | Risk: acceptable with explicit confirmation; better filter by latest/status |
| LLM attempts to call payment tools | No payment/mutation tools are exposed in the LLM tool catalog; payment is only via explicit server routes. | **IMPLEMENTED** safety boundary |

---

## 17. Security, Auth, and Secret Handling

**Auth**
- `GET /v1/users/me` and the seven Wallet operations declare `HTTPBearer`; 129 of 167 operations declare no security at all (including all Order/payment endpoints). The client attaches the bearer token when configured, but the API's required auth for payment calls is undocumented.
- No login/OTP-login/refresh endpoint exists in the spec; the user's access token must be provided externally (`BASALAM_TOKEN` env, per `AppConfig`). There is no documented OAuth browser flow in the spec.

**Network/secret hygiene**
- `HttpBasalamApi` follows `HttpClient.Redirect.NEVER` (avoids leaking bearer tokens to redirects).
- Error sanitization exists (`ErrorSanitizer`, `sanitizeCheckoutMessage`) to avoid leaking secrets/PII into messages.
- `PaymentAttemptLog` comment: "No secrets or personal data are stored here."
- Token values are not printed in reports/logs (verified by `M7_LIVE_EVALUATION_RESULTS.md` behavior; no tokens in repo).

**Local server exposure**
- `WebServer` binds `127.0.0.1`. Routes `/api/request|reply|select|refresh-checkout|confirm|verify` and `/api/state?sessionId=` have **no authentication or CSRF token** in code; any local process/webpage able to reach `127.0.0.1` could call confirm/verify. Session IDs are random UUIDs but routes accept `sessionId` from the client. **Risk** if the frontend is exposed or browser is used on an untrusted page. A purchase flow triggered from a browser button needs CSRF/origin protection and session binding (PROPOSED).
- Sessions are stored in an in-memory map; a restart loses pending confirmations (payment attempt log persists on disk).
- No secrets in frontend; frontend talks to local backend via `API_BASE_URL` configured in `frontend/src/services/agentApi.ts`.

**Payment safety constraints in code**
- `AllowList` allows exactly 13 rules: search, products list/detail, categories, shipping info, `/users/me`, wallet balance, baskets read, invoices unpaid/payable, customer-orders list/detail, and the single guarded `POST /v1/invoices/\d+/payments`. Vendor/admin endpoints and `/expenses` are intentionally absent — this is a deliberate safety boundary that must be preserved.
- `HttpBasalamApi.send` retries only for `safeRead=true` (GETs + search) on 429/5xx/network; financial POST uses `safeRead=false` and a single attempt.

**Gaps**
- No verification that `BASALAM_PAY_DRIVER` is a wallet driver (cannot be, until spec confirms keys).
- Undocumented auth on Order endpoints means a live payment might require cookie/session instead of bearer; unknown.
- No request signing/idempotency key exists in the API or client.

---

## 18. Configuration & Feature Flags

From `AppConfig.java` (defaults and meaning):

| Setting | Default | Purpose | Current state / notes |
|---|---|---|---|
| `BASALAM_TOKEN` (env access token; see `HttpBasalamApi.requireAccessToken`) | empty | Bearer token for `/users/me`, wallet, and potentially Order calls | Must be supplied externally; no login endpoint |
| `BASALAM_BASE_URL` / API base (per `AppConfig`/reports) | `https://openapi.basalam.com` (per `PHASE0_REPORT.md`) | Gateway base URL | One server in spec |
| `ENABLE_REAL_PAYMENT` | `false` | Master switch for real payment | Fail-closed; must remain false until wallet driver verified |
| `MAX_PAYMENT_AMOUNT` | `0` (Toman convention) | Per-payment maximum | 0 disables real payment readiness |
| `CHECKOUT_MODE` | `manual` | `manual` = `ManualCheckoutGateway` (real reads, manual order creation); `mock` = `MockCheckoutGateway` | Mock is demo only, zero write calls, simulated wallet |
| `BASALAM_PAY_DRIVER` | `""` | Map key sent in `pay_drivers` | **No verified value exists in spec/repo** |
| `BASALAM_PAYMENT_CALLBACK` | `""` | `callback` body field | Required string; contract semantics undocumented |
| HTTP timeout / max retries (`httpMaxRetries` used with `safeRead`) | per config | GET/search retry only | Retries never applied to financial POST |

`config.realPaymentReady()` requires all four: `enableRealPayment`, `maxPaymentAmountToman > 0`, non-blank `payDriver`, non-blank `paymentCallback`. `missingRealPaymentSettings()` reports exactly which are missing for UI messages.

`ShoppingAgent.view()` exposes `mockMode`, `realPaymentEnabled`, `missingPaymentSettings`, `priceUnit=RIAL`, `currency=IRR`, etc. — the UI can show payment readiness honestly.

**Verification note:** `M7_LIVE_EVALUATION_RESULTS.md` recorded `CHECKOUT_MODE=manual`, `ENABLE_REAL_PAYMENT=false`, `MAX_PAYMENT_AMOUNT=0`, `BASALAM_PAY_DRIVER` empty, `BASALAM_PAYMENT_CALLBACK` empty, `realPaymentEnabled=false (fail-closed)`.

---

## 19. Proposed Target Architecture (PROPOSED)

> Everything in this section is **PROPOSED** — not implemented, not to be coded in this task.

```
┌──────────────────────────── Frontend (React) ────────────────────────────┐
│ ProductCard «خرید این محصول»                                             │
│   → POST /api/purchase/select {sessionId, productId}                     │
│   → shows checkout panel: instructions / invoice review / confirm button │
│   → POST /api/purchase/refresh-checkout {sessionId}                      │
│   → POST /api/purchase/confirm {sessionId, confirmationId}               │
│   → POST /api/purchase/verify {sessionId}                                │
│   → status: CONFIRM_PAYMENT requires explicit checkbox/click showing      │
│     exact invoice id, final amount (Toman + Rial), wallet balance,       │
│     payment method = "Basalam wallet"                                    │
└──────────────────────────────────────────────────────────────────────────┘
                 │ same-origin / CSRF-protected local API
┌──────────────────────────── Backend ─────────────────────────────────────┐
│ WebServer: session-bound, CSRF/origin-checked purchase routes            │
│ ShoppingAgent state machine (existing)                                   │
│ CheckoutGateway (existing interface)                                     │
│   ├─ ManualCheckoutGateway (real mode, manual order creation - today)    │
│   └─ [PROPOSED] VerifiedWalletCheckoutGateway (only after Basalam         │
│        confirms cart/order creation + wallet pay_driver + response        │
│        contract). Reuses PaymentService guards; never auto-retries.       │
│ PaymentService + PaymentAttemptLog (existing)                            │
│ HttpBasalamApi + AllowList (existing; any new endpoint requires spec +   │
│   allow-list update + tests)                                             │
└──────────────────────────────────────────────────────────────────────────┘
                 │ HTTPS (bearer token from user config)
┌──────────────────────────── Basalam API ─────────────────────────────────┐
│ VERIFIED: products, categories, shipping, /users/me, wallet balance,     │
│           customer-orders read                                           │
│ UNVERIFIED response: baskets, invoices/*, payments/*                     │
│ UNAVAILABLE: cart mutation, order/invoice creation, login                │
└──────────────────────────────────────────────────────────────────────────┘
```

**Design principles for the proposed purchase path**
1. **Single origin of truth:** payment success = read-back confirmed paid customer order (amount + product + paid_at + wallet evidence), never HTTP 200 alone.
2. **Fail-closed verification:** any read ambiguity → no payment; no fallback to mock/external gateway for real mode.
3. **No cart/order invention:** do not scrape/browser-automate or call undocumented endpoints. If a cart/order creation mechanism is required for one-click, it must be officially documented by Basalam or explicitly confirmed; otherwise keep the manual step and label it clearly in the UI (e.g., "Open Basalam product page → create unpaid order → return and click review invoices").
4. **Wallet driver gating:** `BASALAM_PAY_DRIVER` is not set by default; a startup/diagnostics health check should refuse real payment until the configured driver is confirmed to be the wallet driver in an approved test.
5. **Explicit consent screen:** confirmation UI must show invoice ID, invoice `amount`, computed Toman/Rial equivalence, product title/ID, wallet balance (labeled as informational because unit/parallel semantics are unverified), and the exact payment method.
6. **CSRF/session hardening:** purchase mutations must require a session-bound token/origin check and remain bound to `127.0.0.1`.
7. **No financial retries:** all payment POSTs remain single-attempt; recovery is verify-only. Add reconciliation state for `UNKNOWN`/`UNVERIFIED` attempts (blocked from re-pay until resolved manually/verified).
8. **Idempotent local state:** attempt log keyed by `invoice_id` + session + amount + timestamp, with explicit operator-visible recovery steps.

---

## 20. Proposed End-to-End State Machine With Purchase Trigger (PROPOSED wiring)

```mermaid
stateDiagram-v2
    [*] --> IDLE
    IDLE --> UNDERSTAND : user query
    UNDERSTAND --> SEARCH_LOOP : search
    SEARCH_LOOP --> PRESENT : recommendations ready
    PRESENT --> SELECTED : «خرید این محصول» click\n(PROPOSED: POST /api/purchase/select)
    SELECTED --> CHECKOUT_CREATED : invoice exists (manual user step today)
    SELECTED --> AWAITING_MANUAL_ORDER : real mode, no order yet
    AWAITING_MANUAL_ORDER --> CHECKOUT_CREATED : user created unpaid order\n+ clicked «بررسی فاکتورها»
    CHECKOUT_CREATED --> CONFIRM_PAYMENT : invoice matched + wallet read\n+ confirmation prepared (15 min TTL)
    CONFIRM_PAYMENT --> CONFIRM_PAYMENT : invoice changed or expired\n(re-confirm required)
    CONFIRM_PAYMENT --> CHECKOUT_CREATED : invoice re-read failed
    CONFIRM_PAYMENT --> PAY : user confirms exact id + amount\n(real mode only if realPaymentReady)
    PAY --> VERIFY_PENDING : request returned / redirect / timeout
    PAY --> FAILED : documented failure (single attempt)
    VERIFY_PENDING --> VERIFY_PENDING : read-only re-check
    VERIFY_PENDING --> DONE : paid customer order verified
    VERIFY_PENDING --> FAILED : terminal rejection
    DONE --> [*]
    FAILED --> [*]

    state AWAITING_MANUAL_ORDER {
        [*] --> SHOW_INSTRUCTIONS
        SHOW_INSTRUCTIONS : product link + "add to cart, create unpaid order"
    }
```

---

## 21. End-to-End Sequence Diagram (PROPOSED target, showing verified vs unverified calls)

```mermaid
sequenceDiagram
    autonumber
    actor U as User (browser)
    participant FE as React Frontend
    participant BE as Java Backend (WebServer/ShoppingAgent)
    participant PS as PaymentService/PaymentAttemptLog
    participant API as Basalam API

    Note over U,FE: Click «خرید این محصول»
    U->>FE: click purchase on recommended product
    FE->>BE: POST /api/purchase/select {sessionId, productId} (PROPOSED)
    BE->>BE: state PRESENT -> SELECTED -> CHECKOUT
    alt Real mode (manual checkout - today)
        BE-->>FE: instructions + product link
        U->>API: (outside agent) add to basket & create unpaid order on basalam.com
        U->>FE: click «بررسی فاکتورها»
        FE->>BE: POST /api/purchase/refresh-checkout {sessionId} (PROPOSED wrapper)
    else Mock mode (demo only)
        BE-->>FE: simulated invoice/wallet (not a real purchase)
    end
    BE->>API: GET /v1/invoices/unpaid + GET /v1/invoices/payable [request VERIFIED, response UNVERIFIED]
    API-->>BE: invoice list (shape assumed)
    BE->>API: POST /v1/users/{user_id}/balance [VERIFIED HTTPBearer]
    API-->>BE: array<int> balance (unit UNVERIFIED)
    BE->>PS: prepareConfirmation(session, product, invoice) TTL 15m
    BE-->>FE: CONFIRM_PAYMENT: show invoice id, final amount, product, wallet balance
    U->>FE: explicit confirmation of exact id + amount
    FE->>BE: POST /api/purchase/confirm {sessionId, confirmationId} (PROPOSED wrapper)
    BE->>API: re-read invoice (unpaid/payable) to detect id/amount drift
    alt invoice changed
        BE-->>FE: reject; require new confirmation
    else unchanged
        BE->>PS: confirm(...) checks realPaymentReady/max/budget/attempt log
        PS->>PS: append ATTEMPT_STARTED before write
        BE->>API: POST /v1/invoices/{id}/payments {pay_drivers:{<driver>: {...}}, callback}
        Note right of BE: single attempt, safeRead=false, no retry<br/>wallet driver key + response UNVERIFIED
        API-->>BE: 200 {} or error/timeout (response undocumented)
        alt timeout / network error
            PS->>PS: append UNKNOWN; outcome UNVERIFIED
            BE-->>FE: VERIFY state; do NOT retry payment
        else response with redirect URL (guessed field)
            PS->>PS: append PENDING_REDIRECT; outcome PENDING_REDIRECT
            BE-->>FE: redirect user to URL, then verify
        else 200 without redirect
            PS->>PS: append SUCCESS/CALL_RETURNED; still needs read-back
            BE-->>FE: VERIFY state; awaiting read-back confirmation
        end
    end
    U->>FE: return / click verify
    FE->>BE: POST /api/purchase/verify {sessionId} (PROPOSED wrapper)
    BE->>API: GET /v1/invoices/unpaid?invoice_id=... + GET /v1/invoices/payable
    BE->>API: GET /v1/customer-orders?per_page=20&sort=paid_at:desc
    API-->>BE: orders response (VERIFIED schema)
    alt invoice absent from unpaid/payable AND paid order matches product+amount+paid_at>=attempt-5min
        BE-->>FE: DONE - verified paid order
    else not yet confirmed / read error
        BE-->>FE: remain VERIFY; no payment retry; offer re-verify
    end
```

---

## 22. Gap Analysis & Blockers

| # | Gap / Blocker | Severity | Evidence | Classification | Impact if unresolved |
|---|---|---|---|---|---|
| B1 | No cart-add / basket-mutation / checkout / order-invoice-creation endpoint | **Critical** | Spec path inventory; `reports/API_REPORT.md` §2.7/§2.8; `ManualCheckoutGateway.java:20-23`; `reports/BASALAM_API_AUDIT.md` | **UNAVAILABLE** | Cannot do one-click purchase from «خرید این محصول»; requires manual user order creation on basalam.com |
| B2 | Wallet `pay_driver` key not documented/verified | **Critical** | `order_70a17f_PaymentDriver` has only `amount`/`option_code`; no driver name enum/schema; `BASALAM_PAY_DRIVER` blank default; no live payment evidence | **UNVERIFIED** | Real wallet payment cannot be safely enabled; risk of wrong driver/gateway flow |
| B3 | Payment response contract missing (200 schema `{}`, no payment_id/redirect docs, callbacks undocumented) | **Critical** | Spec `POST /v1/invoices/{id}/payments` 200 `{}`; `GET/POST /v1/payments/{id}/callbacks` 200 `{}`; `HttpBasalamApi.extractRedirectUrl` guess list | **UNVERIFIED** | Cannot know if 200 means paid, redirect needed, or pending; callbacks cannot be implemented |
| B4 | Invoice/basket list response shapes undocumented | **High** | 200 schema `{}` for `/v1/baskets`, `/v1/invoices/unpaid`, `/v1/invoices/payable`; parser + fixtures assume shape; Phase0 had no live success | **UNVERIFIED** | Invoice matching/verification may fail or misparse; needs live confirmation |
| B5 | No login/token issuance endpoint | **High** | Spec has no login/OTP-login/refresh; token supplied externally; `reports/API_REPORT.md` §3 step 0 | **UNAVAILABLE** | User must supply a valid token via config; agent cannot authenticate on its own |
| B6 | Frontend purchase button is placeholder | **High** | `purchaseApi.ts` `PURCHASE_AVAILABLE=false`, returns unavailable; `App.tsx` calls stub | **UNAVAILABLE / stub** | User cannot trigger backend checkout from UI |
| B7 | Local API has no CSRF/auth on purchase-capable routes | **Medium-High** | `WebServer` local routes only; no token/origin check found | **IMPLEMENTED gap** | Local/CSRF abuse could trigger confirm/verify if browser is compromised; fix before exposing purchase UX |
| B8 | No idempotency guarantee in Basalam API for invoice payments | **High** | Spec has no `Idempotency-Key`; no duplicate-payment statement; only Appstore `reference_id` unique is documented | **UNAVAILABLE (API)** / mitigated by local attempt log | Double-charge risk if client/process retries; current no-retry + attempt log mitigates client side only |
| B9 | Amount/currency unit and invoice-total composition unverified | **Medium-High** | Spec lacks unit for product/order/wallet/invoice payment; app convention Rial/Toman; invoice fields not documented | **UNVERIFIED** | Wrong confirmation display or driver amount; must confirm unit before enabling |
| B10 | Wallet-expense endpoint could be misused as payment | **High (policy)** | `/v1/users/{id}/expenses` exists but not documented as invoice payment; excluded from AllowList | **PROHIBITED** | Would represent invented wallet debit flow; must never be wired for invoice payment without official confirmation |
| B11 | Order visibility/timing after payment | **Medium** | No documented SLA; verification reads page 1 of customer-orders | **UNVERIFIED** | False "not verified yet" after real payment; recovery only via re-verify (safe) |
| B12 | Duplicate/ambiguous invoices on page 1 | **Medium** | `loadInvoiceForProduct` picks first match; page=1/per_page=20 only | **IMPLEMENTED limitation** | Confusing confirmation; explicit invoice ID/amount display mitigates |
| B13 | No automated test/live evidence of real payment or invoice parsing | **High** | Only mock/unit tests + fixtures; Phase0 all failed; M7 read-only with payment disabled | **UNVERIFIED** | Shipping real payment without a controlled verification step is unsafe |

---

## 23. Phased Implementation Roadmap (PROPOSED — no code in this task)

### Phase A — Evidence & contract confirmation (before any code)
1. Obtain Basalam confirmation/documentation for: basket/invoice/order creation availability, wallet `pay_driver` key + `option_code`, payment response/redirect/callback contract, auth requirement on Order endpoints, amount unit, duplicate-payment behavior.
2. Run a controlled, approved live probe (with written consent, low-value order, explicit user confirmation) to capture real shapes for `/v1/invoices/unpaid`, `/v1/invoices/payable`, `/v1/customer-orders`, and a wallet-driver payment; record results in a new evidence report.
3. Confirm the `balance` array semantics/order and unit via live read.

**Exit criterion:** Every Critical/High blocker B1–B4, B8–B10 either resolved with documented evidence or explicitly accepted as manual/disabled.

### Phase B — Wire the purchase entry (manual flow first)
1. Replace `purchaseApi.ts` stub with calls to backend purchase routes (session-selected product → select → checkout instructions → refresh → confirm → verify), preserving explicit "خرید این محصول" click semantics; no auto-pay.
2. Add CSRF/origin protection and session binding to `WebServer` purchase routes; keep `127.0.0.1` binding.
3. Show clear UI states: `AWAITING_MANUAL_ORDER` (link to product page + instruction), `CONFIRM_PAYMENT` (invoice ID, final amount in Toman + Rial, product, wallet balance with unit caveat), `VERIFY` (status check button, never re-pay).
4. Keep `ENABLE_REAL_PAYMENT=false` default; keep `CHECKOUT_MODE=manual`; clearly label mock mode as "نمایشی" and never call it a real purchase.

**Exit criterion:** From the button, in manual mode with real reads, a user can select, create an unpaid order externally, refresh, see invoice + confirmation, and verify; no payment write unless real payment explicitly configured and wallet driver verified.

### Phase C — Harden verification & observability
1. Parse and use `GET /v1/customer-orders/{order_id}` (`amount_drivers`, `paid_at`, parcels/items) to strengthen paid-order proof; read targeted order detail instead of relying only on page-1 list.
2. Optional, if confirmed useful and permitted: read `GET /v1/users/{id}/transactions` to corroborate wallet debit (read-only; do not use `expenses` as payment).
3. Persist invoice-shape parsing evidence; add diagnostics when invoice shape is unexpected (already partially present).
4. Add manual reconciliation/operator runbook for `UNKNOWN`/`UNVERIFIED` attempts (verify-only, never re-pay).

**Exit criterion:** A paid order can be proven with amount/product/time + (`amount_drivers` wallet/credit evidence) after a live approved run.

### Phase D — Enable verified wallet payment path (only after Phase A success)
1. Set documented wallet driver key in config (no hard-coded guess; validate non-empty and allow a startup check that labels it "wallet" only when explicitly configured/confirmed).
2. Enable `ENABLE_REAL_PAYMENT=true` with conservative `MAX_PAYMENT_AMOUNT` for an approved test; verify a low-value real wallet purchase end-to-end with read-back `DONE`.
3. Expand verification to cover redirect/callback flow if that is the documented wallet contract (implement `GET/POST /v1/payments/{id}/callbacks` only per contract, with no retries).
4. Add rate limiting/confirmation UX polish and audit trail review.

**Exit criterion:** Documented, repeatable, user-confirmed real Basalam-wallet purchase from click to verified paid order (manual order-creation step allowed unless B1 is officially closed).

### Phase E — One-click checkout (only if Basalam exposes documented cart/order API)
1. Add only documented endpoints to `AllowList` + `HttpBasalamApi` + tests.
2. Implement a `VerifiedCheckoutGateway` behind the existing `CheckoutGateway` seam; reuse all `PaymentService` guards.
3. Re-run the full acceptance suite including duplicate-guard, timeout, and CSRF tests.

**Exit criterion:** If and only if Basalam documents cart-add + order/invoice creation + wallet driver, one-click is achievable; otherwise this phase stays blocked and the manual step remains explicit.

---

## 24. Test & Validation Strategy (PROPOSED additions, existing tests noted)

**Existing (IMPLEMENTED) tests observed:**
- `PaymentFlowTest` — state machine transitions, payment guards, confirmation expiry/duplicate, mock gateway behavior, concurrency claims.
- `ManualCheckoutGatewayTest` — invoice matching, wallet read, guard behavior with `FakeBasalamApi`, paid-order verification rules (`paid_at` window, unpaid/payable absence).
- Fixtures under `src/test/resources/fixtures/`: `balance.json`, `invoices_unpaid.json`, `invoices_payable.json`, `customer_orders.json`, `shipping_info.json` (test data only).

**Required test matrix for purchase readiness**

| Area | Test | Expected |
|---|---|---|
| State machine | Click/select in `PRESENT`; select non-recommended; refresh in wrong state | Only allowed transitions; clear errors; no partial selection |
| Confirmation | Expired TTL (>15 min), wrong ID, reused ID, concurrent confirms | Rejected without any payment call; one-shot confirmation |
| Invoice drift | Invoice id/amount changes between preview and confirm | Real mode re-read rejects; new confirmation required; zero payment POST |
| Guards | `ENABLE_REAL_PAYMENT=false`, missing driver/callback, max amount exceeded, budget exceeded | No payment POST; explicit settings message |
| Duplicate guard | Prior blocking attempt log for invoice; `paymentStarted` session flag | No second payment POST; duplicate message |
| Timeout/network on pay | Simulated exception/timeout | Single attempt only; outcome UNVERIFIED; verify-only path; no auto-retry |
| HTTP 200 without redirect | Fake response `{}` | Not treated as paid; verify required; state not DONE until read-back |
| Redirect response | Fake response with redirect URL | PENDING_REDIRECT; URL surfaced; verify required |
| Verification success | Invoice absent from unpaid & payable; paid order with matching product+amount+paid_at within window | Only then DONE/PAID |
| Verification negatives | Order unpaid, wrong product, wrong amount, paid_at too old, read error | Not paid; fail-closed |
| Wallet balance | Fixture `[1500000]`; missing user id; token missing | Parsed for display only; no payment capability implied |
| Response shape mismatch | Non-array invoice response / unexpected fields | Explicit shape error; no blind payment |
| Frontend flow | Purchase click → select → instructions → refresh → confirm → verify (manual mode) | Button not a dead stub; no auto-pay; exact amount shown; mock clearly labeled |
| CSRF/security | Cross-origin POST to purchase routes; missing session binding | Rejected (after Phase B hardening) |
| Live controlled (Phase A/D) | Approved low-value real wallet payment with user confirmation | Recorded evidence: invoice listed, payment accepted with documented driver, order paid with matching amount/product, wallet debit corroborated; app reaches DONE only after read-back |

**Validation rules:** tests must never hit real financial endpoints by default; any live test requires explicit opt-in config and human confirmation; mocks/fakes must not be presented as live verification.

---

## 25. Acceptance Criteria (for a real purchase workflow)

A real Basalam-wallet purchase is considered **accepted** only when all of the following are demonstrably true:

1. **Trigger:** Clicking «خرید این محصول» on a recommended product starts the purchase flow through the backend (no placeholder "coming soon"); the selected product is validated to be in the shown recommendations.
2. **Real product & saleability:** Product detail confirms availability/saleability per existing agent evidence; no invented products/prices.
3. **Checkout path:** Either (a) Basalam officially documents and the agent uses cart-add + invoice creation, or (b) the UI explicitly instructs the user to add the product and create an unpaid order on basalam.com, then refresh; the flow must not pretend the agent created the order.
4. **Invoice match:** The agent reads unpaid/payable invoices via documented endpoints, matches the selected product, and displays the exact invoice ID and final payable amount (with unambiguous currency display).
5. **Wallet check:** The agent reads the user's Basalam wallet balance via `POST /v1/users/{id}/balance` and displays it; it does not debit/credit anything via undocumented calls and does not use `/expenses` for payment.
6. **Explicit confirmation:** Before any `POST /v1/invoices/{id}/payments`, the user explicitly confirms the exact invoice ID + final amount (a confirmation bound to session/invoice/amount/product, TTL-limited). Invoice changes after preview force re-confirmation.
7. **Real wallet payment:** The configured `pay_driver` is verified to be the user's Basalam wallet driver per official evidence; the request body matches the documented `CreatePaymentRequestModel`; the call uses the real Basalam API (not mock/external gateway).
8. **No blind retry / no 200-as-success:** Payment POST is attempted at most once per confirmation; timeouts/network errors/200 responses do not mark success and are never auto-retried. Duplicate attempts for the same invoice are blocked locally.
9. **Verified paid order:** `DONE` is reached only after read-only verification shows the invoice is no longer unpaid/payable and `GET /v1/customer-orders` returns a paid order containing the product, with matching amount, and `paid_at` not older than the attempt start (within the 5-minute tolerance).
10. **Wallet debit evidence:** The paid order/wallet evidence (e.g., `amount_drivers`, wallet transaction history where available) corroborates that the user's Basalam wallet was actually charged; if the API does not expose enough evidence, this must be stated honestly rather than assumed.
11. **Fail-closed defaults:** With default config (`ENABLE_REAL_PAYMENT=false`, empty driver/callback, `MAX_PAYMENT_AMOUNT=0`), real payment is impossible; mock mode is clearly labeled as demo and produces zero write API calls.
12. **Security:** Local purchase routes require session binding and CSRF/origin protection; no secrets in logs/attempt file; `AllowList` unchanged except for documented endpoints added with tests.
13. **Honest status reporting:** The UI/state reports PAID only after read-back; PENDING_REDIRECT/UNVERIFIED are shown distinctly with a read-only verify action.
14. **Evidence recorded:** A controlled live test result is documented in `reports/` showing request/response shapes for invoices and wallet payment, without leaking tokens/PII.

---

## 26. Risks & Mitigations

| Risk | Likelihood | Impact | Mitigation |
|---|---|---|---|
| Wrong/guessed `pay_driver` causes failed or non-wallet payment | High until verified | High | Keep `BASALAM_PAY_DRIVER` empty by default; require documented value + approved live test before enabling; never guess driver names in code |
| Double charge due to client retry or ambiguous timeout | Medium | Severe | Single-attempt POST (`safeRead=false`); attempt log written before call; blocking statuses; verify-only recovery; no auto-retry; explicit user confirmation |
| Misinterpreting 200 as paid | Medium | High | Already implemented: DONE/PAID only via read-back verification; no redirect/URL guess accepted as success |
| Undocumented invoice/payment response shape breaks parser or causes false verification | High | High | Fail-closed on unreadable amounts; require paid order match; capture live shapes in Phase A; add diagnostics; never assume schema |
| Invoice absent false positive from parse error | Medium | High | Require paid order (product + amount + recent `paid_at`) too; strengthen with order detail and wallet transaction evidence |
| Wrong currency display (Rial vs Toman) | Medium | High | Display both units; label convention as UI convention; confirm unit in Phase A; cap by `MAX_PAYMENT_AMOUNT` in Toman convention |
| Local API CSRF abuse triggers confirm/verify | Medium | High | Add CSRF/origin/session checks in Phase B; keep 127.0.0.1 bind; never expose publicly; confirmation requires explicit in-page action |
| User pays via external gateway/redirect and agent mislabels as wallet | Medium | High | Only enable when contract confirms wallet driver behavior; store/verify `amount_drivers`/wallet evidence; otherwise label pending and do not claim wallet payment |
| Order not visible immediately after payment | Medium | Medium | Verify-only retry with user action; no re-pay; communicate possible delay; consider documented order lookup by ID if available after response contract confirmed |
| Auth requirement on Order endpoints differs from bearer (cookie/secret) | Medium | High | Confirm auth in Phase A; never bypass with scraping/internal endpoints; fail closed with clear message |
| Mock mode accidentally used as evidence of purchase | Low | High | UI badge "حالت نمایشی"; `mockMode`/`isMock()` separation; mock never calls write APIs; never enable real payment based on mock tests |
| `/v1/users/{id}/expenses` misuse | Low (already blocked) | Severe | Keep excluded from AllowList; document explicitly as prohibited for invoice payment; code review rule |
| Pagination/multiple invoices | Medium | Medium | Confirm exact ID/amount with user; consider broader invoice pagination/filtering once response shape verified (only documented params) |
| Token leakage | Low | High | No redirects, sanitized errors, no secrets in logs; external token handling; avoid printing tokens in UI/logs |

---

## 27. Open Questions Requiring Basalam Confirmation

These must be answered officially (documentation or Basalam support) before any real-wallet one-click claim:

1. **Basket mutation:** Is there a documented API to add a product (and variation, quantity) to the user's active basket, and is `GET /v1/baskets`'s response schema available? If not, is there a documented checkout/order-creation endpoint from basket to invoice?
2. **Invoice/order creation:** How is an invoice created from the basket/address/shipping selection (endpoint, auth, request/response schema)? Is the current manual order-on-website step the only supported path for third-party agents?
3. **Wallet `pay_driver`:** What are the allowed keys of `pay_drivers` in `POST /v1/invoices/{invoice_id}/payments`? Which key represents the customer's Basalam wallet? What does `option_code` mean and when is it required?
4. **Payment response contract:** What is the 200 response body of `POST /v1/invoices/{id}/payments`? Does wallet payment return synchronously paid, a redirect URL, a payment entity/ID, or pending confirmation? How should client distinguish success/pending/failure?
5. **Callbacks:** Who calls `GET/POST /v1/payments/{payment_id}/callbacks?callback=...`, what is `callback` (URL/token/payload), and what is its response? Is it needed for wallet payments?
6. **Auth on Order endpoints:** The spec declares no security for all `Order` endpoints. Do `GET /v1/invoices/*`, `GET /v1/customer-orders`, and `POST /v1/invoices/{id}/payments` require `Authorization: Bearer <token>` (like Wallet endpoints), a cookie/session, or another credential? Any required headers?
7. **Duplicate payment / idempotency:** Is a second `POST /v1/invoices/{id}/payments` on an already-paid/processing invoice rejected? Is there an idempotency key? What happens on timeout—how can a client reconcile?
8. **Amounts & currency unit:** What is the unit (Rial vs Toman) for `PaymentDriver.amount`, invoice `amount`, wallet balance integers, and customer order `amount`? Must `pay_drivers.<driver>.amount` equal the entire invoice payable amount? How are shipping, coupons, credit, and partial wallet balance handled?
9. **Live response shapes:** Official schemas/examples for `/v1/invoices/unpaid`, `/v1/invoices/payable`, `/v1/baskets` (currently `{}` in the spec).
10. **Wallet balance filters:** Ordering and meaning of the integer array returned by `POST /v1/users/{id}/balance` per `BalanceFilter`; whether the `customer` filter balance is the amount usable for invoice payment; any wallet top-up method (none documented).
11. **Wallet spend (`/expenses`):** Confirm it is not an invoice-payment mechanism; if Basalam intends wallet invoice payment to use another workflow, state it explicitly (spec currently points only to `pay_drivers`).
12. **Token acquisition:** Is there an official login/OAuth flow suitable for a third-party agent, or must users self-supply a personal access token? Any token expiry/refresh guidance?

---

## 28. Constraint Compliance & Explicit Non-Goals

**Compliance with task constraints**
- Deliverable is exactly one new file: `reports/PURCHASE_WORKFLOW_MASTER_BLUEPRINT.md`.
- No implementation: no source, config, test, fixture, or frontend edits; no commits.
- Endpoint evidence distinguishes **VERIFIED** (spec/code) from **IMPLEMENTED** (code exists) and marks **UNVERIFIED** wherever the API contract is missing; **UNAVAILABLE** where no endpoint exists; **PROPOSED** only for recommendations.
- No endpoints/fields were invented; undocumented areas (basket/invoice/payment response shapes, `pay_drivers` keys, callback contract, order creation) are explicitly labeled UNVERIFIED or UNAVAILABLE.
- The document states that HTTP 200 ≠ payment success, that wallet payment must use the user's actual Basalam wallet (never external gateway or simulated wallet), that explicit user confirmation of final amount is required, and that financial POSTs are never blindly retried.

**Explicit non-goals / must-not-build**
- Do not use `MockCheckoutGateway` or any simulated wallet/external payment gateway as evidence of a real Basalam purchase.
- Do not call `POST /v1/users/{id}/expenses` (or rollback/lookup) to pay an invoice; it is not documented as invoice payment and is intentionally excluded from `AllowList`.
- Do not use `/v1/pay/*` (Appstore Payment, API key + `X-Gateway-Secret`) for shopping invoice payment.
- Do not browser-automate or scrape undocumented basalam.com checkout endpoints and call them "verified"; no invented cart/order creation.
- Do not retry `POST /v1/invoices/{id}/payments` automatically or treat a 200 response as paid without read-back verification.
- Do not display mock mode as a real purchase; do not enable real payment by default.

---

## 29. Final Technical Recommendation

**Recommendation: Do not claim or enable an end-to-end real Basalam-wallet purchase from the «خرید این محصول» click yet. Proceed in two tracks:**

1. **Keep today's safe manual flow and wire it honestly.**
   - Keep `ENABLE_REAL_PAYMENT=false`, `BASALAM_PAY_DRIVER` empty, and `CHECKOUT_MODE=manual` by default.
   - Replace the placeholder `purchaseApi.ts` only with a manual-flow UX: clicking «خرید این محصول» selects the product, shows the Basalam product link and clear instructions to add to basket and create an unpaid order **without paying**, then lets the user click «بررسی فاکتورها» to read unpaid/payable invoices, display the matched invoice ID and final amount, show wallet balance, require explicit confirmation, and call the existing guarded payment path only if configured/verified — followed by read-only verification.
   - Harden the local purchase API with CSRF/origin/session binding; keep `127.0.0.1` binding; label mock mode clearly as demo and never perform write calls in mock mode.
   - Preserve all existing guards (single attempt, no auto-retry, attempt log before write, 15-minute confirmation bound to exact invoice/amount/product, re-read invoice before pay, read-back verification before `DONE`).

2. **Close the verified-wallet gap before promising one-click or real wallet payment.**
   - Obtain official Basalam confirmation on the open questions in §27 — most critically: (a) whether any cart-add/checkout/order-creation API exists or is planned; (b) the exact `pay_drivers` key and semantics for the customer's Basalam wallet; (c) the payment response/redirect/callback contract; (d) auth requirements and amount unit; (e) duplicate-payment behavior.
   - Only after a documented contract and a controlled approved low-value live test (with explicit user confirmation) demonstrate a real wallet debit and a read-back verified paid customer order, enable real payment through the existing guarded path (or a new `VerifiedCheckoutGateway` behind `CheckoutGateway`).
   - If Basalam confirms no cart/order-creation API exists for third parties, the «خرید این محصول» flow can never be truly one-click via the documented API; the honest product decision is either (i) keep the clearly labeled assisted flow where the user creates the unpaid order on basalam.com and the agent handles safe invoice review/payment/verification, or (ii) defer the feature until Basalam provides the API.

**Status summary**

| Item | Result |
|---|---|
| Verified wallet-payment mechanism | **None verified.** `POST /v1/invoices/{id}/payments` exists with undocumented `pay_drivers` key semantics and undocumented 200 response; wallet is not documented as a driver, `expenses` is not a documented payment mechanism, and Appstore `/v1/pay/*` is a separate gateway. |
| Is the purchase lifecycle achievable? | **Partially implemented, not end-to-end achievable today.** State machine/guards/verification are implemented; one-click purchase, cart/order creation, and verified wallet payment are blocked. Achievable only after Basalam confirmation + a verified live test; manual order creation remains a required intermediate step. |
| Top blockers | No cart/checkout/invoice-creation endpoint (UNAVAILABLE); undocumented/unverified wallet `pay_driver` key (UNVERIFIED); undocumented payment response/callback contract (UNVERIFIED); no login/token endpoint (UNAVAILABLE); frontend purchase placeholder (NOT IMPLEMENTED); local API CSRF/auth gap (fix before enabling UX). |
| Production files modified | **No.** Only `reports/PURCHASE_WORKFLOW_MASTER_BLUEPRINT.md` was created. |
| Commit created | **No.** |
