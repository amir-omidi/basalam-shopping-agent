# BASALAM_AUTH_IMPLEMENTATION_PLAN.md

**Milestone:** Basalam authentication — analysis and smallest implementation plan  
**Date:** 2026-12-29  
**Status:** First authentication milestone implemented. Local/unit tests pass; live Basalam verification remains gated and was not run in this environment. No purchase, cart, order, or payment operation was invoked.

> **Implementation note:** Sections 1–9 are the approved plan retained for traceability. Section 10 records what was actually implemented and verified.

## Sources read

- `reports/BASALAM_API_AUDIT.md` (complete)
- The complete OpenAPI document. **Note:** no OpenAPI JSON exists in the repository root; the authoritative document is `reports/openai_document.json` (979,764 bytes, OpenAPI `3.1.0`, `Basalam OpenAPI Gateway` v`1.0.0`, server `https://openapi.basalam.com`). All JSON references below point to that file.
- Existing implementation:
  - `src/main/java/com/basalam/config/AppConfig.java`
  - `src/main/java/com/basalam/config/DotEnv.java`
  - `src/main/java/com/basalam/basalam/BasalamApi.java`
  - `src/main/java/com/basalam/basalam/HttpBasalamApi.java`
  - `src/main/java/com/basalam/basalam/BasalamException.java`
  - `src/main/java/com/basalam/basalam/AllowList.java`
  - `src/main/java/com/basalam/model/UserProfile.java`
  - `src/main/java/com/basalam/Main.java`
  - `src/main/java/com/basalam/probe/Phase0Probe.java`
  - `src/main/java/com/basalam/checkout/ManualCheckoutGateway.java`
  - `src/main/java/com/basalam/util/Redactor.java`
- Existing tests and configuration documentation:
  - `src/test/java/com/basalam/HttpBasalamApiTest.java`
  - `src/test/java/com/basalam/AllowListTest.java`
  - `src/test/java/com/basalam/ManualCheckoutGatewayTest.java`
  - `src/test/java/com/basalam/EscapingAndRedactionTest.java`
  - `src/test/java/com/basalam/llm/FreeModelLlmClientTest.java`
  - `src/test/java/com/basalam/llm/FreeModelLiveConnectivityTest.java`
  - `src/test/java/com/basalam/support/TestData.java`
  - `pom.xml`, `.env.example`, `.gitignore`, `README.md`, `reports/log.md`, `reports/PHASE0_REPORT.md`

**Conventions:** `NOT FOUND` means absent from `reports/openai_document.json`; `UNCLEAR` means the document mentions a field/behavior but does not define it sufficiently. Nothing undocumented is proposed as a real Basalam request.

---

## 1. Executive summary and recommended decision

1. **The documented Basalam authentication flow is a pre-issued HTTP Bearer access token.** The relevant endpoint for checking the token is `GET /v1/users/me`, which explicitly declares `security: [{"HTTPBearer": []}]`. The client sends `Authorization: Bearer <access-token>` and may send the documented optional header `with-out-vendor`.
2. **Token issuance, refresh, refresh-token transmission, rotation, expiry, and a distinct expired-token error are all undocumented.** There is no token/login/OAuth/refresh endpoint or schema in any of the 122 paths / 167 operations. `BASALAM_REFRESH_TOKEN` is currently only local configuration and must not be sent anywhere based on this document.
3. **The existing client already implements basic authenticated requests and auth error mapping.** `HttpBasalamApi` attaches the bearer token when non-blank, maps HTTP `401` to `BasalamException.Kind.AUTH` and `403` to `FORBIDDEN`, and does not retry either. `getMe()` calls the documented `GET /v1/users/me` and parses `id`/`name`.
4. **The missing milestone pieces are:** explicit token-validation entry point, deterministic missing-credential failure for documented Bearer operations, consistent configuration documentation/precedence, auth-output redaction tests, and an explicitly gated live Basalam auth test. Token refresh remains blocked, not implemented.
5. **Recommended first implementation step:** Step 1 below — align Basalam credential configuration and warnings/tests (`BASALAM_ACCESS_TOKEN` canonical with legacy `BASALAM_TOKEN` fallback, keep `BASALAM_REFRESH_TOKEN` inert). It is small, independently testable, and unblocks the explicit validation path without changing HTTP behavior or touching payments.

---

## 2. Documented authentication flow

### 2.1 Document-level facts

| Item | Documented content | Reference |
|---|---|---|
| OpenAPI version / identity | `3.1.0`; title `Basalam OpenAPI Gateway`, version `1.0.0`; description `Filtered OpenAPI endpoints from core service` | `openapi` (line 2), `info` (line 3) |
| Server | `https://openapi.basalam.com` — `Production Gateway` | `servers[0]` (line 35660) |
| Global `security` | **absent** | root object keys: `openapi`, `info`, `paths`, `components`, `servers`, `tags` |
| Path / operation count | 122 paths / 167 operations | `paths` |
| Security schemes | `HTTPBearer`: `type: http`, `scheme: bearer`; `Authorization`: `type: http`, `scheme: bearer`; `APIKeyHeader`: `type: apiKey`, `in: header`, `name: authorization` | `components.securitySchemes` (line 35644; entries at 35645, 35649, 35653) |
| OAuth2 / OpenID Connect | **NOT FOUND** | `components.securitySchemes` has only the three entries above |
| Global or scheme scopes | Empty scope arrays on all explicit security requirements; no OAuth2 scopes in schemes | `security` arrays throughout `paths` |

**Explicit operation security coverage:**

- `HTTPBearer`: 8 operations — `GET /v1/users/me`; `POST /v1/users/{user_id}/balance`; `GET /v1/users/{user_id}/transactions`; and five `/v1/users/{user_id}/expenses...` operations. Only `GET /v1/users/me` and `POST /v1/users/{user_id}/balance` are in the current buyer allow-list/use path; expense endpoints are intentionally **not** allowed by `AllowList`.
- `Authorization`: 24 operations for webhooks, plans/subscriptions, and discount codes. These are not in the current buyer agent milestone; the document does not explain the relationship between `Authorization` and `HTTPBearer`.
- `APIKeyHeader`: 6 operations under `/v1/pay/*`. This is an API-key header named `authorization`, not a documented user access/refresh-token flow. It must not be conflated with the Basalam user access token.

**Other manually documented authorization headers (not a token-issuance flow):**

- `POST /v1/files` has a required header parameter named `authorization` (string) in `paths["/v1/files"].post.parameters[0]`.
- Thirteen social/feed endpoints (stories, reels, feeds, vendor-stats) have an optional nullable header parameter named `authorization` (string), e.g. `paths["/v1/users/me/stories"].get.parameters`, `paths["/v1/stories"].post.parameters`, `paths["/v1/reels/search"].get.parameters`, and `paths["/v1/users/{user_id}/vendor-stats"].post.parameters`. No description explains how this header relates to `HTTPBearer`.

### 2.2 Access Token usage

The `HTTPBearer` scheme definition (`type: http`, `scheme: bearer`) describes HTTP Bearer authentication. The client transmits the access token in the standard `Authorization: Bearer <access-token>` request header. The document does not document any other transmission method (query parameter, cookie, custom header, or body) for the access token.

The relevant documented endpoint is:

