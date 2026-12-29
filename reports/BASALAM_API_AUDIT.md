# BASALAM_API_AUDIT.md

**Subject:** Static audit of the Basalam API integration against the complete local JSON documentation.

| | |
|---|---|
| **Date** | 2026-12-29 |
| **Documentation source** | `reports/openai_document.json` (979,764 bytes) |
| **Document title / version** | `Basalam OpenAPI Gateway` v`1.0.0` — `"Filtered OpenAPI endpoints from core service"` |
| **OpenAPI version** | `3.1.0` |
| **Server** | `https://openapi.basalam.com` — `Production Gateway` |
| **Method** | Static inspection of the JSON document and the current source/tests/fixtures. **No HTTP calls were made; no purchases, carts, orders, or payments were performed; no source code was modified.** |
| **Conventions** | `NOT FOUND` = absent from `reports/openai_document.json`. `UNCLEAR` = present in the document but ambiguous or incomplete. JSON Pointers are given in `paths...` / `components...` form. `line N` = 1-based line in `reports/openai_document.json` where the path or schema key is declared. |

---

## 1. Executive summary

- **Authentication/profile:** the only documented authenticated user endpoint is `GET /v1/users/me`. It explicitly declares `HTTPBearer` (`type: http`, `scheme: bearer`) and an optional `with-out-vendor` header (boolean, default `false`). The current client implements this call as `getMe()`, sends `with-out-vendor: true`, and sends `Authorization: Bearer <BASALAM token>`. It parses only `id` and `name`.
- **Token refresh:** **NOT FOUND**. The JSON document contains no token, login, OAuth, or refresh endpoint. There is no request/response schema for an access token or refresh token, no expiry/refresh documentation, and no OAuth2/OpenID Connect security scheme. `BASALAM_REFRESH_TOKEN` is loaded into `AppConfig` but is never used. Implementing a refresh call now would require inventing an endpoint, so it must remain unimplemented until official documentation is provided.
- **Product search:** `POST /v1/products/search` is documented with request body `search_06a943_ProductSearchModel` (`filters`, `spellCheck`, `q`, `rows`, `start`). Its `200` response schema is empty (`{}`), so the response shape is **undocumented**. The current request body uses exactly the documented fields `q`, `rows`, `start`; it does not use `filters` or `spellCheck`. Because the response shape is unknown, the client defensively searches for product objects and falls back to `GET /v2/products` when no products are parsed.
- **Category discovery:** available through `GET /v1/categories` (response `CategoriesResponse` → `data: CategoryLV12Response[]`, recursive `children`). The current client calls this endpoint and parses `id`, `title`, and `children`. It does not use the documented `max_preparation_days` or `unit_type`, and it does not implement the documented `GET /v1/categories/{category_id}` or `GET /v1/categories/{category_id}/attributes` endpoints.
- **Auth declarations are inconsistent in the documentation:** the document has no top-level `security`. Only `/v1/users/me` (among the endpoints relevant to this audit) declares `security`; product, search, and category operations have no `security` field. Several other buyer endpoints also omit `security` while documenting 401/403 responses. This is a documentation ambiguity, not proof that the live API is public.
- **Live verification gap:** `reports/PHASE0_REPORT.md` records that all six attempted read calls timed out with `HttpConnectTimeoutException`; `fixtures/phase0/` has no successful live fixtures. Existing tests use a local mock HTTP server and synthetic fixtures, so they verify client behavior but not the live API response shapes.

---

## 2. Current implementation status

### 2.1 Configuration and authentication handling

| Area | Current behavior | Audit finding |
|---|---|---|
| Configuration source | `AppConfig.fromEnv()` loads `.env` via `DotEnv`, then overlays real environment variables (real env wins). | No secrets need to be committed; `.env` is ignored. |
| Basalam base URL | `BASALAM_BASE_URL`, default `https://openapi.basalam.com`. | Matches the documented server URL. |
| Access token | `basalamToken` comes from `BASALAM_TOKEN`; if blank, it falls back to `BASALAM_ACCESS_TOKEN`. | The legacy variable `BASALAM_TOKEN` takes precedence when both are set. The README examples and `.env.example` present `BASALAM_ACCESS_TOKEN` and `BASALAM_REFRESH_TOKEN`; precedence should be clarified or normalized in a future change. |
| Refresh token | `basalamRefreshToken` is read from `BASALAM_REFRESH_TOKEN`. It is not referenced by any client or service. | No documented refresh endpoint exists; the value is currently only stored in configuration. |
| Secret handling | `AppConfig.toString()` redacts `basalamToken` and omits the API/refresh secret values. `HttpBasalamApi` does not log response bodies or tokens; `Phase0Probe` prints only whether a token is configured, not its value. | No token exposure observed in current code. |
| Startup validation | `Main` prints a warning when manual mode is active and `basalamToken` is blank. It prints the warning using the name `BASALAM_TOKEN`. There is no network call to validate the token during normal startup. | No access-token validation flow exists; `GET /v1/users/me` is only called by `Phase0Probe` and `ManualCheckoutGateway.loadWalletBalance()`. |
| Security model of client | `HttpBasalamApi.send()` adds `Authorization: Bearer <token>` only when `basalamToken` is non-blank, even for operations where the JSON document does not declare authentication. | Bearer auth matches `HTTPBearer`; whether public operations should receive the token is not specified by the documentation. |

