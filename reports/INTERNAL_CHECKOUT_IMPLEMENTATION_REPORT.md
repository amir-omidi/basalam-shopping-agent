# Internal Checkout Implementation Report

**Repository:** `basalam-shopping-agent`  
**Date:** 2026-12-31  
**Status:** Production module implemented and integrated; real state-changing checkout execution remains disabled. No commit or push performed.  
**Evidence labels used throughout:** `VERIFIED FACT`, `SOURCE OBSERVATION`, `MOCK TESTED`, `LIVE READ-ONLY VERIFIED`, `INFERENCE`, `UNVERIFIED`, `BLOCKED`.

---

## 1. Executive Summary

A real, isolated, independently removable internal Basalam checkout module has been implemented in the existing Java 17 backend and React frontend.

- **Backend:** New package `com.basalam.internalcheckout` containing a 39-operation endpoint registry, request builders and validation for basket, shipping/address/delivery, Factor, Invoice, payment, wallet, official payment, balance, Spend Credit, and customer-order reads. It exposes backend-owned overview, endpoint inventory, capabilities, architecture, research findings, preview, mock execution, and live read-only execution routes under `/api/internal-checkout/`.
- **Frontend:** A collapsible React section titled **«مهندسی معکوس و زیرساخت خرید باسلام»** with subtitle **«بررسی APIهای داخلی، ساخت درخواست‌های خرید و وضعیت پیاده‌سازی»** has been added below the existing shopping/history area. It renders backend-owned counters, architecture stages and unresolved transitions, grouped endpoint explorer, request builder/preview, mock/live-read-only execution panel, and research findings.
- **Safety:** `MOCK` is the default. `LIVE READ-ONLY` is allowed only for positively classified `READ_ONLY` + `GET` operations. `LIVE STATE-CHANGING` and all payment/write operations are explicitly blocked with `LIVE_EXECUTION_DISABLED`. No real basket, Factor, Invoice, payment, wallet debit, or Spend Credit call is implemented or reachable.
- **Verification:** Full backend test suite (`mvn -q test`) passes, including 27 new tests. Frontend typecheck, production build, and 5 Vitest/jsdom tests pass. A real Java backend process was started in mock mode and verified with 25 HTTP integration checks directly and through the Vite dev proxy.

**Key evidence distinction:** The module's *capability to construct and mock* these contracts is implemented and tested (`MOCK TESTED`). Live Basalam server behavior is not claimed as verified: no authenticated live request was executed in this environment, and live read-only calls with absent credentials return `SKIPPED_MISSING_CREDENTIALS` with zero network activity. No implementation claim is labeled `LIVE READ-ONLY VERIFIED` except the reserved evidence label itself.

---

## 2. Scope, Constraints, and Non-Goals

### In scope

- Isolated backend module with no Spring, database, Hibernate, or new framework; only existing `HttpServer`, `Json`, Jackson, and JUnit 5.
- Explicit allowlisted operations; no arbitrary URL or HTTP method accepted from the client.
- Backend-owned request previews with method, URL, headers description, query, body, evidence, side-effect classification, and execution eligibility.
- Mock gateway with success, HTTP error, and unknown-response scenarios.
- Internal and official gateways that can only perform positively classified read-only GET requests, with credential presence checks before network I/O.
- Wallet/payment contract branches observed in prior source research, including the distinction between internal invoice payment, internal factor payment, and official invoice payment.
- React integration with loading, empty, validation, backend-unavailable, unsupported/blocked, mock success/failure, and unknown-response states.
- Minimal integration points and exact removal instructions.

### Non-goals / intentionally absent

- No real checkout, basket mutation, Factor creation/deletion, Invoice creation/deletion, payment initiation, wallet debit, or Spend Credit consumption.
- No Factor→payable Invoice transition; no invented invoice-creation endpoint.
- No `/v1/users/{id}/expenses` use as a marketplace payment substitute.
- No claim that the official `pay_drivers` wallet key is documented.
- No changes to `ShoppingAgent`, `PaymentService`, existing checkout behavior, or legacy Java-served `src/main/resources/web/index.html`.
- No changes to preserved research reports or fixtures in `reports/` and `research-lab/`.

---

## 3. Evidence Taxonomy

The following labels are returned by the backend and displayed in the frontend. They are not interchangeable.