#### `GET /v1/users/me` — access-token validation / current profile

- **Exact endpoint:** `GET https://openapi.basalam.com/v1/users/me`
- **Operation:** `Me` / `me_v3_users_me_get`; tag `User`
- **Security:** `[{"HTTPBearer": []}]` on the operation
- **Required headers:** `Authorization: Bearer <access-token>` (implied by the operation's `HTTPBearer` requirement and scheme definition)
- **Optional documented header:** `with-out-vendor`, `in: header`, `required: false`, schema `type: boolean`, `default: false`. The document gives no description of the semantic effect of `true` or `false`.
- **Path/query parameters:** none
- **Request JSON body:** none
- **Success response `200`:** `application/json` → `$ref` `#/components/schemas/core_a74ad8_PrivateUserResponse`
  - Schema name: `PrivateUserResponse`
  - Required fields in the schema: `id`, `hash_id`, `username`, `name`, `avatar`, `marked_type`, `gender`, `city`, `created_at`, `referral_journey_enum`, `is_banned_in_social`, `email`, `birthday`, `national_code`, `mobile`, `credit_card_number`, `credit_card_owner`, `foreign_citizen_code`, `user_sheba_number`, `user_sheba_owner`, `bank_information`, `bank_information_owner`, `info_verification_status` (many are nullable in their value types).
  - The response therefore contains sensitive personal/bank fields. Only parse the minimum needed fields; the current `UserProfile` model stores `id` and `name` only.
- **Other documented responses:**
  - `404`: description `Not found`; no content schema.
  - `422`: description `Validation Error`; `application/json` → `$ref` `#/components/schemas/core_a74ad8_HTTPValidationError` → `{detail: [{loc, msg, type}]}` where `loc` is an array of string/integer, and `msg`/`type` are strings.
  - **No `401` or `403` response is documented for this operation.**
- **References:**
  - `paths["/v1/users/me"].get` (path key line 9)
  - `paths["/v1/users/me"].get.parameters[0]` (line 18; `with-out-vendor`)
  - `paths["/v1/users/me"].get.responses["200"]` (line 29; `$ref` line 34)
  - `paths["/v1/users/me"].get.responses["404"]` (line 39)
  - `paths["/v1/users/me"].get.responses["422"]` (line 42; `$ref` line 47)
  - `paths["/v1/users/me"].get.security` (lines 53–56)
  - `components.schemas.core_a74ad8_PrivateUserResponse` (line 13091)
  - `components.schemas.core_a74ad8_HTTPValidationError` (line 12465)
  - `components.schemas.core_a74ad8_ValidationError` (line 15529)

**Conclusion:** `GET /v1/users/me` is the only documented authenticated profile/token-validation endpoint. A `200` with a valid user object validates the token; a `404` is documented as not found; `401`/`403` are not explicitly documented for this operation, so the client must map HTTP statuses defensively without assuming a response body.

#### Related existing authenticated endpoint: `POST /v1/users/{user_id}/balance`

This endpoint is already implemented and allow-listed as a read-only wallet check; it is documented as an authenticated operation.

- **Exact endpoint:** `POST https://openapi.basalam.com/v1/users/{user_id}/balance`
- **Operation:** `V2 Balance` / `v2_balance_v2_user__user_id__balance_post`; tag `Wallet`
- **Security:** `[{"HTTPBearer": []}]`
- **Required headers:** `Authorization: Bearer <access-token>`; `Content-Type: application/json` for the required JSON body
- **Path parameter:** `user_id`, integer, required
- **Request JSON body:** required; `application/json` → `$ref` `#/components/schemas/wallet_402c5a_Body_v2_balance_v2_user__user_id__balance_post`; object with required `filters` array of `BalanceFilter` objects. Current client sends the documented filter shape from `BasalamApi.balanceFilterBody()`.
- **Responses:**
  - `200`: `application/json` array of integers (documented response shape; current client extracts the first number as the balance).
  - `422`: `wallet_402c5a_HTTPValidationError` (`detail: [{loc, msg, type}]`).
  - **No `401` or `403` response is documented on this operation.**
- **References:** `paths["/v1/users/{user_id}/balance"].post` (path key line 5702), `.security` (line 5709), `.requestBody` (line 5725), `.responses["200"]` (line 5736), `.responses["422"]` (line 5750), `components.schemas.wallet_402c5a_Body_v2_balance_v2_user__user_id__balance_post`.

This endpoint is not needed for the minimal token-validation live check and must not be used to create orders/carts or trigger payment. It is useful only as a second local-mock authenticated-request regression case if desired.

### 2.3 Refresh Token flow — NOT FOUND

The following table records what the documentation does and does not define. Nothing below is inferred or invented.

| Question | Documented answer | Evidence |
|---|---|---|
| How to refresh an expired Access Token? | **NOT FOUND** | No token, login, OAuth, refresh, or session path among 122 paths. Only unrelated chatbot bot-token routes `/v1/bots/{token}/...` exist. |
| How must the Refresh Token be transmitted? | **NOT FOUND** | No refresh endpoint, header parameter, body schema, cookie definition, or query parameter for a refresh token exists. |
| Does the refresh token rotate after refresh? | **NOT FOUND** | No refresh response schema, token-rotation field, or documentation text exists. |
| What is the access-token lifetime / expiry? | **NOT FOUND** | No token expiry field, expiry duration, or `expires_in` schema exists. Search matches for `expire` belong to unrelated subscriptions/coupons/wallet credits/upload/appstore transactions. |
| How is an expired token distinguished from an invalid token? | **NOT FOUND** | No expired-token status, error code, or message is documented. |
| Where is a token issued/logged in? | **NOT FOUND** | No login/token/issuance endpoint; `/v1/users/{user_id}/mobile-verification-*` and related endpoints concern mobile verification/change, not token issuance. |
| Is there an OAuth2 / OpenID Connect flow? | **NOT FOUND** | `components.securitySchemes` contains only `HTTPBearer`, `Authorization`, and `APIKeyHeader`; no `oauth2` or `openIdConnect` scheme. |
| Are any refresh/token schemas present? | **NOT FOUND** | `components.schemas` contains only authentication/authorization **error** schemas for order processing (`order_processing_20624a_AuthenticationResponse`, `AuthorizationResponse` and their error item schemas); no token/refresh schema exists. |

Raw JSON search evidence: zero occurrences of `access_token`, `refresh_token`, `refresh token`, `oauth`, `openid`, `login`, `logout`, `expiry`, `expiration`, or `jwt`; `token` occurs only in unrelated `/v1/bots/{token}/...` path/parameter definitions and descriptions.

**Consequence for implementation:** The client must **not** call a guessed refresh URL, must **not** send `BASALAM_REFRESH_TOKEN` to any endpoint, and must not implement rotation logic. `BASALAM_REFRESH_TOKEN` remains loaded for configuration compatibility but unused. A future refresh implementation requires official documentation listing the exact endpoint, method, transmission, request body, response fields, error/expiry semantics, and rotation rules.

### 2.4 Authentication failures and expired tokens

**What is documented:**

- `401 Unauthorized` and `403 Forbidden` response definitions exist on exactly 10 order/vendor-parcel operations (none of which declares `security` on the operation):
  - `GET /v1/customer-orders`
  - `GET /v1/customer-orders/{order_id}`
  - `GET /v1/customer-orders/items`
  - `GET /v1/customer-orders/items/{item_id}`
  - `GET /v1/vendor-parcels`
  - `GET /v1/vendor-parcels/{parcel_id}`
  - `GET /v1/orders/stats`
  - `GET /v1/customer-orders/{order_id}/parcel-hints`
  - `POST /v1/vendor-parcels/{parcel_id}/set-posted`
  - `POST /v1/vendor-parcels/{parcel_id}/set-preparation`
- `401` schema: `#/components/schemas/order_processing_20624a_AuthenticationResponse`
  - `http_status`: integer, optional, default `401`
  - `message`: string, optional, default `"Unauthorized"`
  - `errors`: array, **required**, of `order_processing_20624a_AuthenticationErrors`
    - each item: `code` integer (required), `message` string (required), `fields` array of strings (required)
- `403` schema: `#/components/schemas/order_processing_20624a_AuthorizationResponse`
  - `http_status`: integer, optional, default `403`
  - `message`: string, optional, default `"Forbidden access."`
  - `errors`: array, **required**, of `order_processing_20624a_AuthorizationErrors` with the same `{code, message, fields}` structure.
- The descriptions of the customer-order operations mention the `customer.order.read` permission. This scope name appears in descriptions, not in a security-scheme scope declaration.
- **No `401` or `403` response is documented for `GET /v1/users/me`, `POST /v1/users/{user_id}/balance`, product search, categories, baskets, invoices, or other buyer endpoints.**
- No distinct expired-token error code/message/status is documented anywhere.

**References:**
- `paths["/v1/customer-orders"].get` (path key line 4354); its `401` `$ref` line 4625 and `403` `$ref` line 4635
- `components.schemas.order_processing_20624a_AuthenticationResponse` (line 21907)
- `components.schemas.order_processing_20624a_AuthenticationErrors` (line 21881)
- `components.schemas.order_processing_20624a_AuthorizationResponse` (line 21959)
- `components.schemas.order_processing_20624a_AuthorizationErrors` (line 21933)
- `paths["/v1/customer-orders"].get.description` mentions `customer.order.read`.

**Consequence for implementation:** HTTP `401` is treated as an authentication failure regardless of body shape, and HTTP `403` as a permission/forbidden failure. The client must not claim that a `401` means specifically "expired" versus "invalid"; the documentation does not distinguish them. Error handling must remain safe even when a response has the undocumented `{"detail":"..."}` shape (as used by some existing synthetic tests) or the documented order-processing schema.

---

## 3. Existing implementation assessment

### 3.1 Implemented / partially implemented / missing

| Area | Current code | Status | Finding for this milestone |
|---|---|---|---|
| `.env` loading | `DotEnv.load(Path.of(".env"))`; `AppConfig.fromEnv()` overlays real `System.getenv()` so real env wins; parser supports comments, blank lines, `export`, and single/double quotes. | **Implemented** | Reuse as-is. No new secret-loading mechanism needed. `.env` is ignored by Git; `.env.example` contains placeholders only. |
| Basalam base URL | `BASALAM_BASE_URL`, default `https://openapi.basalam.com`; `AppConfig` strips trailing slashes. | **Implemented** | Matches documented server. |
| Basalam access token | `AppConfig.fromEnv(Map)` reads `BASALAM_TOKEN` first, then falls back to `BASALAM_ACCESS_TOKEN`; trims values. `BASALAM_ACCESS_TOKEN` is described as the new replacement in README/`.env.example`, while legacy precedence currently wins. | **Partially implemented / ambiguous** | Clarify canonical precedence and warning/help text. Existing `FreeModelLlmClientTest` verifies `BASALAM_ACCESS_TOKEN` and `BASALAM_REFRESH_TOKEN` load; no focused test covers both-set precedence or blank values. |
| Refresh token config | `AppConfig.basalamRefreshToken` loaded from `BASALAM_REFRESH_TOKEN`; no consumer anywhere. | **Loaded, intentionally unused** | Keep loaded but inert; do not transmit or log. No documented refresh contract. |
| Secret redaction | `AppConfig.toString()` shows `basalamToken=[REDACTED]` and omits refresh token; `HttpBasalamApi` error messages contain status/method/path only; `Phase0Probe` prints only whether token is configured. `Redactor` exists for fixture redaction. | **Implemented** | Preserve. Add new auth-check/error tests that capture output and assert fake token/refresh values never appear. |
| HTTP client | `HttpBasalamApi` holds `AppConfig` + JDK `HttpClient`; `send()` checks `AllowList`, builds URI, sets `Accept`, `User-Agent`, optional `Authorization: Bearer <token>`, optional JSON `Content-Type`; redirects disabled. | **Implemented** | Reuse; do not create a second HTTP client or duplicate auth transport. `Phase0Probe`'s raw HTTP path should not be copied for the new check. |
| Authenticated request | `send()` attaches bearer header when token is non-blank. `getMe()` calls `GET /v1/users/me` with `with-out-vendor: true`; `getWalletBalance()` calls `POST /v1/users/{id}/balance`. | **Implemented** | Add deterministic missing-token fail-fast for explicit `HTTPBearer` operations (`getMe`, `getWalletBalance`) without changing optional-header behavior for unannotated public endpoints. |
| Token validation | `BasalamApi.getMe()` exists; called by `ManualCheckoutGateway.loadWalletBalance()` and `Phase0Probe`; no explicit startup/CLI validation command. | **Partially implemented** | Add a small read-only `auth-check` path using existing `getMe()`; no new endpoint validation logic. |
| Auth failure detection | HTTP `401` → `BasalamException.Kind.AUTH`; `403` → `FORBIDDEN`; `429`/`5xx` retry only for `safeRead`; `401`/`403` never retried; payment always `safeRead=false`. `BasalamException.Kind.CONFIG` already exists but is currently unused. | **Implemented / partial** | Preserve status mapping and no-retry behavior. Use existing `CONFIG` kind for missing token. Do not parse or expose undocumented error bodies. |
| Token refresh on 401 | None; no refresh call, no token cache/mutation. | **Missing — intentionally blocked** | Do not implement guessed refresh. Add negative tests proving `401` triggers no refresh request and no automatic retry. |
| Config warnings/help | `Main` warns `BASALAM_TOKEN is not set...` only when manual mode and token blank; help lists `BASALAM_TOKEN (or BASALAM_ACCESS_TOKEN)`. `Phase0Probe` logs/report use `BASALAM_TOKEN` label. Startup makes no network call. | **Partially implemented** | Update labels/docs to name canonical and legacy variables clearly; keep startup network-free and secret-free. |
| Agent tools / checkout auth | `ShoppingAgent` has no auth tools; `ManualCheckoutGateway` calls `getMe()` then `getWalletBalance()` and maps `AUTH`/`FORBIDDEN` to Persian messages. | **Existing behavior; no duplicate needed** | Do not add LLM tools for auth; keep milestone in API/config/CLI/test layer. Do not alter payment/write flow. |
| Tests | `HttpBasalamApiTest` uses local `HttpServer`; verifies search/fallback, parsing, retry rules, `getMe` parsing, 401 non-retry. `FreeModelLiveConnectivityTest` shows `@EnabledIfEnvironmentVariable` gating. | **Partially implemented for auth** | Add focused missing-token, 403, network/timeout, no-refresh, config precedence, output-redaction tests and a gated live Basalam auth test. |

### 3.2 Important existing constraints

- **No Spring/Hibernate/JPA/database:** project is plain Java 17 with JDK `HttpClient`, Jackson, JUnit 5, and `com.sun.net.httpserver` in tests (`pom.xml`). The milestone must remain within these dependencies.
- **`AllowList` is fail-closed:** unknown paths are rejected. It already allows `GET /v1/users/me` and `POST /v1/users/{user_id}/balance`; it intentionally excludes wallet expenses and vendor/admin endpoints. No refresh path should be added.
- **Payment behavior is security-critical:** `createPayment()` always uses `safeRead=false`; any change to `HttpBasalamApi.send()` must preserve no-retry for non-safe calls and all existing payment tests.
- **Probe is not a dedicated auth check:** `Phase0Probe` makes up to 12 calls, writes fixtures/report, and duplicates raw HTTP construction. Reuse `HttpBasalamApi`/`getMe()` for the new validation path instead of expanding or copying probe code.
- **Existing live report is empty/failed:** `reports/PHASE0_REPORT.md` records connect timeouts and no live Basalam responses; existing fixtures under `src/test/resources/fixtures/` are synthetic and do not prove live auth/error response shapes.

---

## 4. Smallest implementation milestone design

### 4.1 Scope and non-goals

**In scope (only documented or safe fail-closed behavior):**

1. Load and validate presence of Basalam access-token configuration securely and consistently.
2. Make/reuse authenticated requests through the existing `HttpBasalamApi` + `BasalamApi` interface.
3. Detect auth failures (HTTP 401/403) and missing credentials deterministically.
4. Explicitly block refresh behavior because no refresh contract is documented: no refresh HTTP request, no retry after 401, no use of `BASALAM_REFRESH_TOKEN` beyond loading it.
5. Refuse to retry the original request after an auth failure until official refresh documentation exists.
6. Provide a read-only explicit validation command and local tests plus an explicitly gated live test.

**Explicit non-goals:**

- No token issuance/login flow (undocumented).
- No refresh endpoint, refresh body/header, token rotation, expiry timer, or token cache (all undocumented).
- No new REST/HTTP client, no new auth framework, no Spring Boot/Hibernate/JPA/database.
- No LLM auth tool, no startup network validation, no automatic background validation.
- No purchase, cart modification, order creation, invoice write, or payment request; the live auth test calls only `GET /v1/users/me`.
- No change to public read endpoints' optional bearer behavior beyond the scope below; no unrelated search/category work.

### 4.2 Design details

#### A. Credential loading and precedence

- **Keep** `DotEnv` + `AppConfig.fromEnv()` / `fromEnv(Map)`; real environment variables continue to override `.env`.
- **Canonical variable:** `BASALAM_ACCESS_TOKEN`. Use it first.
- **Legacy fallback:** `BASALAM_TOKEN` only when `BASALAM_ACCESS_TOKEN` is blank. This makes the documented/example "new replacement" variable authoritative when both are present.
  - This changes the both-set edge case versus current code (which checks `BASALAM_TOKEN` first). It must be covered by an explicit unit test and called out in the implementation report. If approval prefers preserving legacy-first precedence, only the order in `AppConfig` and its tests change; do not leave precedence unspecified.
- Trim surrounding whitespace as current `value()` does; whitespace-only values count as missing.
- Keep `BASALAM_REFRESH_TOKEN` loaded into `basalamRefreshToken` for compatibility, but it must remain unread by any network/request code and never logged. Do not add an auth header/body using it.
- Keep `AppConfig.toString()` redacted and without refresh-token content. Do not add a method that prints raw credential values.
- Update `Main` startup warning/help and `Phase0Probe` labels to use unambiguous wording such as `BASALAM_ACCESS_TOKEN (or legacy BASALAM_TOKEN)`; no value is printed. Update `.env.example` explanatory comment (keep all values blank placeholders) and README config text in the implementation change. Normal startup still makes no network call.
- Do not read or commit `.env`; unit tests must use explicit maps/builders rather than `AppConfig.fromEnv()` so a developer's local `.env` cannot affect unit tests or leak into test output. Only the explicitly gated live test may use `AppConfig.fromEnv()`.

#### B. Authenticated request path

- Continue to use `com.basalam.basalam.BasalamApi` and `HttpBasalamApi`; no second client or auth wrapper is needed.
- Within `HttpBasalamApi`, add a small private guard (e.g., `requireAccessToken()`) used by operations that explicitly declare `HTTPBearer` in the document and are implemented in this project:
  - `getMe()` (`GET /v1/users/me`)
  - `getWalletBalance(long userId)` (`POST /v1/users/{user_id}/balance`)
  - If the token is blank, throw the existing `BasalamException` with kind `CONFIG` and a safe message naming variable names (not values) before opening any HTTP request. This avoids sending an unauthenticated request for a documented Bearer endpoint and gives deterministic behavior.
- For endpoints where the document omits `security`, keep existing behavior of attaching `Authorization: Bearer <token>` when a token is configured and allowing the request otherwise. Do not retroactively gate them in this milestone because their auth requirement is `UNCLEAR` in the document.
- Preserve `with-out-vendor: true` on `getMe()` (current behavior; header is documented optional, boolean default false; semantics of `true` are undocumented, so do not change it silently). Keep parsing only `id` and `name`; reject missing/invalid `id <= 0` as `PARSE`.
- Preserve `Accept`, `User-Agent`, redirect-disabled behavior, and existing request construction. Do not log request headers or response bodies.

#### C. Auth failure detection and safe handling

- Keep existing status mapping in `HttpBasalamApi.send()`:
  - `401` → `BasalamException.Kind.AUTH`, status code 401, message only HTTP status + method + path (no response body, no token, no headers).
  - `403` → `BasalamException.Kind.FORBIDDEN`, status code 403, same safe message format.
  - Other non-2xx → `HTTP` with status code; existing safe-read retry rules for `429`/`5xx` and network/timeout remain unchanged.
- Do not include response bodies in exception messages for auth failures. The document defines no error body for `/v1/users/me`, and order error bodies could contain fields/messages not needed for auth handling. If future parsing is desired, restrict to safe documented fields and redact; it is not required for this milestone.
- **Expired token handling:** because no expiry/refresh contract is documented, any `401` is reported generically as authentication failure. Do not state "expired" as a factual server response and do not attempt refresh.

#### D. Refresh and retry-after-refresh behavior — blocked

- **No refresh implementation in this milestone.** `BASALAM_REFRESH_TOKEN` is not sent anywhere; `HttpBasalamApi` has no refresh method; `AllowList` gets no refresh path; tests assert no hidden refresh call.
- **On 401:** throw `AUTH` immediately after one request. No retry, no refresh, no token mutation, no fallback to another token. This is the safe failure mode for both safe reads and protected operations.
- **Why no retry after refresh:** the brief says "if appropriate"; without a documented refresh contract there is no way to know the refresh endpoint, transmission, response fields, rotation, or whether an original request may be replayed. Retrying a non-idempotent request would also be unsafe. Therefore no retry-after-refresh is added.
- **Future seam only (not implemented):** if official docs arrive, implement refresh inside the existing `HttpBasalamApi`/config boundary (or a small credential holder only if rotation requires it), update token atomically after a successful documented response, retry the original request at most once **only** for safe/idempotent reads where `safeRead=true` and never for `POST /v1/invoices/{id}/payments` or other writes unless explicitly documented safe, and handle refresh failure by clearing/reporting auth failure safely. Do not create speculative classes/interfaces now.

#### E. Explicit read-only validation entry point

- Add a thin CLI/helper `BasalamAuthCheck` (new class under `com.basalam.basalam`) analogous in role to existing `FreeModelConnectivityCheck` but with **no HTTP implementation of its own**:
  - Constructs/reuses `HttpBasalamApi` (or accepts a `BasalamApi` for testability).
  - Calls only `getMe()` → documented `GET /v1/users/me`.
  - Prints only safe status: base URL, whether access token is configured (yes/no, never value), success/failure result, `BasalamException.Kind`, HTTP status if present, and non-sensitive user id on success. Do not print the full `UserProfile`, raw response body, headers, email/mobile/bank fields, token, or refresh token. Prefer printing user id and not displaying profile name.
  - Returns boolean/exit code; on missing token it fails clearly before any network request (via `getMe()` guard or pre-check using the same config; either way assert zero requests).
- Add a `Main` argument `auth-check` that invokes this helper, prints a clear safe result, and exits non-zero on failure. It must not start the web server, LLM, probe, checkout, or payment flow.
- Keep this separate from `Phase0Probe` (which makes multiple calls and writes files). Do not add auth check as an LLM tool.

#### F. Live integration test boundary

- Add a JUnit live test following existing `FreeModelLiveConnectivityTest` pattern:
  - Gate with `@EnabledIfEnvironmentVariable(named = "RUN_BASALAM_LIVE_TEST", matches = "true")`.
  - Read config via `AppConfig.fromEnv()` only inside the gated test; call `BasalamAuthCheck`/`HttpBasalamApi.getMe()` once.
  - Assert a valid token returns positive `UserProfile.id`; failure messages must not contain token values or raw response bodies.
  - No live refresh/rotation test because no refresh endpoint is documented. No live payment/cart/order test.
- Default `mvn clean test` must skip this test. Document explicit command (`RUN_BASALAM_LIVE_TEST=true` with targeted test or CLI `auth-check`). No accidental network calls from ordinary unit tests.

---

## 5. Acceptance criteria and tests

### 5.1 Unit / local-server tests (run by ordinary `mvn test`, no real network, no real credentials)

Use synthetic fake strings such as `test-access-token-not-real` / `test-refresh-token-not-real` only. Prefer `TestData.config()` / `AppConfig.Builder` / explicit maps. Do not use `AppConfig.fromEnv()` in unit tests.

| ID | Scenario | Concrete verification | Acceptance criterion |
|---|---|---|---|
| CFG-01 | Valid access token loading | `AppConfig.fromEnv(Map.of("BASALAM_ACCESS_TOKEN", "access-test"))`; assert `basalamToken` equals value and whitespace trimmed. | Canonical variable loads correctly. |
| CFG-02 | Legacy fallback | Set only `BASALAM_TOKEN`; assert token loaded. | Backward-compatible fallback works. |
| CFG-03 | Both variables set | Set both `BASALAM_ACCESS_TOKEN` and `BASALAM_TOKEN` to distinct fake values; assert canonical value wins and message/output does not reveal either. | Precedence is explicit and deterministic. |
| CFG-04 | Missing/blank credentials | Empty map, blank values, whitespace-only values; assert token blank. | Missing credential state is detectable without exceptions leaking values. |
| CFG-05 | Secret redaction | Assert `AppConfig.toString()` contains `basalamToken=[REDACTED]` and neither fake access nor fake refresh token; assert refresh token is not present in string. | No credentials in configuration string/log output. |
| API-01 | Valid access token request | Local `HttpServer`: respond `200` with synthetic `me.json`; call `getMe()`. Record method/path/headers/body; assert `GET /v1/users/me`, `Authorization` exactly `Bearer test-access-token-not-real`, header `with-out-vendor` present with `true`, no request body, parsed id/name. | Authenticated request matches documented endpoint and current header behavior. |
| API-02 | Invalid / expired token `401` | Local server returns `401` (test both `{"detail":"unauthorized"}` and documented order-style `AuthenticationResponse` JSON); call `getMe()`. Assert `Kind.AUTH`, status 401, exactly one request (no safe-read retry), no second/refresh request, message contains no token/body. | Client detects 401 safely, does not retry, does not refresh, does not expose secrets. |
| API-03 | `403` forbidden | Local server returns `403`; assert `Kind.FORBIDDEN`, status 403, exactly one request, no refresh/retry, no token in message. | Permission failure is distinct from auth failure and fail-closed. |
| API-04 | Missing credentials | Build config with blank token; call `getMe()` / `BasalamAuthCheck`; assert `Kind.CONFIG` (or helper false result) and zero HTTP requests hit local server; output names env vars but not values. | Missing credentials fail before network deterministically. |
| API-05 | Network errors and API failures | Local-server cases: timeout (delayed response), connection/network failure, `404`, `422` validation body, `500`; assert `TIMEOUT`, `NETWORK`, `HTTP` kinds/statuses as appropriate, existing safe-read retry semantics unchanged, no token/body in exception messages. | Error handling remains safe and consistent. |
| API-06 | Baseline payment non-retry regression | Existing `retriesOnlySafeReadsAndNeverRetriesPayment` and `paymentTimeoutIsNotRetried` still pass; explicitly assert payment path still one attempt with `safeRead=false`. | Auth changes do not weaken payment fail-closed behavior. |
| REF-01 | Refresh not attempted / refresh token inert | Configure a nonblank `BASALAM_REFRESH_TOKEN` alongside an access token; local server returns `401` for `GET /v1/users/me`; record all requests and captured output. Assert only `/v1/users/me` requested once, no path containing `refresh`/`token` other than users/me, output/exception/config string contains no fake refresh token. | Refresh is not invented or leaked; 401 fails closed. |
| AUTH-01 | Auth-check success output | Run `BasalamAuthCheck` against local server `200`; capture `PrintStream`; assert success + user id, no token/refresh/raw body/sensitive fields. | Explicit check is useful and redacted. |
| AUTH-02 | Auth-check failure output | Run against local server `401`/`403` and missing token; capture output; assert clear safe failure, non-zero result, no credentials. | Operator gets clear safe diagnostics. |
| ALLOW-01 | Allow-list guard | Existing `AllowListTest` still allows `/v1/users/me`; add negative assertions for any guessed refresh path (e.g. `/v1/auth/refresh`) and vendor/admin paths. | No undocumented auth/refresh endpoint is callable. |

### 5.2 Refresh-specific tests and documentation status

The task asks for tests for successful refresh, invalid refresh token, and refresh-token rotation "if supported". Based on `reports/openai_document.json`:

| Requested test | Status | Reason / what is tested instead |
|---|---|---|
| Valid Access Token | **Testable** | Local server + gated live `GET /v1/users/me` test. |
| Invalid or expired Access Token | **Testable at HTTP-status level** | Local server returns 401 and client maps `AUTH`; cannot distinguish expired from invalid or assert a live `/v1/users/me` 401 body because not documented. |
| Successful token refresh | **NOT IMPLEMENTABLE from provided docs** | No refresh endpoint, method, headers, request body, response schema, or expiry semantics exist. Do not fabricate. Fail-closed 401 behavior is tested instead. |
| Invalid Refresh Token | **NOT IMPLEMENTABLE from provided docs** | No documented refresh endpoint/response. Only verify local `BASALAM_REFRESH_TOKEN` is never sent and never logged. |
| Refresh-token rotation | **NOT IMPLEMENTABLE / NOT SUPPORTED by docs** | No rotation field or rule documented. Only verify no rotation/refresh request occurs. |
| Network errors and API failures | **Testable** | Local-server timeout/connection failure/HTTP status tests. |
| Credentials never appear in logs | **Testable** | Capture `BasalamAuthCheck`, `AppConfig.toString`, exception messages, and local test output; assert fake tokens absent. |

If official refresh documentation is later supplied, add separate gated live refresh tests under a distinct opt-in gate and never run them in ordinary `mvn test`; until then, marking refresh tests as unsupported is the only faithful result.

### 5.3 Live integration test (explicitly gated, never automatic)

- Test class: `src/test/java/com/basalam/basalam/BasalamLiveAuthTest.java` (new, future implementation).
- Gate: `@EnabledIfEnvironmentVariable(named = "RUN_BASALAM_LIVE_TEST", matches = "true")`.
- Behavior:
  1. Load config from `.env`/environment only inside the gated test.
  2. Assert access token is present with a safe message if missing (no value printed).
  3. Make exactly one `GET /v1/users/me` request through `HttpBasalamApi`/`BasalamAuthCheck`; assert positive user id and HTTP 200 success.
  4. Never print token, refresh token, request headers, or raw profile/response body.
  5. Never call wallet/orders/baskets/invoices/payments/token-refresh endpoints.
- Default `mvn clean test`: gated test is skipped; existing `FreeModelLiveConnectivityTest` remains skipped unless its own gate is set. No test should accidentally contact Basalam.
- Explicit verification commands (document in README when implemented):
  - `mvn -q compile exec:java "-Dexec.args=auth-check"` (manual CLI, missing token fails safely)
  - `$env:RUN_BASALAM_LIVE_TEST = "true"; mvn -q -Dtest=BasalamLiveAuthTest test`
- Live invalid-token/refresh validation is intentionally not automated against production because the relevant error semantics are undocumented and no refresh contract exists. Local HTTP tests define the client's safe behavior.

---

## 6. Security requirements and controls

1. **Never print or expose real tokens:** all new output uses only configured/not-configured status, HTTP status, exception kind, method/path, and non-sensitive user id. No raw headers, no raw profile response, no token values. `AppConfig.toString()` remains redacted and excludes refresh token.
2. **No credentials in source or tests:** unit tests use fake values only; no real token in Java, Markdown, fixtures, or logs. Existing `fixtures/` and test fake tokens are acceptable placeholders.
3. **Never commit `.env`:** `.gitignore` already ignores `.env` and `.env.*` except `.env.example`; keep that unchanged. `.env.example` retains only empty placeholders; do not require or add real secrets.
4. **No secrets in exceptions/logs:** `BasalamException` messages remain status + method + path, never Authorization header or response body/token. Do not log `HttpRequest` headers. If future code parses error bodies, extract only safe fields and redact tokens; do not include body by default.
5. **Fail closed on missing credentials:** explicit `HTTPBearer` operations (`getMe`, `getWalletBalance`) reject blank token with `Kind.CONFIG` before network. Unit tests assert zero requests.
6. **Fail closed on auth errors:** 401/403 never retried, never trigger invented refresh, never fall back to another token/endpoint. `BASALAM_REFRESH_TOKEN` is loaded but unused and never transmitted.
7. **Read-only live check only:** live auth test and CLI call only `GET /v1/users/me`. No purchase, cart modification, order creation, invoice write, or payment call in this milestone. Existing payment behavior remains untouched and covered by existing tests.
8. **No live network during ordinary tests:** live JUnit gate is explicit environment variable; unit tests use local `HttpServer`/fakes and explicit config maps.
9. **Same environment precedence:** real environment variables override `.env`; credentials are trimmed; `.env` is never read in unit tests.

---

## 7. Ordered implementation sequence

Each step is intended for the future coding session after explicit approval. **Do not implement during this planning task.**

### Step 0 — Approval gate (no code)

- **What:** Confirm the plan, the canonical credential decision (`BASALAM_ACCESS_TOKEN` preferred over legacy `BASALAM_TOKEN` fallback), the read-only validation endpoint `GET /v1/users/me`, and that refresh is deferred until official documentation exists. Confirm live gate name `RUN_BASALAM_LIVE_TEST`.
- **Files:** none.
- **Dependencies:** this report.
- **Verification:** user approval recorded.
- **Completion:** approval and decisions fixed before code changes.

### Step 1 — Align Basalam credential configuration and warnings

- **What:** Make `BASALAM_ACCESS_TOKEN` canonical with `BASALAM_TOKEN` legacy fallback; trim/blank handling; keep `BASALAM_REFRESH_TOKEN` loaded but inert; update `Main` warning/help and `Phase0Probe` label text; update `.env.example` explanatory comment and README variable table without adding secrets; preserve `toString()` redaction.
- **Files:** modify `src/main/java/com/basalam/config/AppConfig.java`, `src/main/java/com/basalam/Main.java`, `src/main/java/com/basalam/probe/Phase0Probe.java` (label-only), `.env.example` (comment only, blank placeholders), `README.md`; add `src/test/java/com/basalam/BasalamAuthConfigTest.java` (new; or focused additions if preferred, but separate focused test is clearer).
- **Dependencies:** Step 0 approval.
- **Verification:** `mvn -q -Dtest=BasalamAuthConfigTest,FreeModelLlmClientTest test`; confirm no network calls, no token values in captured output.
- **Completion criteria:** canonical/fallback/both-set/missing/blank tests pass; existing config tests pass; `AppConfig.toString()` redacts all credential values; warning/help/example comments match precedence; no `.env` file committed or modified.

### Step 2 — Add deterministic auth request behavior and failure tests

- **What:** Add private missing-token guard used by explicit `HTTPBearer` methods `getMe()` and `getWalletBalance()` using existing `BasalamException.Kind.CONFIG`; preserve bearer header on requests, `with-out-vendor: true` for `getMe()`, existing 401/403 mapping, safe-read retry rules, and payment non-retry. Add negative tests for no refresh/retry on 401 and credential redaction.
- **Files:** modify `src/main/java/com/basalam/basalam/HttpBasalamApi.java`; extend `src/test/java/com/basalam/HttpBasalamApiTest.java` and/or add `src/test/java/com/basalam/BasalamAuthHttpTest.java`; extend `src/test/java/com/basalam/AllowListTest.java` with no-refresh-path negative assertion.
- **Dependencies:** Step 1 config fields/precedence.
- **Verification:** targeted local-server tests (`mvn -q -Dtest=... test`), then full `mvn clean test`; verify payment tests still pass; inspect recorded requests to confirm one `/v1/users/me` call on 401 and zero calls on missing token.
- **Completion criteria:** valid token request matches documented path/headers; 401 → `AUTH` with one attempt; 403 → `FORBIDDEN` with one attempt; missing token → `CONFIG` with zero attempts; network/timeout/http errors mapped safely; error/output never contains fake token or refresh token; no refresh endpoint requested.

### Step 3 — Add explicit read-only auth check command

- **What:** Add thin `BasalamAuthCheck` using existing `BasalamApi`/`HttpBasalamApi.getMe()`; add `auth-check` handling in `Main`; print safe status only; exit non-zero on failure; no file fixtures/report writes; no startup/LLM/checkout/payment initialization on this command.
- **Files:** add `src/main/java/com/basalam/basalam/BasalamAuthCheck.java` (new thin runner); modify `src/main/java/com/basalam/Main.java`; add `src/test/java/com/basalam/BasalamAuthCheckTest.java` (new) or local-server tests covering output/exit behavior.
- **Dependencies:** Steps 1–2.
- **Verification:** targeted tests with local server success/401/403/missing-token; run CLI without token in a clean subprocess/environment (or test helper) to confirm safe failure and no network; `mvn clean test`.
- **Completion criteria:** command calls only `GET /v1/users/me`; success prints base URL/configured status/result/user id only; failures print safe kind/status; no token/refresh/raw profile/headers in output; tests pass.

### Step 4 — Add explicitly gated live Basalam auth test and documentation

- **What:** Add `BasalamLiveAuthTest` gated by `RUN_BASALAM_LIVE_TEST=true`, using `AppConfig.fromEnv()` + `BasalamAuthCheck`/`HttpBasalamApi.getMe()`, one read-only request, assert positive user id; document explicit CLI and live test commands; update README with live-gate warning. No live refresh test because unsupported.
- **Files:** add `src/test/java/com/basalam/basalam/BasalamLiveAuthTest.java`; modify `README.md` (auth check and live commands/gate); optionally `reports/log.md` after actual execution (future implementation session only).
- **Dependencies:** Step 3.
- **Verification:** default `mvn clean test` confirms `BasalamLiveAuthTest` is skipped (along with existing FreeModel live skip); explicit `RUN_BASALAM_LIVE_TEST=true` run with a valid user-provided token and network verifies live request; if token/network missing, report clearly without fabricating success. No real token in output/logs.
- **Completion criteria:** ordinary `mvn test` never hits Basalam; gated test passes when explicitly run with valid token and network; failure paths are safe; live verification result recorded honestly (pending if credentials/network unavailable).

### Step 5 — Refresh-block regression lock and documentation

- **What:** Do not implement refresh. Add/confirm tests that 401 makes no refresh request, `AllowList` rejects guessed refresh paths, and configured refresh token stays inert/unlogged; document blocked status and exact documentation requirements needed from Basalam before a future refresh milestone.
- **Files:** `src/test/java/com/basalam/AllowListTest.java`, auth test class from Step 2, `README.md` (refresh status/required docs), future `reports/log.md` entry; no production refresh code.
- **Dependencies:** Steps 2 and 4.
- **Verification:** targeted tests + full `mvn clean test`; review exception/output captures; confirm `BASALAM_REFRESH_TOKEN` has no network consumer.
- **Completion criteria:** tests prove fail-closed 401/no-refresh/no-leak behavior; documentation states refresh is not supported by current JSON and lists required contract details; no guessed endpoint/header/body added.

### Step 6 — Final regression, security review, and reporting

- **What:** Run full test suite; verify default live tests skipped; verify git diff contains no `.env`/real secrets; verify payment/non-safe retry behavior unchanged; record implementation results and any remaining live-verification gap in `reports/log.md`/README (future implementation task).
- **Files:** tests/docs only from prior steps; `reports/log.md` (future implementation session).
- **Dependencies:** Steps 1–5.
- **Verification:** `mvn clean test` (expected all ordinary tests pass; live tests skipped unless explicitly gated); inspect no credential patterns in source/logs/output; confirm only intended files changed.
- **Completion criteria:** all acceptance criteria in Section 5 met; no accidental network/payment calls; live auth verified when credentials/network are available or explicitly documented as pending; no source/config changes when not approved.

### Future blocked step (not part of this milestone)

After official Basalam refresh documentation is supplied, define and implement refresh integration with exact endpoint/method/headers/body/response/rotation/error semantics, using atomic token update and at-most-one retry only for safe reads where appropriate; never retry payment/writes unless explicitly documented safe. Until then, no refresh code or live refresh tests.

---

## 8. Required external documentation to unblock token refresh

Before any refresh implementation, obtain from Basalam:

1. Exact token refresh endpoint path and HTTP method.
2. Exact required headers and `Content-Type`; whether refresh token is in body, header, cookie, or another mechanism.
3. Request body field names/types and whether `grant_type`/client identifier is required.
4. Response schema: new access token field, refresh token field (if any), expiry/lifetime fields, token type.
5. Refresh-token rotation behavior: whether a new refresh token is returned, whether the old one is invalidated, and re-use/race rules.
6. Error responses for expired/invalid/revoked/reused refresh tokens, including status codes and body schema; whether expired vs invalid access token is distinguishable.
7. Relationship between `HTTPBearer`, `Authorization`, and `APIKeyHeader` schemes and which operations accept which token.

---

## 9. Exact documentation reference index

| Topic | JSON Pointer / section | Source line |
|---|---|---|
| Document version/title | `openapi`, `info` | 2, 3 |
| Server | `servers[0]` (`https://openapi.basalam.com`) | 35660 |
| Global security | root `security` — **absent** | — |
| Security schemes | `components.securitySchemes` (line 35644); `.HTTPBearer` (35645), `.Authorization` (35649), `.APIKeyHeader` (35653) | — |
| `GET /v1/users/me` | `paths["/v1/users/me"].get` | 9 |
| `with-out-vendor` header | `paths["/v1/users/me"].get.parameters[0]` | 18 |
| `GET /v1/users/me` 200 schema | `paths["/v1/users/me"].get.responses["200"].content["application/json"].schema.$ref` → `core_a74ad8_PrivateUserResponse` | 29, 34, schema 13091 |
| `GET /v1/users/me` 404 / 422 | `responses["404"]` / `responses["422"]` → `core_a74ad8_HTTPValidationError` | 39, 42, 47; schemas 12465, 15529 |
| `GET /v1/users/me` security | `paths["/v1/users/me"].get.security` = `[{"HTTPBearer":[]}]` | 53–56 |
| User profile required/sensitive fields | `components.schemas.core_a74ad8_PrivateUserResponse` | 13091 |
| `POST /v1/users/{user_id}/balance` | `paths["/v1/users/{user_id}/balance"].post`; `security` `HTTPBearer`; request body schema `wallet_402c5a_Body_v2_balance_v2_user__user_id__balance_post`; 200 integer array; 422 | 5702, 5709–5711, 5725–5730, 5736, 5750 |
| Order 401/403 endpoint example | `paths["/v1/customer-orders"].get.responses["401"|"403"]` | path 4354; refs 4625, 4635 |
| `401` AuthenticationResponse | `components.schemas.order_processing_20624a_AuthenticationResponse` | 21907 |
| `401` AuthenticationErrors | `components.schemas.order_processing_20624a_AuthenticationErrors` | 21881 |
| `403` AuthorizationResponse | `components.schemas.order_processing_20624a_AuthorizationResponse` | 21959 |
| `403` AuthorizationErrors | `components.schemas.order_processing_20624a_AuthorizationErrors` | 21933 |
| `customer.order.read` mention | `paths["/v1/customer-orders"].get.description` (also other order operations) | within path 4354 |
| Manual required `authorization` header | `paths["/v1/files"].post.parameters[0]` | — |
| Manual optional `authorization` header | e.g. `paths["/v1/users/me/stories"].get.parameters`, `paths["/v1/stories"].post.parameters`, `paths["/v1/reels/search"].get.parameters`, `paths["/v1/users/{user_id}/vendor-stats"].post.parameters` | — |
| `APIKeyHeader` operations | `/v1/pay/*` operations; scheme `APIKeyHeader` | scheme 35653 |
| Token/refresh/issuance/login/OAuth schemas/endpoints | **NOT FOUND** in `paths` and `components.schemas`; only unrelated `/v1/bots/{token}/...` paths | — |
| Existing config/auth implementation | `src/main/java/com/basalam/config/AppConfig.java` (token lines 104–112, toString 202–207), `DotEnv.java`, `HttpBasalamApi.java` (send 199–250, getMe 117–125), `BasalamException.java`, `AllowList.java`, `Main.java` (warning 83–85) | — |
| Existing tests/gating pattern | `HttpBasalamApiTest.java` (authFailureIsNotRetried 298–304), `FreeModelLiveConnectivityTest.java` (`@EnabledIfEnvironmentVariable` line 17) | — |

*End of plan. See Section 10 for the actual implementation status and verification results.*

---

## 10. Implementation status (actual, 2026-12-29)

### Implemented

1. **Credential configuration (Step 1):** `BASALAM_ACCESS_TOKEN` is now canonical; `BASALAM_TOKEN` is only a fallback when the canonical variable is missing/blank. If both are set, canonical wins with a clear legacy warning. Missing/blank/whitespace values produce a blank token. `BASALAM_REFRESH_TOKEN` remains loaded and trimmed but is never sent or printed. `AppConfig.basalamConfigWarnings()` reports legacy/refresh-token limitations without credential values; `AppConfig.toString()` stays redacted.
2. **Authentication guard and transport (Step 2):** `HttpBasalamApi` still owns the single JDK HTTP client and error mapping. Explicit `HTTPBearer` methods `getMe()` and `getWalletBalance()` now fail with `BasalamException.Kind.CONFIG` before any network request when the access token is missing/blank. Line-break injection in the token is rejected safely. Configured requests use `Authorization: Bearer <access-token>`; existing allow-list, safe-read retry, and payment non-retry behavior are unchanged.
3. **Identity endpoint (Step 2):** `getMe()` calls exactly `GET /v1/users/me`, sends the documented optional `with-out-vendor: true` header, requires a positive documented `id`, parses only documented `id`/`name`, and fails with `PARSE` for invalid JSON/non-object/missing-id responses. Parse exceptions no longer attach a Jackson cause that could echo a response-body snippet.
4. **Authentication failures and refresh restriction (Steps 2 & 5):** `401` maps to `AUTH` and `403` to `FORBIDDEN`; neither is retried and neither message includes the response body, token, or refresh token. No token refresh endpoint, refresh call, retry-after-refresh, or token mutation was added. `AllowList` still rejects guessed token/refresh paths.
5. **Read-only auth check (Step 3):** Added `com.basalam.basalam.BasalamAuthCheck` and `Main auth-check`. It calls only `GET /v1/users/me` via `HttpBasalamApi.getMe()`, prints base URL, configured/hidden status, warnings, user id on success, and safe kind/HTTP status on failure. It prints no token, refresh token, raw profile, request headers, or response body and returns a non-zero exit status on failure.
6. **Tests and live gate (Steps 3–6):** Added `BasalamAuthConfigTest`, `BasalamAuthCheckTest`, and gated `BasalamLiveAuthTest` (`@EnabledIfEnvironmentVariable(named = "RUN_BASALAM_LIVE_TEST", matches = "true")`); extended `HttpBasalamApiTest` and `AllowListTest`. Unit tests use only local `HttpServer` and fake credential strings. Live test makes exactly one read-only `getMe()` request and is skipped unless explicitly enabled.
7. **Documentation:** Updated `.env.example`, `README.md`, `Main` help/warnings, `Phase0Probe` labels, and `ShoppingAgent` auth/config messages. `reports/log.md` records this implementation.

### Files changed

- Modified production: `src/main/java/com/basalam/config/AppConfig.java`, `src/main/java/com/basalam/basalam/HttpBasalamApi.java`, `src/main/java/com/basalam/Main.java`, `src/main/java/com/basalam/agent/ShoppingAgent.java`, `src/main/java/com/basalam/probe/Phase0Probe.java`
- Added production: `src/main/java/com/basalam/basalam/BasalamAuthCheck.java`
- Modified tests: `src/test/java/com/basalam/HttpBasalamApiTest.java`, `src/test/java/com/basalam/AllowListTest.java`
- Added tests: `src/test/java/com/basalam/BasalamAuthConfigTest.java`, `src/test/java/com/basalam/BasalamAuthCheckTest.java`, `src/test/java/com/basalam/basalam/BasalamLiveAuthTest.java`
- Configuration/docs: `.env.example`, `README.md`, `reports/log.md`, this plan
- **Unchanged:** `pom.xml`, Java 17 target, LLM provider architecture, `.env`, and all source/config credentials. No cart/order/purchase/payment request was made.

### Verification results

- `mvn clean test`: **99 tests, 0 failures, 0 errors, 2 skipped** (`FreeModelLiveConnectivityTest` and `BasalamLiveAuthTest`), **BUILD SUCCESS**. All 97 non-skipped tests ran locally with no live network or real payment requests.
- `mvn -q compile`: **BUILD SUCCESS** (application compiles cleanly on Java 17; see final verification log).
- Live `BasalamLiveAuthTest` was **skipped by default** as required; it was not run because `RUN_BASALAM_LIVE_TEST=true` was not set and live credentials/network were not exercised. Therefore real Basalam authentication remains **unverified live**; local tests cover the documented request/response handling and safe failure behavior.

### Remaining limitations

- **Refresh remains blocked:** the authoritative OpenAPI document contains no refresh endpoint, request/response contract, transmission rule, rotation behavior, or expired-token representation. `BASALAM_REFRESH_TOKEN` is intentionally inert; `401` fails closed with no refresh and no retry. A future milestone requires the external documentation listed in Section 8.
- Live `GET /v1/users/me` validation still needs a valid token and network access via the explicit `auth-check` command or `RUN_BASALAM_LIVE_TEST=true`; no live success is claimed here.
- `with-out-vendor: true` is preserved as existing client behavior. The document defines this optional boolean header with default `false` but does not describe its semantics.
- Product search, cart/order creation, and payment implementation were intentionally not touched by this milestone.