### 2.2 HTTP client, allow-list, and retry behavior

- `HttpBasalamApi` is the real `BasalamApi` implementation. Every request passes `AllowList.isAllowed(method, path)` first; non-allowed paths throw `BasalamException.Kind.NOT_ALLOWED`.
- Requests set `Accept: application/json`, `User-Agent: basalam-shopping-agent/1.0`, optional `Authorization: Bearer ...`, and `Content-Type: application/json` for JSON bodies. Redirects are disabled (`HttpClient.Redirect.NEVER`).
- Retries occur only for `safeRead` calls, for HTTP `429`/`5xx`, network errors, and timeouts, up to `HTTP_MAX_RETRIES` retries with backoff. `401` and `403` are not retried; the guarded payment operation is always sent with `safeRead=false` and is not retried.
- HTTP `401` maps to `BasalamException.Kind.AUTH`; `403` maps to `FORBIDDEN`; other non-2xx responses map to `HTTP`. Error messages contain the status and method/path, not response bodies or tokens.
- There is no token-refresh-on-401 behavior, no token-validation method, no token cache, and no parsing of Basalam error bodies.

### 2.3 Implemented Basalam capabilities

| Capability / method in `BasalamApi` | Current request | Documentation status |
|---|---|---|
| `getMe()` | `GET /v1/users/me` with optional? **always** `with-out-vendor: true` header; parses `id` and `name`, throws if `id <= 0`. | Documented. `GET /v1/users/me` explicitly requires `HTTPBearer`; `with-out-vendor` is a documented optional boolean header (default `false`). |
| `searchProducts(query, rows, start)` | `POST /v1/products/search` with JSON `{"q": query, "rows": rows, "start": start}`. If parsed products are empty or unrecognized, falls back to `GET /v2/products?product_title=<query>&per_page=<rows clamped 1..50>&sort=id:desc`. | Both paths are documented. The search `200` response schema is `{}` (undocumented). The fallback's query parameters match documented parameter names; `per_page` has no documented maximum, and the current 1..50 clamp is a local safety cap. `start` is not a documented `/v2/products` parameter; `/v2/products` uses `cursor` instead. |
| `getProductDetails(productId)` | `GET /v1/products/{productId}`. | Documented path and parameter (`product_id` integer path parameter). Response is `ReadProductResponse`; parser maps many but not all documented fields. |
| `listCategories()` | `GET /v1/categories`; accepts either an array root or `data` array; recursively parses `id`, `title`, `children`. | Documented. Response is `CategoriesResponse` with `data: CategoryLV12Response[]`. `max_preparation_days` and `unit_type` are ignored. |
| `getShippingInfo(productId)` | `GET /v1/shipping/profile-products/{productId}/shipping-info`. | Path exists in the JSON document; not part of the focused auth/search/category audit. |
| `getWalletBalance(userId)` | `POST /v1/users/{userId}/balance` with documented filter shape from `balanceFilterBody()`. | Path exists; operation declares `HTTPBearer`. Scope names for the wallet endpoints are not documented in the JSON. |
| `getActiveBasket()`, `getUnpaidInvoices()`, `getUnpaidInvoice()`, `getPayableInvoices()`, `getCustomerOrders()` | Corresponding read endpoints under `/v1/baskets`, `/v1/invoices`, `/v1/customer-orders`. | Paths exist in the JSON document; `customer-orders` descriptions mention the `customer.order.read` scope. Provider/order error schemas exist for customer-order endpoints, but most operations omit an explicit `security` field. |
| `createPayment(...)` | `POST /v1/invoices/{invoiceId}/payments`. | Path exists; not re-audited in depth here and not exercised in this audit. It is the only write operation exposed through the gateway and is fail-closed when real payment settings are incomplete. |