| Label | Meaning | Use in this implementation |
|---|---|---|
| `VERIFIED FACT` | Directly supported by the preserved local OpenAPI/SDK snapshot or deterministic local test evidence. | Official schema facts from preserved research; local deterministic tests. Does **not** mean a live Basalam endpoint was called. |
| `SOURCE OBSERVATION` | Observed in downloaded public frontend/source bundles. | Internal endpoint paths, request fields, payment payload branches, callback patterns. Client-code evidence, not proof of current server behavior. |
| `MOCK TESTED` | Exercised through the module's synthetic mock gateway and local tests. | All 34 builder-supported operations' mock fixtures; frontend mock states. |
| `LIVE READ-ONLY VERIFIED` | Reserved for a genuinely authenticated live read-only response. | **No live authenticated call was made; no result carries this label.** |
| `INFERENCE` | Reasoned conclusion without direct proof. | Used only where explicitly described as inferred, not as verified live behavior. |
| `UNVERIFIED` | Untested, undocumented, or lacking sufficient evidence. | Live response shapes, settlement/debit outcomes, Factor→Invoice transition, official wallet driver key, Spend Credit marketplace semantics, etc. |
| `BLOCKED` | Prevented by this module's security policy. | Live state-changing operations, POST balance in live-read-only mode, Spend Credit, and all real payment paths. |

---

## 4. Preserved Research Inputs and Sources

The following prior artifacts were preserved untouched and treated as source evidence:

- `reports/PURCHASE_WORKFLOW_MASTER_BLUEPRINT.md`
- `reports/PURCHASE_WORKFLOW_RESEARCH_V2.md`
- `reports/openai_document.json`
- `research-lab/basalam-checkout/reports/CHECKOUT_EXPERIMENT_REPORT.md`
- `research-lab/basalam-checkout/results/mock-research-results.json`
- `research-lab/basalam-checkout/config/endpoints.json`
- `research-lab/basalam-checkout/fixtures/` (synthetic shapes reused conceptually by mock fixtures)
- `research-lab/basalam-checkout/src/payment/payment-research.js`

Research-lab remains a separate research artifact; the new implementation is a production project module, not a copy of the standalone research page.

---

## 5. Module Architecture and Minimal Integration Points

### Backend package layout

`src/main/java/com/basalam/internalcheckout/`

| Subpackage | Responsibilities |
|---|---|
| `domain` | Immutable endpoint, capability, evidence, execution mode/result, request preview, input field, validation/unsupported/unknown-operation exceptions, gateway response. |
| `config` | `CheckoutEndpointRegistry` (39-operation allowlist and metadata), `CheckoutOperationCatalog` (backend-owned input hints and synthetic samples), `CheckoutCredentials` (environment-backed internal live credentials). |
| `builder` | `CheckoutRequestBuilderRegistry`, `BuilderSupport`, and builders for basket, shipping/address/delivery, Factor, Invoice, payment payload branches, and payment envelopes. |
| `service` | `CheckoutService` (source of truth for metadata, previews, execution policy, result mapping), `CheckoutResponseParser` (recognized/unknown fields and unknown root detection), `CheckoutRedactor`. |
| `gateway` | `CheckoutGateway`, `MockCheckoutGateway` + fixtures, `InternalBasalamCheckoutGateway`, `OfficialBasalamCheckoutGateway`, and guarded `LiveGatewaySupport`. |
| `http` | `InternalCheckoutHttpHandler` implementing `/api/internal-checkout/*` routes, limits, error mapping, and JSON responses. |

### Backend integration point (only existing backend file modified)

`src/main/java/com/basalam/web/WebServer.java`:

1. Imports `InternalCheckoutHttpHandler`.
2. Holds one `InternalCheckoutHttpHandler` field initialized as `new InternalCheckoutHttpHandler(config)`.
3. Delegates early in `handle` when `internalCheckout.matches(path)` is true.

No existing route, checkout logic, `ShoppingAgent`, or `PaymentService` code was changed.

### Frontend integration point

- `frontend/src/services/internalCheckoutApi.ts`: typed API client calling only the module base `/api/internal-checkout`.
- `frontend/src/components/InternalCheckoutSection.tsx`: collapsible section and all module UI.
- `frontend/src/App.tsx`: one import and one `<InternalCheckoutSection />` placement below the existing history area.
- Tests/config added: `InternalCheckoutSection.test.tsx`, `frontend/src/test/setup.ts`, `frontend/vitest.config.ts`, test script/dev dependencies in `frontend/package.json` and lockfile.

---

## 6. Endpoint Registry and Allowlist

**Implemented and `MOCK TESTED`:**

- **39 total operations** in the backend allowlist.
- **34 builder-supported operations** with input metadata and synthetic sample input.
- **5 deliberately unsupported operations** (no builder, no invented contract):
  - `internal.basket.echo-update`
  - `internal.address.create`
  - `internal.address.update`
  - `internal.factor.address.update`
  - `internal.factor.method`
