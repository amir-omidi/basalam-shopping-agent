# Basalam Checkout Experiment Report

- **Date:** 2026-12-30
- **Lab:** `research-lab/basalam-checkout/` (disposable, isolated, zero external dependencies)
- **Overall result:** **`PARTIALLY FEASIBLE`**
- **Live execution:** None. No live read-only or state-changing Basalam request was made; no real payment or Spend Credit operation was executed.

### Evidence labels used in this report

| Label | Meaning |
|---|---|
| `VERIFIED FACT` | Directly supported by the local official OpenAPI/SDK documents or deterministic local test behavior such as the hard safety guard. |
| `SOURCE OBSERVATION` | Read from downloaded public frontend JavaScript bundles. This is evidence of client code, not proof of current server behavior. |
| `MOCK TEST RESULT` | Observed against the local synthetic `127.0.0.1` mock server in this lab. |
| `LIVE READ-ONLY RESULT` | An authenticated read-only live result. **None exists in this report.** |
| `INFERENCE` | A reasoned conclusion that is not directly proven. |
| `UNVERIFIED` | Not tested, not documented, or cannot be established safely from available evidence. |

---

## 1. Executive Summary

The three stages of an autonomous Basalam marketplace purchase are **not fully verified**. The internal website API surface is rich and source-observable, and its request/response contracts can be exercised through the isolated mock lab, but the key live state transitions remain unproven.

| Stage | What the evidence establishes | Classification / evidence | What is missing |
|---|---|---|---|
| 1. Add product to basket | The internal frontend wrapper defines `POST /web/v1/order/basket/item?light=<bool>` with `{productId, quantity, variationId}` (and related read/batch/delete endpoints). The local mock contract passes. | `SOURCE OBSERVATION`; `MOCK TEST RESULT`; `VERIFIED_WITH_MOCK` for the contract; production behavior `NOT_VERIFIED` | No authenticated live read-only check and no authorized live add-to-basket test. Server duplicate, inventory, variation, and quantity behavior is `UNVERIFIED`. |
| 2. Convert basket to payable invoice | Factor creation/items and invoice read/payment endpoints are source-observed and mock-tested. The cart hook reads an **already existing** `invoiceId` or the basket. | `SOURCE OBSERVATION`; `MOCK TEST RESULT`; end-to-end conversion `NOT_VERIFIED` | No downloaded bundle call was found that converts the active basket or a factor into a payable invoice. Basket item, factor, factor.order, invoice, and customer-order ID linkage remains `UNVERIFIED`. |
| 3. Pay with buyer wallet and verify finalized order | Internal payment-driver discovery, wallet payload construction, mixed-payment payload construction, callback URLs, and payment-result routes are source-observed. The internal and official schemas are mock-tested. Official customer-order read endpoints are documented and mock-tested with `paid_at` and `amount`. | Internal payment: `SOURCE_OBSERVED_BUT_UNDOCUMENTED`; lab contracts: `MOCK_TESTED_ONLY`; real wallet payment and settlement: `NOT_VERIFIED` | No real payment was made and none is allowed by this lab. The official wallet driver key is undocumented. No live final order or invoice-to-order linkage was observed. |

**Summary of executed work**

- `npm test`: **15 tests passed, 0 failed** (`MOCK TEST RESULT` plus deterministic safety checks).
- `npm run research:mock`: **28 mock operations and 28 local exchanges**, all against `127.0.0.1`; synthetic credential redaction checks were false/false (no synthetic auth value persisted).
- `RESEARCH_MODE=live-read-only` with no credentials: skipped with `SKIPPED_MISSING_CREDENTIALS` and **zero** network attempts.
- No production source, configuration, dependency, or allowlist was modified. No commit was created.
- No official isolated sandbox was identified in the local documentation snapshot; all payment and Spend Credit checks were therefore mock-only.

**Overall answer:** **`PARTIALLY FEASIBLE`** — endpoint contracts are well supported by source and mock evidence, but the full autonomous purchase pipeline is not live-verified and the basket/factor → payable-invoice transition is missing from observed source.

---

## 2. Exact Research Environment and Isolation Confirmation

### Environment

| Item | Value |
|---|---|
| Repository | `C:\Users\Amirhossein\IdeaProjects\basalam-shopping-agent` |
| Platform | Windows, PowerShell |
| Runtime | Node.js `v22.15.1` |
| Lab runtime dependencies | None; built-in `node:http`, `fetch`, `node:test`, `node:fs` |
| Lab module mode | `"type": "module"` in `research-lab/basalam-checkout/package.json` |
| Default mode | `mock` (`RESEARCH_MODE` absent or empty defaults to `mock`) |
| Allowed modes | `mock`, `live-read-only` only |
| Live host allowlist | `services.basalam.com`, `order-stage-1.basalam.com`, `openapi.basalam.com` |
| Mock host allowlist | `127.0.0.1`, `localhost` only |
| Request timeout | 15,000 ms |
| Retry behavior | None; no retry loop exists; redirects are not followed |
| Credential loading | Environment variables only; `.env` is never auto-loaded; `.env.example` contains no secrets |

### Source evidence read (not runtime dependencies)

The following downloaded public frontend bundles were inspected as read-only `SOURCE OBSERVATION` evidence from the temporary workspace outside the repository (63 downloaded JS files; no production file was imported or modified):

- `86432-ddbdeb88e7052c5e.js` — module `42530`, internal `/web/v1/order/*` API wrappers.
- `68802-7cd70a7979567f58.js` — cart hook, payment payload builder module `40923`, driver enums/normalizer, payable/unpaid hooks.
- `46736-273b5142b56d47e4.js` — factor payment hook module `42512`, driver fallback, result redirect, factored hooks `99004` and `85529`.
- `18346.744205a3c22bf71a.js` — chat factor creation flow.
- `71536-d5f268db39931bb1.js` — axios clients, base URLs, auth and client-info interceptors (module `77420` exports the internal base URLs).
- Local official OpenAPI snapshot: `reports/openai_document.json` (untouched).
- Official documentation and Python SDK snapshots in the temporary workspace were read for wallet, Spend Credit, payment, and customer-order contracts (untouched); no official sandbox endpoint was established from them.

No credential material from the bundles was copied, printed, or used. One unrelated hardcoded token appeared in a bundle; it was not copied into the lab, report, or results, and the lab logger redacts JWT-shaped strings and sensitive fields.

### Isolation confirmation

- All experimental files are under `research-lab/basalam-checkout/`; the only other untracked paths are the two pre-existing reports that were already present before this lab was created.
- No file under `src/main`, `src/test`, or `frontend/src`, and no production config, `.env`, Maven/build file, test fixture, or allowlist was edited.
- The lab does not import or connect to `ShoppingAgent`, `PaymentService`, `HttpBasalamApi`, `WebServer`, or any production module. It is independently executable with Node.js 22 and has zero external packages.
- `git grep` over the tracked tree found **no references** to `research-lab` or `basalam-checkout`.
- Latest commit remains `6e39bcc`; `git diff --stat` is empty. No commit was created.
- `git status --short` at verification time:

```text
?? reports/PURCHASE_WORKFLOW_MASTER_BLUEPRINT.md
?? reports/PURCHASE_WORKFLOW_RESEARCH_V2.md
?? research-lab/
```

- The two pre-existing untracked reports were not modified.
- Deletion is self-contained:

```powershell
Remove-Item -Recurse -Force research-lab/basalam-checkout
```

Deleting that directory removes every experimental source file, fixture, result, test, and this report; no production cleanup or dependency removal is needed.

### Implemented safety properties

`src/common/http-client.js` enforces:

1. Mode must be `mock` or `live-read-only`; anything else throws `INVALID_RESEARCH_MODE`.
2. Mock mode requires an explicit loopback `mockBaseUrl`; live hosts are rejected in mock mode.
3. Live mode validates the full URL against the explicit host allowlist, rejects path tricks such as `//evil.example`, rejects URL credentials, and forbids request bodies on GET.
4. In `live-read-only`, **every** live `POST`, `PUT`, `PATCH`, or `DELETE` throws `LIVE_STATE_CHANGING_BLOCKED` before `fetch` is called. There is no override flag or environment variable; an accidental caller option such as `allowLiveWrites: true` is ignored. This applies even to semantically read-only POSTs such as `/v1/users/{id}/balance`.
5. Redirects use manual handling and any 3xx response throws `REDIRECT_BLOCKED`.
6. No retry loop exists; an HTTP 500 is returned/thrown once without a second request.
7. Logs and result records redact `Authorization`, `Cookie`, `Set-Cookie`, CSRF/XSRF, token, secret, password, API-key, query-secret, and JWT patterns recursively. `writeResults()` redacts again before writing.

---

## 3. Basket Endpoint Investigation

### Track A classification

- Basket request/response **contract source support:** `VERIFIED_FROM_SOURCE` only in the sense of source-observed wrapper definitions; the full live contract is not a `VERIFIED FACT`.
- Basket contract exercised in this lab: `VERIFIED_WITH_MOCK` (`MOCK TEST RESULT`).
- Live read-only basket behavior: **not performed** — no `VERIFIED_LIVE_READ_ONLY` result exists; status is `NOT_VERIFIED` / `UNVERIFIED`.
- Live add-to-basket: **not allowed and not performed**; status is `UNVERIFIED`.

### Exact internal basket methods (source-observed)

From module `42530` in bundle `86432-ddbdeb88e7052c5e.js`, with base `https://services.basalam.com` (unless noted):

| Operation | Method and path | Query / body observed | Notes |
|---|---|---|---|
| Read basket | `GET /web/v1/order/basket` | optional query; runner used `refresh=true&source_page=basket` | Local mock returns 200 JSON basket. |
| Basket summary | `GET /web/v1/order/basket/summary` | none | Mock-tested. |
| Basket items | `GET /web/v1/order/basket/items` | none | Wrapper observed. |
| Basket item echo | `GET /web/v1/order/basket/items/echo` | none | Wrapper observed; not exercised. |
| Add one item | `POST /web/v1/order/basket/item?light=<bool>` | body `{ "productId": <int>, "quantity": <int, default 1>, "variationId": <int or null, default null> }` | `MOCK TEST RESULT`: 200 returned added item object with an `id`; live schema is `UNVERIFIED`. |
| Add batch | `POST /web/v1/order/basket/items?light=<bool>` | body `{ "items": [...], "type": "default" }` | `MOCK TEST RESULT`: 200 returned `{items, type}`. |
| Delete item | `DELETE /web/v1/order/basket/item/{id}` | path id | `MOCK TEST RESULT`: 200 returned `{id, deleted}`. |
| Echo create/update | `POST` / `PATCH /web/v1/order/basket/items/echo` | caller-defined | Wrapper observed; not exercised. |
| Inactive items | `GET`, `PUT`, `DELETE /basket/inactive-items` on `https://order-stage-1.basalam.com` | separate host and path set | Wrapper observed; not exercised. |
| Re-add inactive item | `POST /basket/inactive-items/{id}/add-to-cart` on `order-stage-1` | path id | Wrapper observed; not exercised. |