### 2.4 Current agent tools (`ShoppingAgent`)

| Tool | Arguments | Implementation behavior |
|---|---|---|
| `search_products` | `q` (required, Persian, max 200 chars), `rows` (1..50, default 12), `start` (0..1000, default 0) | Calls `api.searchProducts(q, rows, start)`. The numeric bounds are local tool validation, not documented API limits. |
| `list_categories` | none | Calls `api.listCategories()`; agent trims to a two-level tree and at most 150 nodes before returning JSON to the LLM. |
| `get_product_details` | `product_id` (positive integer, must be in current candidates; max 5 detail fetches) | Calls `api.getProductDetails(productId)`. |
| `get_shipping_info` | `product_id` (positive integer, must be in current candidates) | Calls `api.getShippingInfo(productId)`. |
| `ask_user` | `question` (Persian) | Control tool; asks at most one clarifying question; no Basalam API call. |
| `recommend` | `products[]` (1..3 items with Persian reason) | Control tool; validates candidate IDs and detail fetch state; no Basalam API call. |

There is **no LLM tool** for token validation, token refresh, wallet, baskets, invoices, orders, or payments. Profile/wallet/invoice access happens through `ManualCheckoutGateway` or `Phase0Probe`, not as an LLM-callable tool.

### 2.5 Tests, probe, and live status

- `HttpBasalamApiTest` runs against a local `HttpServer` and uses synthetic fixtures such as `me.json`, `categories.json`, `products_search_fallback.json`, and `product_detail.json`. It covers search/fallback, parsing, retries, payment non-retry, and 401 non-retry. It does **not** prove live API response shapes.
- `Phase0Probe` makes at most 12 read calls and writes redacted fixtures/report. It calls `POST /v1/products/search`, `GET /v1/products/{id}`, `GET /v1/shipping/...`, `GET /v1/users/me`, wallet balance, baskets, unpaid/payable invoices, and customer orders. It does **not** call `GET /v1/categories` or the `GET /v2/products` fallback.
- `reports/PHASE0_REPORT.md` records that all six attempted calls failed with `HttpConnectTimeoutException`; no live Basalam response or scope behavior has been verified in this environment.

---

## 3. Relevant documented endpoints

All references below are from `reports/openai_document.json`.

### 3.1 Access token validation / authenticated user profile

#### `GET /v1/users/me`

- **Summary / operationId:** `Me` / `me_v3_users_me_get` — `paths["/v1/users/me"].get` (path key at line 9).
- **Security:** `[{"HTTPBearer": []}]` — `paths["/v1/users/me"].get.security`.
- **Parameters:** optional header `with-out-vendor`, schema `type: boolean`, `default: false` — `paths["/v1/users/me"].get.parameters[0]`.
- **Responses:**
  - `200`: JSON schema `$ref` `#/components/schemas/core_a74ad8_PrivateUserResponse` (`paths["/v1/users/me"].get.responses["200"]`).
  - `404`: `Not found` (no content schema).
  - `422`: `core_a74ad8_HTTPValidationError` (`detail: [{loc, msg, type}]`).
  - No `401` or `403` response is documented for this operation.
- **User schema:** `components.schemas.core_a74ad8_PrivateUserResponse` (line 13091). Required fields include `id`, `hash_id`, `name`, plus many profile fields. The response also models optional sensitive fields such as `email`, `mobile`, `national_code`, `credit_card_number`, and bank fields; the current client intentionally parses only `id` and `name`.
- **Validation use:** `GET /v1/users/me` is the only documented authenticated profile endpoint that can confirm the current access token. A successful response returns the user ID/name; a rejected token would presumably produce an HTTP error, but the document does not define a `401`/`403` schema for this operation.

### 3.2 Token refresh

**NOT FOUND in `reports/openai_document.json`.**

- No path containing `token`, `refresh`, `oauth`, `login`, or `session` for authentication exists. The only paths with `token` are unrelated chatbot bot-token routes under `/v1/bots/{token}/...`.
- No global `security` object is declared at the document root (`security` is absent).
- `components.securitySchemes` (line 35644) contains only:
  - `HTTPBearer`: `type: http`, `scheme: bearer`
  - `Authorization`: `type: http`, `scheme: bearer`
  - `APIKeyHeader`: `type: apiKey`, `in: header`, `name: authorization` (used by `/v1/pay/*` operations)
