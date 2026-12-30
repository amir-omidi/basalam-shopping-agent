# Purchase Workflow Research V2 — Independent Master Implementation Blueprint

**Project:** Basalam Shopping Agent (`C:\Users\Amirhossein\IdeaProjects\basalam-shopping-agent`)
**Document type:** Independent research + architecture blueprint (research only; no source, config, frontend, tests, or fixtures modified)
**Date:** 2026-12-30
**Relationship to prior work:** Written from scratch. It explicitly challenges and revalidates `reports/PURCHASE_WORKFLOW_MASTER_BLUEPRINT.md` and does not copy its conclusions.

**Evidence status legend**

| Label | Meaning |
|---|---|
| `[VERIFIED]` | Directly confirmed from the official OpenAPI spec, official developer documentation, official SDK repository, or a read-only unauthenticated fetch of the public website. |
| `[OBSERVED]` | Seen in a local artifact (existing code, local spec, fixture, frontend JS bundle) but not independently confirmed live/authenticated. |
| `[INFERENCE]` | Logical deduction from verified observations; not directly stated by Basalam. |
| `[PROPOSAL]` | Architecture/design recommendation of this document. |
| `[UNVERIFIED]` | Claim, field, behavior, or permission that could not be confirmed from authoritative sources. |

**Research safety constraints honored:** No real purchases, no payment calls, no authentication or CAPTCHA/anti-bot bypass, no rate-limit circumvention, no calls to internal financial endpoints, no repository mutations except creating this single report file, no commits.

---

## 1. Executive Summary

1. **The local spec is the current official Basalam OpenAPI Gateway spec.** `[VERIFIED]` Fetching `https://developers.basalam.com/docs/api/open-api/gateway` (the machine-readable document embedded in the official API Reference page `https://developers.basalam.com/docs/api/gateway`) returns an OpenAPI 3.1.0 document titled `Basalam OpenAPI Gateway` v1.0.0, server `https://openapi.basalam.com`, with **exactly the same 122 paths, 167 operations, and 403 schemas** as `reports/openai_document.json` (zero path differences, zero schema differences). The local spec is therefore the authoritative public contract, not a stale snapshot.
2. **There is no officially documented end-to-end buyer purchase API.** `[VERIFIED]` Across all 122 Gateway paths and across the official Python SDK (`basalam/python-sdk`, `openapi_data/order.json`, `order_processing.json`, `wallet.json`, `core.json`, etc.) there is **no** endpoint or SDK method to: add a product to the basket, update basket items, set address/shipping/coupon, create an invoice, or create/finalize an order. The `Order` tag has only 7 read/payment paths: `GET /v1/baskets`, `GET /v1/baskets/products/{product_id}/status`, `POST /v1/invoices/{invoice_id}/payments`, `GET /v1/invoices/payable`, `GET /v1/invoices/unpaid`, `GET/POST /v1/payments/{payment_id}/callbacks`. The official FAQ text claiming an "Order API: ثبت، مدیریت و پردازش سفارش‌ها" is **not backed by any create operation** in the published contract `[VERIFIED inconsistency]`.
3. **A documented invoice-payment endpoint exists, but a wallet-based shopping payment through it is NOT verified.** `[VERIFIED]` `POST /v1/invoices/{invoice_id}/payments` accepts `{ pay_drivers: { <driver-key>: { amount, option_code? } }, callback, option_code?, national_id?, pay_for_pro_subscription? }`. The schema leaves `<driver-key>` unconstrained (`additionalProperties`). The official SDK docs example shows keys `gateway`, `credit`, `salampay`, `other` — **not** `wallet`. Whether `wallet` is an accepted driver key for this endpoint, what `callback` must be, and what the empty-schema `200 {}` returns are all `[UNVERIFIED]`.
4. **The public website's internal frontend does pay invoices with `payDrivers.wallet`.** `[OBSERVED]` Read-only inspection of public Next.js JS bundles shows an authenticated internal call `POST /web/v1/order/invoice/{id}/payment` with payload `{ payDrivers: { wallet: { amount } }, invoiceId, ... }` for payment types `WALLET`, `GOLD`, and `BARGHMAN_INSTALLMENT`, alongside internal basket endpoints (`/web/v1/order/basket/item`, `/basket/items`, `/basket/shipping-rates`, `/basket/coupon`, `/basket/items?light=...`) and `/web/v1/order/invoice/{id}/payment-drivers`. These are **undocumented internal endpoints** requiring an authenticated Basalam browser session; they are not supported for third-party backend use and were not called.
5. **The documented Wallet service is a different capability from paying a shopping invoice.** `[VERIFIED]` `POST /v1/users/{user_id}/balance` returns balances (`array<int>`), `GET /v1/users/{user_id}/transactions` returns history, and `POST /v1/users/{user_id}/expenses` ("Spend Credit") requires Client Credentials per official SDK docs, a client-defined `reason_id`, and a `reference_id`; `DELETE .../expenses/...` rolls back a spend. Official docs describe this as spending the user's wallet credit for a client app with a client-defined reason; **no official document shows it settling a Basalam shopping invoice or creating a finalized order** `[UNVERIFIED for invoice payment]`. Scopes: `customer.wallet.read` (view wallet) and `customer.wallet.write` ("مشاهده اطلاعات کامل کیف پول کاربر در باسلام و انجام شارژ و پرداخت اعتباری").
6. **The Appstore payment gateway (`/v1/pay/*`) is a separate receiving-side system and must not be used as a substitute.** `[VERIFIED]` `POST /v1/pay/pre-transactions` requires `X-Gateway-Secret`, creates a merchant checkout for the developer's own app/plan/subscription, lists `pay_methods` such as `{driver:"wallet", title:"کیف پول باسلام"}`, and settles into the developer's wallet. It cannot pay a buyer's shopping invoice with the buyer's wallet.
7. **What IS officially API-supported for a buyer flow:** `[VERIFIED]` OAuth SSO login + token exchange (`https://basalam.com/accounts/sso?...`, `POST https://auth.basalam.com/oauth/token`), `GET /v1/users/me`, product search/detail (`POST /v1/products/search`, `GET /v2/products`, `GET /v1/products/{id}`), vendor/product public data, read active basket (`GET /v1/baskets`), product-variation status (`GET /v1/baskets/products/{product_id}/status`), read unpaid/payable invoices (`GET /v1/invoices/unpaid`, `GET /v1/invoices/payable`), cited invoice payment endpoint (`POST /v1/invoices/{id}/payments`), wallet read/balance/transactions, and **customer order verification** (`GET /v1/customer-orders`, `GET /v1/customer-orders/{order_id}`, `GET /v1/customer-orders/items`, `GET /v1/customer-orders/{order_id}/parcel-hints`, scope `customer.order.read`).
8. **Recommended architecture: Option 2 — API + Hybrid User Interaction** `[PROPOSAL]`, with an explicit conditional gate for full automation. The agent does product discovery, product/price/variation validation via official API, OAuth login of the user, reads the user's active basket and unpaid/payable invoices via official API, matches the invoice to the selected product/amount, checks wallet balance, presents a final payable summary requiring **explicit user confirmation**, then either (a) the user completes wallet payment in the official Basalam website/app (manual/semi-manual checkout; agent verifies via official `GET /v1/customer-orders` and invoice state), or (b) if Basalam confirms a documented wallet `pay_driver` for `POST /v1/invoices/{id}/payments`, the existing guarded `PaymentService` performs one confirmed payment attempt. Full Option 1 is **not feasible today**; Option 3 (browser automation) is technically possible in principle but brittle, unsupported, and unsuitable as the primary production mechanism; Option 4 applies strictly to **fully automated wallet payment** until Basalam clarifies the missing contract.
9. **Critical blockers (details in §31):** `[VERIFIED]` absence of documented add-to-basket / update-basket / invoice-creation / order-creation endpoints; `[UNVERIFIED]` wallet driver key and semantics for `POST /v1/invoices/{id}/payments`; `[UNVERIFIED]` the `200 {}` response shape and `callback` URL semantics for invoice payment; `[UNVERIFIED]` whether `POST /v1/users/{user_id}/expenses` can or may settle shopping invoices; `[UNVERIFIED]` whether OAuth tokens issued to a third-party client with `customer.order.read`/wallet scopes can access basket/invoice payment endpoints and whether `customer.wallet.write` is acceptable to Basalam for this use; `[VERIFIED]` Appstore "Order API" marketing mismatch.
10. **Crawling/scraping (BeautifulSoup, Requests) is useful only for public read-only enrichment/validation.** `[VERIFIED]` Product pages are server-rendered with `__NEXT_DATA__` JSON (product id, price, discount, inventory, vendor, `canAddToCart`, variations). It cannot authenticate, mutate baskets, create invoices, or pay. Playwright/Selenium add JS execution and session capability but inherit ToS/anti-bot/security/maintenance risks and are not a substitute for an API contract.

**Bottom line:** With today's public contract, the agent can deliver a **verified hybrid purchase flow** (discover → validate → guide/add-to-basket → detect invoice → verify amount → explicit confirmation → manual wallet payment in Basalam → verify finalized order via API), but **cannot honestly claim fully automated wallet payment** until Basalam answers the blockers. This report recommends implementing the hybrid path with feature flags and keeping the real-payment code path disabled until the documented wallet mechanism is verified.

---

## 2. Exact Interpretation of the Challenge Requirement

**Original challenge requirement (Persian):**
> «این ایجنت باید تمامی مراحل خرید را انجام دهد و از طریق کیف پول پرداخت را انجام دهد و خرید را نهایی کند»

**Literal translation:** "This agent must perform all stages of the purchase and perform the payment through the wallet and finalize the purchase."

**Decomposition of the requirement**

| # | Requirement phrase | Operational meaning | Verifiable acceptance signal | Current official API capability |
|---|---|---|---|---|
| R1 | «تمامی مراحل خرید» — all stages of purchase | From the «خرید این محصول» click on the agent UI through product selection, basket addition, address/shipping, invoice creation, payment, and finalization | User can click «خرید این محصول», agent drives every stage with no unexplained manual detour, and final order exists | Partial: discovery/validation/read-invoices/verify are API-supported; basket mutation, address/shipping selection, invoice/order creation are **not** documented `[VERIFIED]` |
| R2 | «از طریق کیف پول پرداخت را انجام دهد» — pay via wallet | Payment of the shopping invoice's final amount is debited from the user's own Basalam wallet (کیف پول باسلام / customer wallet balance), not any external/simulated wallet | Payment driver = Basalam customer wallet; balance decreases; order becomes paid | **Not verified**: documented invoice-payment endpoint exists but wallet key/semantics unverified; Wallet `/expenses` not verified to settle shopping invoices `[UNVERIFIED]` |
| R3 | «خرید را نهایی کند» — finalize the purchase | The purchase is not merely an invoice or a 200 response: the checkout must become a real, paid/finalized customer order visible in Basalam's order system | Official `GET /v1/customer-orders` returns the order with `paid_at`, matching amount/items/vendor; invoice no longer unpaid/payable | **Supported for verification**: `GET /v1/customer-orders` + detail + items exist with `customer.order.read` `[VERIFIED]` |
| R4 | Demonstrability under contest conditions | The flow runs in the agent demo with the user's own Basalam account/wallet, with explicit user confirmation of final amount before any real payment | Recorded test run; audit log; explicit confirmation screen; verified order | Hybrid flow can demonstrate end-to-end with user completing the Basalam-hosted wallet payment; full agent-driven payment blocked |

**What the challenge does NOT allow (strict interpretations)**

- Treating an HTTP 200 from any endpoint as proof of payment or finalization `[VERIFIED rule: docs themselves give an `unverified` payment status for the Appstore gateway and an empty 200 schema for invoice payments]`.
- Treating creation of an **invoice** as creation of a finalized **order**; an invoice can be unpaid, payable, expired, or abandoned `[INFERENCE from `GET /v1/invoices/unpaid` statuses `saleable|payable|unpaid` and `order_processing` paid/unpaid separation]`.
- Substituting an external payment gateway, a simulated wallet, a local wallet, or the developer receiving-side Appstore gateway (`/v1/pay/*`) for the user's Basalam wallet `[VERIFIED and explicit prohibition]`.
- Using undocumented internal frontend APIs as if they were supported contracts `[VERIFIED: they are absent from the official Gateway spec and SDK]`.
- Bypassing authentication, CAPTCHA, anti-bot protections, or rate limits, or executing real purchases during this research `[research rule]`.
- Blind retries of a payment request after timeout or ambiguous response `[research rule; existing `PaymentService` already encodes no auto-retry]`.
- Performing a real payment without explicit user confirmation of the **final** amount (including shipping, discounts, service fees, coupons) `[research rule]`.

**Interpretation conclusion** `[INFERENCE]`: A compliant solution needs three layers: (1) **agent-driven stages wherever an official API exists**, (2) **explicit, honest hand-off to the official Basalam UI for stages that have no documented API**, and (3) **strict API verification of finalization**, never relying on UI text or HTTP 200 alone. A fully automated interpretation of R1+R2+R3 is currently blocked by missing official contracts (§14, §31).

---

## 3. Previous Research: What Was Found and What Needs Revalidation

Source re-examined: `reports/PURCHASE_WORKFLOW_MASTER_BLUEPRINT.md` (29 sections, untracked, 93,498 bytes) plus `reports/API_REPORT.md`, `reports/PHASE0_REPORT.md`, `reports/M7_LIVE_EVALUATION_RESULTS.md`.

### 3.1 Claims from the previous blueprint — revalidation verdicts

| # | Previous claim (paraphrase) | V2 verdict | Evidence and correction |
|---|---|---|---|
| P1 | Local spec is the Basalam OpenAPI Gateway spec (122 paths / ~403 schemas) but may be a filtered snapshot | **CONFIRMED and strengthened** `[VERIFIED]` | Official `https://developers.basalam.com/docs/api/open-api/gateway` is identical: 122 paths, 167 operations, 403 schemas, zero differences. It is the current official contract. |
| P2 | No documented cart-add endpoint | **CONFIRMED** `[VERIFIED]` | No basket mutation endpoint in Gateway spec, official SDK `order.json`, `order_processing.json`, `core` spec, or developer docs. |
| P3 | No documented invoice-create / order-create endpoint | **CONFIRMED** `[VERIFIED]` | No create operation in any official source. Official FAQ's "Order API: ثبت، مدیریت و پردازش سفارش‌ها" wording is unsupported by the contract — flag as an inconsistency to ask Basalam. |
| P4 | No verified wallet `pay_driver` for invoice payment | **CONFIRMED** `[VERIFIED for documented sources]` | `CreatePaymentRequestModel.pay_drivers` is an unconstrained map; SDK docs example keys are `gateway`, `credit`, `salampay`, `other`. Internal web bundle does use `payDrivers.wallet`, but that is undocumented `[OBSERVED]`. |
| P5 | Payment `200` response schema is undocumented (`{}`) | **CONFIRMED** `[VERIFIED]` | Gateway spec 200 content schema is `{}` for `POST /v1/invoices/{id}/payments` and for all Order tag responses. |
| P6 | Real checkout/payment gateway is manual | **PARTIALLY CORRECTED / NUANCED** | Manual in the sense of "Basalam-hosted UI hand-off" is the only fully safe path today. But the previous report under-weighted that **read-side automation is fully documented** (`GET /v1/baskets`, `GET /v1/invoices/unpaid|payable`, wallet balance, `GET /v1/customer-orders`) and that `POST /v1/invoices/{id}/payments` **does exist** with a documented request model and a callback URL. The gap is narrower and more specific than "no payment API": it is (a) no basket/invoice **creation**, (b) unverified wallet driver semantics, (c) undocumented response/callback contract. |
| P7 | "No official wallet integration for buyers" (if implied) | **CORRECTED** | Wallet endpoints are documented (`POST /v1/users/{user_id}/balance`, `GET /transactions`, `POST /expenses`, etc.) and in the official Python SDK; OAuth SSO + token exchange is documented. What is missing is a verified link from wallet spending to **shopping invoice settlement**. |
| P8 | "OAuth/token acquisition may not be documented" (if implied by earlier auth notes) | **CORRECTED** `[VERIFIED]` | `basalam/openapi-docs` README and developer docs document SSO URL (`https://basalam.com/accounts/sso?client_id=...&scope=...&redirect_uri=...&state=...`) and token endpoint `POST https://auth.basalam.com/oauth/token` (`grant_type=authorization_code` / `refresh_token`, `client_id`, `client_secret`, `redirect_uri`, `code` / `refresh_token`; response `token_type`, `expires_in`, `access_token`, `refresh_token`; access token lifetime ~31,622,400 s ≈ 1 year). |
| P9 | Frontend purchase placeholder only (`PURCHASE_AVAILABLE=false`) | **CONFIRMED** `[OBSERVED]` | `frontend/src/services/purchaseApi.ts` returns `{status:'unavailable', ...}` and never simulates purchase. `ManualCheckoutGateway` exists in backend; manual mode is default. |
| P10 | Payment guard architecture (TTL, max amount, budget, attempt log, no auto-retry, read-only verify) | **CONFIRMED as existing** `[OBSERVED]` | `PaymentService`, `PaymentAttemptLog`, `AppConfig` (`ENABLE_REAL_PAYMENT=false`, `MAX_PAYMENT_AMOUNT=0`, `CHECKOUT_MODE=manual`, empty pay driver/callback) and `AllowList` (excludes `/expenses` and `/v1/pay/*`). |
| P11 | Wallet `POST /users/{id}/expenses` might be usable to pay shopping invoices | **CHALLENGED / UNVERIFIED** | Official wallet docs describe spending user credit for the calling client with a client-defined `reason_id`/`reference_id`, requiring Client Credentials. No official doc ties it to shopping invoices or order creation. Must not be assumed. |

### 3.2 Net change in conclusions

- The previous report's **core negative findings remain valid** and are now stronger because the official Gateway spec was independently retrieved.
- The previous report's **"manual only" framing should be replaced** with a precise capability map: API-verified read/verify + documented-but-unverified invoice payment + missing creation endpoints + undocumented internal web endpoints for the real checkout UX.
- New key insight: the public website's internal `/web/v1/order/*` endpoints reveal the **actual product→basket→invoice→wallet-payment object model** (`productId/quantity/variationId`, shipping rates, coupon, payment drivers, `payDrivers.wallet`), which is invaluable for understanding and for browser-automation analysis, but they are **not** a supported API.

---

## 4. Existing Project Architecture

All facts in this section are `[OBSERVED]` from repository files at commit `6e39bcc feat(frontend): integrate shopping agent with backend API`.

### 4.1 Backend (Java 17, no framework/database; lightweight web server)

| Component | Path | Responsibility / purchase relevance |
|---|---|---|
| `Main` | `src/main/java/com/basalam/Main.java` | Entry point / CLI surface |
| `AppConfig` | `src/main/java/com/basalam/config/AppConfig.java` | Env-driven config; defaults: `ENABLE_REAL_PAYMENT=false`, `MAX_PAYMENT_AMOUNT=0`, `CHECKOUT_MODE=manual`, `BASALAM_PAY_DRIVER=""`, `BASALAM_PAYMENT_CALLBACK=""`. Real payment requires all four to be explicitly set. |
| `ShoppingAgent` | `src/main/java/com/basalam/agent/ShoppingAgent.java` | Orchestrates search → select → refresh checkout → confirm → verify; candidate selection and recommendation logic |
| `AgentSession` / `AgentState` | `src/main/java/com/basalam/agent/` | Session state/transitions for a shopping conversation |
| `BasalamApi` / `HttpBasalamApi` | `src/main/java/com/basalam/basalam/` | HTTP client: search, products, user/me, wallet balance (`POST /v1/users/{id}/balance` with balance filter body), `GET /v1/baskets?refresh=false`, `GET /v1/invoices/unpaid`, `GET /v1/invoices/payable`, `GET /v1/customer-orders`, `createPayment` (`POST /v1/invoices/{id}/payments` with `pay_drivers: {<config.payDriver>: {amount, option_code?}}` + `callback`, `safeRead=false`, single attempt, redirect URL extraction by guessing keys) |
| `AllowList` | `src/main/java/com/basalam/basalam/AllowList.java` | 13 allow rules limiting callable documented buyer/read endpoints + single guarded invoice payment call; intentionally excludes `/expenses` and `/v1/pay/*` and vendor/admin endpoints |
| `CheckoutGateway` | `src/main/java/com/basalam/checkout/CheckoutGateway.java` | Gateway abstraction for starting checkout, paying, verifying |
| `ManualCheckoutGateway` | `src/main/java/com/basalam/checkout/ManualCheckoutGateway.java` | Real-API helper: since Basalam exposes no cart/order creation endpoint, user manually adds product/creates unpaid order; agent reads invoices; `pay` calls `HttpBasalamApi.createPayment`; `verifyPaid` checks invoice absent from unpaid/payable and present in customer orders |
| `MockCheckoutGateway` | `src/main/java/com/basalam/checkout/MockCheckoutGateway.java` | Tests/mock checkout only (never valid for challenge acceptance) |
| `PaymentService` | `src/main/java/com/basalam/checkout/PaymentService.java` | Confirmation bound to exact invoice+amount, 15-minute confirmation TTL, real-payment switch, max amount, budget check, attempt log written before call, no automatic retry, read-only verification; outcomes include `REJECTED_NEEDS_RECONFIRMATION`; state `PENDING/SUCCEEDED/FAILED/UNKNOWN`-style result handling |
| `PaymentAttemptLog` | `src/main/java/com/basalam/checkout/PaymentAttemptLog.java` | Persistent/local attempt audit log |
| `WebServer` | `src/main/java/com/basalam/web/WebServer.java` | Local HTTP JSON routes `/api/request`, `/api/reply`, `/api/select`, `/api/refresh-checkout`, `/api/confirm`, `/api/verify`, `/api/state` (no authentication/CSRF — local demo only) |
| Models/fixtures | `src/main/java/com/basalam/model/`, `src/test/resources/fixtures/` | `Invoice`, `CustomerOrder`, `WalletBalance`, `PaymentResult`, etc.; fixture shapes are synthetic and **not** live contract proof |

### 4.2 Frontend (React/Vite/TypeScript)

| Component | Path | Observation |
|---|---|---|
| `purchaseApi.ts` | `frontend/src/services/purchaseApi.ts` | `PURCHASE_AVAILABLE = false`; `purchaseProduct()` returns `{status:'unavailable', productId, message}`; comment says Java purchase endpoint not implemented; never simulates purchase |
| `ProductCard.tsx` | `frontend/src/components/ProductCard.tsx` | Renders «خرید این محصول» button invoking `onPurchase(product)`; shows purchase status message with `aria-describedby` |
| `App.tsx` / `useShoppingAgent.ts` | `frontend/src/` | Agent chat/selection UI wired to local backend endpoints |
| `HttpBasalamApi.extractRedirectUrl` | backend | Guesses response keys for redirect URL (evidence that response shape is not documented) |

### 4.3 Architectural strengths and gaps relative to this challenge

**Strengths:** clean gateway abstraction (`CheckoutGateway`), manual-first safe default, strict allow-list, no auto-retry, amount/invoice-bound confirmation with TTL, attempt logging, read-only verification, frontend explicitly refusing to fake purchases.