### Identity and session fields

- **`productId`:** required positive integer in the add-item body (`SOURCE OBSERVATION`; enforced by the lab builder and mock).
- **`quantity`:** integer; source wrapper defaults it to `1` and forwards it (`SOURCE OBSERVATION`; mock validates positive integer).
- **`variationId`:** integer or `null`; source wrapper defaults it to `null` (`SOURCE OBSERVATION`; mock validates).
- **Basket item id:** obtained from the basket read response `items[].id` (`SOURCE OBSERVATION` usage; mock returned synthetic `501` initially and `502` after add). The add-item body does not carry a basket item id.
- **Auth/session:** implicit in the request's first-party session (Bearer plus browser cookies in source); there is no user id in the add-item body. See section 7.
- **Internal response casing:** the source axios response interceptor unwraps `e.data` and camelizes keys (`SOURCE OBSERVATION`, bundle `71536`). Internal fixtures therefore use camelCase (`itemCount`, `payableAmount`, `deliveryMethod`). Whether the raw wire response is camelCase is `UNVERIFIED`; the mock returns the fixture directly.

### Expected response and handling

The source wrapper does not publish a typed response schema. In the lab mock, a successful add returns HTTP 200 with the synthetic added item (for the runner: `id: 502`, `productId: 10001`, `variationId: 20001`, `quantity: 2`, `price: 100000`, `totalPrice: 200000`, `isAvailable: true`, `stock: 5`). A basket read after the mock add showed two items with ids `[501, 502]` (`MOCK TEST RESULT`). The live success status, exact response body, and error body are `UNVERIFIED`.

### Duplicate, variation, inventory, unavailable, and quantity handling

All of the following are server-behavior questions not answered by the client wrappers or by a synthetic mock:

| Behavior | Evidence status | Detail |
|---|---|---|
| Duplicate items | `UNVERIFIED` | Source wrappers do not document whether the server merges duplicate product/variation rows. The mock appended a second row; that is a mock convenience, not production behavior. |
| Variations | `UNVERIFIED` | The body forwards `variationId`, defaulting to `null`; server variation validation/selection rules are not observed. |
| Inventory/stock | `SOURCE OBSERVATION` for UI only; server `UNVERIFIED` | The frontend disables/displays no-stock state using `stock`/`canAddToCart` checks; exact server rejection response for out-of-stock adds is not observed. |
| Unavailable/inactive items | `SOURCE OBSERVATION` of separate endpoints; behavior `UNVERIFIED` | Inactive items use the `order-stage-1.basalam.com` `/basket/inactive-items` paths. Exact activation/response semantics were not tested. |
| Quantity limits | `UNVERIFIED` | The wrapper defaults quantity to 1 and forwards it; max/step and server clamping are not observed. |
| Errors | `UNVERIFIED` | Source fixtures/wrappers suggest basket-level `errors` fields exist, but live error codes and stock/variation failures were not observed. |

The local mock tests only the request shape and basic state transitions; passing a mock test does **not** prove these production business rules.

### Comparison: internal basket vs official `GET /v1/baskets`

| Aspect | Internal `/web/v1/order/basket` (`SOURCE OBSERVATION` + mock) | Official `GET /v1/baskets` (`VERIFIED FACT` from local OpenAPI/SDK snapshot + mock) |
|---|---|---|
| Host | `services.basalam.com` | `openapi.basalam.com` |
| Purpose | First-party website API, read and write wrappers | Official gateway read endpoint |
| Add-to-basket | `POST /web/v1/order/basket/item` and batch endpoint observed | **No official add-to-basket endpoint was found in the local OpenAPI snapshot** |
| Query | optional parameters (mock used `refresh`, `source_page`) | `refresh` boolean default `false`; `source_page` enum |
| Key casing/model | camelCase after source interceptor; mock fields `itemCount`, `deliveryMethod`, `payableAmount`, `optionCode`, `serviceFee`, `items` | `BasketResponse` snake_case fields: `id`, `item_count`, `show_recipient_mobile`, `delivery_method`, `costs`, `errors`, `error_count`, `coupon`, `option_code`, `address`, `origins`, `vendors` |
| `payableAmount` | Present in internal fixture and source payment builder reads `cart.payableAmount` | Not declared on the official `BasketResponse` model in the local snapshot |
| Local mock comparison | Both mock responses carried synthetic id `7001` and total grand `250000`; `MOCK TEST RESULT` reported same id and same total only for fixtures | `UNVERIFIED` whether the live APIs actually return the same basket id or the same cost values |

**Conclusion:** Internal and official basket APIs overlap for read operations but are not equivalent: the internal API exposes write wrappers and camelCase frontend fields, while the official local snapshot has no add-to-basket endpoint and uses snake_case SDK models. Same-id behavior was only a synthetic mock observation.

---

## 4. Invoice / Factor Investigation

### Track B classification

- Source-observed endpoint wrappers and fields: `SOURCE OBSERVATION`.
- Mock-tested contracts: `VERIFIED_WITH_MOCK` / `MOCK TEST RESULT`.
- End-to-end conversion from basket or factor to payable invoice: `NOT_VERIFIED`.
- Creation of a customer order and link to an invoice: `NOT_VERIFIED`.
- No live GET or state-changing checkout call was executed.

### Observed checkout flows

From bundle `68802` (cart hook and payment builder) and bundle `46736` (factored hooks):

1. **Active cart/checkout path:** the hook selects `query.invoiceId || defaultInvoiceId`.
   - If an invoice id is present: `GET /web/v1/order/invoice/{id}`.
   - Otherwise: `GET /web/v1/order/basket`.
   - The hook then proceeds to cart payment using the existing cart/invoice id; it does not call `POST /web/v1/order/factors` in the downloaded cart chunks (`SOURCE OBSERVATION`).
2. **Address and shipping step:**
   - `GET /web/v1/order/address` reads addresses.
   - `POST`/`PUT`/`DELETE /web/v1/order/address` and `PUT /web/v1/order/address/{id}` are wrapper-level address mutations (not exercised).
   - `PUT /web/v1/order/basket/address` with `{addressId}` (`SOURCE OBSERVATION`).
   - `PUT /web/v1/order/basket/delivery-method` with `{deliveryMethod}` (`SOURCE OBSERVATION`).
   - `GET /web/v1/order/basket/shipping-rates` and `PUT /web/v1/order/basket/shipping-rates` (`SOURCE OBSERVATION`); the exact production selection body was not extracted, so the lab mock used an illustrative `{rateId, deliveryMethod}` and labels that shape `UNVERIFIED`.
   - Coupon and order-note wrappers exist (`/factors/coupon`, coupon/Pro-coupon/order-note endpoints in module `42530`); they were not tested and their fee/discount effects are `UNVERIFIED`.
3. **Chat/factor creation path (separate from cart checkout in downloaded source):**
   - `POST /web/v1/order/factors` with `{userId, vendorId}` creates a factor and returns an object with `id` (`SOURCE OBSERVATION`; module `42530` wrapper `ay`, flow in bundle `18346`).
   - `POST /web/v1/order/factors/items` with `{factorId, type: "default", items: [{quantity, product_id, variation_id}]}` adds items and returns factor data including `costs.total.grand` (`SOURCE OBSERVATION`; mock-tested).
   - Bundle `18346` then sends a chat message shaped as `{messageType: "factor", content: {entityId: factorId}}` (`SOURCE OBSERVATION`; not a server API call in this lab).
   - `GET /web/v1/order/factors/{id}` reads factor detail with `.id`, `.order`, `.status.code` (`SOURCE OBSERVATION`; mock-tested).
   - Other observed factor wrappers: `DELETE /factors/{id}`, `DELETE /factors/{id}/items`, `POST` and `DELETE /factors/coupon`, `PUT /factors/address`, `POST /factors/{factorId}/payment`, `POST /factors/method` (`SOURCE OBSERVATION`; only create, add-items, get, and payment were exercised in mock).
4. **Factor payment path:** factor hook module `42512` loads factor detail, uses `factor.order` as the cart-like payment source, builds a payment body, constructs the factor result callback, and calls `POST /web/v1/order/factors/{factorId}/payment`. It reads `{url}` and sets `window.location.href = url` (`SOURCE OBSERVATION`; mock envelope tested).
5. **Invoice read/payment path:**
   - `GET /web/v1/order/invoice/payable`
   - `GET /web/v1/order/invoice/unpaid`
   - `GET /web/v1/order/invoice/{id}`
   - `GET /web/v1/order/invoice/{id}/payment-drivers`
   - `POST /web/v1/order/invoice/{id}/payment`
   - `DELETE /web/v1/order/invoice/{id}`
   These wrappers are source-observed in module `42530`; the read/list/driver/payment paths were mock-tested.

### Distinguishing the four objects/events

**Important:** the following are distinct. The lab does not claim that any one automatically implies another.

| Concept | Source-observed API/evidence | What it establishes | What remains `UNVERIFIED` / `NOT_VERIFIED` |
|---|---|---|---|
| **Creating a factor** | `POST /web/v1/order/factors` `{userId, vendorId}`, then `POST /web/v1/order/factors/items` `{factorId, type: "default", items: [...]}`; mock returned factor id `9001`, status code `7` (`UNPAID`), nested `order.id: 9002`, `costs.total.grand: 250000` | A factor entity can be created/read through these source-observed wrappers; the chat flow associates a factor with a `messageType: "factor"` message. | Does creating a factor create or mark payable an invoice? Does it create a customer order? Does `factor.order.id` equal an invoice id or a customer-order id? **All `UNVERIFIED`.** |
| **Creating an invoice** | No create-invoice call was found in the downloaded bundles. Downloaded code only reads existing invoice ids (`GET /invoice/{id}`, `/invoice/payable`, `/invoice/unpaid`) and pays by invoice id. | Invoice read/payment endpoints exist and address an invoice id. | The server-side action/endpoint that creates an invoice from basket or factor is missing from observed source. **`NOT_VERIFIED`.** |
| **Making an invoice payable** | Only `GET /web/v1/order/invoice/payable` is observed; it is a list read. No observed request marks an unpaid invoice payable. | A payable-invoice list endpoint is source-observed and mock-tested. | Exact transition from basket/factor/unpaid state to payable state, and whether the server does it implicitly, is **`NOT_VERIFIED`**. |
| **Creating a customer order** | Official `GET /v1/customer-orders` and `GET /v1/customer-orders/{order_id}` expose `amount`, `paid_at`, `created_at`, `customer`, `parcels`, etc. No internal order-creation call is observed. | Customer order read endpoints and documented fields exist; mock returned synthetic order `8001` with `paid_at` set. | The event that creates a customer order after payment, and the ID link from invoice/factor to customer order, are **`NOT_VERIFIED`**. |

### Entity and ID relationships