- **17** operations are positively classified `READ_ONLY` + `GET` and therefore eligible for optional live read-only execution.
- **22** operations are live-blocked:
  - 21 `STATE_CHANGING` operations (including all payment and Spend Credit operations).
  - 1 `READ_SEMANTICS_POST_BLOCKED` operation: `official.wallet.balance` (`POST /v1/users/{user_id}/balance`).
- **16 builder-supported state-changing operations** + **1 builder-supported POST-read-blocked operation** remain mock-only; they never become live-allowed.

Each endpoint metadata row includes: ID, category, method, base/path, stage, purpose, payload/response description, authentication description, side effect, evidence label, implementation status, test status, live-execution flag, builder/mock flags, limitation, source reference, input fields, sample input, and execution eligibility.

**Evidence:** Registry/allowlist and metadata are local implementation facts (`VERIFIED FACT` for local tests). Endpoint paths and internal contracts are `SOURCE OBSERVATION`; official schema facts are `VERIFIED FACT` from preserved OpenAPI. None are live server verification.

---

## 7. Request Builders, Validation, and Preview Contract

**Implemented and `MOCK TESTED`** for 34 operations:

- **Basket:** read, summary, items, add-item (`camelCase` body + `light` query), add-batch, delete-item, inactive-list, inactive-restore, official basket read.
- **Shipping/address/delivery:** rates read/select, address read/select/delete, delivery select.
- **Factor:** create, add-items (`snake_case` item fields `product_id`, `variation_id`), detail, delete.
- **Invoice:** payable list, unpaid list, detail, payment-drivers, delete, official payable/unpaid.
- **Payments:** internal invoice payment, internal factor payment, official invoice payment, internal payment payload branches.
- **Wallet/official reads:** official pay methods, official customer-order list/detail, official balance (mock-only, POST), official Spend Credit (mock-only, state-changing).
- **Unsupported source-observed operations:** listed explicitly as `UNSUPPORTED_OPERATION` / `NOT_EXECUTED` / `BLOCKED`.

### Preview behavior

`POST /api/internal-checkout/preview` accepts only an allowlisted `operation` ID and a JSON-object `input`. Client-supplied URL/method fields are ignored and cannot alter generated requests.

The backend returns a `CheckoutRequestPreview` containing:

- generated method, base URL, resolved path, full URL;
- headers description with redacted credential placeholders only;
- query and body;
- evidence label and side-effect classification;
- mock/live-read-only execution eligibility and reason;
- payload verification flag, uncertainty description, wrapper behavior, and destination.

### Validation

Builders validate required/optional fields, types, positive/non-negative integers, enums, unknown fields, payload limits, and cross-field conditions (for example, `amount <= payableAmount`, required `providerCode` for `payLines`, required `otherMethodId`/`otherMethodName` for `other`, valid `https` callback for official payment, allowed filter keys for balance, positive `reference_id` and `amount` for Spend Credit, and no token-like/unknown fields). Validation failures return `VALIDATION_ERROR` with `status: NOT_EXECUTED` and a list of messages.

Evidence: Contracts are implemented and locally `MOCK TESTED`; field semantics are `SOURCE OBSERVATION` where observed in client bundles, with explicit `UNVERIFIED` limitations where the source contract is incomplete.

---

## 8. Capability Model and Execution Mode Policy

**Implemented and tested:**

| Mode | Default | Allowed behavior | Blocked behavior |
|---|---|---|---|
| `mock` | Yes | Runs the local synthetic `MockCheckoutGateway` for builder-supported operations. No network calls. | Unsupported operations return `NOT_EXECUTED` / `BLOCKED`. |
| `live-read-only` | No | Only `READ_ONLY` + `GET` endpoints with `liveExecutionAllowed=true`. Missing credentials skip before network. | State-changing operations and POST balance return `LIVE_EXECUTION_DISABLED`; no bypass exists through `/execute` or `/live-read-only-execute`. |
| `live-state-changing` | No | **Never** executed. | Always rejected with `LIVE_EXECUTION_DISABLED` before any gateway call. |

- `/execute` with omitted/empty `mode` defaults to `mock`.
- `/live-read-only-execute` forces `live-read-only` server-side; a client cannot use it to bypass policy.
- `/mock-execute` forces `mock` server-side.
- Mock scenarios:
  - `success` (default) → `MOCK_RESULT` with `synthetic=true`.
  - `http-error` → `MOCK_FAILURE`.
  - `unknown-response` → `MOCK_RESULT` with `unknownResponseStructure=true` and raw/parsed output preserved conservatively.