**Gaps:**
1. No purchase orchestration endpoint in `WebServer`; frontend purchase button is a placeholder.
2. `ManualCheckoutGateway.verifyPaid` relies on invoice disappearance + presence in customer orders; no documented invoice-payment status contract, so "unknown" payment outcomes cannot be resolved via a documented payment-status endpoint.
3. `PaymentService` supports a single configured `BASALAM_PAY_DRIVER`; the value and key name for wallet are unverified.
4. `HttpBasalamApi.createPayment` expects a redirect URL (`extractRedirectUrl` guesses keys), which matches hosted-gateway flows, not necessarily wallet immediate settlement; a wallet payment may return no redirect and a different response body.
5. No OAuth SSO login/token endpoint integration in `WebServer` (relies on configured token, per `BASALAM_TOKEN` used in Phase 0).
6. `WebServer` lacks CSRF/session protection for a flow involving real payment.
7. `getWalletBalance` uses `POST /users/{id}/balance` properly but no UI shows "wallet sufficient/insufficient" against the final invoice amount before confirmation.
8. No hybrid "wait for user to add product & create invoice, then detect and match invoice" loop with polling/timeout/cancel and product matching beyond fixture assumptions.

---

## 5. Complete Local OpenAPI Investigation

### 5.1 Spec identity and equivalence with official source

| Attribute | `reports/openai_document.json` | Official `https://developers.basalam.com/docs/api/open-api/gateway` |
|---|---|---|
| OpenAPI version | 3.1.0 | 3.1.0 |
| Title / version | Basalam OpenAPI Gateway / 1.0.0 | Basalam OpenAPI Gateway / 1.0.0 |
| Description | "Filtered OpenAPI endpoints from core service" | identical `[VERIFIED]` |
| Server | `https://openapi.basalam.com` (Production Gateway) | identical `[VERIFIED]` |
| Paths | 122 | 122 (same set; zero diff) `[VERIFIED]` |
| Operations | 167 | 167 (same; zero path/schema diff) `[VERIFIED]` |
| Schemas | 403 | 403 (same set; zero diff) `[VERIFIED]` |
| Security schemes | `HTTPBearer` (http bearer), `Authorization` (http bearer), `APIKeyHeader` (apiKey header `authorization`) | identical `[VERIFIED]` |

Also retrieved: official Core spec `https://developers.basalam.com/docs/api/open-api/core` — OpenAPI 3.1.0, title `platform_core` v0.1.0, server `https://core.basalam.com`, **45 paths, 135 schemas**. It covers v3/v4 vendors, products, users, banking, categories; it contains **no basket, order, invoice, payment, or wallet paths** `[VERIFIED]`.

### 5.2 Semantic scan method

All 122 paths / 167 operations / 403 schemas were parsed programmatically. For each operation: tag, summary, `operationId`, parameters (name/in/required/schema/enum/default), request body schema and `$ref` resolution, responses (status → schema/`$ref`), security, description. For all 403 schemas: recursive property collection through `properties`, `items`, `allOf`, `anyOf`, `oneOf`, `additionalProperties`, plus every `enum` in the entire document. Results:

- **Tag distribution of 167 operations:** Appstore Payment 18, Banking 6, Category 3, Chat 9, Chatbot 9, Discount 2, Explore 1, Order 7, OrderProcessing 11, Product 16, Search 1, Shelve 6, Shipping 33, Story 13, Upload 1, User 6, Vendor 6, Wallet 7, Webhook 12.
- **Purchase-relevant tags:** `Order` (7), `OrderProcessing` (11, mostly read; 3 vendor-side mutations), `Wallet` (7), `Appstore Payment` (18, receiving side + plans/discount codes), `Search` (1), `Product` (16 includes vendor product writes), `Shipping` (33 mostly vendor shipping profile config), `Category`, `Vendor`.
- **Exhaustive keyword search across all paths, operationIds, descriptions, and 403 schema names/fields** for `basket|cart|checkout|purchase|order|invoice|payment|pay_|wallet|expense|balance|credit|spend|callback|driver|finaliz|confirm`:
  - Basket-related: only `GET /v1/baskets` (query `refresh` default false, `source_page` enum `["basket","address","checkout"]`; 200 schema `{}`) and `GET /v1/baskets/products/{product_id}/status` (200 `{}`). **No POST/PUT/PATCH/DELETE on baskets.**
  - Invoice-related: `GET /v1/invoices/payable` (required `page`, `per_page`), `GET /v1/invoices/unpaid` (optional `invoice_id`, `status` enum `saleable|payable|unpaid`, `page` default 1, `per_page` default 20, `sort` enum `ASC|DESC` default DESC), `POST /v1/invoices/{invoice_id}/payments`, `GET|POST /v1/payments/{payment_id}/callbacks` (required query `callback`). **No POST/PUT/PATCH/DELETE on invoices; no invoice-create; no order-create.**
  - Customer orders: `GET /v1/customer-orders` (filters `ids`, `customer_ids` admin-only, `vendor_ids`, `product_ids`, `coupon_code`, `items.title[like]`, `parcels.statuses`, `customer_name[like]`, `paid_at[gte|lte]`, `parcels.estimate_send_at[gte|lte]`, `sort` default `paid_at:desc`, `per_page` max 30 default 10, `cursor`), `GET /v1/customer-orders/{order_id}`, `GET /v1/customer-orders/items`, `GET /v1/customer-orders/items/{item_id}`, `GET /v1/customer-orders/{order_id}/parcel-hints`. All require `customer.order.read` (or admin) per descriptions. Responses use `OrdersResponse`/`OrderResponse`/`ItemsResponse`/`ItemResponse`/`OrderHintsResponse` with 403-resolved fields.
  - OrderProcessing non-read operations: `POST /v1/vendor-parcels/{parcel_id}/set-posted`, `POST /v1/vendor-parcels/{parcel_id}/set-preparation`, `GET /v1/vendors/me/addresses` — vendor fulfillment, not buyer purchase.
  - Wallet-related: `POST /v1/users/{user_id}/balance` (`HTTPBearer`; body `{filters: [BalanceFilter{cash?, settleable?, vendor=true, customer=true, gold=true, salam_tamin=true}]}`; response `array<integer>`), `GET /v1/users/{user_id}/transactions` (`HTTPBearer`; query `page`≥1 default1, `per_page` 1..100 default50; `HistoryPaginationResponse`), `POST /v1/users/{user_id}/expenses` (`HTTPBearer`; body `{reason_id?: int, reference_id*: int>0, amount*: int>0, description*: string, types?: int[], settleable?: bool, references?: map<string,int>, first_spent_from_cash?: bool=false}`; response `SpendResponse`), `GET|DELETE /v1/users/{user_id}/expenses/{expense_id}` (DELETE body `{rollback_reason_id*}`), `GET|DELETE /v1/users/{user_id}/expenses/by-ref/{reason_id}/{reference_id}` (DELETE body `{rollback_reason_id*}`).
  - Appstore payment: `/v1/pay/methods`, `/v1/pay/transactions`, `/v1/pay/transactions/unverified`, `/v1/pay/transactions/{hash_id}/inquiry`, `/v1/pay/transactions/{hash_id}/verify`, `/v1/pay/pre-transactions`, plus plan/subscription and discount-code endpoints. All `/v1/pay/*` use `APIKeyHeader` (header `authorization`) + `X-Gateway-Secret` header parameter.
- **Schema findings:**
  - `order_70a17f_api__request_models__create_payment_request_model__CreatePaymentRequestModel`: required `["pay_drivers","callback"]`; properties `pay_drivers` (object, `additionalProperties: $ref PaymentDriver`), `callback` (string), `option_code` (string 2..50), `national_id` (string), `pay_for_pro_subscription` (boolean default false).
  - `order_70a17f_PaymentDriver`: required `["amount"]`; `amount` integer ≥0; `option_code` string 2..50. **No enum of driver keys anywhere in the spec.**
  - `order_70a17f_UnpaidInvoiceStatusEnum`: `["saleable","payable","unpaid"]`. `order_70a17f_Order` (sort): `["ASC","DESC"]`.
  - `order_processing_20624a_OrderResponse`: required `id, hash_id, amount_drivers, amount, has_credit, bnpl_amount, installment_amount, coupon_discount, credit_amount, paid_at, created_at, customer, parcels`; `OrderAmountFetcherResponse` = `{gateway, credit, salampay, other, total, other_drivers_detail}` (all required). `OrdersResponse` = `{data:[OrderSummaryResponse], next_cursor?, previous_cursor?}`.
  - `appstore_993c80_CreatePreTransactionRequest`: required `reference_id` (string max255 unique per docs), `amount` (int; docs: Rial min 10,000 max 100,000,000,000), `callback_url` (string); optional `description`, `app_id` (>0), `plan_id` (>0; requires `user_id`), `user_id` (>0), `discount_code` (max100; only with plan_id), `payment_method` enum `["wallet","vendor_balance","online_payment"]` ("suggest" only). Response schema `appstore_993c80_PreTransactionResource` (includes hash_id/pay_url/order/gateway/pay_methods per docs).
  - All Order tag 200 responses use empty schema `{}` (`GET /v1/baskets`, product status, `POST /v1/invoices/{id}/payments`, `GET /v1/invoices/payable`, `GET /v1/invoices/unpaid`, `GET|POST /v1/payments/{id}/callbacks`, `GET /v1/pay/methods`). This is the single largest contract gap: request is described, success response is not.
- **No hidden paths:** no `/orders` create, no `/checkout`, no `/cart`, no `/payments` (only invoice payments and payment callbacks), no `/wallet/pay`, no `/invoices` create, no `pay` operation with PATCH/PUT. The only documented buyer write operations that touch money are `POST /v1/invoices/{invoice_id}/payments` and `POST /v1/payments/{payment_id}/callbacks` (plus wallet `expenses`/rollback under Wallet tag, whose business purpose per docs is client-app credit spending).

### 5.3 Local fixtures vs contract

`src/test/resources/fixtures/{balance,invoices_unpaid,invoices_payable,customer_orders,shipping_info}.json` show synthetic shapes (`balance.json` = `[1500000]` matches `array<int>`; invoices fixtures assume an array of invoice objects but the Gateway spec 200 schema is `{}`, so the real shape is `[UNVERIFIED]` and fixture shapes must not be treated as contract).

---

## 6. Official Basalam Developer Documentation Investigation

All sources accessed read-only on 2026-12-30 (docs saved locally as cleaned text for citation accuracy).

### 6.1 Portal map and services

| Source URL | Key verified findings |
|---|---|
| `https://developers.basalam.com/docs/quick-start` | Gateway base `https://openapi.basalam.com`; auth server `https://auth.basalam.com`; SSO `https://basalam.com/accounts/sso`; quick-start examples `GET /v1/users/me`, `POST /v1/files`, vendor product creation. |
| `https://developers.basalam.com/docs/faq` | Services list includes Order API described as "ثبت، مدیریت و پردازش سفارش‌ها" — **no matching create endpoint exists** in published spec/SDK `[VERIFIED inconsistency]`. Rate limiting returns HTTP 429. Refresh token via `POST https://auth.basalam.com/oauth/token`. Webhooks include `X-Signature` header. Developer contact `developers@basalam.com`. Developer options: Personal Access Token, Authorization Code (third-party user auth), Client Credentials. |
| `https://developers.basalam.com/docs/scopes` | Scope table: `order-processing` = «دسترسی کامل به سفارشات»; `customer.order.read` = «مشاهده همه خریدهای کاربر در باسلام»; `customer.order.write` = «...ایجاد تغییراتی همچون لغو سفارش یا ثبت مشکل»; `customer.wallet.read` = «مشاهده اطلاعات کامل کیف پول کاربر در باسلام»; `customer.wallet.write` = «مشاهده اطلاعات کامل کیف پول کاربر در باسلام و انجام شارژ و پرداخت اعتباری»; `vendor.product.read/write`, `vendor.profile.read/write`, `customer.profile.read/write`, `vendor.parcel.read/write`, `customer.chat.read/write`. **No basket/invoice/payment-specific scope is listed.** |
| `https://developers.basalam.com/docs/services` | Service catalog across Core, Order, Order Processing, Search, Upload, Chat, Wallet, Webhook. |
| `https://developers.basalam.com/docs/services/wallet` | Wallet service manages user credit. Balance requires `customer.wallet.read`. Spending credit requires `customer.wallet.write`, a `reason_id` previously defined by the client, and a `reference_id`. Link/example operation names in docs (`spend_credit_v2_user__user_id__spend_post`, `balance_v2_user__user_id__balance_post`) match Wallet tag. |
| `https://developers.basalam.com/docs/sdk/python/auth` | Three auth methods: Personal Access Token (personal apps), Authorization Code Flow (third-party user auth), Client Credentials (legal/nature apps). Scope usage; token introspection. |
| `https://developers.basalam.com/docs/sdk/python/order` | Documented SDK methods: `get_baskets`, `get_product_variation_status`, `get_payable_invoices`, `get_unpaid_invoices` (plus `create_invoice_payment`, callbacks exist in SDK source and `docs/en/services/order.md`). **No add-to-cart, update-item, create-invoice, or create-order methods.** SDK docs example `pay_drivers` keys: `"gateway"`, `"credit"`, `"salampay"`, `"other"` — no `wallet`. Prose lists generic "Payment Methods" (credit_card, debit_card, bank_transfer, digital_wallet, cash_on_delivery) and "Payment Statuses" (pending/success/failed/cancelled/refunded) but these are prose, not response schema. |
| `https://developers.basalam.com/docs/sdk/python/order-processing` | Customer read-only: `get_customer_orders(OrderFilter{cursor, ids, paid_at, product_ids, vendor_ids, sort})`, `get_customer_order`, `get_customer_order_parcel_hints`, `get_customer_order_items`, `get_customer_order_item`, vendor parcel methods, `get_orders_stats`. Typical order statuses listed in prose: pending/confirmed/processing/shipped/delivered/cancelled/refunded. |
| `https://developers.basalam.com/docs/sdk/python/wallet` | Methods: `get_balance`, `get_transactions`, `create_expense` (`SpendCreditRequest{reason_id, reference_id, amount, description, types, settleable, references{order_id, payment_method}}`), `get_expense`, `delete_expense(rollback_reason_id)`, `get_expense_by_ref`, `delete_expense_by_ref`, `create_expense_from_credit`. Explicit quote: «برای ریکوئست به APIهای سرویس کیف پول باید از احراز هویت اعتبارنامه کلاینت (Client Credentials) استفاده کنید.» (For requests to the wallet service APIs you must use Client Credentials auth.) |
| `https://developers.basalam.com/docs/payment/introduction` | Payment gateway lets developers add payment to their app/plugin and earn revenue into their Basalam wallet (receiving side). |
| `https://developers.basalam.com/docs/payment/quick-start` | Appstore gateway: `POST https://openapi.basalam.com/v1/pay/pre-transactions` with `X-Gateway-Secret`; `reference_id`, `amount` (Rial), `callback_url`; response includes `hash_id`, `pay_url` (`https://apps.basalam.com/pay/<hash_id>`), `order` fee breakdown, `expired_at`, `gateway`, `pay_methods` (drivers `wallet` = «کیف پول باسلام», `balance` = «تراز غرفه», `online` = «پرداخت آنلاین»). Callback `?status=success|failed|unverified&hash_id=...`; docs warn never to trust URL params. `GET /v1/pay/transactions/{hash_id}/inquiry`; statuses 1 pending, 2 processing, 3 success, 4 failed, 5 unverified (money deducted, verify needed), 6 refunded. `POST /v1/pay/transactions/{hash_id}/verify` only for unverified; repeated verify → 422. Unverified poll job via `GET /v1/pay/transactions/unverified`, verify each, exponential backoff up to 24h. Sandbox headers `x-sandbox` + `X-Sandbox-Pay-Result: success|failed|cancelled` (testing only). Pre-transactions expire ~30 min. |
| `https://developers.basalam.com/docs/payment/architecture` | States wallet/balance payments complete immediately while online redirects to bank page; all server-to-server requests require `X-Gateway-Secret`; describes fee mechanics. |
| `https://developers.basalam.com/docs/payment/faq` | Gateway FAQ (merchant onboarding, fees, sandbox, callbacks). |
| `https://developers.basalam.com/docs/api/gateway` and `/docs/api-reference/gateway.html` | Embed official API Reference iframe whose `apiDescriptionUrl` is `/docs/api/open-api/gateway` (the 122-path Gateway spec). |
| `https://developers.basalam.com/docs/api/open-api/gateway` | The 122-path/167-op/403-schema Gateway OpenAPI 3.1 document, identical to local spec `[VERIFIED]`. |
| `https://developers.basalam.com/docs/api/open-api/core` | 45-path `platform_core` v0.1.0 spec; no order/basket/invoice/payment/wallet paths. |
| `https://developers.basalam.com/docs/mcp` | Official MCP server at `mcp.basalam.com/mcp`; docs say assistants can ask about APIs/SDKs/docs and perform operations like "ثبت یا ویرایش محصول، دریافت اطلاعات غرفه، جست‌وجوی محصولات، بررسی سفارش‌ها" (product submit/edit, vendor info, product search, checking orders). Does not list cart/invoice creation/payment. Untested (not needed; potential future doc-query channel). |

### 6.2 OAuth SSO & token acquisition `[VERIFIED]`

- Login/authorization start: `https://basalam.com/accounts/sso?client_id=...&scope=...&redirect_uri=...&state=...`
- Token endpoint: `POST https://auth.basalam.com/oauth/token`
  - grant `authorization_code`: `client_id`, `client_secret`, `redirect_uri`, `code`
  - grant `refresh_token`: `client_id`, `client_secret`, `redirect_uri` (if required), `refresh_token`
  - response fields: `token_type`, `expires_in` (≈31,622,400 s, ~1 year), `access_token`, `refresh_token`
- Docs: `basalam/openapi-docs` README; developer docs/FAQ; SDK auth docs.

### 6.3 Documentation conclusions

1. Official documentation is **consistent and explicitly incomplete** for buying: no basket/invoice/order creation docs; the only Order Service endpoints are read/pay-existing-invoice.
2. The FAQ's Order API description ("ثبت، مدیریت و پردازش سفارش‌ها") is marketing prose contradicted by the endpoint inventory. Do not treat it as endpoint evidence.
3. Wallet service documentation is clear that spending requires Client Credentials and a client-owned reason, reinforcing that it is **not** a general checkout payment API for third-party shopping agents.
4. Any claim that Basalam supports a one-call or full-flow buyer purchase API (search → cart → invoice → wallet pay → order) is false against current official sources.

---

## 7. Official GitHub Repository Investigation

| Repository | What was inspected | Findings |
|---|---|---|
| `https://github.com/basalam/openapi-docs` | Full tree via GitHub API; `README.md`, `product/README.md`, `product/create.md` | Only `.vscode/settings.json`, `README.md`, `assets/fonts/*`, `product/README.md`, `product/create.md`. README documents OAuth SSO + `POST https://auth.basalam.com/oauth/token` (Authorization Code + refresh) and token usage. Product docs describe vendor product creation only. **No order/basket/payment/wallet specs beyond Gateway.** `[VERIFIED]` |
| `https://github.com/basalam/python-sdk` | Cloned to temp; PyPI `basalam-sdk` 1.2.0; `openapi_data/*.json` (services: appstore, chat, core, order, order_processing, search, shipping, upload, wallet, webhook); source `src/basalam_sdk/{order,wallet,order_processing}/`; docs `docs/en/services/order.md` | OpenAPI data covers 111 unique paths (local Gateway has 122); SDK-only `/v1/shipping/carriers`; local-only paths (`/v2/products`, `/v1/vendors/me/addresses`, reels/story discovery/search/categories, plan subscription extend/disable-auto-renew, discount-codes, vendor-stats). `order.json` has exactly the same 6 order paths and same schemas (`CreatePaymentRequestModel`, `PaymentDriver`, `UnpaidInvoiceStatusEnum`, `Order`). `order_processing.json` covers the same read endpoints. Source confirms `create_invoice_payment` and callbacks methods exist; no basket/invoice/order creation methods anywhere. Wallet docs confirm Client Credentials + `SpendCreditRequest`. `[VERIFIED]` |
| `https://github.com/basalam/php-sdk` | Repo existence/structure via GitHub | Official PHP SDK present; consistent scope with Python SDK; not needed for new endpoint evidence. |
| `https://github.com/basalam/backbone-api` | Repo description/tree | Shared OpenAPI request/response **model library** (PHP attributes/DTOs for Basalam APIs), not a contract source or new endpoint list. `[VERIFIED description]` |
| `https://github.com/basalam/achar-js` | Repo description | Frontend common utilities (does not expose official buyer checkout API). |
| `https://github.com/basalam` (org listing) | Repository list | Many internal/legacy repos (notifications, infrastructure, etc.); no official buyer purchase SDK or basket/order-creation client found. |
| `https://github.com/ialireza/basalam-sdk` (third-party, unofficial) | Tree via GitHub API | Mirrors official Gateway OpenAPI data (`openapi_data/{order,order_processing,wallet}.json`) and models (`BasketResponse`, `CreatePaymentRequestModel`, `PaymentDriver`, `PaymentCallbackRequestModel`). **Not authoritative**; consistent with official spec (no creation endpoints). |

**GitHub conclusion:** Official repositories add no hidden buyer purchase endpoints. Everything published (spec + SDK + docs) converges on the same 122-path Gateway contract. The official Python SDK is the best executable reference for request/response models and is safe to mirror for allowed endpoints.

---

## 8. Complete API Endpoint Inventory

The full 122-path inventory (all 167 operations with methods, tags, summaries) is reproduced in **Appendix A**. Below is the evidence table for every endpoint relevant to purchase/order/wallet/payment, with documented request/response schemas resolved through `$ref` (empty `{}` means the official spec declares an empty success schema, i.e., undocumented body).

### 8.1 Purchase-relevant API evidence table (official Gateway spec)