- **Basket item id:** from `GET /web/v1/order/basket` -> `items[].id` (`SOURCE OBSERVATION` + mock).
- **Factor id:** from `POST /web/v1/order/factors` -> `id` (`SOURCE OBSERVATION` + mock `9001`).
- **Factor `order.id`:** nested in factor detail/response (`factor.order.id`; mock `9002`). It is **not** proven to be an invoice id.
- **Invoice id:** returned by invoice list/detail and used in invoice payment paths (mock fixture `7002`).
- **Customer order id:** official customer-order endpoints (mock `8001`), with `hash_id` as a separate field.
- **Relationship:** because the lab intentionally uses unrelated synthetic IDs (`9001`, `9002`, `7002`, `8001`), those fixtures are not evidence of a link. No downloaded bundle was found that maps a basket item or factor to a payable invoice id, or maps an invoice id to a customer order id. All relationships are `UNVERIFIED`.

### Factor status and payment-method enums (`SOURCE OBSERVATION`)

Factor status codes observed in the frontend:

```text
CANCEL=1, PAID=2, PAYMENT_WAITING=3, BANK_WAITING=4,
INVALID=5, EXPIRED=6, UNPAID=7
```

Factor payment-method enum observed in the frontend:

```text
CART_TO_CART=0, GATEWAY=1, WALLET=2
```

These are source-observed client constants. Their live server semantics beyond the names/numbers are `UNVERIFIED`.

### Fees, discounts, and final payable amount

- The internal payment builder uses `cart.payableAmount` as the payable amount, `cart.credit` for the wallet credit display/selection, and `serviceFee` with `{applied, amount}`; when `serviceFee.applied` is true, the source includes the service-fee object under top-level snake_case `service_fee` (`SOURCE OBSERVATION`).
- The factor flow source references `costs.total.grand` as the factor grand total (`SOURCE OBSERVATION`).
- The mock fixtures model `costs.products`, `costs.delivery`, and `costs.total` with `base`, `discount`, `credit`, and `grand`, and expose `payableAmount` at the cart/invoice root. Those subfields are fixture shapes for contract testing; the exact live cost schema and how shipping, service fees, coupons, and discounts roll into `payableAmount` are `UNVERIFIED`.
- The mock factor/cart totals were internally consistent (`products.grand 240000 + delivery.grand 10000 = total.grand 250000 = payableAmount 250000`), but that is a `MOCK TEST RESULT`, not proof of live fee calculation.

### Comparison: official invoice endpoints

From the local official OpenAPI snapshot/SDK:

| Official endpoint | Requirements / parameters | Response documentation |
|---|---|---|
| `GET /v1/invoices/payable` | `page` and `per_page` required (mock used `page=1`, `per_page=20`) | Response schema is `{}` in the local OpenAPI snapshot; exact body shape is `UNVERIFIED`. Mock returned an illustrative `{data: [...], pagination: ...}`. |
| `GET /v1/invoices/unpaid` | optional `invoice_id`, `status` enum `saleable`, `payable`, `unpaid`, `page=1`, `per_page=20`, `sort=DESC` | Response schema is `{}`; mock returned an illustrative list with `status: "unpaid"`. |
| `POST /v1/invoices/{invoice_id}/payments` | See section 5; documented request envelope | 200 response schema is `{}`; wallet driver key not documented. |

No official basket→factor→payable-invoice conversion endpoint was found in the local OpenAPI snapshot. Official payable/unpaid reads are mock-tested at the parameter and illustrative-envelope level only; live response bodies and ID alignment with internal invoices are `UNVERIFIED`.

**Conclusion for Track B:** factor creation/items and invoice read/payment contracts can be mocked, but the exact conversion that makes a real payable invoice is not established. No attempt was made to perform any basket/address/shipping/factor/invoice mutation live. This is the main missing checkout experiment.

---

## 5. Wallet Payment Investigation

### Track C classifications and required labels

| Scope | Classification | Evidence |
|---|---|---|
| Official payment/balance **request schema envelope** | `OFFICIALLY_DOCUMENTED_AND_VERIFIED` at the schema level only | Local OpenAPI snapshot/SDK plus mock schema tests validate the documented envelopes. This does **not** verify official wallet behavior or live success. |
| Internal invoice/factor payment, driver discovery, wallet builder, driver enums, callbacks | `SOURCE_OBSERVED_BUT_UNDOCUMENTED` | Downloaded frontend bundles; no official documentation for these internal endpoints. |
| Driver normalization, amount selection, wallet/partial/vendor/gold/SALAMPAY/OTHER payloads, internal vs factor envelope, official envelope, balance, Spend Credit mock | `MOCK_TESTED_ONLY` | `MOCK TEST RESULT` against `127.0.0.1` only. |
| Real wallet payment, wallet debit, invoice settlement, finalized order, live driver eligibility, official wallet driver key | `NOT_VERIFIED` | No real payment operation was allowed or executed; no sandbox was identified. |

### Payment-driver discovery

- **Internal request:** `GET /web/v1/order/invoice/{id}/payment-drivers?utm=<optional>` (`SOURCE OBSERVATION`; module `42530` `sN`, hook module `68802`).
- **Local mock:** `GET /web/v1/order/invoice/7002/payment-drivers?utm=research-lab` returned HTTP 200 with synthetic `drivers: { main: [...], more: [...], modal: [...] }` (`MOCK TEST RESULT`).
- **Normalizer:** expects either `{drivers: {main, more, modal}}` or a direct `{main, more, modal}` shape. Each driver is mapped to `{...driver, id: Number(id), order: index, placement, paymentType, name}`; `name` is a mapped source-observed label or `String(id)` (`SOURCE OBSERVATION`).
- **Fallback:** when payment-method discovery errors and `main` is empty, the source falls back to a gateway driver (`id: 1`, payment type `cash`, title online) (`SOURCE OBSERVATION`; mock-tested).
- **Separate SalamPay endpoint:** source also references `GET /web/v1/salam-pay/public-api/clients/1/drivers` (`SOURCE OBSERVATION`; not exercised).
- **Mock discovery result:** main drivers normalized to wallet id `2`, cash/gateway id `1`, vendor_balance id `8`; more had SalamPay id `7`/`payLines` (`MOCK TEST RESULT`). These were synthetic fixture ids, not a live account's eligible drivers.

### Payment-type string and numeric driver representations (`SOURCE OBSERVATION`)

| Frontend payment type | Numeric driver id observed | Frontend internal `payDrivers` representation |
|---|---|---|
| `WALLET` (`wallet`) | `2` (BARGHMAN_INSTALLMENT also maps to wallet id `2` in source) | `wallet: { amount: t }`; optional `onlinePayment` remainder if `payable - t > 0`. |
| `VENDOR_BALANCE` (`vendor_balance`) | `8` | `vendor_balance: { amount: t }` when `t` is non-zero; `onlinePayment: { amount: payable - t }` when a remainder exists. |
| `GOLD` (`gold`) | `1001` | Always adds `wallet: { amount: t }` plus optional `onlinePayment` remainder. |
| `BARGHMAN_INSTALLMENT` (`barghmanInstallment`) | maps to wallet id `2` in source | Always adds `wallet: { amount: t }` plus optional `onlinePayment` remainder. |
| `CASH` (`cash`) | `1` (GATEWAY) | `onlinePayment: { amount: payable }`; no wallet entry. |
| `SALAMPAY` (`payLines`) | `7` (CREDIT) | `payLines: { amount: payable, optionCode: activeProvider.code }`; top-level `optionCode` = provider code. |
| `OTHER` (`other`) | caller/other method id (not enumerated in source fixture) | `onlinePayment: { amount: payable, optionCode: String(other.id) }`; top-level `optionCode` = `other.name`. |
| `AZKI`, `TARA`, `DIGIPAY`, `TOROBPAY`, `KALABARG` | `20`, `22`, `23`, `24`, `13` respectively | `payDrivers[type]: { amount: payable, optionCode: type }`; top-level `optionCode` = type. |
| `CARD_TRANSFER` (`cardTransfer`) | `1000` | Type/id mapping observed; builder path not individually exercised. |
| Other numeric ids observed | TOP `12`, NASIBA `10`, MEGA_CART_PARSIAN `11` | Mapped in the driver name table; no specific payment-builder case was extracted. |
| Unknown driver id | — | Normalized as `paymentType: "other"`, `name: String(id)` (`SOURCE OBSERVATION` + mock). |

### Amount selection (`H` in source; exact rules observed)

Let `payable = cart.payableAmount` and `t` be the selected driver amount (`SOURCE OBSERVATION`; all cases mock-tested at builder/selector level):

| Payment type | Selected amount `t` |
|---|---|
| `GOLD` | `min(payable, goldSellRial)` |
| `VENDOR_BALANCE` | `min(payable, vendorBalance)` |
| `SALAMPAY` | `activeProvider.creditUsage.utilizedCreditAmount || 0` (but the `payLines` payload itself uses full `payable`, see above) |
| `BARGHMAN_INSTALLMENT` | `min(payable, barghmanBalanceInstallment)` |
| `WALLET` | if `hasUserBarghmanMethod`: `min(payable, barghmanBalance)`; otherwise `min(payable, credit.total)` |
| All other/default | `0` |

### Internal payment payload builder (`SOURCE OBSERVATION`; mock-tested)

Base payload from source module `40923`:

```json
{
  "payDrivers": {},
  "invoiceId": "<cart.id>"
}
```

Rules observed:

- `invoiceId` is initially set to the cart/invoice id.
- If `serviceFee.applied` is true, the source includes the full `serviceFee` object as top-level `service_fee` (snake_case) (`SOURCE OBSERVATION`; mock-tested).
- For wallet and mixed paths, default-branch logic first adds `onlinePayment: { amount: payable - t }` when `payable - t` is non-zero (or for `CASH`), then for `WALLET`, `GOLD`, or `BARGHMAN_INSTALLMENT` always adds `payDrivers.wallet = { amount: t }`.
- For `WALLET` when the wallet covers the full payable (`t == payable`), the mock-tested body is `{payDrivers:{wallet:{amount:250000}}, invoiceId:7002}` before the wrapper strips `invoiceId`.
- For partial wallet, mock-tested builder output was `{payDrivers:{onlinePayment:{amount:150000}, wallet:{amount:100000}}, invoiceId:7002, service_fee:{applied:true, amount:5000}}` before wrapper stripping (`MOCK TEST RESULT`).
- For `VENDOR_BALANCE`, mock-tested output was `{payDrivers:{vendor_balance:{amount:100000}, onlinePayment:{amount:150000}}, invoiceId:7002}`.
- For `GOLD` and `BARGHMAN_INSTALLMENT`, mock-tested output used `onlinePayment` plus `wallet` for the selected amount.
- For `SALAMPAY`, mock-tested output was `{payDrivers:{payLines:{amount:250000, optionCode:"SP1"}}, invoiceId:7002, optionCode:"SP1"}` even when the selected credit amount input was `120000`; the builder uses full `payable` for `payLines`.
- For `OTHER`, mock-tested output used `onlinePayment` with `optionCode: String(other.id)` and top-level `optionCode: other.name`.
- For `AZKI` (and same branch for `TARA`, `DIGIPAY`, `TOROBPAY`, `KALABARG`), mock-tested output used `payDrivers.azki = { amount: payable, optionCode: "azki" }` and top-level `optionCode: "azki"`.
- The builder does not expose arbitrary combinations beyond these source branches; the lab only claims the source-observed branches. Per-driver amount allocation is exactly the `t`/remainder logic above.