- There is no OAuth2/OpenID Connect security scheme, no token endpoint, no refresh endpoint, no scopes declared on `HTTPBearer`, and no request/response schema for access-token issuance or refresh.
- `components.schemas` contains only authentication/authorization **error** schemas for order processing (`order_processing_20624a_AuthenticationResponse`, `order_processing_20624a_AuthorizationResponse`, and their error item schemas); it contains no token schema.
- **Conclusion:** token refresh cannot be implemented from this document without inventing an endpoint or parameters.

### 3.3 Product search

#### `POST /v1/products/search`

- **Summary / operationId:** `Product Search` / `product_search_ai_engine_api_v2_0_product_search_post` — `paths["/v1/products/search"].post` (path key at line 3283).
- **Security:** no `security` field on the operation and no global `security`.
- **Description:** none provided.
- **Request body:** required `application/json`, schema `$ref` `#/components/schemas/search_06a943_ProductSearchModel` — `paths["/v1/products/search"].post.requestBody`.
- **`search_06a943_ProductSearchModel`** (line 20414): `type: object`, no `required` array. Properties (all nullable via `anyOf` with `null`):
  - `filters`: `$ref` `#/components/schemas/search_06a943_FiltersModel` or `null`
  - `spellCheck`: boolean or `null`; example `false`
  - `q`: string or `null`; example `"عسل"`
  - `rows`: integer or `null`; default `12`; example `12`
  - `start`: integer or `null`; default `0`; example `0`
- **`search_06a943_FiltersModel`** (line 20262): properties `freeShipping` (integer, default 0, example 1), `slug` (string, example `"men-shirts"`), `vendorIdentifier` (string, example `"maskbehrokh"`), `maxPrice` (integer, example 100000), `minPrice` (integer, default 0), `sameCity` (integer, default 0), `minRating` (integer, default 4), `vendorScore` (integer, default 0), `groupId` (integer, exclusiveMinimum 0, example 4669991); all nullable and none listed in a `required` array.
- **Responses:**
  - `200`: `schema: {}` — **no documented response shape** (`paths["/v1/products/search"].post.responses["200"]`).
  - `404`: no content schema.
  - `422`: `search_06a943_HTTPValidationError` → `detail: [search_06a943_ValidationError]` where each error has `loc`, `msg`, `type`, optional `input`/`ctx`.
- **Current implementation match:** sends `q`, `rows`, and `start` with these exact names/types. It does not send `filters` or `spellCheck`, which is allowed by the documented schema. Local tool validation (`q` max 200, `rows` 1..50, `start` 0..1000) is not an API-documented bound.

#### `GET /v2/products` (documented fallback / cursor list)

- **Summary / operationId:** `Read Products Cursor List` / `read_products_cursor_list_v4_products_get` — `paths["/v2/products"].get` (path key at line 701).
- **Security:** no `security` field.
- **Query parameters** (`paths["/v2/products"].get.parameters`): `ids`, `vendor_ids`, `price`, `product_title`, `vendor_title`, `vendor_mobile`, `category_id`, `status`, `created_at`, `skus`, `cursor` (integer; description: `"Product ID cursor for pagination - fetch products after this ID"`), `per_page` (integer, default `10`), `sort` (string, default `"id:desc"`).
- **Header:** optional `prefer` (string, default `"return=minimal"`).
- **Responses:** `200`: anyOf `core_a74ad8_PublicCursorProductListResponse` / `core_a74ad8_PrivateCursorProductListResponse` / `core_a74ad8_ProductEntityCursorListResponse`; each has `data` plus `next_cursor`, `per_page`, and `result_count`. `404` and `422` are documented.
- **Current implementation match:** fallback sends `product_title`, `per_page`, and `sort=id:desc`; it does not send `cursor` or `Prefer`, does not read `next_cursor`, and ignores the caller's `start` (which is not a documented `/v2/products` parameter).

#### `GET /v1/products` (documented non-cursor list; not currently used)