| Tag | Method & Path | Auth (as declared in spec / docs) | Request parameters / body (documented) | Documented success response | Semantic finding |
|---|---|---|---|---|---|
| Order | `GET /v1/baskets` | Gateway bearer token (operation `security` not set in spec; docs require user auth) | Query: `refresh` boolean default `false`; `source_page` enum `basket|address|checkout` | `200 {}` (undocumented body) | Active basket **read-only**. No basket creation/mutation. Official SDK `get_baskets`. |
| Order | `GET /v1/baskets/products/{product_id}/status` | Gateway bearer | Path: `product_id` int required | `200 {}` | Product variation/basket status check (read-only). SDK `get_product_variation_status`. |
| Order | `POST /v1/invoices/{invoice_id}/payments` | Gateway bearer | Path: `invoice_id` int. Body `CreatePaymentRequestModel`: `pay_drivers`* object `map<string, PaymentDriver>`; `callback`* string; `option_code`? string 2..50; `national_id`? string; `pay_for_pro_subscription`? bool default `false`. `PaymentDriver`: `amount`* int ≥0; `option_code`? string 2..50 | `200 {}` (no schema) | **The only documented buyer invoice-payment initiation.** Driver map keys not enumerated; `wallet` unverified; response/redirect/settlement semantics undocumented. |
| Order | `GET /v1/invoices/payable` | Gateway bearer | Query: `page`* int, `per_page`* int | `200 {}` | Read payable invoices. SDK `get_payable_invoices`. |
| Order | `GET /v1/invoices/unpaid` | Gateway bearer | Query: `invoice_id`? int; `status`? `saleable|payable|unpaid`; `page`? int default 1; `per_page`? int default 20; `sort`? `ASC|DESC` default `DESC` | `200 {}` | Read unpaid invoices (can filter single invoice). SDK `get_unpaid_invoices`. |
| Order | `GET /v1/payments/{payment_id}/callbacks` and `POST /v1/payments/{payment_id}/callbacks` | Gateway bearer | Path: `payment_id` int; query: `callback`* string | `200 {}` | Payment callback invocation/replay for a payment id. Semantics of `callback` parameter unverified; not an order-creation or status-verification API. |
| Order | `GET /v1/invoices` (or any create invoice) | — | **Does not exist** | — | `[VERIFIED absent]` No invoice creation endpoint. |
| Order | Any basket mutation (`POST/PUT/PATCH/DELETE /v1/baskets...`) | — | **Does not exist** | — | `[VERIFIED absent]` |
| OrderProcessing | `GET /v1/customer-orders` | Bearer; scope `customer.order.read` (admin for all orders) | Query: `ids`, `customer_ids` (admin), `vendor_ids`, `product_ids`, `coupon_code`, `items.title[like]`, `parcels.statuses` (numeric codes documented in description), `customer_name[like]` 3..50, `paid_at[gte|lte]` date-time, `parcels.estimate_send_at[gte|lte]`, `sort` default `paid_at:desc`, `per_page` ≤30 default 10, `cursor` string | `200 OrdersResponse{data:[OrderSummaryResponse], next_cursor?, previous_cursor?}` | **Primary finalization verification** for customer purchases. |
| OrderProcessing | `GET /v1/customer-orders/{order_id}` | `customer.order.read` | Path `order_id` int | `200 OrderResponse{id, hash_id, amount_drivers{gateway, credit, salampay, other, total, other_drivers_detail}, amount, has_credit, bnpl_amount, installment_amount, coupon(s), coupon_discount, credit_amount, paid_at, created_at, customer, parcels[], service_fee?, pro_subscription_id?, pro_subscription_amount?}` | Full order detail incl. payment breakdown and parcels/items; `paid_at` present. |
| OrderProcessing | `GET /v1/customer-orders/items` | `customer.order.read` | Query `ids`, `order_ids`, `customer_ids` (admin), `product_ids`, `vendor_ids`, `created_at[gte|lte]`, `sort` default `created_at:desc`, `per_page` ≤30 default 10, `cursor` | `200 ItemsResponse` | Customer order items (read). |
| OrderProcessing | `GET /v1/customer-orders/items/{item_id}` | `customer.order.read` | Path `item_id` int | `200 ItemResponse` | Item detail. |
| OrderProcessing | `GET /v1/customer-orders/{order_id}/parcel-hints` | `customer.order.read` | Path `order_id` int | `200 OrderHintsResponse` | Supplementary status hints (read). |
| OrderProcessing | `GET /v1/orders/stats` | Bearer/admin depending resource | Query `resource_count` (enum), `vendor_id?`, `product_id?`, `customer_id?`, `coupon_code?` | `200 OrderCalculateStatsByRef` | Stats; not needed for purchase. |
| OrderProcessing | `GET /v1/vendor-parcels`, `GET /v1/vendor-parcels/{parcel_id}`, `POST /v1/vendor-parcels/{parcel_id}/set-posted`, `POST /v1/vendor-parcels/{parcel_id}/set-preparation`, `GET /v1/vendors/me/addresses` | Vendor scopes (`vendor.parcel.read`, etc.) | Vendor filters / body models | Parcel/public response models | Vendor fulfillment, **not** buyer purchase. |
| Wallet | `POST /v1/users/{user_id}/balance` | `HTTPBearer` (`customer.wallet.read`) | Path `user_id` int; Body `{filters*: [BalanceFilter{cash?, settleable?, vendor=true, customer=true, gold=true, salam_tamin=true}]}` | `200 array<integer>` | Wallet balance read. Confirmed by official wallet docs + SDK `get_balance`. |
| Wallet | `GET /v1/users/{user_id}/transactions` | `HTTPBearer` (`customer.wallet.read`) | Path `user_id`; query `page`≥1 default1, `per_page` 1..100 default50 | `200 HistoryPaginationResponse{data:[HistoryItemResponse{time, amount, subtotal, description, main_reference_id, reason?, references[], related_credit?, related_spend?}], total, per_page, current_page, last_page, from, to}` | Wallet history read (useful to cross-check debit after payment). |
| Wallet | `POST /v1/users/{user_id}/expenses` | `HTTPBearer` (`customer.wallet.write`); SDK docs: **Client Credentials required** | Path `user_id`; Body `{reason_id?: int, reference_id*: int>0, amount*: int>0, description*: string, types?: int[], settleable?: bool, references?: map<string,int>, first_spent_from_cash?: bool=false}` | `200 SpendResponse{id?, created_at, updated_at, deleted_at?, amount, description?, user_id, client_id?, reference_id, reason?, rollback_reason?, items:[SpendItemResponse{id, amount, references[], credit}], references:[ReferenceResponse{reference_type_id, reference_id, title?, slug?}]}` | "Spend Credit" for client app purchases; **not verified** to pay Basalam shopping invoices or create orders. |
| Wallet | `GET /v1/users/{user_id}/expenses/{expense_id}`; `DELETE /v1/users/{user_id}/expenses/{expense_id}`; `GET|DELETE /v1/users/{user_id}/expenses/by-ref/{reason_id}/{reference_id}` | `HTTPBearer` (`customer.wallet.write` for mutations) | DELETE body `{rollback_reason_id*: int}` | `200 SpendResponse` | Expense inspection/rollback by client. |
| Appstore Payment | `POST /v1/pay/pre-transactions` | `APIKeyHeader` + `X-Gateway-Secret` | Body `CreatePreTransactionRequest{reference_id*, amount*, callback_url*, description?, app_id?, plan_id?, user_id?, discount_code?, payment_method? enum wallet|vendor_balance|online_payment}` | `200 PreTransactionResource` (hash_id, pay_url, order fees, expired_at, gateway, pay_methods) | **Developer receiving-side** gateway; not buyer shopping invoice payment. |
| Appstore Payment | `GET /v1/pay/methods`, `GET /v1/pay/transactions`, `GET /v1/pay/transactions/unverified`, `GET /v1/pay/transactions/{hash_id}/inquiry`, `POST /v1/pay/transactions/{hash_id}/verify` | `APIKeyHeader` + `X-Gateway-Secret` | Query/page/filters; path `hash_id` | `200` methods (`{}`) / `TransactionListResource` / `TransactionPublicResource` | Receiving-side gateway management and verification. |
| Appstore Payment | `/v1/plans*`, `/v1/discount-codes*` | `Authorization` bearer (developer) | Plan/subscription/discount models | Appstore resources | Developer subscriptions/discount codes; unrelated to buyer purchase. |
| Search/Product | `POST /v1/products/search`; `GET /v2/products`; `GET /v1/products/{product_id}`; `GET /v1/products/{product_id}/shelves`; `GET /v1/products/{product_id}/price-history`; vendor products routes | Bearer/buyer or vendor scopes depending route | Documented search/product filters; `ReadProductResponse`/`PublicProductListItemResponse` | Product data (title, price, primary_price, inventory, vendor, `can_add_to_cart`, `has_selectable_variation`, `variants[]`, `is_saleable`, `is_available`, `discount`) | Product discovery/validation before purchase. |
| Category/Vendor/Shipping public | `GET /v1/categories*`, `GET /v1/vendors/{vendor_id}`, shipping info/locations read endpoints | Bearer or public per doc | Documented | Documented | Support data; not purchase mutations. |
| Webhook | `POST /v1/webhooks`, `GET/PATCH/DELETE /v1/webhooks*`, `GET /v1/webhooks/events`, `GET /v1/webhooks/{id}/logs`, etc. | Bearer | Webhook models (docs: `X-Signature`) | Webhook resources | Potentially usable to receive order/payment events if an event exists; event list `[UNVERIFIED — not inspected in detail]`, no buyer order-create. |

### 8.2 Official Core spec (`platform_core`, 45 paths)

Covers public/v3/v4 vendor/product/user/category/banking endpoints served from `https://core.basalam.com`; **no order, basket, invoice, payment, or wallet endpoints** `[VERIFIED]`. Its product responses (`ReadProductResponse`, `PublicProductListItemResponse`, `VariantResponse`) are the same family used by the Gateway's product endpoints for validation (`can_add_to_cart`, `inventory`, `variants`, `is_saleable`, `primary_price`, `discount`).

### 8.3 Explicitly absent operations

| Needed for full purchase | Present in Gateway spec? | Present in official SDK? | Present in developer docs? |
|---|---|---|---|
| Add product to basket / update quantity / remove | **No** | **No** | **No** |
| Choose address / shipping method / coupon for basket | **No** | **No** | **No** |
| Create invoice / checkout from basket | **No** | **No** | **No** |
| Create order directly | **No** | **No** | **No** (FAQ prose only) |
| List payment drivers for an invoice | **No** (only internal web endpoint observed) | **No** | **No** |
| Invoice payment initiation | **Yes** (`POST /v1/invoices/{id}/payments`) | **Yes** (source; schema documented) | Endpoint in API Reference; SDK docs partially list methods |
| Payment status / invoice payment result schema | **No** (200 `{}`) | **No** | Server callback page only for Appstore gateway; no buyer invoice status doc |
| Wallet balance/transactions | **Yes** | **Yes** | **Yes** |
| Wallet spend credit | **Yes** (`/expenses`) | **Yes** | **Yes** (Client Credentials; client reason) |
| Customer order verification | **Yes** (`/v1/customer-orders*`) | **Yes** | **Yes** (`customer.order.read`) |
| Webhook events for order/payment | Webhook CRUD yes; event types unverified | SDK webhook service | Webhook service listed |

---

## 9. Product-to-Basket Workflow

### 9.1 What the official contract supports

1. **Product discovery** `[VERIFIED]`: `POST /v1/products/search`, `GET /v2/products`, `GET /v1/products/{product_id}`, category/vendor endpoints. Responses include `id`, `title`, `price`, `primary_price`, `inventory`, `vendor`, `can_add_to_cart`, `has_selectable_variation`, `variants[]` (id, price, stock, properties, sku, discount), `discount`, `is_saleable`, `is_available`, `status`.
2. **Public product page** `[VERIFIED observation]`: `https://basalam.com/<vendorIdentifier>/product/<productId>` returns 200 server-rendered HTML containing `<script id="__NEXT_DATA__">` with full product JSON (`id`, `inventory`, `isAvailable`, `isSaleable`, `canAddToCart`, `hasSelectableVariation`, `variants`, `discount`, `price`, `primaryPrice`, `vendor{id, identifier, title}`, `category`, `attributeGroups`, `description`, `rating`, etc.). This is public read-only enrichment and validation.
3. **Active basket read** `[VERIFIED]`: `GET /v1/baskets?refresh=false&source_page=...` returns the user's active basket (body undocumented `[UNVERIFIED shape]`).
4. **Variation/basket status read** `[VERIFIED]`: `GET /v1/baskets/products/{product_id}/status` (body undocumented).
5. **Add to basket** `[VERIFIED ABSENT from official API]`. The real Basalam website uses an internal authenticated endpoint `POST /web/v1/order/basket/item?light=...` with `{productId, quantity=1, variationId=null}` and `POST /web/v1/order/basket/items?light=...`, plus `GET/POST/PATCH /web/v1/order/basket/items/echo`, `GET/POST /web/v1/order/basket/items`, `DELETE /web/v1/order/basket/item/{id}` `[OBSERVED in public JS bundle]`.

### 9.2 Workflow options

| Step | Full API option | Hybrid option (recommended today) | Browser automation option |
|---|---|---|---|
| Validate product & variation | `GET /v1/products/{id}` / search; check `can_add_to_cart`, `inventory`, `variants`, price | Same | Same (or page JSON) |
| Add to basket | **Impossible via documented API** | User clicks «افزودن به سبد» / adds item in official Basalam UI (agent opens product page deep link `https://basalam.com/<vendorIdentifier>/product/<productId>`; handles variations/quantity guidance) | Playwright navigates product page, selects variation, clicks add-to-cart in user's logged-in session |
| Confirm basket content | `GET /v1/baskets` read and compare product/vendor/quantity (shape unverified) | Agent polls/reads `GET /v1/baskets` to confirm the product is present; if basket shape unverified, falls back to invoice items after invoice creation | DOM scraping of `/cart` |
| Failure handling | N/A | If product not added within timeout or out of stock, stop with clear message; never auto-add via internal APIs | Stops on selector/timeout/anti-bot |

**Key conclusion** `[INFERENCE]`: Product→basket is the first hard stop for full API automation. The agent should not call `/web/v1/order/basket/*` directly from its backend; doing so would use undocumented authenticated internal APIs with the user's session, outside any stated developer permission and subject to breakage/ToS risk (§24).

---

## 10. Basket-to-Invoice Workflow

### 10.1 Official contract

- **Basket read**: `GET /v1/baskets` (with `source_page` values `basket|address|checkout` hinting that the backend recognizes those UI stages, but only read access is exposed).
- **Invoice read**: `GET /v1/invoices/unpaid`, `GET /v1/invoices/payable`; `POST /v1/invoices/{id}/payments` operates on an **already existing invoice id**.
- **Invoice creation**: **no documented endpoint** `[VERIFIED]`. None in spec, SDK, docs, or GitHub repos.
- **Address/shipping/coupon selection**: no documented buyer endpoints (shipping tag endpoints are vendor shipping-profile configuration; `GET /v1/baskets/...` has no address/shipping mutations) `[VERIFIED]`.
- Internal website endpoints reveal the real flow `[OBSERVED]`: `GET/PUT /web/v1/order/basket/shipping-rates`, `POST /web/v1/order/basket/coupon`, `GET /web/v1/order/basket/vendor/{id}/coupons`, `PUT /web/v1/order/basket/parcel/{parcelId}/order-note`, `POST /web/v1/order/factors`, `POST /web/v1/order/factors/items`, `GET /web/v1/logistic/postal-code/validate`, `GET /web/v1/order/invoice/{id}`, `GET /web/v1/order/invoice/payable`, `GET /web/v1/order/invoice/unpaid`, `DELETE /web/v1/order/invoice/{id}`, `GET /web/v1/order/invoice/{id}/payment-drivers`, `POST /web/v1/order/invoice/{id}/payment`, `GET /web/v1/salam-pay/public-api/clients/1/drivers`.

### 10.2 Interpretation

- In Basalam's domain model, the **invoice is the checkout object** derived from the active basket after address/shipping selection ("factors" in internal UI). It carries items, amounts, shipping, discounts; statuses seen in the documented `GET /v1/invoices/unpaid` filter are `saleable`, `payable`, `unpaid`.
- A `payable` invoice is presumably one that has a pay driver selected/available; `unpaid` is the broader unpaid set; `saleable` likely a pre-payment state `[INFERENCE from enum names; exact transitions UNVERIFIED]`.
- The buyer must create the invoice through Basalam's official UI (website/app) unless Basalam grants/documents a creation API. The agent can then reliably **discover** it via `GET /v1/invoices/unpaid` (optionally `invoice_id` specific) and `GET /v1/invoices/payable`.

### 10.3 Hybrid basket→invoice procedure `[PROPOSAL]`

1. Agent requests user to add product (and variation/quantity) to basket on Basalam and proceed through address/shipping to the payment/checkout page until an invoice exists (unpaid/payable).
2. Agent polls `GET /v1/invoices/unpaid` (bounded polling with backoff, respect rate limits/429; max e.g. 2–3 min or user-triggered "بررسی مجدد" button; zero writes).
3. Agent matches the invoice to the selected product: requires product id/vendor/amount/item evidence. **Because invoice response shape is undocumented (`200 {}`), parsing must be defensive**: search nested arrays/fields (`items[].product_id`, `vendor`, `amount`), and if the shape cannot be reliably parsed, fall back to asking the user to confirm the invoice id/amount shown in Basalam checkout. `[UNVERIFIED shape — critical to verify with a real token or Basalam confirmation]`.
4. Agent displays a **final amount summary**: invoice id, items/product, subtotal, shipping, discounts/coupons, service fee (if any), total payable, wallet balance and whether sufficient. No payment action yet.

---

## 11. Invoice-to-Wallet-Payment Workflow

### 11.1 Documented endpoint contract

`POST /v1/invoices/{invoice_id}/payments`
- Auth: Gateway bearer token for the buyer (session/OAuth token) — exact scope required is not stated in spec; `customer.order.write` is described as «...ایجاد تغییراتی همچون لغو سفارش یا ثبت مشکل» and is the closest documented buyer-order write scope; whether invoice payment requires `customer.order.write` or another grant is `[UNVERIFIED]`.
- Request body `CreatePaymentRequestModel`:
  - `pay_drivers` (required): object mapping driver name → `{amount: integer ≥ 0, option_code?: string 2..50}`. Since `additionalProperties` has no named property/enum, any string key is syntactically valid, but semantically valid keys are not documented.
  - `callback` (required): string; format/usage not described (likely a callback URL or token for the payment gateway flow) `[UNVERIFIED]`.
  - `option_code?` (2..50), `national_id?` (string), `pay_for_pro_subscription?` (bool, default false).
- Response: `200` with schema `{}` — **body completely undocumented**. Could be a redirect URL, payment id, status object, or empty. No error response schema documented beyond generic 422 validation.
- Related reads: `GET /v1/invoices/unpaid`, `GET /v1/invoices/payable`; `GET|POST /v1/payments/{payment_id}/callbacks?callback=...`.

### 11.2 Candidate wallet mechanisms and their verdicts

| Candidate mechanism | Documentation | Wallet semantics | Verdict |
|---|---|---|---|
| `POST /v1/invoices/{invoice_id}/payments` with `pay_drivers: {"wallet": {"amount": N}}` | Endpoint + request model documented; **wallet key not documented** | Internal web bundle constructs `payDrivers.wallet={amount}` for WALLET/GOLD/BARGHMAN_INSTALLMENT `[OBSERVED]`; SDK docs example keys are `gateway, credit, salampay, other` | **Strongest candidate, but UNVERIFIED.** Must be confirmed by Basalam (key name, amount semantics — full invoice or partial —, immediate vs redirect, response shape, callback requirement, required scope/client type). Do not enable real payment until confirmed. |
| `POST /v1/invoices/{id}/payments` with `pay_drivers: {"credit": {...}}` | SDK example key `credit`; `OrderResponse.amount_drivers.credit`; scope `customer.wallet.write` mentions «پرداخت اعتباری» (credit payment) | Possibly wallet credit/BNPL (`credit_amount`, `bnpl_amount`, `installment_amount` fields in order) | **UNVERIFIED** whether this draws on cash wallet balance vs credit/BNPL; not proven to be "کیف پول" cash balance. |
| `POST /v1/users/{user_id}/expenses` ("Spend Credit") | Fully documented; official SDK docs; requires **Client Credentials**; requires a `reason_id` previously defined by the client and `reference_id`; supports `references{order_id, payment_method}` and rollback | Spends the user's Basalam wallet credit via a client-owned reason | **NOT a verified shopping payment.** No doc ties it to settling a shopping invoice or producing a paid order; Client Credentials implies app-level/legal arrangement with Basalam, not end-user checkout. Do not use for challenge payment; ask Basalam whether it can be used and under what agreement. |
| `POST /v1/pay/pre-transactions` with `payment_method: "wallet"` | Fully documented | Creates a checkout for the **developer's own app/plan/subscription**; requires `X-Gateway-Secret`; money goes to developer's wallet (minus fees) | **Wrong direction (receiving).** Cannot be used to pay a buyer's shopping invoice. Explicitly excluded. |
| `GET /v1/invoices/unpaid` disappearing / order appearing | Documented read endpoints | Verification only, not initiation | Cannot initiate payment. |
| Internal `POST /web/v1/order/invoice/{id}/payment` | Undocumented internal website API observed in JS bundle; authenticated browser session; camelCase body; uses `payDrivers.wallet` | Real website wallet payment path | **Not permitted as backend API**; only relevant as evidence for browser automation feasibility (§17–18, §23). |

### 11.3 Invoice-to-wallet-payment target workflow `[PROPOSAL]`

1. **Precondition gate:** invoice matched and final amount confirmed; `ENABLE_REAL_PAYMENT=true`; `MAX_PAYMENT_AMOUNT` > 0; user budget check passed; `BASALAM_PAY_DRIVER` set to a **verified** wallet driver (currently blocked; default empty); `BASALAM_PAYMENT_CALLBACK` set.
2. **Freshness check:** re-read invoice via `GET /v1/invoices/unpaid?invoice_id=...` (and/or payable) immediately before confirmation; compute final amount; ensure it equals what the user confirmed (otherwise require reconfirmation — existing `PaymentService` REJECTED_NEEDS_RECONFIRMATION behavior).
3. **Balance pre-check:** `POST /v1/users/{user_id}/balance` with balance filters; if balance < final amount, stop before any payment call and tell the user to top up (manual top-up in Basalam; no auto-charge). Note: balance filter selection must correspond to what wallet driver debits (verification needed with Basalam which filter represents spendable wallet cash).
4. **Confirmation:** explicit user action bound to `sessionId + invoiceId + amount` with 15-min TTL (existing design). UI clearly shows this is a real wallet payment attempt that cannot be auto-retried.
5. **Attempt log first:** write attempt record (idempotency key, invoice id, amount, driver, timestamp) before HTTP call.
6. **Single call:** `POST /v1/invoices/{invoice_id}/payments` with documented snake_case body once. Do not auto-retry on timeout or ambiguous response; mark `UNKNOWN` and verify read-only.
7. **Interpret response defensively:** since 200 body is undocumented, never conclude paid from 200 alone. If body contains a redirect URL to an external bank/gateway, this driver is not immediate wallet settlement and the agent must stop and hand off (and probably not use that driver for wallet). If body contains payment record/id, store it for read-only verification.
8. **Verify finalization read-only:**
   - Re-read `GET /v1/invoices/unpaid?invoice_id=...` and `GET /v1/invoices/payable`: invoice should no longer be unpaid/payable (careful: removal from lists alone is not proof; invoices can expire/cancel).
   - Query `GET /v1/customer-orders?ids=...` / `product_ids=...` / `paid_at[gte]=<attempt time>` and `GET /v1/customer-orders/{order_id}`; a **new order with non-null `paid_at`, matching amount, matching product/vendor/items** is required. Optionally cross-check `GET /v1/users/{user_id}/transactions` or `amount_drivers` for the debit (if the order detail shows `credit`/other driver, reconcile with expected wallet debit).
   - Only then mark SUCCEEDED and show order id/hash_id, items, paid_at, total.
9. **If verification is ambiguous:** stay `UNKNOWN`/`PROCESSING`, surface exact status to user, instruct to check Basalam «سفارش‌ها»/wallet; **never** issue a second payment automatically.

---