### Internal invoice vs factor payment envelope (`SOURCE OBSERVATION` + `MOCK TEST RESULT`)

| Aspect | Cart/invoice payment | Chat/factor payment |
|---|---|---|
| Endpoint | `POST /web/v1/order/invoice/{invoiceId}/payment` | `POST /web/v1/order/factors/{factorId}/payment` |
| Body top-level `invoiceId` | **Stripped by source wrapper `CQ` before POST**; mock server rejects the request if `invoiceId` is present | **Sent as-is**; mock body contained `invoiceId: 9002` from `factor.order.id` |
| Callback | Source cart hook uses `baseOrigin + /cart/payment/result` (plus `/ios` or `/app`), optional `userId` query; mock callback `https://basalam.com/cart/payment/result?userId=123` | Source factor hook uses `baseOrigin + /account/chats/factor/payment/result` (plus `/ios` or `/app`), optional `userId`, and optional `identifier=<vendor owner hashId>`; mock callback included `identifier=mock-vendor-owner-hash` |
| Response | Source hook reads `{url}` and redirects browser; app path deep-links; mock returned synthetic result URL | Source hook reads `{url}`, sets browser location, and parses callback query; mock returned synthetic factor result URL |
| Callback/result path | `/cart/payment/result`; source cart hook also references `/cart/kalabarg` navigation (`SOURCE OBSERVATION`; exact purpose `UNVERIFIED`) | `/account/chats/factor/payment/result`; source parses `success` and `invoiceId` |
| Mock result | HTTP 200 `{ "url": "https://mock.invalid/cart/payment/result?success=true&invoiceId=7002" }` | HTTP 200 `{ "url": "https://mock.invalid/account/chats/factor/payment/result?success=true&invoiceId=9002" }` |

### Frontend success/result handling (`SOURCE OBSERVATION`)

- Internal payment returns `{url}` from the backend (`SOURCE OBSERVATION`; mock tested).
- Browser flow redirects to the returned URL; app flow uses a deep link observed as `basalam://basalam.mobi?success=true&invoiceId=<id>` (`SOURCE OBSERVATION`).
- Result routes observed are `/cart/payment/result` for cart payments and `/account/chats/factor/payment/result` for factor payments; the result URL's query parameters are parsed for `success` and `invoiceId` (`SOURCE OBSERVATION`).
- This is frontend redirect/result handling, **not** independent proof that the invoice was settled or that a customer order was finalized. No browser/E2E test was run, no result URL was followed live, and the mock `success=true` value is synthetic (`UNVERIFIED` for live settlement).

### Official payment endpoint comparison

Local official OpenAPI/SDK facts (`VERIFIED FACT` from the local snapshot):

- Endpoint: `POST /v1/invoices/{invoice_id}/payments`.
- Request model `CreatePaymentRequestModel`:
  - required `pay_drivers: map<string, PaymentDriver>`
  - required `callback`
  - optional `option_code` (string length 2..50)
  - optional `national_id`
  - optional `pay_for_pro_subscription` (default `false`)
- `PaymentDriver`: required `amount` (integer `>= 0`), optional `option_code` (string length 2..50).
- 200 response schema is `{}` — response body shape is not documented in the local snapshot.
- **Wallet driver key is `UNVERIFIED`:** the public schema does not enumerate map keys or define a `wallet` key.
- Internal vs official differences: internal uses camelCase `payDrivers`, `optionCode`, `onlinePayment`, `payLines`, top-level `invoiceId`, optional `service_fee`; official uses snake_case `pay_drivers`, `option_code`, `callback`, and declares no wallet/service-fee fields.

**Official payment mock test:** the lab tested only the documented envelope using a clearly synthetic driver key `mock_driver`, not a claim about wallet support (`MOCK TEST RESULT`). Real payment behavior, official wallet support, and live response handling remain `NOT_VERIFIED`.

### Official wallet balance comparison (`VERIFIED FACT` schema + `MOCK TEST RESULT`)

- Endpoint: `POST /v1/users/{user_id}/balance`.
- Local OpenAPI marks this operation with `HTTPBearer`; wallet docs state the balance operation needs `customer.wallet.read`. The docs' Python SDK example uses `ClientCredentials` configuration.
- Request body requires `filters: BalanceFilter[]`.
- `BalanceFilter` fields observed: `cash`, `settleable`, `vendor` (default `true`), `customer` (default `true`), `gold` (default `true`), `salam_tamin` (default `true`).
- Response is `array<int>`; element order and units are not documented (`UNVERIFIED`).
- The lab mock used `filters: [{cash:true, settleable:true, vendor:false, customer:true, gold:false, salam_tamin:false}]` and returned synthetic `[300000, 50000]` (`MOCK TEST RESULT`). Because the endpoint is HTTP POST, the hard guard blocks it in `live-read-only` even though its semantics are read-like. No live balance read was made.

**Conclusion for Track C:** the internal wallet payload is source-observed and passes mock contract tests, including full/partial wallet and mixed methods. The official payment schema is documented and mock-tested only at the envelope level; its wallet driver key and live behavior are unverified. Real wallet payment, wallet debit, settlement, and order finalization are `NOT_VERIFIED`.

---

## 6. Spend Credit Investigation

### What was inspected

- Official local OpenAPI snapshot `reports/openai_document.json`.
- Official wallet/Spend Credit documentation and Python SDK snapshots in the temporary workspace.
- No real account was called; no real wallet or credit operation was performed.

### Endpoint and schema facts (`VERIFIED FACT` from local official snapshot/docs)

- **Endpoint:** `POST /v1/users/{user_id}/expenses`.
- The OpenAPI request-body schema title references `spend_credit_v2/user_id/spend_post` while the path is `/v1/users/{user_id}/expenses`; SDK `create_expense` also posts to `/expenses`.
- **Access:** docs state the operation requires scope `customer.wallet.write`; local OpenAPI marks the operation with `HTTPBearer`. Wallet docs illustrate SDK setup with `ClientCredentials`. Live token/client permission behavior was not tested (`UNVERIFIED`).
- **Request required fields:** `reference_id` (integer `> 0`), `amount` (integer `> 0`), `description` (string).
- **Request optional fields:** `reason_id` (integer or null), `types` (array of integers or null), `settleable` (boolean or null), `references` (map of string to integer or null), `first_spent_from_cash` (boolean or null, default `false` in OpenAPI).
- **Response `SpendResponse` fields observed:** `id?`, `created_at`, `updated_at`, `deleted_at?`, `amount`, `description?`, `user_id`, `client_id?`, `reference_id`, `reason?`, `rollback_reason?`, `items[]`, `references[]`. The nested element schemas were not interpreted further.
- Related wallet endpoints observed in the same snapshot include `GET`/`DELETE /v1/users/{user_id}/expenses/{expense_id}` and `GET`/`DELETE /v1/users/{user_id}/expenses/by-ref/{reason_id}/{reference_id}`; rollback-related body includes `{rollback_reason_id}`. They were not called.

### Field meanings: documented vs not established

| Field | Type / requirement | What official docs/SDK establish | What is **not** established |
|---|---|---|---|
| `reason_id` | integer or null; optional in schema | Docs describe it as the ID of a consumption reason that the client must already have defined. | **No marketplace reason IDs, registry contents, or numeric mappings are documented.** The SDK example uses `reason_id: 1` only as an illustrative value. This lab does not invent or claim any marketplace reason id. |
| `reference_id` | integer `> 0`; required | Docs describe it as the reference ID the transaction relates to. | No mapping to a Basalam order, invoice, factor, or marketplace entity is documented; live semantics are `UNVERIFIED`. |
| `references` | map<string,int> or null; optional | Schema allows a dictionary of string keys to integer values. | **No key registry or meanings are documented.** The SDK example uses `references: {"order_id": 456, "payment_method": 1}`, but whether `order_id` is a customer order id, internal order id, or another id, and what numeric values `payment_method` accepts, is **`UNVERIFIED`**. No marketplace mapping is claimed here. |
| `types` | array<int> or null; optional | Schema type is an array of integers. | **No enum or semantic definition is documented.** The SDK example `[1, 2]` is illustrative only; do not infer credit/bucket meanings from it. |
| `settleable` | boolean or null; optional | Schema type is boolean-like; `settleable` also appears as a field name in the balance filter schema. | No public definition of what `true` vs `false` means for an expense, or how it interacts with balance filters, was found. **`UNVERIFIED`.** |
| `amount` | integer `> 0`; required | Positive integer in schema. | Currency/unit (rial vs credit unit), rounding, limits, and whether it must match an order amount are not documented in the inspected material. **`UNVERIFIED`.** |
| `description` | string; required | Free-text description. | Formatting/length/constraints beyond string are not documented. |
| `first_spent_from_cash` | boolean or null; optional; OpenAPI default `false` | Present in the OpenAPI schema title; older SDK example model may not show it. | Exact effect on spending allocation was not documented/ tested. **`UNVERIFIED`.** |

The SDK example `reason_id: 1`, `reference_id: 456`, `types: [1, 2]`, `settleable: true`, `references: {"order_id": 456, "payment_method": 1}` was used **only** to exercise the mock schema (`MOCK TEST RESULT`). It is explicitly labeled in `src/payment/payment-research.js` and fixtures as illustrative, not a marketplace mapping. The mock returned synthetic `SpendResponse` id `424242`, amount `10000`, reference_id `456`.

### Spend Credit conclusion

The request/response **shape** is documented and mock-tested; the **marketplace semantics** of `reason_id`, `types`, `settleable`, `references`, `references.order_id`, and `references.payment_method` are `UNVERIFIED`. No real account call was made, no marketplace reason ID was invented, and no claim is made that Spend Credit is usable for checkout without further official documentation or an authorized isolated test environment.

---

## 7. Authentication / Session Findings

### Internal first-party session (source-observed)

From module `77420` / bundle `71536` and related auth code:

- Internal base URLs: `https://services.basalam.com` and `https://order-stage-1.basalam.com`.
- Axios timeout `15000` ms; `withCredentials: true`; response interceptor unwraps `e.data` and camelizes keys (`SOURCE OBSERVATION`).
- Request interceptor injects `Authorization: Bearer <token>` from an auth token getter. The browser token source observed is `window.dalanWidgetConfig.token` / a WebView token (`SOURCE OBSERVATION`). Exact token values were never read, copied, logged, or stored.
- Browser cookies are sent because `withCredentials` is enabled; the source also explicitly injects Bearer. Therefore the observed client uses **Bearer + cookies**, not just one. Which combination is strictly required by the live server is `UNVERIFIED`.
- No explicit CSRF/XSRF request header was observed in the examined source. The lab supports an optional environment-only `X-CSRF-Token` hook, but does **not** claim CSRF is required or bypass it. Cookie/CSRF enforcement, SameSite behavior, and origin checks were not tested.
- Client identity header observed: `X-Client-Info` containing JSON such as `{ "platform": "web", "project": "dalan", "name": "web.public", "version": "4.0.39", "deviceId": "<device>" }`; `X-Creation-Tags` was also observed in source headers (`SOURCE OBSERVATION`). The lab sends a synthetic fixed `deviceId: "research-lab-mock"` and does not copy a real device id.
- 401 refresh logic was source-observed via `/web/v1/auth/refresh-token` with body `{ "clientId": "11" }` (`SOURCE OBSERVATION`). The lab client does **not** implement token refresh, silent re-auth, or retries; no live auth flow was exercised.
- No CAPTCHA, rate-limit, or anti-bot bypass exists in the lab, and none was attempted.