- **Summary / operationId:** `Read Products List` / `read_products_list_v3_products_get` — `paths["/v1/products"].get` (path key at line 440).
- **Security:** no `security` field.
- **Query parameters:** same filter family as above (`ids`, `vendor_ids`, `price`, `product_title`, `vendor_title`, `vendor_mobile`, `category_id`, `status`, `created_at`) plus `page` (default `1`), `per_page` (default `10`), `sort` (default `"id:desc"`); optional `prefer` header (default `"return=minimal"`).
- **Responses:** `200`: anyOf `core_a74ad8_PublicProductListResponse` / `core_a74ad8_PrivateProductListResponse` / `core_a74ad8_ProductEntityListResponse`; list responses contain `data` plus pagination fields (`total_count`, `result_count`, `total_page`, `page`, `per_page`). `404` and `422` documented.
- **Current implementation:** not called by `HttpBasalamApi`; the only search fallback is `/v2/products`.

#### `GET /v1/products/{product_id}` (related read endpoint)

- **Summary / operationId:** `Read Product` / `read_product_v4_products__product_id__get` — `paths["/v1/products/{product_id}"].get` (path key at line 325).
- **Parameters:** required path `product_id` integer; optional `prefer` header (default `"return=minimal"`).
- **Response `200`:** `core_a74ad8_api__responses__v4__product_response__ReadProductResponse` (line 16351); includes fields such as `id`, `title`, `price`, `photo`, `photos`, `vendor`, `category`, `inventory`, `is_saleable`, `is_showable`, `is_available`, `can_add_to_cart`, `is_free_shipping`, `preparation_day`, `shipping_data`, `variants`, `rating`, `review_count`, and others. `404`/`422` documented.
- **Security:** no `security` field.

### 3.4 Category discovery

#### `GET /v1/categories`

- **Summary / operationId:** `Read Categories` / `read_categories_v3_categories_get` — `paths["/v1/categories"].get` (path key at line 2908).
- **Security:** no `security` field.
- **Parameters:** none documented.
- **Response `200`:** `$ref` `#/components/schemas/core_a74ad8_CategoriesResponse` (line 12087), which is an object with `data` required: array of `core_a74ad8_CategoryLV12Response`.
- **`CategoryLV12Response`** (line 12103): required `id` (integer) and `title` (string); optional/nullable `max_preparation_days` (integer), `children` (array of the same schema), and `unit_type` (`UnitTypeResponse`, itself nullable fields `id`, `title`, `value`, `name`).
- **Other response:** `404` documented; no `401`, `403`, or `422` documented.
- **Current implementation match:** calls `GET /v1/categories`, reads `data` (or array root), and recursively parses `id`, `title`, `children`. It ignores `max_preparation_days` and `unit_type`; the agent's two-level/150-node trimming is local behavior.

#### `GET /v1/categories/{category_id}`

- **Summary / operationId:** `Read Category` / `read_category_v3_categories__category_id__get` — `paths["/v1/categories/{category_id}"].get` (path key at line 2932).
- **Security:** no `security` field.
- **Parameters:** required path `category_id` integer.
- **Response `200`:** `core_a74ad8_CategoryLV12Response`; `404` and `422` documented.
- **Current implementation:** not implemented and not in `AllowList`.

#### `GET /v1/categories/{category_id}/attributes`

- **Summary / operationId:** `Read Category Attribute` / `read_category_attribute_v3_categories__category_id__attributes_get` — `paths["/v1/categories/{category_id}/attributes"].get` (path key at line 2814).
- **Security:** no `security` field.
- **Parameters:** required path `category_id` integer; optional query `product_id` integer, `vendor_id` integer, `exclude_multi_selects` boolean default `true`.
- **Response `200`:** `core_a74ad8_AttributesResponse` → `data: AttributeGroupResponse[]`; `404` and `422` documented.
- **Current implementation:** not implemented and not in `AllowList`.

---

## 4. Documentation vs current implementation comparison