## 12. Wallet Payment Driver Investigation

### 12.1 The word "wallet" appears in at least four distinct Basalam contexts — do not conflate

| # | Context | Where verified | What "wallet" means there | Can it pay a shopping invoice with buyer wallet? |
|---|---|---|---|---|
| 1 | **Appstore payment gateway** (`/v1/pay/*`) | Developer docs `/docs/payment/*`; Gateway spec (`appstore_*` schemas) `[VERIFIED]` | `pay_methods` driver `wallet` titled «کیف پول باسلام»; buyer pays (wallet immediate / balance / online) for the **developer's app/plan** via `apps.basalam.com/pay/<hash_id>`; merchant funds settle to developer wallet | **No.** Creates merchant pre-transaction requiring `X-Gateway-Secret`; it is receiving-side for the developer's own products. |
| 2 | **Shopping invoice payment API** (`POST /v1/invoices/{id}/payments`) | Gateway spec + SDK schema `[VERIFIED request model]`; SDK docs example keys `gateway, credit, salampay, other` `[VERIFIED]`; driver map unconstrained | Undocumented driver keys. Internal website sends `payDrivers.wallet` for WALLET/GOLD/BARGHMAN_INSTALLMENT to internal endpoint `[OBSERVED]` | **Candidate "wallet" driver, UNVERIFIED** on documented endpoint. Requires Basalam confirmation. |
| 3 | **Order amount drivers** in customer order response | Gateway spec `OrderAmountFetcherResponse{gateway, credit, salampay, other, total, other_drivers_detail}` `[VERIFIED]`; `paid_at`, `credit_amount`, `has_credit`, `bnpl_amount`, `installment_amount` | Post-hoc payment composition of a finalized order | Not a request driver; verification evidence only. Note there is no `wallet` key in `amount_drivers` schema — wallet/cash/credit debits may be aggregated under `credit`/`gateway`/`other` `[INFERENCE]`. |
| 4 | **Wallet service** (`/v1/users/{user_id}/balance|transactions|expenses`) | Gateway spec + official SDK docs `[VERIFIED]`; requires Client Credentials per SDK docs | User's Basalam wallet credit; balance read (`cash`, `settleable`, `vendor`, `customer`, `gold`, `salam_tamin` filters); spend credit with client-defined `reason_id` | **Balance/transactions: read-only support, VERIFIED. Spend: NOT verified for shopping invoice settlement.** |
| 5 | Internal website payment driver UI | Public JS bundle `[OBSERVED]` | Payment types/constants: `WALLET`, `VENDOR_BALANCE`, `GATEWAY`, `SALAMPAY`, `OTHER`, `GOLD`, `BARGHMAN_INSTALLMENT`, `AZKI/TARA/DIGIPAY/TOROBPAY/KALABARG`; payload builder: SALAMPAY→`payLines`, OTHER→`onlinePayment`, some→`payDrivers[id]`, VENDOR_BALANCE→`vendor_balance` + onlinePayment remainder, WALLET/GOLD/BARGHMAN_INSTALLMENT→`payDrivers.wallet={amount}` | Shows real website does wallet payments with `payDrivers.wallet` key on internal API; not a supported external contract. |

### 12.2 Driver key hypotheses for `POST /v1/invoices/{id}/payments`

| Payload `pay_drivers` key | Confidence | Basis | Needed validation |
|---|---|---|---|
| `wallet` | Medium `[INFERENCE]` | Internal website sends `payDrivers.wallet`; Appstore driver `wallet` = «کیف پول باسلام»; natural mapping to wallet cash | Confirm key accepted by gateway endpoint for a buyer with wallet balance; confirm amount = invoice total; confirm no redirect; confirm response; confirm scope/client permissions |
| `credit` | Low/medium | Official SDK docs example key; `amount_drivers.credit`; `customer.wallet.write` description mentions «پرداخت اعتباری» | Confirm whether credit = wallet cash, BNPL, or refund credit; confirm semantics |
| `gateway` | Low | SDK docs example; `amount_drivers.gateway`; likely online/third-party gateway | Not wallet |
| `salampay` | Low | SDK docs example; internal website `payLines` | Not wallet |
| `other` | Low | SDK docs example; `other_drivers_detail` | Ambiguous/catch-all |
| `gold` | Low `[INFERENCE]` | Internal website maps GOLD to `payDrivers.wallet` | Not plain wallet |
| `vendor_balance` | Low | Internal website maps VENDOR_BALANCE; Appstore `balance` = «تراز غرفه» | Vendor funds, not customer wallet |

`option_code` may be needed per driver (e.g., wallet option selection or BNPL plan); unknown whether optional for wallet. `pay_for_pro_subscription` and `national_id` suggest this single endpoint serves multiple order/invoice payment types (including pro subscription purchases), reinforcing that driver semantics are server-specific and undocumented.

### 12.3 Wallet balance semantics caveat

`POST /v1/users/{user_id}/balance` requires a `filters` array; each `BalanceFilter` has `cash`, `settleable`, `vendor` (default true), `customer` (default true), `gold` (default true), `salam_tamin` (default true), and response is `array<integer>`. The spec does not document element ordering or which element corresponds to which filter `[UNVERIFIED]`. Existing `HttpBasalamApi` picks the first numeric value from the response. For the hybrid flow, the agent should display balance as informational, and treat "sufficient balance" checks cautiously until Basalam confirms the filter↔element mapping and which component the shopping wallet driver debits.

---

## 13. Payment Verification and Order Finalization

### 13.1 Definitions (strict, per challenge rules)

- **Invoice:** a payable/unpaid billing object with an `invoice_id`; statuses in documented filter: `saleable`, `payable`, `unpaid`. An invoice is **not** proof of a finalized purchase.
- **Payment attempt:** one call to `POST /v1/invoices/{invoice_id}/payments`. HTTP 200 is **not** proof of successful wallet payment: the 200 body schema is `{}` and the spec documents no payment status. Even the Appstore gateway docs treat some completed payments as `unverified` until explicitly verified, proving that Basalam itself distinguishes "money moved" from "verified success".
- **Finalized (paid) order:** a customer order returned by `GET /v1/customer-orders` / `GET /v1/customer-orders/{order_id}` with a non-empty `paid_at`, matching `amount` (and `amount_drivers.total`), matching items/product/vendor/recipient, and parcels in a valid post-payment state. This is the **only** acceptable finalization evidence from official API.

### 13.2 Documented verification surface

| Evidence source | Endpoint | What it proves | Limits |
|---|---|---|---|
| Invoice lists | `GET /v1/invoices/unpaid?invoice_id=...`; `GET /v1/invoices/payable` | Whether invoice still appears in unpaid/payable lists | Disappearance is not sufficient (cancel/expire possible); body shape undocumented `[UNVERIFIED]` |
| Customer orders list | `GET /v1/customer-orders?product_ids=...&paid_at[gte]=...&sort=paid_at:desc` | New order exists for customer with `paid_at`, `amount`, etc. (summary shape resolved via `OrderSummaryResponse` `$ref`) | Cursor pagination; matches must be strict (product+vendor+amount+time) |
| Customer order detail | `GET /v1/customer-orders/{order_id}` | Full `OrderResponse`: `id`, `hash_id`, `amount_drivers{gateway, credit, salampay, other, total, other_drivers_detail}`, `amount`, `paid_at`, `created_at`, `customer`, `parcels[]` with `items[]`, `status`, `vendor`, shipping cost/method | No order lookup by invoice_id documented; correlation via product/vendor/amount/time or `hash_id` if returned by payment call |
| Customer order items | `GET /v1/customer-orders/items?order_ids=...&product_ids=...`; `/items/{item_id}` | Line items (product id, title, quantity, price) | Need exact item schema verification from live response |
| Parcel hints | `GET /v1/customer-orders/{order_id}/parcel-hints` | Human-readable order progress signals | Supplementary |
| Wallet transactions | `GET /v1/users/{user_id}/transactions` | Wallet history entries with `amount`, `description`, `reason`, `references[]` | Shape documented, but linkage to invoice/shopping order via references unverified `[UNVERIFIED]`; use as corroboration only, never as sole finalization proof |
| Payment callbacks | `GET|POST /v1/payments/{payment_id}/callbacks?callback=...` | Possibly triggers callback registered with payment | Semantics undocumented `[UNVERIFIED]`; not to be used as a verification channel without Basalam guidance |

### 13.3 Verification algorithm `[PROPOSAL]` (strict, idempotent, read-only)

1. Record `attemptStartedAt` (server clock, UTC) and the confirmed invoice snapshot (`invoiceId`, amount, productId, vendorId, item summary).
2. After the single payment call (if the documented path is enabled) **or** after the user says "پرداخت کردم" in manual mode:
   - Poll `GET /v1/invoices/unpaid?invoice_id=<id>` and `GET /v1/invoices/payable` — if the invoice still appears, report "payment not confirmed yet"; do not initiate again.
   - Poll `GET /v1/customer-orders?product_ids=<productId>&sort=paid_at:desc&per_page=10` (and/or `paid_at[gte] = attemptStartedAt − clockSkew`). Find candidate orders; fetch `GET /v1/customer-orders/{order_id}` for each candidate.
3. Finalization predicate (all required):
   - order `paid_at` non-empty and ≥ `attemptStartedAt − skew`;
   - order `amount` equals confirmed amount (or matches invoice final total within documented currency units — Rial vs Toman must be verified; product prices like 15,417,000 in `__NEXT_DATA__` appear to be Rial);
   - order parcels contain an item with matching `product_id` (and vendor id), quantity;
   - customer id matches authenticated user;
   - order did not exist in baseline snapshot taken before checkout started (prevents matching a pre-existing order).
4. Outcome states: `VERIFIED_PAID` (predicate true → show order id/hash_id, paid_at, amount, parcels/status, «خرید با موفقیت نهایی شد»); `PAYMENT_NOT_CONFIRMED` (invoice still unpaid or no matching order after bounded wait); `NEEDS_RECONCILIATION` (invoice disappeared but no order found); `UNKNOWN` (API errors/timeouts). Only `VERIFIED_PAID` may display success.
5. Optional corroboration: wallet transaction history entry after `attemptStartedAt` with amount equal to invoice total; display as "کسر از کیف پول" only if an entry is found. Never require it as the sole proof.

### 13.4 Toman/Rial and amount unit risk

`[OBSERVED]` Public product `__NEXT_DATA__` `price: 15417000`, `primaryPrice: 17130000` for an item whose displayed price in Rial/Toman conventions must be checked. Appstore spec states `amount` is in Rial. Gateway order/invoice `amount` fields are plain integers with no unit description. `[UNVERIFIED]` Whether invoice/order amounts are Rial or Toman. The confirmation UI must label units explicitly and compare against the invoice/checkout display; the implementation must not convert units speculatively.

---

## 14. Complete API Automation Feasibility

### 14.1 End-to-end feasibility matrix (full automation via official API only)

| Stage | Required operation | Official API available? | Feasibility | Blocker |
|---|---|---|---|---|
| 1. User authentication | OAuth SSO + token exchange/refresh | **Yes** (`/accounts/sso`, `POST https://auth.basalam.com/oauth/token`) | Feasible | Need client credentials + registered redirect URI approved by Basalam |
| 2. Product search/selection | `POST /v1/products/search`, `GET /v2/products`, `GET /v1/products/{id}` | **Yes** | Feasible | Already implemented in project |
| 3. Product/variation validation | Product detail incl. `variants`, `inventory`, `can_add_to_cart`, `is_saleable` | **Yes** | Feasible | Variation choice UX |
| 4. Add to basket | Basket mutation | **No** | **Blocked** | No documented endpoint; internal `/web/v1/order/basket/*` only |
| 5. Update quantity/remove | Basket mutation | **No** | **Blocked** | Same |
| 6. Address selection | Buyer basket/checkout address API | **No** (bank-accounts endpoints are payout accounts, unrelated) | **Blocked** | No documented buyer address endpoints for checkout |
| 7. Shipping rate selection | Basket shipping rates | **No** (Shipping tag is vendor shipping-profile configuration) | **Blocked** | No documented buyer shipping selection |
| 8. Coupon application | Basket coupon | **No** | **Blocked** | Only internal `/web/v1/order/basket/coupon` |
| 9. Create invoice/factor | Invoice creation | **No** | **Blocked** | No documented endpoint |
| 10. Read invoice | `GET /v1/invoices/unpaid|payable` | **Yes** (shape undocumented) | Feasible with defensive parsing | Response shape `{}` |
| 11. List payment drivers | Invoice payment drivers | **No** | **Blocked** | Only internal `/web/v1/order/invoice/{id}/payment-drivers` |
| 12. Wallet balance pre-check | `POST /v1/users/{user_id}/balance` | **Yes** | Feasible | Filter↔element mapping unverified |
| 13. Pay invoice with wallet | `POST /v1/invoices/{id}/payments` with wallet driver | **Endpoint yes; wallet driver UNVERIFIED** | **Unverified / Blocked for real money** | Driver key, amount semantics, callback, response shape, scope unknown |
| 14. Handle payment result/callback | Documented response/status/callback contract | **No** | **Blocked** | 200 `{}`; callback query semantics undocumented |
| 15. Verify finalization | `GET /v1/customer-orders*`, `GET /v1/users/{id}/transactions` | **Yes** (`customer.order.read`) | Feasible | Order↔invoice correlation heuristic; Rial/Toman verification |
| 16. Idempotency/retry safety | Idempotency key or payment status lookup | **No documented invoice-payment idempotency/status** | **Blocked** | Must never auto-retry |

### 14.2 Verdict

- **Full Option 1 (Full API Automation): NOT FEASIBLE today** `[VERIFIED]`. Stages 4–9 (basket/checkout creation) and 11/13/14/16 (invoice payment driver contract) are missing or unverified.
- **API-supported subset:** authentication, discovery, validation, basket/invoice/order reads, wallet reads, finalization verification. This subset is substantial and should be implemented regardless.
- **Exact missing capabilities to request from Basalam** (see §31): (a) public buyer API for basket mutation and checkout/invoice creation (or explicit permission to use a partner API), (b) documented driver keys + semantics for `POST /v1/invoices/{id}/payments` including wallet, (c) response schema + payment status/query endpoint + idempotency semantics, (d) callback contract, (e) required scopes and eligibility for third-party OAuth clients (personal vs legal/client-credentials), (f) confirmation whether `POST /v1/users/{id}/expenses` is ever appropriate for shopping invoice settlement.

### 14.3 Could internal website endpoints close the gap?

Technically the internal `/web/v1/order/*` calls are what the Basalam website itself uses with a user session/cookie, and they include complete add-to-basket, shipping rates, coupon, factors, payment drivers, and invoice payment. Using them from the agent backend would constitute reverse-engineering undocumented private APIs, depending on browser session cookies or token extraction, with high risk of breakage, account security concerns, and likely Terms-of-Service violation. **Conclusion: not an acceptable production integration path without explicit Basalam authorization/documentation.** `[INFERENCE based on absence from official docs/SDK/ToS caution]`

---

## 15. Hybrid Architecture Investigation

### 15.1 Approaches A–D