### Cookies vs Bearer vs both: summary

| Question | Finding | Status |
|---|---|---|
| Does the internal frontend send Bearer? | Yes, request interceptor injects `Authorization: Bearer ...`. | `SOURCE OBSERVATION` |
| Does it rely on cookies too? | `withCredentials: true` sends browser cookies; both appear in the observed client. | `SOURCE OBSERVATION`; live requirement `UNVERIFIED` |
| Is CSRF required? | No explicit CSRF header observed in the examined source. Optional lab hook only. | `UNVERIFIED` |
| Are device/session headers required? | `X-Client-Info` with `deviceId` is sent by the source. Server enforcement is unknown. | `SOURCE OBSERVATION`; live enforcement `UNVERIFIED` |
| Can third-party OAuth tokens call internal `/web/v1/order/*`? | Internal source is first-party web/App (`project: dalan`, `name: web.public`, WebView/widget token). Official Gateway tokens have operation-specific scopes. No evidence that a third-party OAuth token is accepted by internal endpoints. | `UNVERIFIED`; do not assume |

### Internal vs official OpenAPI authentication differences

- Local OpenAPI server: `https://openapi.basalam.com`.
- Global `security` is undefined in the local snapshot, and many order GET/POST operations declare no security object; additionally, `POST /v1/users/{user_id}/expenses` and `/balance` explicitly declare `HTTPBearer`. Undefined/absent operation security must not be read as proof of anonymous live access; it simply leaves the auth contract unspecified in the snapshot (`INFERENCE` / `UNVERIFIED`).
- Official docs state:
  - Spend Credit (`POST /v1/users/{user_id}/expenses`): scope `customer.wallet.write`.
  - Wallet balance (`POST /v1/users/{user_id}/balance`): scope `customer.wallet.read`.
  - Customer orders (`GET /v1/customer-orders` and detail): `customer.order.read` for a customer; admin access for all orders.
- Official wallet SDK docs show `ClientCredentials` configuration; OAuth/third-party token access and exact accepted token types per operation are `UNVERIFIED`.
- First-party internal client identity (`project: dalan`, `name: web.public`, version `4.0.39`) is not established as usable by an external third-party client. No credentials were available, so no live auth probe was attempted.

### Credential handling in this lab

- Credentials are read only from environment variables (`BASALAM_BEARER_TOKEN`, `BASALAM_COOKIE`, optional `BASALAM_CSRF_TOKEN`, optional `BASALAM_USER_ID`). `.env.example` has blank values and is not auto-loaded.
- Synthetic test credentials were fake strings with an obvious test-only marker; they were checked not to appear in JSON records/results. `results/mock-research-results.json` has `syntheticAuthLeaked: false` and `syntheticSessionValueLeaked: false`.
- `describeAuth()` reports only presence booleans, never values. The live run with no credentials recorded all presence flags `false`.
- No browser cookies, tokens, device ids, or session data were copied into the repository or production code.

---

## 8. Exact Request / Response Examples with Secrets Removed

All examples below are from the deterministic local mock run (`results/mock-research-results.json`). The actual host was `http://127.0.0.1:<ephemeral-port>`; examples show a mock host to avoid implying a Basalam call. IDs, numbers, titles, hashes, and `mock.invalid` URLs are synthetic. `Authorization` and `Cookie` values are shown as `[REDACTED]` by the lab logger. No real credentials are present.

Common synthetic request headers for internal examples:

```http
Accept: application/json
Content-Type: application/json
Authorization: [REDACTED]
Cookie: [REDACTED]
X-Client-Info: {"platform":"web","project":"dalan","name":"web.public","version":"4.0.39","deviceId":"research-lab-mock"}
```

### 8.1 Internal basket read (`MOCK TEST RESULT`)

```http
GET /web/v1/order/basket?refresh=true&source_page=basket HTTP/1.1
Host: 127.0.0.1:<mock-port>
Accept: application/json
Authorization: [REDACTED]
Cookie: [REDACTED]
X-Client-Info: {"platform":"web","project":"dalan","name":"web.public","version":"4.0.39","deviceId":"research-lab-mock"}
```

Response `200 application/json` (excerpt of exact synthetic fixture):

```json
{
  "id": 7001,
  "itemCount": 1,
  "payableAmount": 250000,
  "deliveryMethod": "post",
  "credit": 300000,
  "items": [
    {
      "id": 501,
      "productId": 10001,
      "variationId": 20001,
      "quantity": 1,
      "isAvailable": true,
      "stock": 5
    }
  ],
  "costs": {
    "total": { "base": 250000, "discount": 0, "credit": 0, "grand": 250000 }
  }
}
```

### 8.2 Internal basket add (`MOCK TEST RESULT`)

```http
POST /web/v1/order/basket/item?light=false HTTP/1.1
Host: 127.0.0.1:<mock-port>
Accept: application/json
Content-Type: application/json
Authorization: [REDACTED]
Cookie: [REDACTED]
X-Client-Info: {"platform":"web","project":"dalan","name":"web.public","version":"4.0.39","deviceId":"research-lab-mock"}

{"productId":10001,"quantity":2,"variationId":20001}
```

Response `200 application/json` (exact synthetic mock body):

```json
{
  "id": 502,
  "productId": 10001,
  "variationId": 20001,
  "quantity": 2,
  "title": "Mock added product",
  "price": 100000,
  "totalPrice": 200000,
  "isAvailable": true,
  "stock": 5
}
```

### 8.3 Internal factor create and add items (`MOCK TEST RESULT`)

Create factor:

```http
POST /web/v1/order/factors HTTP/1.1
Host: 127.0.0.1:<mock-port>
Accept: application/json
Content-Type: application/json
Authorization: [REDACTED]
Cookie: [REDACTED]
X-Client-Info: {"platform":"web","project":"dalan","name":"web.public","version":"4.0.39","deviceId":"research-lab-mock"}

{"userId":123,"vendorId":3001}
```

Response `200 application/json`:

```json
{"id":9001,"userId":123,"vendorId":3001}
```

Add factor items:

```http
POST /web/v1/order/factors/items HTTP/1.1
Host: 127.0.0.1:<mock-port>
Accept: application/json
Content-Type: application/json
Authorization: [REDACTED]
Cookie: [REDACTED]
X-Client-Info: {"platform":"web","project":"dalan","name":"web.public","version":"4.0.39","deviceId":"research-lab-mock"}

{"factorId":9001,"type":"default","items":[{"quantity":1,"product_id":10001,"variation_id":20001}]}
```

Response `200 application/json` (excerpt of exact synthetic factor fixture):

```json
{
  "id": 9001,
  "userId": 123,
  "vendorId": 3001,
  "status": { "code": 7, "title": "UNPAID" },
  "costs": {
    "products": { "base": 240000, "discount": 0, "grand": 240000 },
    "delivery": { "base": 10000, "discount": 0, "grand": 10000 },
    "total": { "base": 250000, "discount": 0, "credit": 0, "grand": 250000 }
  },
  "order": { "id": 9002, "payableAmount": 250000 }
}
```

### 8.4 Internal invoice payment, wallet full amount (`MOCK TEST RESULT`)

Request built by `buildInternalPaymentBody` had `invoiceId: 7002`; source wrapper `CQ` strips that top-level field before POSTing. The mock server enforces that `invoiceId` is absent from this endpoint's request body.

```http
POST /web/v1/order/invoice/7002/payment HTTP/1.1
Host: 127.0.0.1:<mock-port>
Accept: application/json
Content-Type: application/json
Authorization: [REDACTED]
Cookie: [REDACTED]
X-Client-Info: {"platform":"web","project":"dalan","name":"web.public","version":"4.0.39","deviceId":"research-lab-mock"}

{"payDrivers":{"wallet":{"amount":250000}},"callback":"https://basalam.com/cart/payment/result?userId=123"}
```

Response `200 application/json` (synthetic mock URL; no real payment was made):

```json
{"url":"https://mock.invalid/cart/payment/result?success=true&invoiceId=7002"}
```

### 8.5 Internal factor payment, wallet full amount (`MOCK TEST RESULT`)

Unlike the invoice wrapper, the factor payment wrapper sends `invoiceId` as-is (`invoiceId: 9002` here is the synthetic `factor.order.id`, **not** the invoice fixture `7002`).

```http
POST /web/v1/order/factors/9001/payment HTTP/1.1
Host: 127.0.0.1:<mock-port>
Accept: application/json
Content-Type: application/json
Authorization: [REDACTED]
Cookie: [REDACTED]
X-Client-Info: {"platform":"web","project":"dalan","name":"web.public","version":"4.0.39","deviceId":"research-lab-mock"}

{"payDrivers":{"wallet":{"amount":250000}},"invoiceId":9002,"callback":"https://basalam.com/account/chats/factor/payment/result?userId=123&identifier=mock-vendor-owner-hash"}
```

Response `200 application/json` (synthetic mock URL):

```json
{"url":"https://mock.invalid/account/chats/factor/payment/result?success=true&invoiceId=9002"}
```

### 8.6 Internal partial-wallet builder body before invoice wrapper (`MOCK TEST RESULT`)

```json
{
  "payDrivers": {
    "onlinePayment": { "amount": 150000 },
    "wallet": { "amount": 100000 }
  },
  "invoiceId": 7002,
  "service_fee": { "applied": true, "amount": 5000 },
  "callback": "https://basalam.com/cart/payment/result?userId=123"
}
```

This was verified by the builder unit test, not sent as a full POST in this form; the invoice payment wrapper removes `invoiceId` before transmission.

### 8.7 Official payment schema mock with synthetic driver (`MOCK TEST RESULT`)

`mock_driver` is an explicitly synthetic key. The public schema does not document a wallet driver key, so this example proves only the documented `pay_drivers`/`callback` envelope shape.

```http
POST /v1/invoices/7002/payments HTTP/1.1
Host: 127.0.0.1:<mock-port>
Accept: application/json
Content-Type: application/json
Authorization: [REDACTED]

{"pay_drivers":{"mock_driver":{"amount":250000,"option_code":"mock"}},"callback":"https://mock.invalid/payment/callback","option_code":"mock"}
```

Response `200 application/json` (synthetic; local OpenAPI 200 schema is `{}`):

```json
{"url":"https://mock.invalid/official/payment/callback?payment_id=999"}
```