| Area | Documentation | Current implementation | Gap / finding |
|---|---|---|---|
| Bearer authentication | `GET /v1/users/me` declares `HTTPBearer`; `components.securitySchemes` also defines `Authorization` (HTTP bearer) and `APIKeyHeader` (header `authorization`, used by `/v1/pay/*`). | Sends `Authorization: Bearer <basalamToken>` when token is non-blank, on every call. | Header format matches bearer schemes. The document does not say whether product/category endpoints should receive the token because their operations omit `security`. |
| Validate current access token | `GET /v1/users/me` with `HTTPBearer`; optional `with-out-vendor` header. | `getMe()` exists, sends `with-out-vendor: true`, parses `id`/`name`; called only from `ManualCheckoutGateway.loadWalletBalance()` and `Phase0Probe`, not startup. | Missing explicit validation/check flow and tests. Documentation does not define 401/403 response body for this endpoint. |
| Refresh access token | **NOT FOUND** in paths/schemas/security schemes. | `BASALAM_REFRESH_TOKEN` is stored in `AppConfig`; no refresh code; 401 is surfaced without refresh. | Blocked by documentation. Do not invent an endpoint, header, body, or response. |
| Search request | `POST /v1/products/search` body schema has `filters`, `spellCheck`, `q`, `rows`, `start`; all optional/nullable; defaults `rows=12`, `start=0`. | Sends `q`, `rows`, `start`; ignores `filters` and `spellCheck`. Tool caps are local (`rows` 1..50, `start` 0..1000). | Request field names/types match documented fields. Missing documented optional filters if later needed; no documented numeric bounds for `rows`/`start`/`q`. |
| Search response | `200` schema is `{}`; only `404`/`422` documented. | Recursive heuristic parser over container keys; falls back to `/v2/products` if no products parsed. | Response shape and currency/saleability fields are unverified. The fallback can also run for a legitimate empty search result. Needs live shape confirmation before typed parsing. |
| Search fallback/list | `GET /v2/products` is cursor-paginated (`cursor`, `next_cursor`) and supports `product_title`, `per_page`, `sort`, `Prefer`; `GET /v1/products` is page-based. | Fallback sends `product_title`, `per_page`, `sort=id:desc`; ignores `start`, `cursor`, `next_cursor`, and `Prefer`; does not use `GET /v1/products`. | Missing cursor pagination and documented optional headers/params. Do not map `start` to `cursor` without deciding cursor semantics. |
| Categories list | `GET /v1/categories` returns `{data: CategoryLV12Response[]}`; recursive children; fields `id`, `title`, `max_preparation_days`, `children`, `unit_type`. | Calls endpoint; parses `id`, `title`, `children`; ignores other fields; trims to two levels/150 nodes. | Core discovery is present. `max_preparation_days`/`unit_type` are missing from model if needed; trimming is a local agent choice, not API contract. |
| Category details/attributes | `GET /v1/categories/{category_id}` and `GET /v1/categories/{category_id}/attributes` documented with schemas. | Not implemented; `AllowList` permits only `/v1/categories`. | Missing documented read capabilities if product refinement needs them; adding requires `AllowList`, API interface/client, models, tests. |
| Secrets | No tokens in URLs or response examples required for these calls; bearer headers are standard. | Tokens redacted/omitted from config string and not printed by client; tests use fake token values. | Preserve this behavior; do not log full `/v1/users/me` response because it has sensitive fields. |

---

## 5. Authentication requirements and ambiguities

### 5.1 What is actually documented

1. **`GET /v1/users/me` authentication:** `HTTPBearer` with empty scopes (`security: [{"HTTPBearer": []}]`). The practical header is `Authorization: Bearer <access-token>`, matching the scheme definition `{"type":"http","scheme":"bearer"}` in `components.securitySchemes.HTTPBearer`.
2. **Other security schemes:** `components.securitySchemes.Authorization` is also `type: http`, `scheme: bearer`; `APIKeyHeader` is `type: apiKey`, `in: header`, `name: authorization`, and is used by `/v1/pay/*` operations. The JSON does not describe how these tokens are issued or whether they are interchangeable.
3. **Scopes:** the security scheme entries have empty scope arrays. The only scope name in the document is `customer.order.read`, mentioned in descriptions of `/v1/customer-orders` endpoints (e.g. `paths["/v1/customer-orders"].get.description`). `customer.wallet.read`, mentioned in project reports/README, does **not** occur in the JSON document.
4. **No refresh/issuance contract:** no token endpoint, no refresh endpoint, no token request/response schema, no expiry, no rotation, and no OAuth2/OpenID Connect flow are documented.

### 5.2 Ambiguities requiring confirmation