| Approach | Automation Level | User Interaction Required | Wallet Payment Support | Reliability | Security Risks | Technical Complexity | Recommendation |
|---|---|---|---|---|---|---|---|
| **A. Full API Automation** (official Gateway endpoints only) | Highest: agent attempts every stage | None in ideal case | No verified mechanism (`POST /v1/invoices/{id}/payments` exists; wallet driver unverified) | Low today: blocked at basket/invoice creation; unverifiable payment result | Medium: real financial writes need guards; OAuth token handling | Medium code, high integration risk | **Not viable now** — only after Basalam publishes creation APIs + verified wallet driver/response contract |
| **B. API + Hybrid User Interaction** (official API for discovery/validation/reads/verification + user performs Basalam-hosted basket/checkout/wallet payment in official UI; agent guides, detects invoice, computes final amount, requires explicit confirmation, verifies order) | High for agent-controlled stages; medium overall | Minimal and structured: user adds product to basket (if not already), completes address/shipping in Basalam checkout, confirms final amount in agent, pays with wallet in Basalam UI | **Yes, through user's own Basalam wallet in Basalam's official UI**; agent verifies via official API; also ready to use documented wallet driver once confirmed | **High** for completing a real purchase and for honest verification; depends on invoice response parsing and polling | Low–medium: no internal APIs, no credential handling beyond OAuth, explicit confirmation, read-only verification, no auto-retry; main residual risk is invoice mismatch → mitigated by explicit final-amount confirmation | Medium: WebServer endpoints, OAuth SSO, session state machine, invoice matching, polling, UI screens; **no new frameworks/DBs required** | **Recommended (Option 2)** |
| **C. Browser Automation** (Playwright/Selenium/embedded browser driving basalam.com UI end-to-end with user's logged-in session; optionally scraping) | Highest in theory (can click add-to-cart, shipping, wallet pay) | User login/OTP/CAPTCHA and final confirmation still typically needed | Technically possible by clicking wallet payment in real UI | **Low–medium**: DOM/selector fragility, React SPA, A/B experiments, OTP/CAPTCHA interruptions, session expiry, anti-bot/ToS risk, harder headless in server | **High**: storing/using user sessions, automated financial actions, potential ToS/anti-bot violations, credential exposure, hard to audit | High: browser runtime, selectors, waits, failure recovery, CI issues | **Not recommended as primary.** At most a user-supervised local fallback/assist; never bypass auth/CAPTCHA; never unattended payment |
| **D. Not Currently Feasible** (for fully automated wallet checkout by the agent) | — | — | Fully automated wallet payment not possible | — | — | — | **Accurate for the strict "all stages + wallet payment by agent" reading until Basalam clarifies missing pieces.** Combine as "B now + D for full automation" |

### 15.2 Recommendation rationale

- The challenge's most defensible interpretation under current contracts is **Option 2 + Option 4 conditional**: implement the hybrid flow that genuinely completes a purchase with the user's Basalam wallet, and explicitly document the automation boundary rather than faking it.
- Existing project assets align naturally with hybrid: `ManualCheckoutGateway`, `PaymentService` guards, `AllowList`, `ShoppingAgent` state machine, React frontend.
- Hybrid avoids all undocumented internal endpoints and all browser-session credential risks, while preserving a clean upgrade path: when Basalam confirms `pay_drivers.wallet` on the documented invoice payment endpoint and adds creation APIs (or authorizes partner use), the same state machine can switch stages from user-assisted to automated with a config flag.

### 15.3 Hybrid boundaries (what agent does vs what user does)

| Stage | Agent (API) | User (official Basalam UI) | Explicitly excluded |
|---|---|---|---|
| Discover/select product | Search, score, validate product detail/variants/inventory/price | Choose among recommendations if multiple | — |
| Add to basket | Deep-link `https://basalam.com/<vendorIdentifier>/product/<productId>`; optionally poll `GET /v1/baskets` to confirm presence (defensive) | Click add-to-basket, choose variation/quantity in Basalam UI | Internal basket APIs, DOM automation as primary |
| Address/shipping/coupon | None (no API) | Complete address/shipping/coupon in Basalam checkout | Internal basket APIs |
| Create invoice | None (no API) | Proceed to checkout/payment page so Basalam creates invoice | Internal `/factors` APIs |
| Detect invoice | Poll `GET /v1/invoices/unpaid` (+ payable), match product/vendor/amount, handle timeout/cancel | Confirm invoice shown in Basalam + click «بررسی سفارش» if agent polling times out | Blindly picking any invoice without matching |
| Final summary & balance | Show invoice id, item(s), sub-total/shipping/discount/total, wallet balance, sufficiency; label units | Review; if wrong product/amount, cancel/restart | Auto-paying without final confirmation |
| Wallet payment | **Blocked for agent automation today.** If Basalam confirms documented driver: guarded `POST /v1/invoices/{id}/payments` via `PaymentService`. Otherwise hand off: user clicks wallet payment in Basalam UI for the confirmed invoice/amount | Pay with «کیف پول باسلام» in official Basalam UI; return to agent | External gateway, simulated wallet, `/expenses` as shopping payment, internal `/web/v1/.../payment`, `/v1/pay/*` |
| Verify/finalize | Read-only verify via `GET /v1/invoices/unpaid|payable` + `GET /v1/customer-orders` detail (`paid_at`, amount, items, vendor); optional wallet transaction corroboration; show final order | — | Accepting HTTP 200 or UI text as proof; auto-retry payment |

---

## 16. API + User Interaction Workflow

### 16.1 Exact user experience (Persian-first UI copy)

1. **Recommendation card** (`ProductCard`): product title, price (label unit), vendor, discount, inventory/availability. Button: **«خرید این محصول»** (existing). Clicking sends `POST /api/purchase/start` `{sessionId, productId}` instead of the placeholder `purchaseProduct()`.
2. **Product validation & auth check** (automatic, seconds):
   - If no valid OAuth session: show **«ورود به باسلام»** button → opens `https://basalam.com/accounts/sso?client_id=...&scope=...&redirect_uri=...&state=...` in browser/system tab; callback exchanges code at `POST https://auth.basalam.com/oauth/token`; token stored server-side per user session (encrypted/OS keychain or config for demo; never in frontend localStorage).
   - Re-fetch `GET /v1/products/{productId}`: verify `is_saleable`, `is_available`, `inventory > 0`, `can_add_to_cart`; if `has_selectable_variation`/variants exist, show variant picker from API data and ask user to select matching variant in Basalam UI (since agent cannot add to basket). If unavailable → clear message, stop.
3. **Guided add-to-basket / checkout hand-off**:
   - Agent displays instruction card: **«این محصول را در باسلام به سبد خرید اضافه کنید و تا مرحله پرداخت (ایجاد فاکتور) پیش بروید.»** with deep link button **«باز کردن محصول در باسلام»** (`https://basalam.com/<vendorIdentifier>/product/<productId>`).
   - Also a secondary button **«بررسی مجدد»**.
   - Agent polls read-only `GET /v1/baskets` (optional, to show basket detected) and `GET /v1/invoices/unpaid` every ~5–8 s with backoff (respect 429 `Retry-After`), up to a configurable timeout (e.g., 3 min), then waits for manual «بررسی مجدد». Buttons: **«بررسی سفارش»** / **«لغو خرید»**.
   - If the product is already in the active basket and the user prefers, the agent may offer deep link to `https://basalam.com/cart` to continue to checkout (public route verified to exist as CSR shell; exact authenticated behavior unverified).
4. **Invoice detected & matched**:
   - Agent fetches unpaid/payable invoices, selects candidate matching product/vendor (defensive parsing; if ambiguous, list candidates with amounts and let user choose the invoice — never auto-pay ambiguous candidates).
   - Agent fetches `POST /v1/users/{me}/balance` and `GET /v1/products/{productId}` price for sanity.
   - Display **«خلاصه نهایی پرداخت»** confirmation panel:
     - محصول: title × quantity — price
     - شماره فاکتور: invoice id
     - جمع اقلام / هزینه ارسال / تخفیف / کارمزد (only fields actually present; label unknown values «در صفحه پرداخت باسلام») 
     - **مبلغ نهایی قابل پرداخت: N ریال/تومان** (unit label must be explicit and verified)
     - موجودی کیف پول باسلام: balance (informational; note about spendable subset if unverified)
     - Statement: «پرداخت فقط از کیف پول خودتان در باسلام انجام می‌شود. این عملیات قابل بازگشت خودکار نیست.»
   - Checkbox/button requiring explicit user action: **«مبلغ و فاکتور را تأیید می‌کنم و پرداخت را انجام می‌دهم»** (no pre-checked consent; no auto-proceed).
5. **Payment step (current reality — hand-off to official wallet payment):**
   - Card: **«پرداخت با کیف پول در باسلام»** with button **«رفتن به صفحه پرداخت باسلام»** opening the official checkout/payment route (`https://basalam.com/cart/payment` public route observed as CSR shell; actual route to the detected invoice/payment page is `[UNVERIFIED]` because authenticated request may redirect; user can also use Basalam app/website and select the invoice).
   - Clear numbered instruction: «در صفحه پرداخت باسلام، روش «کیف پول باسلام» را انتخاب کنید و مبلغ N را پرداخت کنید. سپس به اینجا برگردید و دکمه «پرداخت کردم — بررسی نهایی» را بزنید.»
   - Buttons: **«پرداخت کردم — بررسی نهایی»**, **«لغو»**.
   - If Basalam later confirms documented wallet driver on `POST /v1/invoices/{id}/payments`: this same confirmation button becomes the guarded real-payment action (single attempt, attempt-logged, no auto-retry), and button label switches to «پرداخت با کیف پول (N)» only when `ENABLE_REAL_PAYMENT=true` and driver verified/configured.
6. **Verification screen:**
   - Loading: «در حال بررسی نهایی سفارش در باسلام…»
   - Success only if §13.3 predicate passes: **«خرید نهایی شد ✅»** showing order id/hash_id, paid_at, amount, items, parcel/status summary from `GET /v1/customer-orders/{order_id}`; note «پرداخت از کیف پول باسلام انجام شد» only if evidence supports it (order `amount_drivers`/wallet transaction corroboration); otherwise say «سفارش پرداخت‌شده ثبت شد» with breakdown as returned.
   - Failure states:
     - `PAYMENT_NOT_CONFIRMED`: «پرداخت هنوز تأیید نشده است. اگر مبلغ از کیف پول شما کسر شده، لطفاً چند لحظه صبر کنید و دوباره بررسی کنید. دوباره پرداخت نکنید.» + «بررسی مجدد» (read-only).
     - `NEEDS_RECONCILIATION`: «فاکتور از لیست پرداخت‌نشده‌ها حذف شد ولی سفارش پرداخت‌شده پیدا نشد. لطفاً وضعیت را در سفارش‌های باسلام بررسی کنید و با پشتیبانی تماس بگیرید.» No new payment call.
     - `UNKNOWN`: API error/timeout; retain session and show error; no retry of payment call; only read-only verify.
7. **Cancel:** any step before payment aborts session; after payment call, cancellation is never allowed to issue another payment—only verification/reconciliation guidance.

### 16.2 What changes for the user compared to a hypothetical full automation

- User performs: (1) login consent (OAuth), (2) add product to basket & proceed to checkout in Basalam (a few clicks), (3) explicit final-amount confirmation in agent, (4) click wallet payment in Basalam, (5) click «بررسی نهایی» in agent.
- Agent performs and verifies: product choice/validation, session/auth, basket/invoice detection, invoice-to-product matching, amount/balance summary, confirmation binding, verification, final order display.
- No fake success, no hidden automation, no credentials/cookies shared with the agent.

---

## 17. Embedded Browser and Browser Automation Investigation

### 17.1 What was observed publicly (read-only, unauthenticated)

- `https://basalam.com/` returns a Next.js application (200, ~258 KB) using asset prefix `/charsou-assets/unified/_next/static/chunks/`; Next build id `A39Wt261_DMcC9P2edubr`; Sentry release 4.24.1 `[OBSERVED]`.
- Product page: `GET https://basalam.com/p/24643535` → 301 to `https://basalam.com/parsaline/product/24643535` → 200 (~267 KB) with title and `__NEXT_DATA__` (page `/[vendorIdentifier]/product/[productId]`, `asPath` `/parsaline/product/24643535`). `__NEXT_DATA__.props.pageProps` includes `product`, `userId`, `authMode`, `deviceId`, `isWebview`, `hostname`, `baseOrigin`, `dehydratedState`, `gbFeatures`, and React Query keys `["pdp", productId, vendorIdentifier]`, `["reels","product-reels",productId]`, `["base-categories"]` `[OBSERVED]`.
- Public routes probed unauthenticated: `/cart` → 200 CSR fallback shell (~14 KB, title «باسلام؛ بازار بی‌مرز», page `/csr-fallback`); `/cart/payment` → 200 same CSR shell; `/cart/shipping` → 200 same CSR shell; `/cart/address` → 301 to `/cart/address` then shell; `/account` → 200 CSR shell; `/wallet` → 200 but coincidentally matched a vendor/store page «غرفه کیف پول مردانه و زنانه» (not a wallet route); `/orders` → 404; `/account/wallet` → 404; `/checkout` → 404; `/search?q=...` → 301 to `/s?q=...` → 200 CSR shell `[OBSERVED]`. Authenticated routes are client-rendered and gated; no auth bypass attempted.
- JS bundles (50 chunks from public static paths) reveal client configuration chunk `70722...` with hosts: `graphqlUrl https://api.basalam.com/user`, `gatewayUrl https://services.basalam.com`, `paymentUrl https://payment.basalam.com/payment`, `currentUserUrl https://api.basalam.com/api/user/getCurrentUser`; and internal order wrapper chunk `86432-ddbdeb88e7052c5e.js` with `/web/v1/order/*` endpoints; payment payload builder chunk `68802-7cd70a7979567f58.js` with `payDrivers.wallet`; route strings `/cart`, `/cart/address/`, `/cart/payment`, `/cart/payment/result`, `/cart/shipping`, `/cart/payment/result/app`, `/orders`, `/payment/result`, `/payment-drivers`, `/basket/inactive-items`; constants `WALLET:"wallet", VENDOR_BALANCE:"vendor_balance", GATEWAY:"gateway"` `[OBSERVED]`.

### 17.2 Embedded browser options

| Option | Description | Advantages | Disadvantages / Risks |
|---|---|---|---|
| **In-app WebView / iframe to Basalam** | Open official Basalam pages inside agent UI for user to log in/add-to-basket/pay | User visibly sees official page; credentials never touch agent; no automation | Basalam may block iframing (`X-Frame-Options`/CSP not tested); third-party cookie/auth behavior; UX context switch; cannot observe completion except via API polling (which is fine) |
| **System browser hand-off / deep link** | Open official product/cart/checkout URLs in user's default browser | Simplest, safest, familiar; session already logged in | User must switch tabs; agent relies on API polling + «بررسی» button |
| **Playwright with persistent user profile (user-supervised)** | Agent launches Chromium using user's own logged-in profile or headed context; user logs in manually; agent clicks through product/cart/checkout, but wallet payment requires explicit user confirmation and ideally user clicks pay | Could cover add-to-basket/checkout stages where API is absent; `__NEXT_DATA__` parsing possible via `page.evaluate` | High maintenance (selector/DOM changes, SPA hydration waits, variations, A/B), OTP/CAPTCHA interruptions cannot be bypassed (must pause for user), anti-bot detection possible, ToS risk, profile/session security risk, flaky CI, financial actions automation risk |
| **Playwright/Selenium server-side headless with stored session** | Unattended bot using saved cookies/storage state | No user clicks per order | **Strongly discouraged:** sensitive session storage on server, violates least-privilege/security expectations, likely ToS/anti-bot violations, session expiry/2FA, brittle, and still must not bypass CAPTCHA or perform unattended payments |
| **Custom demo/mock browser UI** | Simulated Basalam checkout inside agent | None for real challenge | **Forbidden:** simulated/local wallet or fake purchase cannot satisfy challenge |

### 17.3 Authentication and anti-bot boundaries

- Login must happen only in official Basalam UI (OAuth SSO for API; or user typing credentials in official page/WebView). Agent must never collect Basalam passwords, OTPs, or session cookies for backend storage/replay.
- If a browser automation run encounters CAPTCHA/OTP/anti-bot challenge: pause and ask the user to complete it in the visible browser; never solve/bypass it programmatically.
- Respect rate limits; do not run headless scraping loops against authenticated pages.

---

## 18. Browser-Based Checkout Feasibility

### 18.1 Stage-by-stage browser feasibility

| Stage | Public page/route observed | Feasibility with user-supervised browser | Key risks/notes |
|---|---|---|---|
| Open product page & read details | `https://basalam.com/<vendorIdentifier>/product/<productId>` (server-rendered, `__NEXT_DATA__`) | **High** | Product page verified; `canAddToCart`, `hasSelectableVariation`, `variants` drive UI steps; variation selection UI not inspected interactively `[UNVERIFIED]` |
| Add to cart | Product page add button (not clicked in research) | **Medium–High** with robust selectors/text (`افزودن به سبد خرید`) | Unknown labels/selectors, out-of-stock disables; must confirm via `GET /v1/baskets` or cart page; user login required |
| View/edit cart | `/cart` (CSR shell public) | **Medium** | Cart UI client-rendered, needs auth; quantity/variation mutations via internal endpoints loaded in page context; selectors fragile |
| Address/shipping | `/cart/address/`, `/cart/shipping` routes referenced in bundle | **Medium–Low** | Address book selection, postal code validation, shipping method selection; new address entry complex; sensitive personal data; many dynamic states |
| Coupon/notes | Cart endpoints in bundle | Low–Medium | Optional, not required for core purchase |
| Create invoice | Proceed to payment/checkout UI (routes `/cart/payment`) | **Medium** | Depends on address/shipping completion; invoice id extraction only via API read (`GET /v1/invoices/unpaid`) |
| Wallet payment | Basalam payment page driver list (`WALLET` = wallet) | **Medium feasibility, HIGH RISK** | Payment must be explicitly confirmed by user; agent clicking pay button is a real financial action; wallet insufficiency/BNPL/OTP/3DS-like flows unknown; CAPTCHA/anti-bot possible; no official support |
| Verify final order | API `GET /v1/customer-orders` | **High** | Should always verify via API, not DOM |

### 18.2 Verdict on browser-based checkout

- **Technically feasible in a user-supervised, headed browser** using the user's own logged-in session, because the public website implements the full checkout with the user's wallet (`payDrivers.wallet`) and all required pages exist. This is the only way (without Basalam authorization) to let an agent "click through" stages 4–9 and wallet payment inside the real UI.
- **Not recommended as the production path** because:
  1. It relies on undocumented DOM and internal `/web/v1/*` behavior that can change without notice.
  2. It handles the user's authenticated session and real payment UI automation, increasing security and ToS exposure.
  3. Auth/OTP/CAPTCHA/anti-bot interruptions make unattended operation unreliable, and bypassing them is prohibited.
  4. It is harder to test deterministically and to guarantee "no double payment".
- **Possible limited use** `[PROPOSAL]`: an optional, disabled-by-default "assisted browser hand-off" that simply opens the product page in the user's normal browser (not automation). Real browser automation should not be built unless the challenge explicitly demonstrates that user hand-off is insufficient and Basalam has no objection.
- **Comparison summary:** browser automation has higher theoretical automation level than hybrid Option 2, but lower reliability and much higher security/ToS/complexity risk; hybrid achieves the challenge's real outcome (paid/finalized order via user's wallet) with verified API finalization.

---

## 19. Hybrid Workflow State Machine

`[PROPOSAL]` — extends existing `AgentState`/`ShoppingAgent` states; all API calls read-only except the single conditional guarded invoice-payment transition (disabled until wallet driver is verified and `ENABLE_REAL_PAYMENT=true`).

```mermaid
stateDiagram-v2
    [*] --> IDLE
    IDLE --> PRODUCT_VALIDATION: user clicks "خرید این محصول"
    PRODUCT_VALIDATION --> AUTH_REQUIRED: no valid OAuth session
    PRODUCT_VALIDATION --> VARIANT_SELECTION: product has selectable variations
    PRODUCT_VALIDATION --> AWAITING_USER_BASKET: product available and no variation issue
    PRODUCT_VALIDATION --> PURCHASE_BLOCKED: unavailable / not saleable / out of stock / API error
    AUTH_REQUIRED --> PRODUCT_VALIDATION: OAuth SSO callback + token exchange succeeded
    AUTH_REQUIRED --> CANCELLED: user cancels
    VARIANT_SELECTION --> AWAITING_USER_BASKET: user confirms variant (to select in Basalam UI)
    VARIANT_SELECTION --> CANCELLED: user cancels

    AWAITING_USER_BASKET --> INVOICE_POLLING: user instructed (deep link opened)
    AWAITING_USER_BASKET --> CANCELLED: user cancels
    INVOICE_POLLING --> INVOICE_POLLING: GET /v1/baskets or /invoices/unpaid (read-only, backoff)
    INVOICE_POLLING --> INVOICE_MATCHING: unpaid/payable invoice(s) found
    INVOICE_POLLING --> INVOICE_POLLING: timeout -> wait for "بررسی سفارش" or cancel
    INVOICE_POLLING --> CANCELLED: user cancels

    INVOICE_MATCHING --> AMOUNT_REVIEW: unique match (product, vendor, amount)
    INVOICE_MATCHING --> INVOICE_DISAMBIGUATION: multiple/ambiguous candidates
    INVOICE_MATCHING --> AWAITING_USER_BASKET: no match yet (continue polling)
    INVOICE_DISAMBIGUATION --> AMOUNT_REVIEW: user selects correct invoice
    INVOICE_DISAMBIGUATION --> CANCELLED: user cancels

    AMOUNT_REVIEW --> AMOUNT_REVIEW: refresh invoice + wallet balance (read-only)
    AMOUNT_REVIEW --> AWAITING_CONFIRMATION: final summary shown (amount, invoice, balance)
    AMOUNT_REVIEW --> CANCELLED: user cancels / invoice changed before confirm

    AWAITING_CONFIRMATION --> CANCELLED: user cancels
    AWAITING_CONFIRMATION --> AWAITING_CONFIRMATION: confirmation expired (15 min TTL) -> reconfirm
    AWAITING_CONFIRMATION --> PAYMENT_MODE_SELECT: explicit user confirm, amount matches fresh invoice

    state PAYMENT_MODE_SELECT {
        [*] --> ModeCheck
        ModeCheck --> WALLET_API_PAYMENT: documented wallet driver verified AND ENABLE_REAL_PAYMENT=true AND guards pass
        ModeCheck --> USER_WALLET_HANDOFF: otherwise (current default)
    }

    WALLET_API_PAYMENT --> PAYMENT_RESULT_UNKNOWN: timeout/network/ambiguous response
    WALLET_API_PAYMENT --> VERIFYING_FINAL_ORDER: response received (never assume paid from 200)
    USER_WALLET_HANDOFF --> VERIFYING_FINAL_ORDER: user clicks "پرداخت کردم — بررسی نهایی"
    USER_WALLET_HANDOFF --> CANCELLED: user cancels before paying

    VERIFYING_FINAL_ORDER --> VERIFIED_PAID: customer order with paid_at + amount + item match
    VERIFYING_FINAL_ORDER --> PAYMENT_NOT_CONFIRMED: invoice still unpaid/payable, no matching order
    VERIFYING_FINAL_ORDER --> NEEDS_RECONCILIATION: invoice absent but no matching paid order
    VERIFYING_FINAL_ORDER --> PAYMENT_RESULT_UNKNOWN: API error/timeout during verification
    PAYMENT_NOT_CONFIRMED --> VERIFYING_FINAL_ORDER: user clicks "بررسی مجدد" (read-only)
    PAYMENT_NOT_CONFIRMED --> CANCELLED: user abandons (no payment call)
    PAYMENT_RESULT_UNKNOWN --> VERIFYING_FINAL_ORDER: read-only re-verify allowed
    PAYMENT_RESULT_UNKNOWN --> NEEDS_RECONCILIATION: repeated unknown; manual support guidance
    NEEDS_RECONCILIATION --> VERIFYING_FINAL_ORDER: read-only re-check only

    VERIFIED_PAID --> COMPLETED
    CANCELLED --> [*]
    COMPLETED --> [*]
    PURCHASE_BLOCKED --> [*]
```

**Guardrails encoded in the state machine:**
- The only real-money transition is `AWAITING_CONFIRMATION → WALLET_API_PAYMENT`, gated by (a) verified documented wallet driver, (b) explicit confirmation bound to session/invoice/amount with TTL, (c) fresh invoice amount equality, (d) `ENABLE_REAL_PAYMENT=true`, `MAX_PAYMENT_AMOUNT>0`, budget check, (e) attempt log written first, (f) single attempt. It stays unreachable in the default manual configuration.
- `PAYMENT_RESULT_UNKNOWN` and `PAYMENT_NOT_CONFIRMED` only allow read-only verification; never a second payment call.
- `VERIFIED_PAID` only reachable from `VERIFYING_FINAL_ORDER` via customer-order evidence.

---

## 20. Hybrid Workflow Sequence Diagram

`[PROPOSAL]` — participants: User (browser), Agent Frontend (React), Agent Backend (Java `WebServer` + `ShoppingAgent` + `PaymentService`), Basalam Auth, Basalam Gateway API (`openapi.basalam.com`), Basalam Website/App (official UI).

```mermaid
sequenceDiagram
    autonumber
    actor U as User
    participant FE as Agent Frontend (React)
    participant BE as Agent Backend (Java 17)
    participant BA as Basalam Auth (auth.basalam.com)
    participant API as Basalam API Gateway (openapi.basalam.com)
    participant WEB as Basalam Official Website/App

    U->>FE: Click "خرید این محصول" (ProductCard)
    FE->>BE: POST /api/purchase/start {sessionId, productId}
    BE->>BE: Create purchase session (state PRODUCT_VALIDATION)

    alt No valid OAuth session
        BE-->>FE: authRequired + SSO URL (state, PKCE/state nonce)
        FE->>U: Show "ورود به باسلام" button
        U->>BA: Open /accounts/sso?... (official login/consent)
        BA-->>BE: redirect_uri?code=...&state=...
        BE->>BA: POST /oauth/token (authorization_code, client_id, client_secret, redirect_uri, code)
        BA-->>BE: access_token, refresh_token, expires_in
        BE->>BE: Store tokens server-side for session (encrypted)
    end

    BE->>API: GET /v1/products/{productId} (Bearer)
    API-->>BE: product: is_saleable, is_available, inventory, variants, can_add_to_cart, vendor
    alt Product unavailable / out of stock
        BE-->>FE: state PURCHASE_BLOCKED + reason
        FE-->>U: Show blocking message (no purchase)
    else Selectable variations
        BE-->>FE: state VARIANT_SELECTION + variant options
        U->>FE: Choose variant (to be selected on Basalam)
        FE->>BE: POST /api/purchase/variant {variant}
    end

    BE->>API: GET /v1/users/me (Bearer) -> userId
    API-->>BE: user profile
    BE-->>FE: state AWAITING_USER_BASKET + instruction + deep link
    FE-->>U: Show "افزودن به سبد و رفتن تا مرحله پرداخت در باسلام" + link

    U->>WEB: Login (if needed), open product, select variant, add to cart, address/shipping, proceed to checkout (invoice created)
    Note over U,WEB: Basket mutation, address/shipping, coupon, invoice creation are NOT in official API<br/>Agent performs none of these writes and uses no internal web APIs

    loop Bounded polling (read-only, backoff, respects HTTP 429)
        BE->>API: GET /v1/baskets?refresh=false
        API-->>BE: active basket (shape defensively parsed)
        BE->>API: GET /v1/invoices/unpaid?page=1&per_page=20&sort=DESC
        API-->>BE: unpaid invoices (raw JSON; shape undocumented)
    end
    U->>FE: Or click "بررسی سفارش" to refresh now
    FE->>BE: POST /api/purchase/refresh-checkout
    BE->>API: GET /v1/invoices/unpaid + GET /v1/invoices/payable (read-only)
    API-->>BE: invoice candidates
    BE->>BE: Match invoice to selected product/vendor/amount (strict; ambiguous -> ask user)
    BE-->>FE: state AMOUNT_REVIEW -> AWAITING_CONFIRMATION + summary

    BE->>API: POST /v1/users/{userId}/balance (filters)
    API-->>BE: [balance values]
    BE-->>FE: Final amount summary + wallet balance + explicit consent action
    FE-->>U: Show invoice id, item(s), total, balance, "مبلغ را تأیید می‌کنم"
    U->>FE: Explicit click to confirm exact amount + invoice
    FE->>BE: POST /api/purchase/confirm {sessionId, invoiceId, amount, confirmationId}
    BE->>BE: PaymentService: validate TTL, amount equality, config guards, budget; write attempt log

    alt Mode A: documented wallet driver verified and real payment enabled
        BE->>API: POST /v1/invoices/{invoiceId}/payments {pay_drivers:{<verified-wallet-driver>:{amount}}, callback}
        API-->>BE: HTTP response (200 body schema undocumented -> never assume paid)
    else Mode B: default hybrid user wallet hand-off
        BE-->>FE: instruction + official Basalam checkout link
        U->>WEB: Pay confirmed invoice with "کیف پول باسلام" (official UI)
        U->>FE: Click "پرداخت کردم — بررسی نهایی"
        FE->>BE: POST /api/purchase/verify
    end

    loop Read-only verification (bounded)
        BE->>API: GET /v1/invoices/unpaid?invoice_id={id} & GET /v1/invoices/payable
        API-->>BE: invoice lists
        BE->>API: GET /v1/customer-orders?product_ids={pid}&paid_at[gte]=...&sort=paid_at:desc
        API-->>BE: OrdersResponse (data, cursors)
        BE->>API: GET /v1/customer-orders/{orderId}
        API-->>BE: OrderResponse (paid_at, amount, amount_drivers, parcels.items, customer)
    end
    BE->>BE: Verify predicate: new order, paid_at >= attempt, amount equal, item/vendor match
    alt Predicate true
        BE->>API: GET /v1/users/{userId}/transactions (optional corroboration)
        API-->>BE: wallet history
        BE-->>FE: VERIFIED_PAID + order details
        FE-->>U: "خرید نهایی شد" + order id, paid_at, amount, items, status
    else Not confirmed / reconciliation
        BE-->>FE: PAYMENT_NOT_CONFIRMED or NEEDS_RECONCILIATION (no auto retry)
        FE-->>U: Honest status + read-only retry / support guidance
    end
```

---

## 21. BeautifulSoup and Website Crawling Investigation

### 21.1 Public website behavior observed (read-only, unauthenticated)