### 8.8 Official wallet balance mock (`MOCK TEST RESULT`)

```http
POST /v1/users/123/balance HTTP/1.1
Host: 127.0.0.1:<mock-port>
Accept: application/json
Content-Type: application/json
Authorization: [REDACTED]

{"filters":[{"cash":true,"settleable":true,"vendor":false,"customer":true,"gold":false,"salam_tamin":false}]}
```

Response `200 application/json` (synthetic values; units/order `UNVERIFIED`):

```json
[300000, 50000]
```

### 8.9 Official Spend Credit mock using SDK-style illustrative values (`MOCK TEST RESULT`)

These values test shape only. `reason_id: 1`, `types: [1, 2]`, `references.order_id`, and `references.payment_method` are **not** asserted to be marketplace meanings.

```http
POST /v1/users/123/expenses HTTP/1.1
Host: 127.0.0.1:<mock-port>
Accept: application/json
Content-Type: application/json
Authorization: [REDACTED]

{"reference_id":456,"amount":10000,"description":"Payment for order #456","reason_id":1,"types":[1,2],"settleable":true,"references":{"order_id":456,"payment_method":1},"first_spent_from_cash":false}
```

Response `200 application/json` (excerpt of synthetic `SpendResponse` fixture):

```json
{
  "id": 424242,
  "created_at": "2026-01-01T00:00:00Z",
  "updated_at": "2026-01-01T00:00:00Z",
  "deleted_at": null,
  "amount": 10000,
  "description": "Mock only - Spend Credit contract test",
  "user_id": 123,
  "client_id": 1,
  "reference_id": 456,
  "reason": null,
  "rollback_reason": null,
  "items": [],
  "references": []
}
```

### 8.10 Official customer-order verification read (`MOCK TEST RESULT`)

```http
GET /v1/customer-orders HTTP/1.1
Host: 127.0.0.1:<mock-port>
Accept: application/json
Authorization: [REDACTED]
```

Response `200 application/json` (excerpt of exact synthetic `OrdersResponse` fixture):

```json
{
  "data": [
    {
      "id": 8001,
      "hash_id": "mock-order-hash",
      "amount": 250000,
      "paid_at": "2026-01-01T00:00:00Z",
      "created_at": "2026-01-01T00:00:00Z",
      "customer": { "id": 123 },
      "parcels": []
    }
  ],
  "next_cursor": null,
  "previous_cursor": null
}
```

Also exercised: `GET /v1/customer-orders/8001` returned synthetic detail order `8001` with `amount: 250000` and `paid_at: "2026-01-01T00:00:00Z"`. This validates only the documented/ fixture shape, not a live finalized order.

---

## 9. Test Results and Limitations

### Executed tests (`MOCK TEST RESULT`)

| Check | Result |
|---|---|
| `npm test` (`node --test tests/lab.test.js`) | **15 passed, 0 failed** |
| `npm run research:mock` (`node src/run-research.js`) | **28 operations, 28 HTTP exchanges**, all to local `127.0.0.1` mock |
| Mock credential redaction check | `syntheticAuthLeaked: false`, `syntheticSessionValueLeaked: false` |
| Live read-only run with no credentials | `SKIPPED_MISSING_CREDENTIALS`; `attemptedOperations: []`; **zero network requests** |
| Hard live write guard test | All live POST/PUT/PATCH/DELETE operations rejected with `LIVE_STATE_CHANGING_BLOCKED`; `fetch` call count 0 |
| Redirect safety test | Mock 302 rejected with `REDIRECT_BLOCKED`; one request only |
| No-retry test | Mock 500 returned once; flaky hit count remained 1 |
| Host/path safety tests | Mock base rejects non-loopback/live hosts; live `//evil.example`, relative path, and GET body rejected before `fetch` |

The test suite covers mode resolution, loopback mock enforcement, all live state-changing blocks (including every matrix mutation, raw PUT/PATCH/DELETE, and an accidental `allowLiveWrites: true` option), allowlist/path/GET-body rejection, redirect and no-retry behavior, internal basket read/add/batch/delete, shipping/address/delivery operations, factor create/items/detail, invoice reads, payment driver normalization/fallback, amount selection and all payload branches, invoice vs factor payment body differences, official payment/balance/Spend Credit schema mocks, official read helpers/order verification fields, and auth/logger redaction.

### Test Matrix

All rows below were exercised against the local mock server unless marked otherwise. **No live row was executed.** `LIVE READ-ONLY RESULT` is absent by design. Internal authentication means the source-observed first-party session; tests used synthetic fake headers only.

| Operation | Method | Endpoint | Authentication | Payload | Response | Side effects | Evidence | Confidence | Result |
|---|---|---|---|---|---|---|---|---|---|
| Basket read | GET | `/web/v1/order/basket` | Internal first-party session (Bearer + cookies in source; synthetic in mock) | Optional query; runner used `refresh=true&source_page=basket` | Mock 200 camelCase basket: id 7001, itemCount 1, items `[501]`, payableAmount 250000 | None (read) | `SOURCE OBSERVATION`; `MOCK TEST RESULT` | High for mock contract; live `UNVERIFIED` | Mock PASS; live read not run |
| Official basket read | GET | `/v1/baskets` | Official Gateway bearer (mock synthetic; live auth `UNVERIFIED`) | `refresh=false`, optional `source_page` | Mock 200 snake_case `BasketResponse`; id 7001, item_count 1 | None (read) | `VERIFIED FACT` schema; `MOCK TEST RESULT` | High schema/mock; live `UNVERIFIED` | Mock PASS; live read not run |
| Shipping rates read | GET | `/web/v1/order/basket/shipping-rates` | Internal first-party session (mock synthetic) | None | Mock 200 rates with ids 801, 802 | None (read) | `SOURCE OBSERVATION`; `MOCK TEST RESULT` | Medium; live response shape `UNVERIFIED` | Mock PASS; live read not run |
| Shipping selection | PUT | `/web/v1/order/basket/shipping-rates` | Internal first-party session (mock synthetic) | Caller-defined; mock used `{rateId:801, deliveryMethod:"post"}` | Mock 200 `{accepted:true, selection:...}` | Updates basket shipping selection in live system; mocked only | `SOURCE OBSERVATION` wrapper; `MOCK TEST RESULT` | Medium; exact selection body `UNVERIFIED` | Mock PASS; live prohibited/blocked |
| Address read | GET | `/web/v1/order/address` | Internal first-party session (mock synthetic) | None | Mock 200 addresses `[401]` | None (read) | `SOURCE OBSERVATION`; `MOCK TEST RESULT` | Medium; live response shape `UNVERIFIED` | Mock PASS; live read not run |
| Address selection | PUT | `/web/v1/order/basket/address` | Internal first-party session (mock synthetic) | `{addressId:401}` | Mock 200 `{accepted:true, addressId:401}` | Changes selected basket address; mocked only | `SOURCE OBSERVATION`; `MOCK TEST RESULT` | High mock; live `UNVERIFIED` | Mock PASS; live prohibited/blocked |
| Delivery method selection | PUT | `/web/v1/order/basket/delivery-method` | Internal first-party session (mock synthetic) | `{deliveryMethod:"post"}` | Mock 200 `{accepted:true, deliveryMethod:"post"}` | Changes basket delivery method; mocked only | `SOURCE OBSERVATION`; `MOCK TEST RESULT` | High mock; live `UNVERIFIED` | Mock PASS; live prohibited/blocked |
| Basket add | POST | `/web/v1/order/basket/item?light=false` | Internal first-party session (mock synthetic) | `{productId:10001, quantity:2, variationId:20001}` | Mock 200 added item id 502 | Creates basket item; mocked only | `SOURCE OBSERVATION`; `MOCK TEST RESULT` | High mock; live `UNVERIFIED` | Mock PASS; live prohibited/blocked |
| Basket batch add | POST | `/web/v1/order/basket/items?light=true` | Internal first-party session (mock synthetic) | `{items:[{productId:10001, quantity:1}], type:"default"}` | Mock 200 `{items:[...], type:"default"}` | Adds items to basket; mocked only | `SOURCE OBSERVATION`; `MOCK TEST RESULT` | High mock; live `UNVERIFIED` | Mock PASS; live prohibited/blocked |
| Basket item deletion | DELETE | `/web/v1/order/basket/item/{id}` | Internal first-party session (mock synthetic) | Path id `502` | Mock 200 `{id:502, deleted:true}` | Removes basket item; mocked only | `SOURCE OBSERVATION`; `MOCK TEST RESULT` | High mock; live `UNVERIFIED` | Mock PASS; live prohibited/blocked |
| Factor creation | POST | `/web/v1/order/factors` | Internal first-party session (mock synthetic) | `{userId:123, vendorId:3001}` | Mock 200 `{id:9001, userId:123, vendorId:3001}` | Creates factor entity; mocked only | `SOURCE OBSERVATION`; `MOCK TEST RESULT` | High mock; relation to invoice `UNVERIFIED` | Mock PASS; live prohibited/blocked |
| Factor item creation | POST | `/web/v1/order/factors/items` | Internal first-party session (mock synthetic) | `{factorId:9001, type:"default", items:[{quantity:1, product_id:10001, variation_id:20001}]}` | Mock 200 factor id 9001, status code 7 UNPAID, order.id 9002, costs.total.grand 250000 | Adds items to factor; mocked only | `SOURCE OBSERVATION`; `MOCK TEST RESULT` | High mock; live `UNVERIFIED` | Mock PASS; live prohibited/blocked |
| Factor detail read | GET | `/web/v1/order/factors/{id}` | Internal first-party session (mock synthetic) | Path id `9001` | Mock 200 factor id 9001, order id 9002, status UNPAID | None (read) | `SOURCE OBSERVATION`; `MOCK TEST RESULT` | High mock; live read not run | Mock PASS; live read not run |
| Payable invoice read | GET | `/web/v1/order/invoice/payable` | Internal first-party session (mock synthetic) | `page=1`, `perPage=20` | Mock 200 data list with invoice id 7002 | None (read); does not create an invoice | `SOURCE OBSERVATION`; `MOCK TEST RESULT` | High mock; creation/payable transition `UNVERIFIED` | Mock PASS; live read not run |
| Unpaid invoice read | GET | `/web/v1/order/invoice/unpaid` | Internal first-party session (mock synthetic) | `page=1`, `perPage=20` | Mock 200 data list with invoice id 7002 | None (read) | `SOURCE OBSERVATION`; `MOCK TEST RESULT` | High mock; live read not run | Mock PASS; live read not run |
| Official payable invoice read | GET | `/v1/invoices/payable?page=1&per_page=20` | Official Gateway bearer (mock synthetic; live auth `UNVERIFIED`) | Required query: `page`, `per_page` | Mock 200 illustrative list; OpenAPI schema `{}` | None (read) | `VERIFIED FACT` schema; `MOCK TEST RESULT` | High schema; live response `UNVERIFIED` | Mock PASS; live read not run |
| Official unpaid invoice read | GET | `/v1/invoices/unpaid` | Official Gateway bearer (mock synthetic; live auth `UNVERIFIED`) | Optional `invoice_id`, `status`, `page`, `per_page`, `sort` | Mock 200 illustrative list with status unpaid; OpenAPI schema `{}` | None (read) | `VERIFIED FACT` schema; `MOCK TEST RESULT` | High schema; live response `UNVERIFIED` | Mock PASS; live read not run |
| Payment driver discovery | GET | `/web/v1/order/invoice/{id}/payment-drivers?utm=research-lab` | Internal first-party session (mock synthetic) | Path id `7002`; query `utm=research-lab` | Mock 200 drivers main ids `[2,1,8]`, more `[7]`; normalized wallet/cash/vendor_balance/payLines | None (read); live eligibility `UNVERIFIED` | `SOURCE OBSERVATION`; `MOCK TEST RESULT` | High mock; live eligibility `UNVERIFIED` | Mock PASS; live read not run |
| Invoice payment (internal) | POST | `/web/v1/order/invoice/7002/payment` | Internal first-party session (mock synthetic) | `{payDrivers:{wallet:{amount:250000}}, callback:"https://basalam.com/cart/payment/result?userId=123"}`; wrapper strips top-level `invoiceId` | Mock 200 synthetic `{url:"https://mock.invalid/cart/payment/result?success=true&invoiceId=7002"}` | In real system would charge/pay and change invoice state; **mocked only** | `SOURCE OBSERVATION`; `MOCK TEST RESULT` | High mock; live payment `UNVERIFIED` | Mock PASS; live prohibited/blocked |
| Factor payment (internal) | POST | `/web/v1/order/factors/9001/payment` | Internal first-party session (mock synthetic) | `{payDrivers:{wallet:{amount:250000}}, invoiceId:9002, callback:".../account/chats/factor/payment/result?userId=123&identifier=mock-vendor-owner-hash"}` | Mock 200 synthetic `{url:"https://mock.invalid/account/chats/factor/payment/result?success=true&invoiceId=9002"}` | In real system would charge/pay factor order; **mocked only** | `SOURCE OBSERVATION`; `MOCK TEST RESULT` | High mock; live payment `UNVERIFIED` | Mock PASS; live prohibited/blocked |
| Invoice payment (official) | POST | `/v1/invoices/7002/payments` | Official Gateway bearer per operation (mock synthetic; live auth `UNVERIFIED`) | `{pay_drivers:{mock_driver:{amount:250000, option_code:"mock"}}, callback:"https://mock.invalid/payment/callback", option_code:"mock"}` | Mock 200 synthetic `{url:"..."}`; local OpenAPI 200 schema `{}` | In real system would submit payment; **mocked only** | `VERIFIED FACT` schema; `MOCK TEST RESULT` | High envelope schema; wallet key/live `UNVERIFIED` | Mock PASS; live prohibited/blocked |
| Wallet balance | POST | `/v1/users/123/balance` | `HTTPBearer` per local OpenAPI/docs (scope `customer.wallet.read`; mock synthetic) | `{filters:[{cash:true, settleable:true, vendor:false, customer:true, gold:false, salam_tamin:false}]}` | Mock 200 synthetic `[300000, 50000]`; response type `array<int>` | Intended read, but HTTP POST; blocked live by hard guard; mocked only | `VERIFIED FACT` schema; `MOCK TEST RESULT` | High schema; units/order/live `UNVERIFIED` | Mock PASS; live blocked |
| Spend Credit | POST | `/v1/users/123/expenses` | `HTTPBearer` per local OpenAPI; docs scope `customer.wallet.write`; mock synthetic | Illustrative: `{reason_id:1, reference_id:456, amount:10000, description:"Payment for order #456", types:[1,2], settleable:true, references:{order_id:456, payment_method:1}, first_spent_from_cash:false}` | Mock 200 synthetic `SpendResponse` id 424242, amount 10000, reference_id 456 | In real system would spend wallet credit; **never called live** | `VERIFIED FACT` schema; `MOCK TEST RESULT` | High schema; marketplace meanings/live `UNVERIFIED` | Mock PASS; live never called |
| Customer order verification | GET | `/v1/customer-orders` and `/v1/customer-orders/8001` | Docs scope `customer.order.read` (admin for all); mock synthetic | None in mock; path id `8001` for detail | Mock 200 list and detail: order id 8001, amount 250000, paid_at `2026-01-01T00:00:00Z`, parcels `[]` | None (read) | `VERIFIED FACT` schema; `MOCK TEST RESULT` | High schema/mock; live and invoice link `UNVERIFIED` | Mock PASS; live read not run |
| Official pay methods read | GET | `/v1/pay/methods?include_disabled=false` | Official Gateway (mock synthetic; live auth `UNVERIFIED`) | Optional `include_disabled` | Mock 200 one synthetic method | None (read) | `VERIFIED FACT` schema; `MOCK TEST RESULT` | Medium; live methods `UNVERIFIED` | Mock PASS; live read not run |