- **Auth coverage annotations are incomplete:** top-level `security` is absent; `/v1/users/me` is the only relevant operation with `security`; `/v1/products/search`, `/v1/products`, `/v2/products`, `/v1/categories`, `/v1/categories/{category_id}`, and `/v1/categories/{category_id}/attributes` omit `security`. The document does not state whether these are public or whether authentication is optional/required in practice.
- **401/403 error shapes:** `/v1/users/me`, search, and category operations do not document `401`/`403` responses. `401`/`403` schemas exist only for some order-processing endpoints (`order_processing_20624a_AuthenticationResponse` / `order_processing_20624a_AuthorizationResponse`, lines 21907 and 21959), with `http_status`, `message`, and `errors[{code, message, fields}]`. The current client does not parse error bodies.
- **Token refresh cannot be designed from this document:** `BASALAM_REFRESH_TOKEN` has no documented consumer. Any refresh path, method, body field, or response field would be invented and is therefore out of scope until official docs are supplied.
- **`with-out-vendor` header behavior:** the header name/type/default are documented, but the semantic effect of `true` is not described. Current code sends `true`.
- **Search response and semantics:** `POST /v1/products/search` has an empty `200` schema. Response structure, pagination fields, error semantics, price currency, availability/saleability fields, and whether empty results are distinguishable from an unrecognized response are undocumented.
- **Search request limits:** `q`, `rows`, `start` have no documented min/max/length constraints; current tool limits are local policy only. `filters` field names include `groupId`, `slug`, `freeShipping` (typed integer), etc., without descriptions explaining their exact semantics or how they map to categories/vendors.
- **Cursor semantics:** `/v2/products` describes `cursor` as a product ID cursor ("fetch products after this ID"), while `/v1/products` uses page/per_page. How `sort` interacts with cursor ordering is not further specified.
- **Category authentication and depth:** `/v1/categories` has no description saying public (unlike `/v1/reels/categories`, whose description explicitly says `"Public endpoint - no authentication required."`). Maximum tree depth/size and whether `children` is always populated are not documented.
- **Config precedence:** the implementation prefers legacy `BASALAM_TOKEN` over `BASALAM_ACCESS_TOKEN`, and startup warnings mention `BASALAM_TOKEN` even when only the new variable is configured. The docs in `.env.example`/README center on `BASALAM_ACCESS_TOKEN`; resolve the intended precedence in the implementation phase.

---

## 6. Missing implementation pieces

1. **Explicit access-token validation / profile check**
   - Add a read-only validation path using the documented `GET /v1/users/me` (not a guessed endpoint).
   - Decide whether validation is an explicit command/probe only or also part of a guarded flow; normal startup should avoid unnecessary network calls unless approved.
   - Keep `with-out-vendor` handling and parse only non-sensitive fields (`id`, `name`); never log the full profile response or token.

2. **Clear handling of `BASALAM_TOKEN` vs `BASALAM_ACCESS_TOKEN`**
   - Align config precedence and startup warnings; `BASALAM_REFRESH_TOKEN` remains stored but unused until official refresh documentation exists.

3. **Token refresh (blocked)**
   - No implementation is possible from the current JSON without inventing an endpoint/contract. Keep `401` explicit, non-retried, and fail closed; document that refresh is unsupported pending official documentation.

4. **Verified search response adapter**
   - Obtain a sanitized live `POST /v1/products/search` response using a valid token and network access, then define a typed parser from the observed documented contract.
   - Revisit whether the heuristic fallback should run only when the response shape is unrecognized rather than for every legitimate empty result.
   - Keep `q`/`rows`/`start` request construction; consider documented `filters`/`spellCheck` only if a product requirement justifies them.

5. **Search fallback work**
   - If `/v2/products` remains the fallback, handle its documented cursor pagination (`cursor`, `next_cursor`), optional `prefer` header, and response pagination fields; do not pass `start` to a cursor endpoint.
   - Decide whether `GET /v1/products` (page-based) should replace or supplement the fallback.

6. **Category coverage**
   - Preserve `GET /v1/categories` tree parsing; decide whether `max_preparation_days` and `unit_type` are needed in the model/LLM output.
   - Add `GET /v1/categories/{category_id}` and `GET /v1/categories/{category_id}/attributes` only if needed and approved; they require `AllowList`, `BasalamApi`/`HttpBasalamApi`, model, and tests.
   - Add read-only probe coverage for categories if Phase 0 is rerun.

7. **Auth/error tests and fixtures**
   - Add local-server tests for explicit profile validation, `with-out-vendor`, 401 behavior without refresh/retry, missing token, and category/search request shapes.
   - Add sanitized fixtures only after real responses are obtained; do not treat synthetic fixtures as live shape confirmation.

8. **Documentation clarity**
   - Record that search/category operations lack explicit `security` declarations, that token refresh is undocumented, and that `customer.wallet.read` is not present in the JSON document.

---

## 7. Recommended implementation sequence