| Observation | Evidence | Implication |
|---|---|---|
| Home page is Next.js SSR/CSR hybrid; product pages are server-rendered | `https://basalam.com/` 200 ~258 KB; product `https://basalam.com/p/24643535` 301 → `/parsaline/product/24643535` 200 ~267 KB with `__NEXT_DATA__` `[VERIFIED observation]` | BeautifulSoup/Requests can fetch and parse product pages without JS |
| Product page embeds structured JSON in `<script id="__NEXT_DATA__">` | JSON parsed successfully: `props.pageProps.product` with `id`, `title`, `price`, `primaryPrice`, `discount`, `inventory`, `isAvailable`, `isSaleable`, `canAddToCart`, `hasSelectableVariation`, `variants`, `vendor{id, identifier, title}`, `category`, `attributeGroups`, `description`, `photos`, `rating`, `reviewCount`, `shippingData`, `freeShipping`, `status`, `sku`, `unitQuantity`, `attributes`, `breadcrumbs`, etc.; React Query keys `["pdp", id, vendorIdentifier]`, `["reels","product-reels",id]`, `["base-categories"]` `[OBSERVED]` | Prefer JSON parsing over CSS selector scraping for product data; richer and more stable |
| Canonical product URL pattern | `/p/{id}` → 301 → `/{vendorIdentifier}/product/{id}` `[OBSERVED]` | Need vendor identifier or follow redirect to build links |
| Search route changed | `/search?q=...` → 301 → `/s?q=...` (CSR shell, 200 ~14 KB) `[OBSERVED]` | Search results are client-rendered; Requests+BS cannot read them; official `POST /v1/products/search` is better |
| Cart/checkout/account routes are CSRs | `/cart`, `/cart/payment`, `/cart/shipping`, `/account`, `/s?q=test` return a 14 KB `/csr-fallback` shell with no content `[OBSERVED]` | BeautifulSoup cannot see cart/checkout data; authenticated dynamic content loaded by JS |
| `/orders`, `/checkout`, `/account/wallet` unauthenticated → 404 (or 15–19 KB error pages); `/wallet` matched a vendor store page named "wallet" `[OBSERVED]` | Authenticated app routes are client-rendered and/or gated; route guesses are unreliable |
| `__NEXT_DATA__.props.pageProps` exposes `authMode`, `userId`, `deviceId`, `hostname`, `baseOrigin`, `isWebview` on product page `[OBSERVED]` | Client config hints; `userId` did not expose private data beyond page context; not an auth mechanism |
| Internal API calls originate from `api.basalam.com`, `services.basalam.com`, `payment.basalam.com`, `logistic.basalam.com`, `safir.basalam.com` etc. `[OBSERVED in bundles]` | Website is a separate frontend consuming internal `/web/v1/*` and GraphQL APIs with session cookies; not part of public OpenAPI contract |

### 21.2 Technique comparison table

| Technique | Best Use Case | JavaScript Support | Authentication Handling | Reliability | Maintenance Cost | Risks |
|---|---|---|---|---|---|---|
| **Python + Requests + BeautifulSoup** | Static/server-rendered (SSR) pages: product page text/HTML fallback, title/meta/price HTML checks, public vendor/category landing pages | **No** (does not execute JS; sees only initial HTML) | Cannot authenticate without user cookies; must not handle basalam credentials/cookies; unauthenticated public pages only | Medium for SSR HTML; high failure on CSR pages (`/cart`, `/s`, account routes) | Low–medium (CSS selectors/HTML changes break parsing) | Low if public, rate-limited, respectful; ToS compliance for crawling; **cannot** perform cart/invoice/wallet operations |
| **Extract embedded JSON (`__NEXT_DATA__`, JSON-LD, script state)** | Best scraping option for Next.js product pages: parse `props.pageProps.product` directly | N/A (data is in initial HTML) | Unauthenticated public pages; authenticated pages' JSON not accessible | **High** for product pages (structured, observed), medium across page types (structure can change) | Low–medium; must tolerate schema drift; verify fields | Low for public data; risk of stale/mismatched data vs API; still read-only public info |
| **Public documented REST API (Gateway/Core) — baseline** | Product search/detail, categories, vendors, basket/invoice/order reads, wallet reads | N/A | OAuth SSO bearer token (official) | **Highest** (contractual, documented, versioned) | Low: schema-driven; handle 429/backoff; version changes documented | Must respect scopes/rate limits; patient token security |
| **Playwright** | Executing CSR pages, authenticated browser navigation, user-supervised interaction with cart/checkout UI, capturing network JSON/DOM, testing selectors | **Yes** (Chromium/Firefox/WebKit) | Can use user-controlled persistent profile or manual login in headed mode; never bypass OTP/CAPTCHA | Medium for public pages; low–medium for authenticated SPA checkout (flaky selectors, hydration waits, experiments) | High: browsers binaries, selector maintenance, wait strategies, CI cost | High for authenticated/financial flows: session security, ToS, anti-bot detection, accidental real payments; no CAPTCHA bypass |
| **Selenium** | Similar to Playwright; broader legacy ecosystem/grid support; enterprise test suites | **Yes** | Similar (user login, profiles); session/cookie management risk | Low–medium: slower, more explicit waits, driver/driver-version management | High: WebDriver/driver management, flakiness | Same/higher than Playwright for sensitive flows; no CAPTCHA bypass |
| **Embedded browser/WebView/deep link (manual user)** | Let user see and operate official Basalam pages in-system to add to basket/checkout/pay | Yes (browser engine) | User logs in inside official Basalam page; agent stores no credentials/cookies | High (official UI handles all complexity) | Very low (just URL/iframe/link; iframe compatibility caveat unverified) | Low; iframing may be blocked; user context switch |

### 21.3 Answers to the 10 direct crawler questions

1. **Can Requests + BeautifulSoup perform the purchase?** No. It can only fetch public HTML (product pages) and cannot authenticate, execute JS, mutate basket, create invoices, or pay. It has no legitimate role in the payment path.
2. **Can BeautifulSoup at least read product data from Basalam product pages?** Yes, and it works for server-rendered product pages, but parsing `__NEXT_DATA__` JSON directly is more reliable than scraping CSS/DOM; still, official API product endpoints are the primary source and the page is a validation fallback.
3. **Can scraping bypass the missing add-to-basket/invoice-create API?** No. Pages don't expose those operations to unauthenticated HTTP clients; CSRF/auth/internal endpoints are required. Attempting to invoke internal `/web/v1/order/*` endpoints via scripts would be using undocumented private APIs, not crawling, and is not acceptable without authorization.
4. **Does Playwright/Selenium solve the JS rendering problem?** Yes for rendering and UI interaction, but it does not create an officially supported integration; it automates the official UI and inherits brittleness, ToS, anti-bot, OTP/CAPTCHA, and security risks.
5. **Can browser automation pay with the user's Basalam wallet?** In principle, a user-supervised headed browser on the real Basalam website can select «کیف پول باسلام» and pay an invoice, because the site implements it. But unattended automation of payments is unsafe and unverified; any CAPTCHA/OTP/anti-bot must be handled by the user; no bypass allowed.
6. **Can cookies/session tokens captured from the website be replayed in backend HTTP calls?** Technically website internal APIs need those sessions, but harvesting and replaying them would be insecure, undocumented, and likely against ToS. Not allowed in this design.
7. **Is scraping needed for search?** No; `POST /v1/products/search` and `GET /v2/products` are documented API endpoints already implemented in the project. Search pages are CSR (`/s`), so BeautifulSoup scraping is also technically weak.
8. **Can scraping verify a finalized order?** No; authenticated order pages are CSR/gated and unreliable. Verification must use `GET /v1/customer-orders` with OAuth `customer.order.read`.
9. **Can scraping help with product/variation validation?** Partially: public product page JSON contains `variants`, `inventory`, `canAddToCart`, `discount`, `vendor`; useful as a cross-check/fallback when API responses are incomplete, but the official API response (`ReadProductResponse`) covers the same fields and should be primary.
10. **What are the compliance limits?** Respect robots.txt/ToS, rate limits, no login/CAPTCHA/anti-bot bypass, no automated real purchases in research, no credential harvesting, no high-frequency crawling, no use of internal endpoints as a contract, and stop if Basalam blocks/rate-limits (429/403).

**Verdict:** BeautifulSoup crawling is **useful only for public, read-only enrichment/validation** (product data via `__NEXT_DATA__`); it **cannot** solve any of the missing purchase stages. Playwright/Selenium can technically reach further (including user-assisted checkout) but are not a supported integration and carry disproportionate risk; hybrid API + official UI hand-off is superior.

---

## 22. Playwright and Selenium Comparison

| Dimension | Playwright | Selenium |
|---|---|---|
| Language/runtime | Node/Python/Java/.NET; bundles browsers; auto-waits | W3C WebDriver; language bindings; external driver/browser management (Selenium Manager helps) |
| Browser support | Chromium, Firefox, WebKit; mobile emulation; persistent contexts; storage state | Chrome, Firefox, Edge, Safari via drivers; broader legacy/grid ecosystem |
| Waiting/auto-wait | Built-in auto-waiting, locators, web-first assertions reduce flakiness | Explicit/fluent waits needed; generally flakier |
| Network interception | Rich route/network mocking and response capture | Limited (CDP/bi-diol via extensions or proxies) |
| Embedded/session handling | Persistent user data dir / launchPersistentContext; headed mode; storageState export | User data dir / profiles; cookie APIs |
| Speed/resource | Faster startup/execution typically; per-language browser downloads | Slower through WebDriver protocol |
| CI/headless | Strong headless support | Headless supported; driver setup overhead |
| Debugging | Trace viewer, codegen, screenshots/videos | Wide tooling/logging, Selenium Grid |
| Suitability for Basalam checkout | Best technical choice if browser automation is attempted (user-supervised headed session; parse `__NEXT_DATA__`/network reads; detect checkout states) | Viable but more brittle/slower; only if organization standardizes on it |
| **Risk shared by both** | Session/profile compromise, ToS/anti-bot concerns, OTP/CAPTCHA blocks requiring user, selector/UI breakage, accidental double payments, financial automation auditability | Same |
| Recommendation | **Not recommended for production purchase path**; optional unsupported local "assisted browser" prototype only after explicit user consent and never unattended payment | **Not recommended** for this project; no advantage over Playwright here |
| Relation to project constraints | Project is Java 17 backend + React frontend with no Node runtime requirement; adding Playwright/Selenium introduces heavy new runtime/test infrastructure | Selenium Java could integrate into Java test stack but would still automate unsupported UI, not fix contract gaps |

**Conclusion:** Neither Playwright nor Selenium should be part of the recommended architecture. The hybrid hand-off uses the user's normal browser (official Basalam UI), requiring zero browser automation framework. If a future contest/demo needs in-agent visual continuity, an embedded WebView/deep link is architecturally lighter and safer than automation.

---

## 23. Undocumented Frontend API Investigation

### 23.1 What was found (evidence only — not to be called)

From public Next.js chunks `86432-ddbdeb88e7052c5e.js`, `68802-7cd70a7979567f58.js`, `70722...`, `14836...`, `20505...`, `46736...` (`[OBSERVED]`):

**Hosts/config:**
- `graphqlUrl: https://api.basalam.com/user`
- `gatewayUrl: https://services.basalam.com`
- `paymentUrl: https://payment.basalam.com/payment`
- `currentUserUrl: https://api.basalam.com/api/user/getCurrentUser`
- Website calls internal `/web/v1/order/*` on the gateway/services host with authenticated user session/cookies.

**Internal order/basket/checkout endpoints (camelCase payloads, authenticated website session):**
- Basket: `GET /web/v1/order/basket/items`, `POST /web/v1/order/basket/items?light=...`, `GET/POST/PATCH /web/v1/order/basket/items/echo`, `POST /web/v1/order/basket/item?light=...` body `{productId, quantity=1, variationId=null}`, `DELETE /web/v1/order/basket/item/{id}`, `GET/PUT /web/v1/order/basket/shipping-rates`, `POST /web/v1/order/basket/coupon`, `GET /web/v1/order/basket/vendor/{id}/coupons`, `PUT /web/v1/order/basket/parcel/{parcelId}/order-note`, `GET /web/v1/logistic/postal-code/validate`; inactive items `/basket/inactive-items`.
- Invoice/factors: `GET /web/v1/order/invoice/{id}`, `GET /web/v1/order/invoice/{id}/payment-drivers`, `POST /web/v1/order/invoice/{id}/payment`, `DELETE /web/v1/order/invoice/{id}`, `GET /web/v1/order/invoice/payable`, `GET /web/v1/order/invoice/unpaid`, `POST /web/v1/order/factors`, `POST /web/v1/order/factors/items`.
- Payment helper: `GET /web/v1/salam-pay/public-api/clients/1/drivers`.

**Observed payment payload builder logic (`68802...`):**
- Builds `{payDrivers:{}, invoiceId: cart.id, ...(service_fee)}`.
- `SALAMPAY` → `payLines{amount, optionCode}`.
- `OTHER` → `onlinePayment{amount, optionCode: String(option.id)}`.
- `AZKI/TARA/DIGIPAY/TOROBPAY/KALABARG` → `payDrivers[method] = {amount, optionCode: method}`.
- `VENDOR_BALANCE` → `vendor_balance` plus remainder via `onlinePayment`.
- Default → `onlinePayment`.
- Final rule: if method is `WALLET`, `GOLD`, or `BARGHMAN_INSTALLMENT` → `payDrivers.wallet = {amount: t}`.
- Payment driver constants: `WALLET:"wallet"`, `VENDOR_BALANCE:"vendor_balance"`, `GATEWAY:"gateway"`; UI constants include CASH, GATEWAY, GOLD, SALAMPAY, AZKI, TARA, DIGIPAY, TOROBPAY; credit maps toward WALLET; `OTHER` maps to other methods.
- Checkout pages handle callback results; for WALLET flow the frontend calls an internal function with `wallet.amount`.

**Route strings:** `/cart`, `/cart/address/`, `/cart/payment`, `/cart/payment/result`, `/cart/shipping`, `/cart/payment/result/app`, `/orders`, `/payment/result`, `/payment-drivers`, `/basket/inactive-items`.

### 23.2 Assessment

| Question | Assessment |
|---|---|
| Do these endpoints prove the website performs wallet payment with `payDrivers.wallet`? | **Yes, the website frontend is built to do so** `[OBSERVED]`. It does not prove the public Gateway endpoint `POST /v1/invoices/{id}/payments` accepts `wallet`, nor its response/callback contract. |
| Are these endpoints official/supported? | **No** `[VERIFIED absence from Gateway spec, official SDK, docs, GitHub]`. They are internal website backend endpoints, subject to change without notice. |
| Can the agent backend call them with the user's session cookie? | Technically maybe, but **not allowed**: undocumented private APIs, session credential replay/security risk, ToS risk, no stability/contract, potential anti-abuse detection. |
| What are they useful for? | Requirement research and sanity-checking domain model; understanding payment driver naming; designing browser-automation feasibility and asking Basalam precise questions (§31); validating that a public equivalent is missing. |
| Should they be put in `AllowList`? | **No. Keep excluded.** Existing `AllowList` correctly excludes them and `/expenses` and `/v1/pay/*`. |
| Any evidence about `payDrivers` amount semantics? | Website sets `wallet.amount = t` where `t` appears to be the wallet payable amount for the invoice (likely full or wallet-eligible portion; exact computation in minified code not fully traced `[UNVERIFIED]`). Confirms amount is explicit and partial-driver combinations exist (e.g., vendor_balance + onlinePayment remainder). |

---

## 24. Security, Authorization, and Terms-of-Service Risks

### 24.1 Threat model / risk register

| # | Risk | Severity | Likelihood | Mitigation / policy |
|---|---|---|---|---|
| S1 | Unauthorized/accidental real payment (double charge, wrong invoice, wrong amount) | Critical | Medium if automation enabled without contract | Keep `ENABLE_REAL_PAYMENT=false` by default; explicit user confirmation bound to invoice+amount; 15-min TTL; re-fetch invoice before pay; single attempt; attempt log before call; no auto-retry; never pay ambiguous invoices; verification only in read-only modes |
| S2 | Blind retry after timeout causing duplicate payment | Critical | High without controls | Existing no-retry rule; state `UNKNOWN`; only read-only verification; idempotency key support absent in API → cannot safely retry |
| S3 | Using undocumented internal APIs (`/web/v1/order/*`) or extracted session cookies | High (ToS, account, legal) | Medium if shortcuts taken | Explicitly prohibited; allow-list only documented Gateway endpoints; no cookie replay; no internal endpoint calls |
| S4 | OAuth token leakage (access token lifetime ~1 year, refresh token) | High | Medium | Store server-side only, encrypt at rest, never send to frontend/logs; short-lived app session IDs; support token revocation/refresh; least-privilege scopes (`customer.order.read`, `customer.wallet.read`; avoid `customer.wallet.write` unless Basalam confirms and needed) |
| S5 | OAuth client secret leakage | High | Medium | Environment/secret manager, never in repo/frontend; rotate; restrict redirect_uri; state parameter + PKCE if supported `[UNVERIFIED PKCE support]` |
| S6 | Scopes overreach / using Client Credentials to spend user wallet via `/expenses` | High | Low if disallowed | Do not implement `/expenses` spending for checkout; ask Basalam; if ever needed, requires explicit legal agreement and user consent |
| S7 | Phishing/UI spoofing perception: agent collecting Basalam password/OTP or imitating Basalam UI | High | Medium if embedded login badly designed | Always redirect to real `basalam.com`/SSO domain; never collect credentials/OTP in agent UI; display official domain; clear messaging that payment occurs in Basalam |
| S8 | Local `WebServer` endpoints unauthenticated (no CSRF/auth) → local website can trigger `/api/confirm` or future pay endpoint | High | Medium | Add per-session random token/Origin check/CSRF protection on state-changing endpoints; bind to localhost; explicit confirmation nonce; never auto-open sensitive port publicly; for demo, document local-only |
| S9 | Prompt injection / malicious product content influencing agent decisions | Medium | Medium | Product data is untrusted; never let product descriptions instruct agent; purchases initiated only by explicit user click; confirmations display structured data from API, not free text from seller |
| S10 | Wrong invoice matched (user has multiple unpaid invoices) | High | Medium | Strict matching product/vendor/amount; baseline snapshot; multiple candidates require user selection; never auto-pick |
| S11 | Invoice amount changed between display and payment | High | Low–medium | Fresh read immediately before confirmation/payment; existing `PaymentService` rejects amount mismatch and requires reconfirmation |
| S12 | Rial/Toman confusion or shipping/fee omission in "final amount" | High | Medium | Use invoice total as authoritative; explicit unit label; show components as documented/available; ask user to compare with Basalam checkout; never pay price alone if invoice total differs |
| S13 | CAPTCHA/anti-bot/rate-limit triggering / IP block | Medium | Medium–high if scraping/polling aggressively | No scraping of authenticated pages; gentle polling with backoff; honor 429/Retry-After; official API primary; no bypass |
| S14 | Terms-of-Service violation via automation/scraping/internal endpoints | High | Medium if Option 3/C used | Prefer official documented API + user hand-off; no automated purchase clicking in research; review Basalam ToS/developer terms before production; seek written confirmation for paid automation |
| S15 | Session/token mix-up between users in demo | High | Low if careful | Per-session auth context; never share tokens across sessions; clear logout; no multi-user token cache keyed wrongly |
| S16 | Sensitive PII in order detail (name, mobile, address) logged/exposed | Medium | Medium | Minimize logging; display only needed fields; redact mobile/address in logs; local-only storage |
| S17 | Dependency/runtime risk from adding browser automation/server frameworks | Medium | Medium | Avoid unnecessary frameworks/DBs; keep Java 17 + existing WebServer + React; Playwright/Selenium not included |
| S18 | Data integrity: parsing undocumented invoice response (`{}`) heuristically could misread fields | Medium | High | Defensive parsing + explicit user confirmation of invoice id/amount shown in Basalam; never infer payment from parsing guesses; label unverified fields |

### 24.2 Authorization model recommendation `[PROPOSAL]`

- Use **OAuth Authorization Code Flow** (`https://basalam.com/accounts/sso` + `POST https://auth.basalam.com/oauth/token`) for the user's own account, requesting least-privilege scopes: at least `customer.order.read`, `customer.wallet.read`, and whatever scope Basalam confirms is required for invoices/baskets/payment (request confirmation whether `customer.order.write` suffices). Do **not** request `customer.wallet.write` unless Basalam explicitly instructs it for the verified flow, and never use Client Credentials to act on behalf of a user in checkout.
- Keep Personal Access Token mode for the developer's personal/demo account only (if contest allows using the user's own token); document which mode is used.
- Enforce authorization on the agent backend: every purchase session is bound to the authenticated user id (`GET /v1/users/me`), confirmation ids are unguessable and single-use, and `WebServer` validates Origin/CSRF token.

### 24.3 Terms-of-Service / compliance stance

- Only documented public Gateway/Core APIs and official OAuth are used.
- Internal website endpoints and JS-bundle knowledge are used strictly as research evidence, not called.
- Browser automation: no bypass of authentication, CAPTCHA, anti-bot, or rate limits; no unattended payment; considered out of recommended architecture.
- Real payment requires explicit user confirmation of final amount; no simulated/local/external wallet substitutes.
- Before production use, obtain Basalam's written confirmation on allowed automation, scopes, rate limits, and wallet-payment semantics (see §31).

---

## 25. Architecture Comparison Matrix

| Criterion | Option 1: Full API Automation | Option 2: API + Hybrid User Interaction | Option 3: Browser Automation | Option 4: Not Currently Feasible (full agent wallet checkout) |
|---|---|---|---|---|
| Automation level | Highest (if APIs existed) | High for read/validation/verification; user-assisted where APIs absent | Highest in theory (drives UI end-to-end) | N/A (defines current boundary) |
| Capacity to complete a real purchase today | **No** (blocked at add-to-basket/invoice creation; wallet driver unverified) | **Yes**, with user completing basket/checkout/wallet payment in official Basalam UI; agent verifies final order via API | Technically possible user-supervised; unreliable/unattended unsafe | Correct for strict "agent alone does everything including wallet pay" |
| Wallet payment support | Unverified (`pay_drivers` wallet key/semantics unknown) | **Yes via user's own wallet in official Basalam UI**; verifies debit/order; upgrade path to documented driver | By clicking wallet option in real site (high risk, user OTP/CAPTCHA may interrupt) | — |
| Uses only official documented API | Yes (but incomplete) | **Yes** for all agent actions | No (UI + internal web endpoints) | — |
| User interaction | None ideally | Structured minimal: login consent, add to cart/checkout, confirm amount, pay in Basalam, click verify | Login/OTP/CAPTCHA + possibly final confirm; otherwise unattended clicks | — |
| Reliability | Low today | **High** for outcome + honest verification; polling/parsing of `{}` shapes needs validation | Low–medium (selectors, hydration, A/B, anti-bot, session expiry) | — |
| Security risk | Medium (financial API writes, token handling) | **Low–medium** (no internal APIs/cookies; explicit confirmation; least privilege; CSRF needed on local server) | **High** (session/profile handling, financial UI automation, anti-bot/ToS) | — |
| Terms-of-Service risk | Low (official API) | **Low** (official UI + official API) | High (automation of private/non-public interface likely against ToS) | — |
| Technical complexity | Medium code, high dependency on missing contract | **Medium**: OAuth, state machine, polling, defensive parsing, UI panels; no new runtime/framework/DB | High: browser runtime, selectors, waits, recovery, CI, session mgmt | — |
| Maintainability | Good once contract stable | **Good**: official endpoints stable; parsing heuristics isolated | Poor: UI changes break automation | — |
| Demo/contest suitability | Blocked; cannot honestly claim success | **Best**: real purchase, real wallet, verified final order, honest automation boundary | Risky in demo; could fail or violate rules; not honest as "supported" | Honest fallback statement |
| Recommendation | **Not now**; future target after Basalam publishes missing APIs/driver contract | **Recommended now** | **Not recommended** as primary (optional unsupported prototype only) | **Combine with Option 2** as explicit constraint for fully automated wallet pay until Basalam clarifies |