### Limitations

1. **No live network evidence:** no credentials were present and none were extracted or copied; every `LIVE READ-ONLY RESULT` is absent. The exact behavior of all live endpoints, responses, status codes, and auth checks is `UNVERIFIED`.
2. **Source snapshot limitations:** frontend bundles are downloaded public JavaScript, minified, and may not include every lazy route/chunk or match the current deployment. Absence of an observed conversion call in downloaded chunks does not prove no such server endpoint exists; it means the transition is `UNVERIFIED` and cannot be guessed.
3. **Mock is not an independent oracle:** fixtures encode the source interpretations and schema assumptions; passing tests proves the lab code matches those fixtures, not Basalam server behavior. Mock business logic (duplicate append, stock, status) is synthetic.
4. **Official response gaps:** local OpenAPI schemas for payable/unpaid lists and payment 200 responses are `{}`; SDK/response models for payable/unpaid were not documented. Official payment wallet driver key and official balance array units/order are unverified.
5. **No sandbox and no payment:** no isolated official sandbox was identified. No real payment, wallet debit/credit consumption, pre-transaction, gateway, invoice settlement, or Spend Credit operation was executed. No `VERIFIED_LIVE_READ_ONLY` result exists.
6. **Browser/auth not exercised:** token refresh, CSRF, cookies, rate limits, CAPTCHA, and first-party client acceptance were not tested; no auth bypass was attempted.
7. **Relationships are synthetic:** basket item, factor, factor.order, invoice, and customer order synthetic IDs were deliberately unrelated; real ID linkage is `UNVERIFIED`.

---

## 10. Mermaid Basket-to-Invoice Sequence Diagram

```mermaid
sequenceDiagram
    autonumber
    actor Buyer
    participant Web as Basalam Web/App
    participant Internal as services.basalam.com /web/v1/order
    participant Official as openapi.basalam.com /v1

    Buyer->>Web: Add product and open checkout
    Web->>Internal: GET /web/v1/order/basket
    Internal-->>Web: basket (items[].id, costs, payableAmount)
    Web->>Internal: GET /web/v1/order/address
    Internal-->>Web: addresses
    Web->>Internal: GET /web/v1/order/basket/shipping-rates
    Internal-->>Web: shipping rates
    Web->>Internal: PUT /web/v1/order/basket/address {addressId}
    Web->>Internal: PUT /web/v1/order/basket/delivery-method {deliveryMethod}
    Web->>Internal: PUT /web/v1/order/basket/shipping-rates (caller-defined selection)
    Internal-->>Web: 2xx accepted (source-observed wrappers; mock-only proof)
    Note over Web,Internal: UNVERIFIED: no downloaded bundle call converts a basket into a payable invoice
    Web->>Internal: GET /web/v1/order/invoice/payable
    Internal-->>Web: payable invoice list (an invoice must already exist)
    Web->>Internal: GET /web/v1/order/invoice/{id}
    Internal-->>Web: invoice detail (status, items, payableAmount)
    Note over Web,Internal: Reading payable/unpaid lists is NOT creating an invoice or making it payable
    opt Separate source-observed chat factor flow
        Web->>Internal: POST /web/v1/order/factors {userId, vendorId}
        Internal-->>Web: factor id
        Web->>Internal: POST /web/v1/order/factors/items {factorId, type, items}
        Internal-->>Web: factor (status, order.id, costs.total.grand)
        Note over Web,Internal: Factor creation is NOT proven to create a payable invoice or customer order
    end
    Note over Web,Internal: UNVERIFIED: creation/marking payable of invoice and creation of customer order
    Web-->>Official: GET /v1/invoices/payable?page=1&per_page=20 (optional comparison; not live-run)
    Official-->>Web: response schema {} in local OpenAPI snapshot
```

**Reading the diagram:** solid arrows are source-observed client calls whose contracts were mock-tested; dashed arrows to the official API indicate a comparison path not run live. The missing edge is the server-side transition from basket/factor to a **new payable invoice**, and the separate creation of a **customer order**. Neither is invented in this diagram.

---

## 11. Mermaid Wallet-Payment Sequence Diagram

```mermaid
sequenceDiagram
    autonumber
    actor Buyer
    participant FE as Basalam Frontend (source)
    participant Internal as services.basalam.com /web/v1/order
    participant Official as openapi.basalam.com /v1
    participant Lab as Lab client (mock only)
    participant Mock as Local mock 127.0.0.1

    Note over Buyer,Mock: No real payment or wallet debit was executed. Arrows to Internal and Official are source-observed or UNVERIFIED; lab arrows went only to Mock.

    Buyer->>FE: Choose wallet payment
    FE->>Internal: GET /web/v1/order/invoice/{id}/payment-drivers?utm=...
    Internal-->>FE: {drivers:{main, more, modal}}
    Note over FE: Source normalizer maps ids: 2=wallet, 1=cash, 8=vendor_balance, 7=payLines; unknown=other
    FE->>FE: amount = min(payable, credit.total) or min(payable, barghmanBalance); remainder = payable - amount
    FE->>Internal: POST /web/v1/order/invoice/{id}/payment {payDrivers:{wallet:{amount}, onlinePayment?}, callback}
    Note over FE,Internal: SOURCE OBSERVATION only; lab hard guard blocks all live POSTs before network
    Internal-->>FE: 200 {url}
    FE-->>Buyer: Redirect to returned url; result path /cart/payment/result?success=...&invoiceId=...
    Note over Buyer,FE: Source parses success and invoiceId from result; app deep link basalam://basalam.mobi?success=true&invoiceId=...; this is not independent settlement proof

    par Mock-only contract execution (actually run in lab)
        Lab->>Mock: GET /web/v1/order/invoice/7002/payment-drivers?utm=research-lab
        Mock-->>Lab: synthetic drivers fixture
        Lab->>Mock: POST /web/v1/order/invoice/7002/payment {payDrivers:{wallet:{amount:250000}}, callback}
        Mock-->>Lab: 200 {url:"https://mock.invalid/cart/payment/result?success=true&invoiceId=7002"}
    and Official schema comparison (mock only)
        Lab->>Mock: POST /v1/invoices/7002/payments {pay_drivers:{mock_driver:{amount:250000, option_code:"mock"}}, callback, option_code:"mock"}
        Mock-->>Lab: 200 synthetic {url}
    end

    Note over FE,Official: Official POST /v1/invoices/{invoice_id}/payments documents pay_drivers + callback envelopes; wallet driver key and 200 response shape are UNVERIFIED
    FE-->>Official: (not executed) GET /v1/customer-orders and /v1/customer-orders/{order_id} to verify paid_at after settlement
    Note over Official: paid_at and amount are documented; link from internal invoice to customer order is UNVERIFIED
```