1. **Approval gate (no code changes in this audit):** confirm the auth assumptions above, especially that `GET /v1/users/me` is the intended token-validation check and that token refresh is deferred until official docs exist.
2. **Read-only live verification:** with a valid user access token and network access, run a controlled read-only check of `GET /v1/users/me`, `GET /v1/categories`, `POST /v1/products/search`, and (if needed) `GET /v2/products`; save redacted response shapes only. No cart, order, invoice-write, or payment calls.
3. **Config/auth alignment:** clarify `BASALAM_TOKEN` vs `BASALAM_ACCESS_TOKEN` precedence and warning text; add the explicit profile validation path using `GET /v1/users/me`; ensure 401 is surfaced clearly without refresh or automatic retry.
4. **Search contract stabilization:** keep the documented `q`/`rows`/`start` request fields; use the verified live response shape to replace or constrain the heuristic parser; decide when/if the `/v2/products` fallback runs.
5. **Fallback and category expansion:** if required, implement `/v2/products` cursor handling and/or documented category-by-ID/attributes endpoints with allow-list and test coverage.
6. **Token refresh:** keep blocked/pending official documentation; do not add guessed paths or request fields.
7. **Regression and documentation:** update local-server tests, redacted fixtures, README, and `reports/log.md`; keep all payment/write operations untouched and fail-closed.

---

## 8. Exact documentation reference index

| Topic | JSON Pointer / section | Source line |
|---|---|---|
| Document metadata / server | `components.info` (title/version), `servers[0]` (`https://openapi.basalam.com`) | top of file |
| Security schemes | `components.securitySchemes.HTTPBearer`, `.Authorization`, `.APIKeyHeader` | 35644 |
| Global security | top-level `security` — **absent** | — |
| `GET /v1/users/me` | `paths["/v1/users/me"].get` | 9 |
| `GET /v1/users/me` security | `paths["/v1/users/me"].get.security` = `[{"HTTPBearer":[]}]` | within path entry |
| `GET /v1/users/me` header | `paths["/v1/users/me"].get.parameters[0]` (`with-out-vendor`) | within path entry |
| `GET /v1/users/me` 200 schema | `paths["/v1/users/me"].get.responses["200"].content["application/json"].schema.$ref` → `components.schemas.core_a74ad8_PrivateUserResponse` | schema 13091 |
| `POST /v1/products/search` | `paths["/v1/products/search"].post`; requestBody → `components.schemas.search_06a943_ProductSearchModel` | 3283; schema 20414 |
| Search filters | `components.schemas.search_06a943_FiltersModel.properties` | 20262 |
| Search 200 response | `paths["/v1/products/search"].post.responses["200"].content["application/json"].schema` = `{}` | 3283 |
| Search validation error | `components.schemas.search_06a943_HTTPValidationError` / `search_06a943_ValidationError` | — |
| `GET /v2/products` | `paths["/v2/products"].get`; parameters (`cursor`, `per_page`, `sort`, `prefer`, etc.) | 701 |
| `GET /v2/products` response | `paths["/v2/products"].get.responses["200"]` → `core_a74ad8_PublicCursorProductListResponse` / `PrivateCursor...` / `ProductEntityCursorListResponse` | 701; public schema 14071 |
| `GET /v1/products` | `paths["/v1/products"].get`; parameters (`page`, `per_page`, `sort`, `prefer`, etc.) | 440 |
| `GET /v1/products` response | `paths["/v1/products"].get.responses["200"]` → `core_a74ad8_PublicProductListResponse` / `PrivateProductListResponse` / `ProductEntityListResponse` | 440; public schema 14449 |
| `GET /v1/products/{product_id}` | `paths["/v1/products/{product_id}"].get`; response → `core_a74ad8_api__responses__v4__product_response__ReadProductResponse` | 325; schema 16351 |
| `GET /v1/categories` | `paths["/v1/categories"].get`; response → `core_a74ad8_CategoriesResponse` | 2908; schema 12087 |
| Category item schema | `components.schemas.core_a74ad8_CategoryLV12Response` | 12103 |
| `GET /v1/categories/{category_id}` | `paths["/v1/categories/{category_id}"].get` | 2932 |
| `GET /v1/categories/{category_id}/attributes` | `paths["/v1/categories/{category_id}/attributes"].get` | 2814 |
| Token refresh | **NOT FOUND** in `paths` and `components.schemas`; only unrelated `/v1/bots/{token}/...` paths exist | — |
| Order auth error schemas | `components.schemas.order_processing_20624a_AuthenticationResponse` / `AuthorizationResponse` | 21907 / 21959 |
| `customer.order.read` mention | e.g. `paths["/v1/customer-orders"].get.description` | — |

*End of audit. No implementation changes were made; awaiting approval for the next phase.*