### 25.1 Weighted decision summary

| Approach | Completes real purchase today | Official-contract compliant | Safe for real wallet | Upgradeable to full automation | Overall |
|---|---|---|---|---|---|
| Option 1 | ✗ | ✓ (but insufficient) | N/A | ✓ | Blocked |
| **Option 2** | **✓** | **✓** | **✓** (with guards) | **✓** | **Best** |
| Option 3 | ~ (fragile) | ✗ | ✗/risky | ~ | Not recommended |
| Option 4 | ✗ by design | ✓ | N/A | ✓ once unblocked | Accurate for strict automation; go hand-in-hand with Option 2 |

---

## 26. Recommended Final Architecture

### 26.1 Decision

**Recommendation: Option 2 — API + Hybrid User Interaction, combined with Option 4 as an explicit conditional statement for fully automated wallet payment.**

- **What is delivered now:** an agent that takes the user from «خرید این محصول» to a **verified paid/finalized customer order** using the user's own Basalam wallet in the official Basalam UI, with the agent performing all API-supported stages and verifying finalization strictly through official APIs.
- **What is explicitly not claimed now:** that the agent itself can independently execute add-to-basket, invoice creation, and wallet payment endpoints end-to-end via API. That requires Basalam to publish/confirm missing contracts (§31). The system is designed so these stages can be flipped to API execution once verified, without redesign.
- **Rejected:** Option 1 (blocked), Option 3 as primary (browser automation unsupported/risky), any fake/simulated wallet or external payment gateway, any use of internal `/web/v1/order/*` endpoints or `/v1/pay/*`, `/expenses` as shopping payment.

### 26.2 Architecture diagram

```mermaid
flowchart LR
    subgraph Client["Browser (React/Vite)"]
        PC["ProductCard<br/>«خرید این محصول»"]
        PP["Purchase Panel<br/>guidance, invoice summary, confirmation, verify"]
    end

    subgraph Backend["Java 17 Agent Backend (no new framework/DB)"]
        WS["WebServer<br/>/api/purchase/* (CSRF/session-bound)"]
        PA["PurchaseOrchestrator<br/>(state machine)"]
        AUTH["OAuthSessionManager<br/>SSO URL + token exchange/refresh"]
        VAL["ProductValidator"]
        INV["InvoiceDetector & Matcher"]
        PS["PaymentService<br/>(existing guards, disabled by default)"]
        VER["OrderVerifier<br/>(read-only evidence predicate)"]
        API["HttpBasalamApi + AllowList<br/>(documented Gateway endpoints only)"]
        LOG["PaymentAttemptLog"]
    end

    subgraph Basalam["Basalam Official Systems"]
        SSO["basalam.com/accounts/sso<br/>auth.basalam.com/oauth/token"]
        GW["openapi.basalam.com<br/>Documented Gateway API"]
        UI["basalam.com official UI<br/>(product, cart, checkout, wallet pay)"]
    end

    PC --> WS
    PP <--> WS
    WS --> PA
    PA --> AUTH
    PA --> VAL
    PA --> INV
    PA --> PS
    PA --> VER
    AUTH --> SSO
    VAL --> API
    INV --> API
    PS --> API
    VER --> API
    PS --> LOG
    API --> GW
    PP -. "deep link / hand-off" .-> UI
    User["User"] --> UI
```

### 26.3 Component responsibilities

| Component | Responsibility | New/Existing |
|---|---|---|
| `PurchaseOrchestrator` | Owns per-session purchase state machine (§19), timeouts, transitions, user-facing Persian messages, baseline order snapshot | New (Java class; can reuse existing session/state conventions) |
| `OAuthSessionManager` | Builds SSO URL with `state`; handles callback; exchanges code at `auth.basalam.com/oauth/token`; refreshes token; stores encrypted server-side; exposes `userId` via `GET /v1/users/me` | New |
| `ProductValidator` | Re-fetches product via `GET /v1/products/{id}` (and optionally public page `__NEXT_DATA__` fallback), validates saleability/inventory/variants, captures price snapshot | New (uses `HttpBasalamApi`) |
| `InvoiceDetector` | Polls `GET /v1/invoices/unpaid` + `GET /v1/invoices/payable`; defensive parse; correlates by product/vendor/amount; exposes candidates | New (uses `HttpBasalamApi`; parsing tolerant of undocumented shape) |
| `PaymentService` (existing) | Bound confirmation (session+invoice+amount+TTL), real-payment switch, max amount, budget, attempt log, single attempt, no auto-retry; reused as the **only** path for future documented wallet API payment | Existing; extend pre-check with wallet balance and verified driver gating; keep defaults disabled |
| `OrderVerifier` | Read-only verification via `GET /v1/customer-orders` (list/detail/items/parcel-hints) + optional wallet transactions corroboration; strict predicate (§13.3); returns `VERIFIED_PAID`/`PAYMENT_NOT_CONFIRMED`/`NEEDS_RECONCILIATION`/`UNKNOWN` | New |
| `HttpBasalamApi` + `AllowList` (existing) | Only documented buyer/read endpoints + the single invoice payment call; explicitly exclude `/web/v1/order/*`, `/expenses`, `/v1/pay/*` | Existing; keep allow-list strict |
| `PurchasePanel` (React) | Guided hand-off UI, final amount summary, explicit confirmation, verify status, order success/failure panels; replaces `purchaseProduct()` placeholder | New (frontend) |
| `ManualCheckoutGateway` (existing) | Continue as manual checkout helper; its verify logic should delegate to `OrderVerifier` strict predicate | Existing, refactor verify |

### 26.4 Configuration and flags `[PROPOSAL]`

| Setting | Default | Meaning |
|---|---|---|
| `CHECKOUT_MODE` | `manual` | `manual` = hybrid hand-off (current); future `api` only when documented contract verified |
| `ENABLE_REAL_PAYMENT` | `false` | Must remain false until wallet driver contract confirmed; only then explicit true enables `POST /v1/invoices/{id}/payments` from confirmation |
| `MAX_PAYMENT_AMOUNT` | `0` | Guard (existing) |
| `BASALAM_PAY_DRIVER` | empty | Must stay empty/unset until verified driver key (e.g., wallet) confirmed by Basalam; do not guess in production |
| `BASALAM_PAYMENT_CALLBACK` | empty | Documented callback value; contract unverified |
| `INVOICE_POLL_INTERVAL_MS` / `TIMEOUT_MS` | e.g., 5000 / 180000 | Read-only polling controls |
| `OAUTH_CLIENT_ID`, `OAUTH_CLIENT_SECRET`, `OAUTH_REDIRECT_URI`, `OAUTH_SCOPES` | required for real login | OAuth SSO config |
| `ORDER_VERIFY_WAIT_MS` | e.g., 60000 with polling | Bounded read-only verification |
| `PURCHASE_API_ENABLED` (frontend build/env) | true for hybrid UI; placeholder removed only when backend endpoints exist | Controls purchase panel |

### 26.5 Upgrade path to fuller automation

If Basalam responds positively (see §31):
1. **Phase A (contract confirmation, no code change):** confirm wallet driver key, amount semantics, callback, response schema, scope/client type, and whether `GET /v1/baskets`/invoice responses can be documented/shared.
2. **Phase B:** implement documented basket/invoice creation if published → `CHECKOUT_MODE=api` for those stages.
3. **Phase C:** enable `POST /v1/invoices/{id}/payments` behind `ENABLE_REAL_PAYMENT`, `MAX_PAYMENT_AMOUNT`, verified driver and callback; add idempotency handling if documented; keep strict verification.
4. **Never:** keep `/expenses`, `/v1/pay/*`, internal `/web/*` excluded from checkout.

---

## 27. Proposed Integration With Existing Project

### 27.1 Backend changes (proposed; not applied in this research task)

| File / area | Change |
|---|---|
| `src/main/java/com/basalam/checkout/` | Add `PurchaseOrchestrator`, `InvoiceDetector`, `OrderVerifier`; refine `CheckoutGateway` contract with purchase session context; keep `ManualCheckoutGateway` as hybrid gateway; `MockCheckoutGateway` for tests only |
| `src/main/java/com/basalam/basalam/HttpBasalamApi.java` | Add helpers: `getMe()` (if missing), `getProductDetail(long id)` (existing), `getBaskets()`, `getUnpaidInvoices()`, `getPayableInvoices()`, `getCustomerOrders(filter)`, `getCustomerOrder(id)`, `getWalletTransactions(page, perPage)`, `getWalletBalance(userId, filters)` (existing); keep `createPayment` single-attempt and enhance response parsing to **not** assume redirect URL for wallet; never parse 200 as success |
| `AllowList.java` | Verify all new paths are present and documented; keep excluding `/web/*`, `/expenses`, `/v1/pay/*`, vendor/admin writes |
| `OAuthSessionManager` (new under `com.basalam.basalam` or `com.basalam.auth`) | Build SSO redirect URL with state; callback handler exchanging code/refresh token; server-side token store keyed by app session; `GET /v1/users/me` to resolve user id |
| `PaymentService.java` | Keep guards; add wallet balance pre-check (informational + block if insufficient per verified mapping); ensure confirmed amount matches fresh invoice; ensure no duplicate confirmation ids; issue confirmation only after explicit user click; keep TTL 15 min; return structured outcomes |
| `PaymentAttemptLog.java` | Include sessionId, invoiceId, amount, driver (if any), mode (`manual_handoff`/`api_payment`), status/outcome, timestamps |
| `WebServer.java` | Add session-bound routes: `POST /api/purchase/start`, `GET /api/purchase/state`, `POST /api/purchase/refresh-checkout`, `POST /api/purchase/select-invoice`, `POST /api/purchase/confirm-amount`, `POST /api/purchase/verify`, `POST /api/purchase/cancel`, OAuth `GET /api/auth/login`, `GET /api/auth/callback`, `POST /api/auth/logout`; add CSRF/Origin token and bind localhost; preserve existing agent routes |
| `AppConfig.java` | Add OAuth/polling/verify settings from §26.4; keep safe defaults (manual, real payment false) |
| `ShoppingAgent` / `AgentState` | Keep search/select flow; add purchase state machine or delegate to `PurchaseOrchestrator`; ensure product snapshot (id, vendor id, title, price, unit, variant) is passed into purchase session |
| Models | `PurchaseSession`, `InvoiceCandidate`, `PurchaseConfirmation`, `VerificationResult`; avoid assuming invoice JSON schema rigidly (adapt to actual verified shape) |

### 27.2 Frontend changes

| File / area | Change |
|---|---|
| `frontend/src/services/purchaseApi.ts` | Replace placeholder with typed HTTP client for `/api/purchase/*`: `startPurchase`, `getPurchaseState`, `refreshCheckout`, `selectInvoice`, `confirmAmount`, `verifyPurchase`, `cancelPurchase`, `getAuthStatus`, `logout`; remove `PURCHASE_AVAILABLE=false` once backend endpoints exist; never fake success client-side |
| `frontend/src/components/ProductCard.tsx` | Keep «خرید این محصول»; open `PurchasePanel` with selected product; show loading/disabled states |
| New `PurchasePanel` component | Step cards for: auth required, product validation blocked, guidance/deep link, polling status, invoice summary, explicit confirmation checkbox+button, payment hand-off instructions, verify progress, success/failure/reconciliation states (Persian copy from §16.1) |
| `frontend/src/App.tsx` / hooks | Add purchase session state; persist `sessionId`; handle OAuth callback query params/redirect page |
| Types | `PurchaseState`, `InvoiceSummary`, `WalletBalanceView`, `PurchaseConfirmation`, `PurchaseVerification`; include explicit `unit: 'ریال' | 'تومان'` field verified during implementation |
| Accessibility/UX | Confirmation dialog focus trap, clear irreversible-action warning, no auto-submit, display official Basalam domain in hand-off buttons |

### 27.3 Explicit non-changes / constraints

- No new database, message broker, browser automation framework, Python runtime, or external payment SDK.
- No modification to `reports/openai_document.json`, existing reports, or tests in this research task.
- `AllowList` remains strict; no internal endpoints added.
- Existing agent flows (search/recommendation/select) remain untouched; purchase is an additive orchestration path.

---

## 28. Phased Implementation Roadmap

### Phase 0 — Contract confirmation with Basalam (blocking for any real API payment)
- Send questions in §31 to `developers@basalam.com`; request documentation for basket/invoice creation, invoice payment `pay_drivers` keys (especially wallet), response schema/payment status, scopes for third-party OAuth clients, and `expenses` semantics.
- In parallel, with a real user token (manual, supervised, read-only), verify `GET /v1/baskets`, `GET /v1/invoices/unpaid`, `GET /v1/invoices/payable`, `POST /v1/users/{id}/balance` response shapes and units (Rial/Toman), strictly no payment calls.
- **Exit criteria:** documented/confirmed answers; otherwise proceed with hybrid manual hand-off as final for contest.

### Phase 1 — OAuth + session + purchase state machine skeleton
- Implement OAuth SSO login/callback/refresh and server-side token store; `GET /v1/users/me`.
- Implement `PurchaseOrchestrator` state machine without any real payment transition; WebServer routes with CSRF/session binding; `PurchasePanel` auth/validation/guidance states; ProductValidator with variation handling.
- Tests with mock HTTP fixtures for all states.
- **Exit criteria:** user can log in, click purchase, see validation result, get deep link; no money writes possible.

### Phase 2 — Guided checkout detection and matching (hybrid core)
- Implement read-only polling of baskets/invoices; defensive parsing; product/vendor/amount matching; baseline snapshot of customer orders before checkout; multi-candidate disambiguation UI.
- Implement wallet balance display and unit labeling; final summary panel.
- **Exit criteria:** with real account (read-only until payment step), adding a product in Basalam UI and creating an invoice results in agent detecting and matching it, showing exact final summary, with no payment call.

### Phase 3 — Explicit confirmation, wallet hand-off, strict verification
- Implement confirmation binding (invoice+amount+TTL), hand-off instruction + official link, «پرداخت کردم — بررسی نهایی»; `OrderVerifier` strict predicate via `GET /v1/customer-orders`; outcome states and honest messaging; attempt log (mode manual_handoff).
- Demo with **user-supervised** real wallet payment in Basalam UI on a low-value/contest item; verify final order and wallet debit evidence.
- **Exit criteria:** end-to-end real purchase completed and verified via customer order with `paid_at`, matching amount/item; no false-positive success in negative tests.

### Phase 4 — Conditional documented wallet-payment enablement (only if Phase 0 confirms)
- Implement `POST /v1/invoices/{id}/payments` call path in `PaymentService` using verified driver key/amount semantics/callback; keep `ENABLE_REAL_PAYMENT=false` by default; add single-attempt, attempt-log-first, no-retry, UNKNOWN-state read-only verification; test in sandbox if Basalam provides one (Appstore sandbox headers are not applicable to invoice payments `[UNVERIFIED whether invoice sandbox exists]`).
- **Exit criteria:** Basalam-confirmed contract; tests with mocked documented responses incl. timeout/ambiguous; supervised low-value real test; rollback switch.

### Phase 5 — Hardening and documentation
- Security hardening (CSRF, token encryption, log redaction, dependency audit), rate-limit backoff, observability, user documentation, updated reports; optional exploration of official webhook events for order status (only if documented event types exist).
- **Exit criteria:** acceptance criteria §30 all pass in a recorded supervised run; architecture docs updated; no unguarded real payment path.

### Phase 6 — Future full automation (requires Basalam APIs)
- If Basalam publishes basket/invoice creation APIs or grants partner access: replace user hand-off steps with documented API calls; keep same state machine, guards, and verification.
- **Exit criteria:** all stages documented + tested; challenge fully automated.

---

## 29. Test Strategy

### 29.1 Test levels

| Level | Scope | Approach |
|---|---|---|
| Unit — guards | `PaymentService` TTL, amount mismatch, budget, max amount, flags disabled, no auto-retry, single attempt, attempt-log-before-call, confirmation single-use | JUnit; fake `CheckoutGateway`; assert no HTTP call when guards fail |
| Unit — parser/matcher | Invoice matching (product/vendor/amount, multiple candidates, baseline snapshot), defensive parsing of arbitrary/undocumented invoice shapes, amount unit labels | Fixtures + property-based-ish edge cases; ensure unknown shape → explicit user disambiguation, never guess |
| Unit — verifier | `OrderVerifier` predicate: paid_at boundary, new order only, amount equality, item/vendor/customer match, missing fields, API errors → UNKNOWN; invoice disappearance without order → NEEDS_RECONCILIATION | Table-driven tests with synthetic `OrdersResponse`/`OrderResponse` |
| Unit — state machine | Every transition in §19; impossible transitions (e.g., VERIFIED_PAID without order evidence; second payment call); cancel behavior after attempt | State-machine tests; invariant assertions |
| Contract tests | Verified shapes of documented endpoints: product detail/search, categories, users/me, customer-orders list/detail/items, wallet balance/transactions, invoices list (shape verified in Phase 0), invoice payment request validation | JSON schema validation against Gateway spec schemas where available; snapshots; error 401/422/429 handling |
| Mock HTTP integration | `WebServer` routes with stubbed `BasalamApi`: full hybrid path in both outcomes; CSRF/session checks; OAuth state mismatch rejected | Local HTTP tests; no external network |
| OAuth tests | SSO URL construction (state, scopes, redirect), token exchange/refresh failures, expired token, token storage separation | Fake OIDC/token server |
| Frontend tests | PurchasePanel state rendering (Persian copy, explicit confirmation not pre-checked, disabled states, honest error messaging, accessible dialogs), `purchaseApi` client behavior | Vitest/RTL if existing; component tests; no simulated success |
| Negative/security tests | No call to `/web/v1/*`, `/expenses`, `/v1/pay/*` (allow-list unit test); no payment on unconfirmed/ambiguous invoice; no retry on timeout; no token in logs/frontend; CSRF rejection; prompt-injection product text ignored in decisions | Dedicated tests + code review checklist |
| Manual supervised E2E (real, low-value) | Login via SSO; click product; add in Basalam; invoice detected; summary/balance correct; explicit confirm; user pays wallet in Basalam; verification returns order with paid_at; wallet debit visible; negative: abandon invoice → not paid; cancel → no payment | Recorded checklist; no automated payment until Phase 4 confirmed; use low-value item |
| Optional sandbox/paid-API tests (only if Basalam documents) | Invoice payment documented driver + ambiguous timeout simulation; sandbox not assumed to exist | Requires Basalam-provided test mechanism |

### 29.2 Key test data and invariants

- Never use `MockCheckoutGateway` to claim challenge success; mocks are for automated tests only.
- Fixtures are not contract proof: tests for undocumented `{}` endpoints must test the agent's tolerance, not assert guessed shapes.
- Every test suite run for real-payment code must assert `ENABLE_REAL_PAYMENT=false` default and that no network write occurs unless explicitly enabled in a dedicated gated test.

### 29.3 Definition of "no false success"

Test asserts success UI/state is reachable **only** when: `OrderVerifier` returns `VERIFIED_PAID`; HTTP 200 alone, invoice disappearance alone, UI text, or wallet balance change alone never produce success.

---

## 30. Acceptance Criteria

### 30.1 Challenge-level acceptance (hybrid, achievable today)

| ID | Criterion | Verification |
|---|---|---|
| AC1 | Clicking «خرید این محصول» starts a real purchase flow (no placeholder/unavailable message) | UI + backend endpoint |
| AC2 | Agent authenticates the user via official Basalam OAuth SSO (or documented PAT mode for demo) and uses the user's own account only | OAuth logs; `/v1/users/me` matches user |
| AC3 | Agent validates product availability/price/variance via official API before guiding checkout; unavailable product stops cleanly | Test + UI |
| AC4 | Agent guides user to add the exact product/variant to basket and reach invoice creation in the official Basalam UI; no internal APIs used | Network log audit; AllowList test |
| AC5 | Agent detects the matching unpaid/payable invoice via official API and matches it to the selected product/vendor/amount; ambiguous matches require user selection | Tests + recorded run |
| AC6 | Agent displays invoice id, item(s), final amount (explicit unit), shipping/discount/fee as available, and wallet balance before payment | UI screenshot/test |
| AC7 | No payment action occurs (neither API nor UI automation) without explicit user confirmation of the exact final amount and invoice; confirmation expires and is single-use | Guard tests; UI test; attempt log proves no write before confirm |
| AC8 | User pays with «کیف پول باسلام» in official Basalam UI for the confirmed invoice; no external/simulated/local/`/expenses`/`/v1/pay/*` payment is used | Recorded supervised run; wallet transaction/order evidence |
| AC9 | Agent verifies finalization read-only via official `GET /v1/customer-orders` (new order, `paid_at`, amount, item/vendor match) and shows order details; HTTP 200 or invoice disappearance alone never yields success | Verifier tests + negative tests |
| AC10 | Failure/unknown states are honest (`PAYMENT_NOT_CONFIRMED`, `NEEDS_RECONCILIATION`, `UNKNOWN`) and never auto-retry payment | Tests |
| AC11 | All agent HTTP calls target only documented Gateway endpoints in `AllowList`; no `/web/v1/order/*`, `/expenses`, `/v1/pay/*` in checkout path | AllowList tests + network logs |
| AC12 | No blind payment retry; attempt logged before any future payment call; real-payment flags default false | Unit tests + config check |
| AC13 | `WebServer` state-changing endpoints require session token/CSRF/origin validation; tokens/secrets never exposed to frontend/logs | Security tests/review |
| AC14 | Best-effort evidence package produced documenting real purchase (order id/hash, paid_at, amount, item, wallet debit evidence) without leaking credentials/PII | Report/demo artifact |

### 30.2 Stretch acceptance (conditional on Basalam confirmation — Phase 4)

| ID | Criterion | Precondition |
|---|---|---|
| AC15 | Agent initiates wallet payment via documented `POST /v1/invoices/{id}/payments` with Basalam-confirmed driver and semantics, single guarded attempt | Written Basalam confirmation; verified driver/callback/response/scope |
| AC16 | Agent resolves ambiguous payment outcome via documented status/verification mechanism without blind retry | Documented response/payment status or callback contract |
| AC17 | Agent performs full add-to-basket/invoice creation via documented API | Basalam publishes/authorizes creation APIs |

### 30.3 Explicit non-acceptance conditions

- Simulated/mock success, external gateway payment, local wallet, `/v1/pay/pre-transactions` as substitution, internal frontend API use, CAPTCHA/auth bypass, unconfirmed real payment, auto-retry, or claiming success from HTTP 200/invoice absence.

---

## 31. Unresolved Questions for Basalam

**Contact:** `developers@basalam.com` (from official FAQ). Questions grouped by blocker severity.

### 31.1 Blocking for full automation (basket → invoice creation)