- A live read-only call without credentials returns `SKIPPED_MISSING_CREDENTIALS`, `evidence=UNVERIFIED`, `executed=false`, `synthetic=false`, with zero network requests.

**Evidence:** Policy and rejection behavior are `MOCK TESTED` / local deterministic `VERIFIED FACT`. Absence of real writes is `BLOCKED` by design. Live Basalam responses remain `UNVERIFIED` because no authenticated live session was available.

---

## 9. Gateway Implementation and Live Read-Only Guardrails

### `CheckoutGateway` implementations

- `MockCheckoutGateway`: returns synthetic fixtures for all 34 builder-supported operations and controlled failure/unknown structures. `MOCK TESTED`.
- `InternalBasalamCheckoutGateway`: internal host allowlist (`services.basalam.com`, `order-stage-1.basalam.com`), optional `Authorization: Bearer …` from `CHECKOUT_INTERNAL_BEARER_TOKEN`, optional `Cookie` from `CHECKOUT_INTERNAL_COOKIE`, synthetic `X-Client-Info`. Missing credentials skip with zero network. `SOURCE OBSERVATION` + local guard tests.
- `OfficialBasalamCheckoutGateway`: official host allowlist (`openapi.basalam.com`), Bearer token from existing `AppConfig.basalamToken` (`BASALAM_ACCESS_TOKEN`, legacy fallback `BASALAM_TOKEN`). Missing token skips with zero network. `VERIFIED FACT` for schema-derived endpoints; live behavior `UNVERIFIED`.

### Guardrails in `LiveGatewaySupport`

- Rejects non-`GET`, non-`liveExecutionAllowed`, or state-changing endpoints before network.
- Requires preview URL to start with the allowlisted base + resolved path and verifies exact URI scheme (`https`), host, port, and raw path (hardened against path-prefix attacks).
- Rejects redirects (`HttpClient.Redirect.NEVER`; 3xx mapped to `REDIRECT_BLOCKED`).
- Fixed connect/timeout policy (10s connect, 15s request), no retry loop.
- Response size cap (256 KiB checked after body arrival; oversized responses rejected).
- Sanitized error codes: `LIVE_EXECUTION_DISABLED`, `URL_NOT_ALLOWED`, `WRONG_GATEWAY`, `REDIRECT_BLOCKED`, `RESPONSE_TOO_LARGE`, `TIMEOUT`, `INTERRUPTED`, `NETWORK`.

**Evidence:** Guardrail behavior is locally tested (`MOCK TESTED` / local `VERIFIED FACT`); live host acceptance and live response behavior remain `UNVERIFIED`.

---

## 10. Wallet, Payment, Invoice, Factor, Balance, and Spend Credit Contracts

### Internal payment payload branches (`SOURCE OBSERVATION`, `MOCK TESTED`)

Base internal payload is `{ payDrivers: {}, invoiceId: <id> }`, with optional top-level `service_fee` when `serviceFee.applied` is true and optional `callback`.

| Branch | Observed payload behavior |
|---|---|
| Full wallet (`wallet`) | `payDrivers.wallet = { amount: payable }`, no `onlinePayment`. |
| Partial wallet + online (`wallet`) | `payDrivers.onlinePayment = { amount: payable - amount }` when remainder nonzero, plus `payDrivers.wallet = { amount }`. |
| Vendor balance (`vendor_balance`) | `payDrivers.vendor_balance = { amount }` when nonzero, plus `onlinePayment` remainder when nonzero. |
| Gold / Barghman installment (`gold`, `barghmanInstallment`) | `onlinePayment` remainder when nonzero, plus `wallet = { amount }`. |
| Cash (`cash`) | `onlinePayment = { amount: payable }`. |
| `payLines` | `payDrivers.payLines = { amount: payable, optionCode: providerCode }` plus top-level `optionCode`. |
| Other (`other`) | `payDrivers.onlinePayment = { amount: payable, optionCode: String(otherMethodId) }` plus top-level `optionCode = otherMethodName`. |
| Named gateways (`azki`, `tara`, `digipay`, `torobpay`, `kalabarg`) | `payDrivers[type] = { amount: payable, optionCode: type }` plus top-level `optionCode = type`. |

`cardTransfer` is explicitly unsupported/`UNVERIFIED` and rejected by validation. Payment input `paymentType` accepts canonical case-insensitive normalization.

### Envelope differences (`SOURCE OBSERVATION` / `VERIFIED FACT`)