**Reading the diagram:** the top half is the source-observed internal payment flow; the `par` block is what the lab actually executed against `127.0.0.1`; the bottom official read is the documented verification surface, not a live operation. Real wallet debit, gateway handling, payment settlement, and finalized-order confirmation remain unproven.

---

## 12. Final Technical Conclusion

### Overall result: **`PARTIALLY FEASIBLE`**

The source and mock evidence supports the **shape** of the internal basket, factor, invoice-read, driver-discovery, and wallet-payment requests, and the official OpenAPI documents part of the payment, balance, Spend Credit, and customer-order surface. However, live behavior and the central basket/factor → payable invoice transition are not verified. This is not a `FULLY FEASIBLE` result and should not be treated as production-ready.

### Answers to the eight required questions

1. **Can a product be added to the basket via the internal endpoint?**
   - **Supported by source and mock, not live-verified.** `SOURCE OBSERVATION`: `POST /web/v1/order/basket/item?light=<bool>` with `{productId, quantity, variationId}`; batch `POST /basket/items`; delete `DELETE /basket/item/{id}`. `MOCK TEST RESULT`: all passed against the local mock. Production live behavior is `UNVERIFIED`/`NOT_VERIFIED`; no live add was attempted.

2. **Can it create a payable invoice?**
   - **Not verified.** `SOURCE OBSERVATION`: factor creation via `POST /web/v1/order/factors` plus `POST /factors/items`, and invoice reads via `/invoice/payable`, `/invoice/unpaid`, `/invoice/{id}`. No downloaded bundle call was found that converts the active basket or a factor into a payable invoice. `MOCK TEST RESULT`: wrappers work against synthetic fixtures; end-to-end conversion is `NOT_VERIFIED`. Reading `/invoice/payable` is not creating an invoice.

3. **Can the buyer pay with their Basalam wallet?**
   - **Source-observed and mock-tested only; not live-verified.** `SOURCE_OBSERVED_BUT_UNDOCUMENTED`: internal driver discovery and payload builder produce wallet `payDrivers.wallet` and mixed `onlinePayment` remainders; invoice and factor payment envelopes were mock-tested. `MOCK_TESTED_ONLY`: all builder/payment tests used the local mock. Real wallet debit and live payment behavior are `NOT_VERIFIED`; the official payment schema does not document a wallet driver key.

4. **Can the finalized order be verified?**
   - **Documented and mock-tested read surface, not live-verified.** `VERIFIED FACT`: official `GET /v1/customer-orders` and `GET /v1/customer-orders/{order_id}` expose fields including `amount`, `paid_at`, `created_at`, `customer`, and `parcels`; docs require `customer.order.read` (admin for all). `MOCK TEST RESULT`: both list and detail returned synthetic order `8001` with `amount: 250000` and `paid_at: "2026-01-01T00:00:00Z"`. No live finalized order was checked, and the link from an internal invoice/factor to a customer order is `UNVERIFIED`.

5. **What are the official steps?**
   - Official snapshot/docs describe: `GET /v1/baskets` (basket read); `GET /v1/invoices/payable` (required `page`, `per_page`) and `GET /v1/invoices/unpaid` (optional `invoice_id`, `status` enum, paging, `sort`); `POST /v1/invoices/{invoice_id}/payments` with required `pay_drivers: map<string, PaymentDriver>` and `callback`, optional `option_code`, `national_id`, `pay_for_pro_subscription`, response schema `{}`; `POST /v1/users/{user_id}/balance` with `filters: BalanceFilter[]` returning `array<int>` and `HTTPBearer`; `POST /v1/users/{user_id}/expenses` for Spend Credit (schema fields; `HTTPBearer`; docs scope `customer.wallet.write`); `GET /v1/customer-orders` and `GET /v1/customer-orders/{order_id}` (docs scope `customer.order.read`); `GET /v1/pay/methods`; and `POST /v1/payments/{payment_id}/callbacks?callback=...` (callback endpoint). No official add-to-basket endpoint or basket→payable-invoice conversion was observed in the local OpenAPI snapshot, and the official wallet driver key is undocumented (`UNVERIFIED`).

6. **What are the undocumented internal API steps?**
   - Source-observed internal website endpoints (not in the local official OpenAPI snapshot): `POST /web/v1/order/basket/item` and `/basket/items` (add), `DELETE /web/v1/order/basket/item/{id}`, `GET /web/v1/order/basket`, `/summary`, `/items`, `/items/echo`, inactive-items paths on `order-stage-1.basalam.com`, address read/write and `PUT /basket/address`, `PUT /basket/delivery-method`, `GET`/`PUT /basket/shipping-rates`, `POST /web/v1/order/factors`, `POST /factors/items`, `GET`/`DELETE /factors/{id}`, factor coupon/method/payment wrappers, `GET /invoice/payable`, `/invoice/unpaid`, `/invoice/{id}`, `/invoice/{id}/payment-drivers`, `POST /invoice/{id}/payment`, and `DELETE /invoice/{id}`. The internal invoice payment wrapper strips top-level `invoiceId`; factor payment keeps it. All of these are `SOURCE OBSERVATION`; only mock contracts were exercised and no live mutation was performed.

7. **Which steps are verified from source/mock only?**
   - `VERIFIED_WITH_MOCK` / `MOCK_TESTED_ONLY` / `SOURCE OBSERVATION`: basket read/add/batch/delete and summary; shipping/address/delivery wrappers; factor create/items/detail; invoice payable/unpaid/detail reads; payment-driver normalization and fallback; amount selection and payload builder branches for wallet, partial wallet, vendor balance, cash/online, gold, BARGHMAN installment, SALAMPAY, OTHER, and AZKI-like methods; internal invoice vs factor payment envelopes; official payment envelope with synthetic `mock_driver`; official balance and Spend Credit schema mocks; official customer-order list/detail shape; official pay-methods mock. These do not establish live behavior, real wallet payment, real settlement, or production constraints.

8. **What is the exact remaining blocker for a fully autonomous purchase?**
   - **Exact blocker:** there is no authorized, isolated live test account/session and approval for state-changing experiments, and the observed source is missing the server-side transition that creates/marks a payable invoice from the basket/factor (and does not prove wallet settlement or invoice→customer-order linkage). The immediate missing experiment is an authenticated live-read-only capture plus a separately approved designated-account state-changing checkout run (without real wallet payment) to observe the basket/factor→payable-invoice step and verify IDs; only after that could an isolated sandbox/test-account wallet payment with explicit approval be considered.

---

## 13. Remaining Unknowns

- **Basket live behavior:** exact live auth/session acceptance, CSRF/cookie requirements, add-item success response, error statuses, duplicate-product/variation merging, stock/inventory rejection, quantity limits, inactive-item recovery, and coupon behavior are `UNVERIFIED`.
- **Missing conversion:** the exact endpoint or server action that turns a basket or factor into a payable invoice; whether any such conversion is implicit; and whether `factor.order.id`, invoice id, and customer order id are ever equal or linked. `UNVERIFIED` / `NOT_VERIFIED`.
- **Entity lifecycle:** whether creating a factor alone creates an order/invoice, whether deleting an invoice/factor affects a customer order, and which actions are idempotent. `UNVERIFIED`.
- **Internal payment live behavior:** whether the returned `{url}` points to a real gateway/result flow, how errors are represented, whether wallet eligibility differs per account, and whether the internal wallet request actually debits the buyer wallet and settles the invoice. `UNVERIFIED`; no real payment allowed.
- **Official payment wallet mapping:** the official map key and payload needed for a wallet driver (if any), official auth requirements, and the actual 200 response body (schema `{}`) are `UNVERIFIED`.
- **Result verification semantics:** what `success=true` on the internal callback means, whether `paid_at` alone proves finalization, and whether parcel/fulfillment status also matters. `UNVERIFIED`.
- **Wallet balance:** unit/order of `array<int>` and the exact behavior of each `BalanceFilter` combination. `UNVERIFIED`.
- **Spend Credit semantics:** official marketplace `reason_id` values/registry, `types` enum, `settleable` meaning, `references.order_id` and `references.payment_method` key/value semantics, amount units, and whether Spend Credit is intended for marketplace checkout. `UNVERIFIED`; no real call made.
- **Official auth details:** which endpoints accept third-party OAuth tokens, first-party client identity acceptance, refresh behavior, rate limits, and CAPTCHA/anti-bot requirements. `UNVERIFIED`.
- **Sandbox:** no isolated official sandbox endpoint was identified; safe live payment verification remains unavailable until one is established.
- **Source coverage:** only downloaded public JS chunks were inspected; lazy chunks or server-side implementations could contain additional flow logic. `INFERENCE` caveat.

---

## 14. Recommended Next Step

1. **Keep the lab isolated and do not integrate anything into production.** Preserve the hard live-write guard and disposable directory boundary.
2. **First run an authorized, credentialed read-only baseline** (only after explicit approval and with an authorized account/session provisioned through environment variables): exercise `GET /web/v1/order/basket`, `/invoice/payable`, `/invoice/unpaid`, `/invoice/{id}`, `/invoice/{id}/payment-drivers` (for an existing invoice), official `/v1/baskets`, `/v1/invoices/payable`, `/v1/invoices/unpaid`, `/v1/customer-orders`, `/v1/pay/methods`, and record sanitized evidence (`LIVE READ-ONLY RESULT`). Compare internal and official IDs and inspect whether any existing payable invoice has a discoverable provenance. Do not call POST `/balance` live in this read-only phase because the guard blocks it.
3. **Before any write, request explicit separate authorization and a designated test account.** If approved, run the smallest state-changing checkout experiment **without payment**: add one item, select address/shipping if needed, capture network/devtools evidence for any request that creates or marks a payable invoice, and inspect how basket item/factor/invoice IDs relate. Stop immediately if the flow requires payment or any irreversible action. This is the missing experiment identified in sections 4 and 12.
4. **Treat real wallet payment as a separate, higher-risk experiment.** Only if an isolated official sandbox or explicitly designated low-value test account with controlled balance and written approval exists, test one minimal wallet payment path and verify official `GET /v1/customer-orders` result fields. Never use a real buyer wallet or production order for lab verification.
5. **Resolve Spend Credit and official payment contract gaps in writing** before considering any use: obtain official marketplace reason IDs, `types`/`settleable`/`references` semantics, official wallet driver key, and payable/unpaid/payment response schemas. Until then, keep them `UNVERIFIED` and mock-only.
6. **Only after all live phases are separately authorized and evidenced** should a production integration design be considered; that is outside this disposable research lab and must not reuse experimental code automatically.