1. How can a third-party developer/agent programmatically add a product (including variation/quantity) to a user's Basalam basket? `GET /v1/baskets` and `/v1/baskets/products/{id}/status` are read-only in the Gateway spec; is a documented write endpoint available, planned, or available via partner/appstore review?
2. How can a third-party integration set/confirm the user's delivery address and select shipping method/coupon for the basket?
3. How is an invoice created from the active basket via API? Is there an undocumented-but-supported endpoint, or is invoice creation intentionally UI-only for third parties?
4. The FAQ describes the Order API as «ثبت، مدیریت و پردازش سفارش‌ها» and `customer.order.write` mentions «ایجاد تغییراتی همچون لغو سفارش یا ثبت مشکل»; is there any order/invoice **creation** capability for approved third-party clients, or is the FAQ description inaccurate?
5. Are the `/web/v1/order/*` endpoints used by basalam.com available to approved partners under any official agreement, or are they strictly internal/unsupported?

### 31.2 Blocking for agent-driven wallet payment (`POST /v1/invoices/{invoice_id}/payments`)

6. What are the valid keys for `pay_drivers` in `CreatePaymentRequestModel`? Specifically, is `"wallet"` (کیف پول باسلام) supported for a shopping invoice, or should `"credit"`/another key be used? Please document each driver's meaning and whether multiple drivers/partial amounts are allowed.
7. For the wallet driver: must `amount` equal the full invoice payable amount or can it be partial? Does it include shipping/fees/coupons? Is the unit Rial or Toman?
8. What is the `callback` field? Must it be a publicly reachable HTTPS URL, a client-side deep link, or an opaque token? What request/body does Basalam send to it? Is it required for wallet immediate settlement?
9. What are the documented **200 response fields** for `POST /v1/invoices/{id}/payments` (the Gateway spec declares empty `{}`)? Is there a redirect URL for some drivers? Is there a payment id/status? What does wallet immediate settlement return?
10. How can a client query the status of an invoice payment after initiation/timeout (idempotency key, payment status endpoint, or only invoice lists + customer orders)? Can `POST /v1/invoices/{id}/payments` be safely retried with an idempotency key?
11. What are the documented **response shapes** for `GET /v1/baskets`, `GET /v1/baskets/products/{product_id}/status`, `GET /v1/invoices/unpaid`, `GET /v1/invoices/payable`, and `GET|POST /v1/payments/{payment_id}/callbacks?callback=...`? Are `unpaid`/`payable` responses single objects or arrays, and what fields identify product/vendor/items/amount/status?
12. What are the transition meanings of invoice statuses `saleable`, `payable`, `unpaid`? Which status indicates an invoice ready for wallet payment?
13. Which OAuth scopes are required/allowed for: reading baskets, reading invoices, initiating invoice payment, reading customer orders, reading wallet balance/transactions? Is `customer.order.write` sufficient for invoice payment? Can a third-party Authorization Code client with `customer.order.read` call these endpoints, or must it be a legal-entity app?
14. Which `POST /v1/users/{user_id}/balance` filter (`cash`, `settleable`, `vendor`, `customer`, `gold`, `salam_tamin`) represents the balance debited by the shopping wallet driver, and in what order are the returned integers mapped to the filters?
15. Is `POST /v1/invoices/{id}/payments` available in a sandbox/test mode (the Appstore gateway has `x-sandbox`/`X-Sandbox-Pay-Result` headers; does the Gateway have an equivalent) so integrators can test without real money?
16. Are the `amount` fields in invoices/orders in Rial or Toman? Please confirm unit conventions for `payment.amount`, invoice total, and order `amount`.

### 31.3 Wallet service `/expenses` and `amount_drivers`

17. Is `POST /v1/users/{user_id}/expenses` ("Spend Credit") ever intended/allowed for paying a Basalam **shopping invoice**, or is it strictly for app-level/legal-entity credit consumption with client-defined `reason_id`? Does a spend with `references{order_id, payment_method}` settle an order, or is that a separate ledger? What Client Credentials approval is required?
18. In `OrderResponse.amount_drivers`, where is a customer wallet cash payment represented (`credit`, `gateway`, `other`, `other_drivers_detail`)? Is there a way to confirm from the order that the wallet was the payment source?
19. Can `GET /v1/users/{user_id}/transactions` references (`ReferenceResponse{reference_type_id, reference_id, title, slug}`) be used to correlate a wallet debit to a specific shopping order/invoice?

### 31.4 Webhooks, rates, and terms

20. Which webhook event types exist for customer order paid/finalized and invoice payment status? What payload and `X-Signature` format are used? Is there a customer-scoped webhook subscription for third parties?
21. What are the exact rate limits for basket/invoice/order/wallet reads (HTTP 429 behavior, `Retry-After`, quotas), and may an agent poll `GET /v1/invoices/unpaid` during a user checkout session? What polling interval is acceptable?
22. Does Basalam's Terms of Service / developer agreement permit an AI agent to (a) guide a user through checkout and (b) initiate wallet payment on behalf of a consenting user via the documented API? What user-consent/audit requirements apply?
23. Is there an official partner/early-access program for shopping-agent purchase APIs (basket write, invoice create, wallet pay) that this project could apply to?

---

## 32. Final Technical Recommendation

1. **Choose Option 2 (API + Hybrid User Interaction) now, and pair it with Option 4 as an explicit statement of the current boundary for full automation.** This is the only architecture that (a) uses exclusively official documented contracts, (b) actually completes a real purchase paid from the user's own Basalam wallet in Basalam's official UI, and (c) verifies finalization rigorously through `GET /v1/customer-orders`.
2. **Do not implement or claim full API automation today.** The published Gateway contract (122 paths/167 operations/403 schemas, identical to the official developer portal spec), the official Python SDK, official developer docs, and official GitHub repositories contain **no** add-to-basket/checkout/invoice-create/order-create endpoint, and **no** verified wallet driver/semantics/response for `POST /v1/invoices/{invoice_id}/payments`. Any claim of full automation would require fabricating contracts, calling undocumented internal `/web/v1/order/*` endpoints, using the receiving-side `/v1/pay/*` gateway incorrectly, or misusing `/v1/users/{id}/expenses` — all prohibited.
3. **Keep the existing safety architecture and extend it, not replace it.** Preserve `PaymentService` (15-min bound confirmation, max amount, budget, attempt log before call, single attempt, no auto-retry, read-only verification), `AllowList` (documented endpoints only; keep excluding `/web/*`, `/expenses`, `/v1/pay/*`), `ManualCheckoutGateway` as the hybrid gateway, Java 17 + existing `WebServer`, and the React frontend. Add `OAuthSessionManager`, `PurchaseOrchestrator`, `InvoiceDetector` (defensive parsing), `OrderVerifier` (strict predicate), and `PurchasePanel` with explicit Persian UX. No new frameworks/DBs.
4. **Critical blockers to resolve with Basalam before enabling any real payment API call:** missing basket/address/shipping/coupon/invoice/order creation endpoints; unverified `pay_drivers.wallet` key, amount semantics, callback, response schema, idempotency/status, required scopes and third-party client eligibility; unclear invoice/basket response shapes; Rial/Toman unit confirmation; ambiguous role of `/expenses` and `amount_drivers.credit`; ToS/consent for agent-initiated wallet payment (detailed in §31).
5. **What is genuinely achievable right now (and should be built/demoed):** OAuth login, product validation, guided product→basket→checkout hand-off to official Basalam UI, read-only invoices/baskets detection and matching, wallet balance display, explicit final-amount confirmation, user-performed wallet payment in Basalam, and rigorous read-only verification of the resulting paid/finalized customer order. This fulfills the challenge's spirit («تمامی مراحل خرید… از طریق کیف پول… نهایی کند») with complete honesty about which clicks occur in Basalam's official UI and why.
6. **Crawling/scraping verdict:** BeautifulSoup/Requests is useful only for public SSR product-page enrichment via `__NEXT_DATA__` and cannot solve any missing purchase stage; Playwright/Selenium can technically automate the UI but are brittle, unsupported, and carry high security/ToS risk — not recommended as the primary architecture (at most an optional user-supervised prototype after explicit consent and never unattended payment).
7. **Next action owner:** engineering sends §31 questions to `developers@basalam.com`; in parallel starts Phase 1–3 of §28 with safe defaults (`CHECKOUT_MODE=manual`, `ENABLE_REAL_PAYMENT=false`, `MAX_PAYMENT_AMOUNT=0`, empty pay driver). Only if Basalam confirms the documented wallet driver/response/scope does Phase 4 enable the guarded `POST /v1/invoices/{id}/payments` path.

---

## Appendix A — Complete Local OpenAPI Operation Inventory (122 paths / 167 operations)

Source: `reports/openai_document.json` (identical to official `https://developers.basalam.com/docs/api/open-api/gateway` `[VERIFIED]`). All 167 operations are listed grouped by primary tag; paths with multiple operations (e.g., GET and POST on the same path, or GET/PATCH/PUT/DELETE variants) appear once per operation. Purchase-relevant entries are discussed in §8–§14.

### Appstore Payment (18)
- `DELETE /v1/discount-codes/{discount_code_id}`
- `GET /v1/discount-codes`
- `GET /v1/discount-codes/{discount_code_id}`
- `GET /v1/pay/methods`
- `GET /v1/pay/transactions`
- `GET /v1/pay/transactions/unverified`
- `GET /v1/pay/transactions/{hash_id}/inquiry`
- `GET /v1/plans`
- `GET /v1/plans/subscriptions`
- `GET /v1/plans/subscriptions/{subscription_id}`
- `PATCH /v1/discount-codes/{discount_code_id}`
- `PATCH /v1/plans/subscriptions/{subscription_id}/disable-auto-renew`
- `PATCH /v1/plans/subscriptions/{subscription_id}/extend`
- `POST /v1/discount-codes`
- `POST /v1/discount-codes/{discount_code_id}/activate`
- `POST /v1/discount-codes/{discount_code_id}/deactivate`
- `POST /v1/pay/pre-transactions`
- `POST /v1/pay/transactions/{hash_id}/verify`

### Banking (6)
- `DELETE /v1/users/{user_id}/bank-accounts/{bank_account_id}`
- `GET /v1/users/{user_id}/bank-accounts`
- `PATCH /v1/users/{user_id}/bank-accounts/{bank_account_id}`
- `POST /v1/users/{user_id}/bank-accounts`
- `POST /v1/users/{user_id}/bank-accounts/verify`
- `POST /v1/users/{user_id}/bank-accounts/verify-otp`

### Category (3)
- `GET /v1/categories`
- `GET /v1/categories/{category_id}`
- `GET /v1/categories/{category_id}/attributes`

### Chat (9)
- `DELETE /v1/chats`
- `DELETE /v1/chats/messages`
- `GET /v1/chats`
- `GET /v1/chats/unseen-count`
- `GET /v1/chats/{chat_id}/messages`
- `PATCH /v1/chats/messages`
- `POST /v1/chats`
- `POST /v1/chats/messages/forward`
- `POST /v1/chats/{chat_id}/messages`

### Chatbot (9)
- `DELETE /v1/bots/{token}/deleteWebhook`
- `GET /v1/bots/{token}/deleteWebhook`
- `GET /v1/bots/{token}/getMe`
- `GET /v1/bots/{token}/getWebhookInfo`
- `GET /v1/bots/{token}/logOut`
- `POST /v1/bots/{token}/deleteWebhook`
- `POST /v1/bots/{token}/getMe`
- `POST /v1/bots/{token}/getWebhookInfo`
- `POST /v1/bots/{token}/logOut`

### Discount (2)
- `DELETE /v1/vendors/{vendor_id}/discounts`
- `POST /v1/vendors/{vendor_id}/discounts`

### Explore (1)
- `POST /v1/users/{user_id}/vendor-stats`

### Order (7)
- `GET /v1/baskets`
- `GET /v1/baskets/products/{product_id}/status`
- `GET /v1/invoices/payable`
- `GET /v1/invoices/unpaid`
- `GET /v1/payments/{payment_id}/callbacks`
- `POST /v1/invoices/{invoice_id}/payments`
- `POST /v1/payments/{payment_id}/callbacks`

### OrderProcessing (11)
- `GET /v1/customer-orders`
- `GET /v1/customer-orders/items`
- `GET /v1/customer-orders/items/{item_id}`
- `GET /v1/customer-orders/{order_id}`
- `GET /v1/customer-orders/{order_id}/parcel-hints`
- `GET /v1/orders/stats`
- `GET /v1/vendor-parcels`
- `GET /v1/vendor-parcels/{parcel_id}`
- `GET /v1/vendors/me/addresses`
- `POST /v1/vendor-parcels/{parcel_id}/set-posted`
- `POST /v1/vendor-parcels/{parcel_id}/set-preparation`

### Product (16)
- `DELETE /v1/products/{product_id}/reminders`
- `GET /v1/batch-jobs/{job_id}/failed-items`
- `GET /v1/products`
- `GET /v1/products/{product_id}`
- `GET /v1/products/{product_id}/price-history`
- `GET /v1/products/{product_id}/shelves`
- `GET /v1/vendors/{vendor_id}/batch-jobs`
- `GET /v1/vendors/{vendor_id}/batch-jobs/count`
- `GET /v1/vendors/{vendor_id}/products`
- `GET /v2/products`
- `PATCH /v1/products/{product_id}`
- `PATCH /v1/products/{product_id}/variations/{variation_id}`
- `PATCH /v1/vendors/{vendor_id}/products/batch-updates`
- `POST /v1/products/{product_id}/reminders`
- `POST /v1/vendors/{vendor_id}/batch-jobs`
- `POST /v1/vendors/{vendor_id}/products`

### Search (1)
- `POST /v1/products/search`

### Shelve (6)
- `DELETE /v1/shelves/{shelve_id}`
- `DELETE /v1/shelves/{shelve_id}/products/{product_id}`
- `GET /v1/shelves/{shelve_id}/products`
- `POST /v1/shelves`
- `PUT /v1/shelves/{shelve_id}`
- `PUT /v1/shelves/{shelve_id}/products`

### Shipping (33)
- `DELETE /v1/shipping/carrier-rates/{carrier_rate_id}`
- `DELETE /v1/shipping/own-rates/{own_rate_id}`
- `DELETE /v1/shipping/profile-products/{product_id}`
- `DELETE /v1/shipping/profiles/{profile_id}`
- `DELETE /v1/shipping/zones/{zone_id}`
- `GET /v1/shipping/carrier-rates/{carrier_rate_id}`
- `GET /v1/shipping/locations`
- `GET /v1/shipping/own-rates/delivery-estimates`
- `GET /v1/shipping/own-rates/{own_rate_id}`
- `GET /v1/shipping/profile-products`
- `GET /v1/shipping/profile-products/{product_id}/free-shipping-rules`
- `GET /v1/shipping/profile-products/{product_id}/shipping-info`
- `GET /v1/shipping/profile-strategy`
- `GET /v1/shipping/profiles`
- `GET /v1/shipping/profiles/{profile_id}`
- `GET /v1/shipping/profiles/{profile_id}/products`
- `GET /v1/shipping/profiles/{profile_id}/zones`
- `GET /v1/shipping/profiles/{profile_id}/zones/unrecovered-locations`
- `GET /v1/shipping/vendor-carriers`
- `GET /v1/shipping/zones/{zone_id}`
- `GET /v1/shipping/zones/{zone_id}/carrier-rates`
- `GET /v1/shipping/zones/{zone_id}/own-rates`
- `PATCH /v1/shipping/carrier-rates/{carrier_rate_id}`
- `PATCH /v1/shipping/profile-products/free-shipping-rules`
- `PATCH /v1/shipping/profiles/{profile_id}`
- `PATCH /v1/shipping/zones/{zone_id}`
- `POST /v1/shipping/profiles`
- `POST /v1/shipping/profiles/{profile_id}/products`
- `POST /v1/shipping/profiles/{profile_id}/zones`
- `POST /v1/shipping/zones/{zone_id}/carrier-rates`
- `POST /v1/shipping/zones/{zone_id}/own-rates`
- `PUT /v1/shipping/own-rates/{own_rate_id}`
- `PUT /v1/shipping/profile-strategy`

### Story (13)
- `DELETE /v1/reels/{reel_id}`
- `GET /v1/feeds/hashtags`
- `GET /v1/reels/categories`
- `GET /v1/reels/discovery`
- `GET /v1/reels/search`
- `GET /v1/stories/discovery`
- `GET /v1/users/me/reels`
- `GET /v1/users/me/stories`
- `GET /v1/users/{user_id}/reels`
- `POST /v1/reels`
- `POST /v1/reels/{reel_id}/likes`
- `POST /v1/stories`
- `PUT /v1/reels/{reel_id}`

### Upload (1)
- `POST /v1/files`

### User (6)
- `GET /v1/users/me`
- `PATCH /v1/users/{user_id}/verification-requests`
- `POST /v1/users/{user_id}/mobile-change-confirmations`
- `POST /v1/users/{user_id}/mobile-change-requests`
- `POST /v1/users/{user_id}/mobile-verification-confirmations`
- `POST /v1/users/{user_id}/mobile-verification-requests`

### Vendor (6)
- `GET /v1/vendors/{vendor_id}`
- `PATCH /v1/vendors/{vendor_id}`
- `PATCH /v1/vendors/{vendor_id}/status`
- `POST /v1/users/{user_id}/vendors`
- `POST /v1/vendors/{vendor_id}/mobile-change-confirmations`
- `POST /v1/vendors/{vendor_id}/mobile-change-requests`

### Wallet (7)
- `DELETE /v1/users/{user_id}/expenses/by-ref/{reason_id}/{reference_id}`
- `DELETE /v1/users/{user_id}/expenses/{expense_id}`
- `GET /v1/users/{user_id}/expenses/by-ref/{reason_id}/{reference_id}`
- `GET /v1/users/{user_id}/expenses/{expense_id}`
- `GET /v1/users/{user_id}/transactions`
- `POST /v1/users/{user_id}/balance`
- `POST /v1/users/{user_id}/expenses`

### Webhook (12)
- `DELETE /v1/customers/webhooks`
- `DELETE /v1/webhooks/{webhook_id}`
- `GET /v1/customers/webhooks`
- `GET /v1/webhooks`
- `GET /v1/webhooks/customers`
- `GET /v1/webhooks/events`
- `GET /v1/webhooks/services`
- `GET /v1/webhooks/{webhook_id}/logs`
- `PATCH /v1/webhooks/{webhook_id}`
- `POST /v1/customers/webhooks`
- `POST /v1/webhooks`
- `POST /v1/webhooks/services`

Tag operation counts sum to 18+6+3+9+9+2+1+7+11+16+1+6+33+13+1+6+6+7+12 = **167 operations**. These occupy **122 unique paths** in the Gateway document (multiple operations share a path where a path supports more than one HTTP method or tag group, e.g., `/v1/payments/{payment_id}/callbacks` GET+POST, or shipping profile/rate resources with GET/PATCH/DELETE). `[VERIFIED]`

---

## Appendix B — Sources and Evidence Index

### Official Basalam sources (accessed 2026-12-30, read-only)
- Developer docs quick start: https://developers.basalam.com/docs/quick-start
- Scopes: https://developers.basalam.com/docs/scopes
- Services: https://developers.basalam.com/docs/services
- Wallet service: https://developers.basalam.com/docs/services/wallet
- FAQ: https://developers.basalam.com/docs/faq
- Python SDK auth: https://developers.basalam.com/docs/sdk/python/auth
- Python SDK order: https://developers.basalam.com/docs/sdk/python/order
- Python SDK order processing: https://developers.basalam.com/docs/sdk/python/order-processing
- Python SDK wallet: https://developers.basalam.com/docs/sdk/python/wallet
- API gateway reference page: https://developers.basalam.com/docs/api/gateway (embeds `/docs/api-reference/gateway.html`)
- Official Gateway OpenAPI 3.1 spec: https://developers.basalam.com/docs/api/open-api/gateway (122 paths / 167 ops / 403 schemas; identical to `reports/openai_document.json`)
- Official Core OpenAPI 3.1 spec: https://developers.basalam.com/docs/api/open-api/core (45 paths / 135 schemas; no order/basket/invoice/payment/wallet)
- Appstore payment intro: https://developers.basalam.com/docs/payment/introduction
- Appstore payment quick start: https://developers.basalam.com/docs/payment/quick-start
- Appstore payment architecture: https://developers.basalam.com/docs/payment/architecture
- Appstore payment FAQ: https://developers.basalam.com/docs/payment/faq
- Official MCP server docs: https://developers.basalam.com/docs/mcp
- Payment gateway launch blog: https://developers.basalam.com/docs/blog/posts/payment-gateway-launch

### Official GitHub sources
- Organization: https://github.com/basalam
- OpenAPI docs repo (OAuth SSO/token docs + product create): https://github.com/basalam/openapi-docs
- Official Python SDK (OpenAPI data per service, client, docs): https://github.com/basalam/python-sdk (PyPI `basalam-sdk` 1.2.0)
- Official PHP SDK: https://github.com/basalam/php-sdk
- Backbone API model library: https://github.com/basalam/backbone-api
- Frontend utilities: https://github.com/basalam/achar-js
- Third-party unofficial SDK (not authoritative): https://github.com/ialireza/basalam-sdk

### Public Basalam website observations (unauthenticated read-only)
- Home: https://basalam.com/
- Product page example: https://basalam.com/p/24643535 → 301 → https://basalam.com/parsaline/product/24643535 (`__NEXT_DATA__` product JSON)
- Search redirect: https://basalam.com/search?q=... → 301 → `/s?q=...` (CSR shell)
- Public route probes: `/cart`, `/cart/payment`, `/cart/shipping`, `/cart/address/`, `/account`, `/orders`, `/checkout`, `/wallet`, `/account/wallet`
- Public Next.js JS chunks under `/charsou-assets/unified/_next/static/chunks/` (internal order/payment wrappers analyzed as evidence only)

### Local project artifacts examined (read-only)
- `reports/openai_document.json` — local OpenAPI 3.1 spec (verified identical to official Gateway spec)
- `reports/PURCHASE_WORKFLOW_MASTER_BLUEPRINT.md` — prior blueprint revalidated in §3
- `reports/API_REPORT.md`, `reports/PHASE0_REPORT.md`, `reports/M7_LIVE_EVALUATION_RESULTS.md` — prior context
- `src/main/java/com/basalam/{agent,basalam,checkout,config,web}/**`, `src/main/java/com/basalam/model/**`
- `frontend/src/{App.tsx,components/ProductCard.tsx,hooks/useShoppingAgent.ts,services/purchaseApi.ts}`
- `src/test/resources/fixtures/{balance,invoices_unpaid,invoices_payable,customer_orders,shipping_info}.json` (synthetic fixtures, not contract evidence)

### Research limitations
- No authenticated live API calls were made; no access token was used; prior Phase 0 live probes timed out/required `BASALAM_TOKEN`. Consequently, response shapes for endpoints whose spec schema is `{}` (baskets, invoices, payment 200, callbacks) remain `[UNVERIFIED]` and must be verified in Phase 0/2 with a real user token read-only or by asking Basalam.
- No real purchases or payment calls were performed; `/expenses`, internal `/web/v1/order/*`, and `/v1/pay/*` were not invoked.
- No existing code, configuration, frontend, tests, fixtures, or other reports were modified; only this single Markdown report was created.