- **Internal Invoice payment:** `POST /web/v1/order/invoice/{id}/payment`; wrapper **strips top-level `invoiceId`** before the request body; callback route `/cart/payment/result` with `userId` and optional iOS/app surface suffix.
- **Internal Factor payment:** `POST /web/v1/order/factors/{factorId}/payment`; body **preserves `invoiceId = factor.order.id`**; callback route `/account/chats/factor/payment/result` with `userId` and `identifier` (vendor owner hash). `factor.order.id` is **not proven** to be a payable Invoice ID (`NOT_PROVEN_INVOICE_ID`).
- **Official Invoice payment:** `POST /v1/invoices/{invoice_id}/payments`; documented snake_case envelope `pay_drivers` map with optional per-driver `option_code`, required `https` callback, optional `option_code`, `national_id`, `pay_for_pro_subscription`; 200 response schema is `{}` in preserved snapshot. The official wallet driver key is `UNVERIFIED`. Mock-only; live blocked.

### Official balance and Spend Credit

- **`POST /v1/users/{user_id}/balance`** (`VERIFIED FACT` schema): body `{ filters: [{cash, settleable, vendor, customer, gold, salam_tamin}] }`; response `array<int>` but units/order `UNVERIFIED`. Classified `READ_SEMANTICS_POST_BLOCKED` and never live-executed because method is POST.
- **Spend Credit** (`POST /v1/users/{user_id}/expenses`): required `reference_id > 0`, `amount > 0`, `description`; optional `reason_id`, `types`, `settleable`, `references`, `first_spent_from_cash`. `VERIFIED FACT` for schema, `UNVERIFIED` for marketplace field meanings. It is **not** implemented as a payment substitute and is `BLOCKED` live.

**Evidence:** All branches are source-observed and locally `MOCK TESTED`; no real payment, wallet debit, settlement, balance read, or Spend Credit call was performed (`BLOCKED` live / `UNVERIFIED` live behavior).

---

## 11. Purchase Flow Distinctions and Unresolved Transitions

The backend architecture view and frontend expose separated stages and explicit distinctions (`SOURCE OBSERVATION` / `VERIFIED FACT` as labeled per item):

1. Basket (including official read; no official add-to-basket endpoint in local snapshot).
2. Shipping/address/delivery.
3. Factor creation/items/detail/payment (chat/seller flow).
4. Payable Invoice (existing Invoice list/detail/payment-drivers/delete; **no observed Invoice creation endpoint**).
5. Payment (three separate internal invoice, internal factor, and official paths).
6. Customer order verification (official customer-order reads only).

Explicit unresolved transitions carried in metadata and UI:

- **Factor → payable Invoice:** `UNVERIFIED` — no observed call converts Factor to a payable Invoice.
- **Basket → payable Invoice:** `UNVERIFIED` — cart hook only reads existing `invoiceId`/basket; creation transition not observed.
- **Invoice payment → customer order:** `UNVERIFIED` — creating/linking a customer order after payment not proven.
- **`factor.order.id` → Invoice ID:** `UNVERIFIED` — equality is not assumed.

The module does not invent a Factor→Payable Invoice transition and preserves separate identities for Factor creation, Factor items, Factor detail, Invoice payable state, Invoice creation (`NOT OBSERVED`), payment, and customer order verification.

---

## 12. HTTP API Surface and Result Semantics

All routes are handleChecked and JSON-only under `/api/internal-checkout/`; body size limited to 64 KiB.

| Method | Route | Purpose |
|---|---|---|
| `GET` | `/overview` | Title/subtitle, modes, counters, safety summary, integration summary, unresolved count. |
| `GET` | `/endpoints` | 39 endpoint metadata rows with input fields/sample inputs/eligibility. |
| `GET` | `/capabilities` | Per-operation capability rows, unsupported list, wallet branches, policies. |
| `GET` | `/architecture` | Stages, unresolved transitions, distinctions, payment comparisons, wallet branches, safety. |
| `GET` | `/research` | Backend-owned research findings with evidence labels. |
| `POST` | `/preview` | Validate input and generate request preview; no execution. |
| `POST` | `/mock-execute` | Forced mock execution. |
| `POST` | `/execute` | Mode-based execution; omitted mode defaults to mock; live state-changing disabled. |
| `POST` | `/live-read-only-execute` | Forced live-read-only; blocked unless positively classified GET. |

Error mapping:

- `400` `INVALID_REQUEST` / `VALIDATION_ERROR` / `UNKNOWN_OPERATION` with `status: NOT_EXECUTED`.
- `422` `UNSUPPORTED_OPERATION` with `status: NOT_EXECUTED`, `evidence: BLOCKED`.
- `404` unknown module route; `405` wrong method.
- `500` sanitized `INTERNAL_ERROR` without exception details or secrets.
- Execution results use explicit statuses: `MOCK_RESULT`, `MOCK_FAILURE`, `LIVE_READ_ONLY_RESULT`, `LIVE_READ_ONLY_FAILED`, `SKIPPED_MISSING_CREDENTIALS`, `NOT_EXECUTED`, `LIVE_EXECUTION_DISABLED`.

**Evidence:** Routes and mappings are locally `MOCK TESTED` and covered by actual Java HTTP server tests (`WebServer` delegation included).

---

## 13. Frontend Integration and UX Behavior

`frontend/src/components/InternalCheckoutSection.tsx` is a collapsible, RTL, project-styled section placed below the existing checkout/progress/history area in `App.tsx`. It fetches all metadata from the backend; it does not hardcode endpoint contracts, preview URLs/bodies, business rules, counters, findings, or a mock fallback.

Implemented states and sections (`MOCK TESTED` in Vitest/jsdom):

- Exact Persian title and subtitle, always visible in the section header even while closed/loading.
- Loading state, backend-unavailable alert with retry, filter/search empty state, and no-selection builder empty state.
- Backend-computed technical counters and evidence-count distribution.
- Architecture stage cards, unresolved transitions (including Factor→Invoice), entity distinctions, three-payment comparison, and 9 internal wallet payload branches.
- Grouped endpoint explorer with category filter, search, evidence/method/live/unsupported badges, and selection.
- Request builder with backend input-field hints and backend sample JSON textarea; preview generation only via backend `/preview`; displays method/URL/headers query/body/evidence/eligibility/limitations.
- Validation error display (local JSON object syntax plus backend `validationErrors`), unsupported-operation panel (`NOT EXECUTED · BLOCKED`), and disabled preview/execute for unsupported operations.
- Execution panel with `MOCK` (default) and `LIVE READ-ONLY` modes, mock scenario selection (`success`, `http-error`, `unknown-response`), explicit disabled `LIVE STATE-CHANGING` notice, per-endpoint live block notice, and result cards.
- Result cards visibly distinguish `MOCK RESULT`, `MOCK FAILURE`, `LIVE READ-ONLY RESULT`, `SKIPPED — MISSING CREDENTIALS`, `NOT EXECUTED`, and `LIVE EXECUTION DISABLED`, with evidence, executed/synthetic flags, HTTP status, limitations, unknown fields, and unknown-structure warning (`UNKNOWN_RESPONSE_STRUCTURE`).
- Backend-driven research findings with evidence labels.

The legacy Java-served `src/main/resources/web/index.html` remains unchanged to preserve existing behavior and tests; the active React frontend is the integration target.

---

## 14. Security, Redaction, and Error Handling

**Implemented and tested:**

- No credentials in previews: header descriptions use `Bearer [REDACTED]` / `[REDACTED]` placeholders; real credential values are only read from environment at live execution time.
- No tokens/cookies in errors or logs: `CheckoutRedactor` redacts sensitive JSON keys (`authorization`, `cookie`, `token`, `password`, `secret`, mobile, email, address, national ID, etc.) and bearer/JWT/assignment patterns, including in error text and result serialization.
- Preview credentials never come from client input; client `url`/`method`/token-like input fields are ignored/rejected by builders.
- Operation IDs validated against the backend registry; unknown IDs return `UNKNOWN_OPERATION`.
- Host and exact path allowlists in `LiveGatewaySupport`; redirects rejected; timeouts fixed; no retries for state-changing calls (none can reach a gateway).
- Request body size limit (64 KiB), response size cap, response cache-control `no-store`, `X-Content-Type-Options: nosniff`.
- Frontend renders all backend data as React text/preformatted JSON (no `dangerouslySetInnerHTML`), and API errors are parsed into explicit messages/validation lists.

**Evidence:** Local tests cover redaction, wrong gateway, URL/path tampering, non-GET block, live write rejection, missing credential skip, and unknown operation/validation errors. No secrets were found in implementation output or tests; synthetic test values only.

---

## 15. Test Coverage and Verification Results

### Backend (`mvn -q test` → pass)

New test classes under `src/test/java/com/basalam/internalcheckout/`:

- `CheckoutRegistryAndBuilderTest` — **9 tests**: registry/allowlist/unknown operation, unsupported set, metadata/execution flags, all 34 sample previews, unsupported builder rejection, basket validation/query/camelCase, Factor contract, wallet branch allocation, Factor vs Invoice envelope, official payment envelope/callback validation, official balance/Spend Credit schema validation.
- `CheckoutServiceTest` — **10 tests**: all 34 mock success fixtures, mock failure/unknown/unknown scenario mapping, unsupported result, live state-changing rejection/no bypass, missing credential skip with zero network, live read-only result/label, live failure redaction/error mapping, deterministic redaction, wrong gateway/non-GET/URL path guardrails, backend metadata counters/architecture/findings.
- `InternalCheckoutHttpIntegrationTest` — **8 tests**: all GET metadata routes, preview route and tamper resistance, validation/unknown/unsupported/malformed errors, mock scenarios/default mode, live write/POST balance blocking on both execute routes, live read-only missing-credential skip, unsupported execution, wrong method/route handling, actual `WebServer` delegation while legacy `/` remains unchanged.

Full suite result: **all existing and new backend tests pass**; pre-existing live-credential tests remain skipped as before (not introduced by this module).

### Frontend

- `npm run typecheck` → pass.
- `npm run build` → pass (Vite production build).
- `npm test` → **5 tests pass** (`frontend/src/components/InternalCheckoutSection.test.tsx`): loading/title/subtitle, backend unavailable + retry, grouped endpoints/filter empty/selection/preview/validation errors, mock success/failure/unknown response, and unsupported/live-blocked/live-read-only result distinctions.

### Real Java backend + Vite proxy integration

- Started the actual Java `Main` server on `127.0.0.1:18080` with `CHECKOUT_MODE=mock` (no live credentials used).
- Ran 25 Node HTTP checks against the real server: overview title/subtitle/counters, 39 endpoints, metadata fields, preview generation/redaction/side-effect eligibility, validation error, mock success/failure/unknown structure, live state-changing block, live payment block, POST balance block, live read-only missing-credential skip, unsupported operation, capabilities/wallet branches, architecture unresolved transition, research findings, and no raw bearer leakage. **25/25 passed.**
- Started Vite dev server with a temporary proxy config to the Java backend, confirmed `/`, `/src/App.tsx`, and `InternalCheckoutSection.tsx` are served with required title/subtitle, and reran the same 25 HTTP checks through the Vite `/api` proxy: **25/25 passed.**
- Stopped the temporary processes and removed the temporary proxy config after verification.

### Not tested live

- No authenticated Basalam internal session/token or official token was used for live calls.
- Therefore no positive `LIVE READ-ONLY VERIFIED` result exists; live read-only endpoint behavior, response shapes, and auth semantics remain `UNVERIFIED`.
- Real payment/settlement/wallet debit/Spend Credit were never attempted (`BLOCKED` by design).

---

## 16. Implemented Capability vs Verified Live Basalam Behavior

| Area | Implemented capability | Evidence status | Live Basalam behavior |
|---|---|---|---|
| Endpoint registry/allowlist (39) | Yes | Local `VERIFIED FACT` + `SOURCE OBSERVATION` per row | Not live-probed |
| Request builders/previews (34) | Yes | `MOCK TESTED` + `SOURCE OBSERVATION` | Payload acceptance `UNVERIFIED` |
| Unsupported operations (5) | Explicitly rejected, no invented contract | Local `VERIFIED FACT` + `BLOCKED` | `UNVERIFIED` |
| Mock gateway scenarios | Success/failure/unknown | `MOCK TESTED` | Synthetic only |
| Live read-only policy/guardrails | GET + allowlist only, skip without credentials | Local `MOCK TESTED` | No live call; `UNVERIFIED` |
| Live state-changing/payment/Spend Credit | Hard-blocked, no bypass | `BLOCKED` | Not attempted |
| Internal payment branches | Payload builders and mock fixtures | `SOURCE OBSERVATION` + `MOCK TESTED` | Settlement/debit `UNVERIFIED` |
| Official payment schema | Documented envelope and validation | `VERIFIED FACT` (schema) + `MOCK TESTED` | Wallet driver key/response `UNVERIFIED`; live `BLOCKED` |
| Official balance | Documented POST schema, mock-only due POST | `VERIFIED FACT` (schema) + `BLOCKED` live | Units/order `UNVERIFIED` |
| Spend Credit | Documented schema, mock-only, not payment substitute | `VERIFIED FACT` (schema) + `BLOCKED` live | Marketplace semantics `UNVERIFIED` |
| Factor→Payable Invoice | Explicitly not invented | `UNVERIFIED` | No evidence |
| Customer order creation/linkage | Only official read routes for verification | `VERIFIED FACT` (schema) + `UNVERIFIED` linkage | Creation/linkage not proven |

---

## 17. Removable Module and Exact Removal Steps

The module is designed to be removed without touching existing checkout behavior. Exact removal steps:

1. **Backend module:** delete `src/main/java/com/basalam/internalcheckout/` and `src/test/java/com/basalam/internalcheckout/`.
2. **Backend integration:** in `src/main/java/com/basalam/web/WebServer.java` remove only:
   - `import com.basalam.internalcheckout.http.InternalCheckoutHttpHandler;`
   - field `private final InternalCheckoutHttpHandler internalCheckout;` and its comment;
   - constructor line `this.internalCheckout = new InternalCheckoutHttpHandler(config);`
   - the `if (internalCheckout.matches(path)) { internalCheckout.handle(exchange, method, path); return; }` block in `handle`.
3. **Frontend module files:** delete:
   - `frontend/src/components/InternalCheckoutSection.tsx`
   - `frontend/src/components/InternalCheckoutSection.test.tsx`
   - `frontend/src/services/internalCheckoutApi.ts`
   - `frontend/src/test/setup.ts`
   - `frontend/vitest.config.ts`
4. **Frontend integration:** in `frontend/src/App.tsx` remove the `InternalCheckoutSection` import and the `<InternalCheckoutSection />` element.
5. **Test tooling (optional, only if no other tests need it):** remove `"test": "vitest run"` and test devDependencies (`vitest`, `jsdom`, `@testing-library/react`, `@testing-library/jest-dom`, `@testing-library/user-event`) from `frontend/package.json`, regenerate `frontend/package-lock.json` with `npm install`.
6. **Verify:** run `mvn test`, `npm run typecheck`, and `npm run build`; verify `git status` shows no remaining references to `internalcheckout`/`InternalCheckoutSection`/`internalCheckoutApi`.

No database schema, migration, environment variable requirement, or existing checkout class needs to be changed to remove the module. The legacy research reports/fixtures in `reports/PURCHASE_WORKFLOW_*`, `reports/openai_document.json`, and `research-lab/` are independent and can remain or be removed separately per research policy.

---

## 18. Change Inventory, Operational Notes, and Final Status

### New files

- `src/main/java/com/basalam/internalcheckout/**` (domain/config/builder/service/gateway/http).
- `src/test/java/com/basalam/internalcheckout/**` (3 test classes).
- `frontend/src/components/InternalCheckoutSection.tsx` and test.
- `frontend/src/services/internalCheckoutApi.ts`.
- `frontend/src/test/setup.ts`, `frontend/vitest.config.ts`.
- `reports/INTERNAL_CHECKOUT_IMPLEMENTATION_REPORT.md` (this report).

### Modified existing files (minimal integration only)

- `src/main/java/com/basalam/web/WebServer.java` (import, handler field/init, prefix delegation).
- `frontend/src/App.tsx` (import + `<InternalCheckoutSection />`).
- `frontend/package.json` / `frontend/package-lock.json` (test script + Vitest/jsdom/testing-library dev dependencies).

### Preserved untouched

- Existing `ShoppingAgent`, `PaymentService`, legacy checkout behavior, legacy Java-served `index.html`.
- Prior research reports and `research-lab/` artifacts; no previous report was modified.
- No secrets were added; no `.env` file was changed; synthetic test values only.

### Operational notes

- Internal live credentials (optional; absent by default): `CHECKOUT_INTERNAL_BEARER_TOKEN`, `CHECKOUT_INTERNAL_COOKIE`.
- Official live read token uses existing `AppConfig.basalamToken` (`BASALAM_ACCESS_TOKEN`, legacy `BASALAM_TOKEN` fallback).
- Missing credentials cause live-read-only to skip with zero network requests.
- Default execution mode is always `mock`; `CHECKOUT_MODE` and existing agent configuration are untouched.
- Reference to the pre-existing local port `8080` was not altered; integration verification used isolated port `18080` and a temporary Vite proxy config that was removed afterward.

### Final acceptance status

- Isolated internal checkout module implemented: **yes**.
- Minimal backend/frontend integration points: **yes**.
- Real backend preview/mock/read-only/mocking routes operational: **yes** (`MOCK TESTED` / local HTTP integration).
- Live state-changing checkout/payment/wallet/Spend Credit disabled with explicit `LIVE_EXECUTION_DISABLED`: **yes** (`BLOCKED`).
- Research findings and counters backend-driven and rendered in React: **yes**.
- Backend tests, frontend tests, typecheck, build, and real backend/proxy integration checks: **pass**.
- Live Basalam read-only verification: **not performed / `UNVERIFIED`** due absent authenticated credentials.
- Committed or pushed: **no**; changes remain uncommitted for review.
