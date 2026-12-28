# API_REPORT.md

**Subject:** Basalam OpenAPI Gateway — integration report for a Persian-language shopping agent (search → inspect → order → pay with wallet)

| | |
|---|---|
| **Source document** | `C:\Users\Amirhossein\Desktop\agent task1\openai_document.json` (979,764 bytes) |
| **Document title / version** | `Basalam OpenAPI Gateway` v`1.0.0` — description: "Filtered OpenAPI endpoints from core service" |
| **OpenAPI version** | `3.1.0` |
| **Analysis date** | 2026-12-29 |
| **Method** | Static analysis of the JSON document only. **No HTTP calls were made** (the project has no credentials/configuration — see §5, §5.4). |
| **Conventions** | `NOT FOUND` = the capability/endpoint/field is absent from the document. `UNCLEAR` = present in the document but ambiguous or undocumented. `line N` = 1-based line number in `openai_document.json` where the path key (for example `    "/v1/products/search": {`) is declared. **All operations of one path share the same line location.** |

---

## Table of contents

1. [Overview](#1-overview) — servers, versions, auth, token types, scopes, rate limits, sandbox
2. [Endpoint reference by shopping step](#2-endpoint-reference-by-shopping-step)
   - 2.1 [Search](#21-step-1--search) · 2.2 [Categories & attributes](#22-step-2--categories--attributes) · 2.3 [Product details, variants, stock, images](#23-step-3--product-details-variants-stock-images) · 2.4 [Seller, ratings, reviews](#24-step-4--seller-ratings-reviews) · 2.5 [Shipping methods, cost, delivery, restrictions](#25-step-5--shipping-methods-cost-delivery-restrictions) · 2.6 [User profile & addresses](#26-step-6--user-profile--addresses) · 2.7 [Cart / basket](#27-step-7--cart--basket) · 2.8 [Order & invoice creation](#28-step-8--order--invoice-creation) · 2.9 [Wallet: balance, history, payment](#29-step-9--wallet-balance-history-payment) · 2.10 [Order status & cancellation](#210-step-10--order-status--cancellation) · 2.11 [Extras: recommendations, similar, autocomplete, image search, reels](#211-step-11--extras-recommendations-similar-autocomplete-image-search-reels)
   - 2.12 [Vendor / seller-side endpoints (not for buyers)](#212-vendor--seller-side-endpoints-not-for-buyers)
   - 2.13 [Upload, Banking, Chat, Chatbot, Story/Reels, Webhook, Appstore Payment, Explore](#213-other-tags-upload-banking-chat-chatbot-storyreels-webhook-appstore-payment-explore)
3. [Purchase flow with field → parameter mapping](#3-purchase-flow-with-field--parameter-mapping)
4. [Critical details](#4-critical-details) — Rial vs Toman, search-result contents, idempotency, old vs new services
5. [Project environment](#5-project-environment)
6. [Gaps, risks, open questions](#6-gaps-risks-open-questions)
- [Appendix A — Complete endpoint inventory (all 167 operations, with JSON line numbers)](#appendix-a--complete-endpoint-inventory-all-167-operations-with-json-line-numbers)
- [Appendix B — Schema quick reference](#appendix-b--schema-quick-reference)

---

## 1. Overview

### 1.1 Document facts

| Item | Value |
|---|---|
| `openapi` | `3.1.0` |
| `info.title` / `info.version` | `Basalam OpenAPI Gateway` / `1.0.0` |
| `info.description` | "Filtered OpenAPI endpoints from core service" |
| `servers` | `[{"url":"https://openapi.basalam.com","description":"Production Gateway"}]` — one server, no variables, no path-level or operation-level `servers` overrides |
| Paths | 122 |
| Operations | 167 (`get` 80, `post` 47, `put` 5, `patch` 16, `delete` 19) |
| Component schemas | 403 |
| Operations with no documented 200 response body | 29 (200 schema is `{}`), including **all** of Order tag, Search, Banking, Shelve, Appstore Payment `GET /v1/pay/methods`, two shipping rate-creation ops |
| Tags | 19: Appstore Payment, User, Product, Vendor, Chat, Search, Webhook, Discount, Banking, Category, Shelve, Order, OrderProcessing, Shipping, Wallet, Upload, Chatbot, Story, Explore |
| Global `security` | **absent** (no top-level default security requirement) |
| `components.securitySchemes` | `HTTPBearer` (http/bearer), `Authorization` (http/bearer), `APIKeyHeader` (apiKey, in header, name `authorization`) |
| Request content types | `application/json`, `multipart/form-data` only (one operation: `POST /v1/files`) |
| Response content types | `application/json` only |
| Examples in the document | Only one parameter example (`search_06a943_FiltersModel.properties.slug.examples = ["men-shirts"]`). No request/response `example` objects. A few Persian descriptions contain inline JSON examples (e.g. shipping own-rate). |
| Descriptions | 72 of 167 operations have a `description` (many in Persian, some HTML). 95 have none. |
| Deprecated operations | 0 |
| `externalDocs` | none |
| URL versioning | All paths start with `/v1/` **except** `GET /v2/products` (line 701). Internal `operationId`s reveal module versions: products v3/v4, users v3, vendor v3, customer-orders v3, baskets/invoices/payments v2, wallet v2, search "ai_engine api v2.0", story/reels v3.0, chat v3. |

### 1.2 Base URL and environments

| Environment | Base URL | Status |
|---|---|---|
| Production Gateway | `https://openapi.basalam.com` | Documented (the only server) |
| Sandbox / staging / test / mock | — | **NOT FOUND** (no second server, no test-mode flag, no test cards/accounts documented) |
| API version header | — | **NOT FOUND** (versioning is in the URL path only) |

### 1.3 Authentication and token types

**Security schemes defined**

| Scheme key | Type | Wire format | Used by (operations that declare it) |
|---|---|---|---|
| `HTTPBearer` | `http`, scheme `bearer` | `Authorization: Bearer <token>` (standard HTTP bearer semantics) | `GET /v1/users/me` (line 9) and the 7 Wallet operations under `/v1/users/{user_id}/balance`, `/transactions`, `/expenses…` (lines 5702–6010) |
| `Authorization` | `http`, scheme `bearer` | `Authorization: Bearer <token>` | 12 Webhook operations (lines 3325–3806); Appstore Payment `GET /v1/plans` (10899), `GET /v1/plans/subscriptions` (10926), `GET …/{subscription_id}` (11046), `PATCH …/extend` (11094), `PATCH …/disable-auto-renew` (11152), `GET/POST /v1/discount-codes` (11200), `GET/PATCH/DELETE /v1/discount-codes/{discount_code_id}` (11302), `POST …/activate` (11452), `POST …/deactivate` (11500) |
| `APIKeyHeader` | `apiKey`, in `header`, name `authorization` | Raw API key in an `authorization` header (no `Bearer` prefix documented) | Appstore Payment `GET /v1/pay/methods` (10427), `GET /v1/pay/transactions` (10492), `GET /v1/pay/transactions/unverified` (10620), `GET /v1/pay/transactions/{hash_id}/inquiry` (10700), `POST /v1/pay/transactions/{hash_id}/verify` (10766), `POST /v1/pay/pre-transactions` (10832) |

**Additional, undocumented credential carriers**

| Carrier | Where | Notes |
|---|---|---|
| Header `X-Gateway-Secret` | All Appstore Payment `/v1/pay/*` operations (schema marks it optional, descriptions say it is required for pre-transactions: "نیاز به هدر `X-Gateway-Secret` دارد" and "کلید مخفی درگاه پرداخت. از پنل توسعه‌دهندگان دریافت کنید.") | Payment-gateway secret, obtained from the developer panel. **No value is present in the project.** |
| Header `authorization` (required parameter) | `POST /v1/files` (line 6139) | Declared as a normal header parameter, not a security scheme. |
| Headers `authorization` and/or `auth` (optional parameters) | Story/Reels endpoints (lines 7203–8325) and `POST /v1/users/{user_id}/vendor-stats` (11548) | Semantics undocumented → **UNCLEAR**. |
| Headers `X-User-Session`, `X-Client-Info`, `X-Creation-Tags`, `User-Agent`, `X-Forwarded-For`, `X-Real-IP` | Chat endpoints (6202–6796) | Client metadata headers; semantics undocumented. |
| Path parameter `token` | Chatbot endpoints `/v1/bots/{token}/…` (6817–7117) | Bot token in the URL path (Telegram-Bot-API-style). |

**Operations with no `security` declared (operation or global)** — **129 of 167** operations (only 38 declare security: 8 `HTTPBearer`, 24 `Authorization`, 6 `APIKeyHeader`), including all of Product, Category, Search, Order (baskets/invoices/payments/callbacks), OrderProcessing, Shipping, Vendor, User (except `/users/me`), Banking, Upload, Chat, Story, Discount, Shelve, Explore.
Because there is **no global `security`**, these operations formally declare "no authentication". In practice many clearly act on a user's own data (baskets, invoices, customer-orders, `/v1/users/{user_id}/…`). Whether they require a bearer token, a cookie/session, or nothing, and how it must be sent, is **UNCLEAR** (only the `HTTPBearer`-marked operations define the mechanism explicitly).

**Token acquisition / login**

| Question | Answer |
|---|---|
| Endpoint that issues a user token (login, OTP request/verify for login, refresh, revoke) | **NOT FOUND** |
| Token format, lifetime, expiry, refresh | **NOT FOUND** |
| OAuth2 / OpenID Connect flows | **NOT FOUND** (no `oauth2` or `openIdConnect` security scheme) |
| OTP flows that *are* documented | (a) User mobile verification: `POST /v1/users/{user_id}/mobile-verification-requests` (line 60) → `POST /v1/users/{user_id}/mobile-verification-confirmations` (line 105) with body `{verification_code:int}`. (b) Mobile change: `POST …/mobile-change-requests` (160) → `POST …/mobile-change-confirmations` (215). (c) Bank card OTP: `POST /v1/users/{user_id}/bank-accounts/verify-otp` (2597) with `{card_number, otp_code}`. (d) Vendor mobile change (2255, 2310). These require a `user_id` path parameter but declare no security; how the caller is authenticated is **UNCLEAR**. |
| How an agent acting on behalf of a Basalam user obtains a token | **NOT FOUND** — this is the single largest blocker for the buyer flow (see §3, §6). |

### 1.4 Scopes and permissions

No OAuth scopes are defined in `securitySchemes` (`NOT FOUND`). The only permission names that appear anywhere in the document are in **Persian descriptions** of OrderProcessing operations:

| Scope / role name | Where mentioned | Meaning as documented |
|---|---|---|
| `customer.order.read` | `GET /v1/customer-orders` (4354), `GET /v1/customer-orders/{order_id}` (4654), `GET /v1/customer-orders/items` (4717), `GET /v1/customer-orders/items/{item_id}` (4924), `GET /v1/orders/stats` (5307), `GET /v1/customer-orders/{order_id}/parcel-hints` (5433) | "برای مشاهده، به دسترسی `customer.order.read` از سمت کاربر نیاز دارید" — needed to view one's own orders/items/stats |
| `vendor.parcel.read` | `GET /v1/vendor-parcels` (4987), `GET /v1/vendor-parcels/{parcel_id}` (5244), `GET /v1/orders/stats` (5307) | Needed (as a vendor) to view vendor parcels and vendor sales stats |
| admin access (no scope name given) | `customer_ids` filter on `customer-orders` and `customer-orders/items`; `GET /v1/orders/stats` resource counts `number-of-coupon-used-in-orders`, `number-of-sales-per-product`; `vendor_id` filter on shipping profiles/zones | "به دسترسی ادمین نیاز دارید" |
| admin role fields | `POST /v1/users/{user_id}/bank-accounts` body (`bank_account_status`, `verify_type`, `operator_id` "only when requester has admin role") | Confirms an admin role exists |

All other scopes/permission names, the full scope catalog, how scopes are granted, and which scopes each operation needs are **NOT FOUND / UNCLEAR**.

### 1.5 Rate limits and quotas

**NOT FOUND.** No mention of rate limits, throttling, `429`, `Retry-After`, quota, or burst limits anywhere in the document. Only generic `422 Validation Error` and per-operation `404`/`401`/`403` are documented. No `429` response is declared on any operation.

### 1.6 Sandbox / test environment

**NOT FOUND.** Only the production server exists. No test credentials, test users, fake OTP codes, or test-mode headers are documented. Any live testing of write endpoints would target production.

### 1.7 Idempotency and duplicate-payment protection (summary)

**NOT FOUND** for the shopping flow. Details and the single exception (Appstore Payment `reference_id`) are in §4.3.

### 1.8 Tag map

| Tag | Ops | JSON lines | Relevance to the shopping agent |
|---|---|---|---|
| Search | 1 | 3283 | **Core** (only keyword search endpoint; response undocumented) |
| Product | 16 | 325–1934 | **Core** for reading (detail, lists, vendor product list); 9 ops are vendor/admin write operations |
| Category | 3 | 2814–2932 | **Core** (category tree, attributes) |
| Vendor | 6 | 2022–2310 | Read vendor is useful; others are seller onboarding/administration |
| Shipping | 33 | 8419–10335 | 3 read-ish endpoints useful (shipping-info, locations, delivery-estimates); 30 are vendor/admin configuration (currency **Toman**) |
| Order | 7 | 3983–4258 | **Core** legacy v2 basket/invoice/payment/callback — **all 200 responses undocumented (`{}`)** |
| OrderProcessing | 11 | 4354–5632 | **Core** order status (v3, rich response schemas); vendor parcel ops are seller-side |
| Wallet | 7 | 5702–6010 | **Core** for balance/history; `expenses` = low-level "spend credit" API (link to invoice payment **UNCLEAR**) |
| User | 6 | 9–270 | `GET /v1/users/me` **core**; others are mobile/identity verification (OTP) |
| Upload | 1 | 6139 | File upload (product.photo, user.avatar, review.photo, …) |
| Banking | 6 | 2469–2703 | Bank card / SHEBA registration with OTP (payout side, not needed to pay) |
| Discount | 2 | 2365 | Vendor creates/removes a percentage discount on own products (202) — seller-side |
| Shelve | 6 | 2977–3223 | Vendor shelves/collections — seller-side |
| Webhook | 12 | 3325–3806 | Subscribe to platform events (event catalog at `GET /v1/webhooks/events`) — potential order-status push channel |
| Chat | 9 | 6202–6796 | Buyer↔vendor chat |
| Chatbot | 9 | 6817–7117 | Telegram-Bot-API-compatible bot management (getMe, getWebhookInfo, deleteWebhook, logOut only — no sendMessage) |
| Story | 13 | 7203–8325 | Stories/Reels discovery, reels search; reel objects embed product cards (`ProductInRedis`) |
| Appstore Payment | 18 | 10427–11548 | **Not the shop checkout**: payment gateway for third-party apps + app plans/subscriptions + developer discount codes. Amounts **Rial**. |
| Explore | 1 | 11548 | `POST /v1/users/{user_id}/vendor-stats` — vendor visit/sales stats (returns a string) |

---

## 2. Endpoint reference by shopping step

Each step lists **what exists**, **detailed endpoint cards** for the endpoints a buyer-facing agent would call, and **what is missing**. Cards give: method + path + `line` location, purpose, auth as declared, parameters (name, type, required, allowed values, default), request body, useful response fields, pagination, errors, and a short example. Request/response examples are **constructed from the schemas** (the document itself contains no examples); they are marked "illustrative". Seller-side and peripheral endpoints are summarized in §2.12–2.13 and listed with line numbers in Appendix A.

### 2.1 Step 1 — Search

**What exists:** one keyword search endpoint (`POST /v1/products/search`, body-based) and three catalog-listing endpoints (`GET /v1/products`, `GET /v2/products`, `GET /v1/vendors/{vendor_id}/products`).
**What is missing:** a documented search response schema, autocomplete/suggest, image/visual search, "similar products", recommendations, search filters metadata → **NOT FOUND**.

#### `POST /v1/products/search` — Product Search
- **Location:** `line 3283` · tag `Search` · operationId `product_search_ai_engine_api_v2_0_product_search_post` · **no description, no security declared**.
- **Purpose:** the only product keyword-search operation in the document (AI engine, api v2.0).
- **Parameters:** none (no path/query/header parameters).
- **Request body** (`application/json`, **required**):

| Field | Type | Required | Default | Allowed values / notes |
|---|---|---|---|---|
| `q` | string \| null | no | — | Free-text query (Persian expected; no language constraints documented) |
| `spellCheck` | boolean \| null | no | — | Spell-check toggle (behaviour undocumented) |
| `rows` | integer \| null | no | `12` | Page size |
| `start` | integer \| null | no | `0` | Offset (pagination is `start`/`rows`) |
| `filters` | object \| null | no | — | See below |
| `filters.freeShipping` | integer \| null | no | `0` | No allowed values documented (presumably 0/1) → **UNCLEAR** |
| `filters.slug` | string \| null | no | — | Example in schema: `"men-shirts"` (category/navigation slug?) → **UNCLEAR** |
| `filters.vendorIdentifier` | string \| null | no | — | Vendor `identifier` string (matches `PublicVendorResponse.identifier`) |
| `filters.maxPrice` | integer \| null | no | — | Unit (Rial/Toman) **not documented** → **UNCLEAR** |
| `filters.minPrice` | integer \| null | no | `0` | Unit **not documented** → **UNCLEAR** |
| `filters.sameCity` | integer \| null | no | `0` | No allowed values documented → **UNCLEAR** |
| `filters.minRating` | integer \| null | no | `4` | Minimum rating filter |
| `filters.vendorScore` | integer \| null | no | `0` | Minimum vendor score (vendor has `score: integer\|null`) |
| `filters.groupId` | integer \| null | no | — | No description → **UNCLEAR** |

- **Responses:**

| Code | Content | Notes |
|---|---|---|
| `200` | `application/json`, schema `{}` | **Response body is completely undocumented.** Result item shape, total count, facets, and whether stock/shipping/ratings are returned are **UNCLEAR** (see §4.2). |
| `404` | Not found (no body) | |
| `422` | `{detail: ValidationError[]}` where `ValidationError = {loc: (string\|integer)[], msg: string, type: string}` | |

- **Pagination:** `start` (default 0) + `rows` (default 12); total/has-more mechanism **NOT DOCUMENTED**.
- **Errors:** 404, 422 only.
- **Illustrative request:**
  ```http
  POST /v1/products/search HTTP/1.1
  Host: openapi.basalam.com
  Content-Type: application/json

  {"q":"هدفون بی سیم","rows":12,"start":0,"spellCheck":true,
   "filters":{"minPrice":0,"maxPrice":5000000,"minRating":4,"freeShipping":0,"sameCity":0}}
  ```
- **Illustrative response (schema is `{}` — real shape unknown):**
  ```json
  {"<undocumented>": "The document declares no fields for the 200 response."}
  ```
- **Agent design note:** because the search response is undocumented, a robust agent should treat the result items as unknown and re-fetch each candidate with `GET /v1/products/{id}` (line 325) once IDs are known; how to extract IDs from the search response must be confirmed with Basalam or by an authenticated live probe.

#### `GET /v1/products` — Read Products List (catalog / filtered list, offset pagination)
- **Location:** `line 440` · tag `Product` · operationId `read_products_list_v3_products_get` · no description, no security declared.
- **Purpose:** list/filter products (by ids, vendor, category, title, price, status, creation date). Can be used as a fallback "search" via `product_title`, but it is a catalog query, not ranked full-text search.
- **Parameters:**

| Name | In | Type | Required | Default | Notes / allowed values |
|---|---|---|---|---|---|
| `ids` | query | array | no | — | Product IDs (items untyped in schema) |
| `vendor_ids` | query | array | no | — | Vendor IDs |
| `price` | query | string | no | — | Format undocumented → **UNCLEAR** |
| `product_title` | query | string | no | — | Title filter |
| `vendor_title` | query | string | no | — | Vendor title filter |
| `vendor_mobile` | query | string | no | — | Filter by vendor mobile (privacy-sensitive filter) |
| `category_id` | query | integer | no | — | Category ID |
| `status` | query | integer | no | — | Status code (see `ProductStatusInputEnums`: `2976, 2977, 3790, 2978, 4184, 3248, 3567, 3568, 4221`; meanings documented only for 2976=منتشر شده published, 3790=منتشر نشده unpublished, 4184=غیرقانونی illegal, 3568=در انتظار تأیید pending approval) |
| `created_at` | query | string | no | — | Format undocumented → **UNCLEAR** |
| `page` | query | integer \| null | no | `1` | Offset page |
| `per_page` | query | integer \| null | no | `10` | |
| `sort` | query | string \| null | no | `"id:desc"` | Sort syntax `field:dir` (only default documented) |
| `prefer` | header | string \| null | no | `"return=minimal"` | Controls representation level (minimal/…); exact allowed values **not documented** → **UNCLEAR** |

- **Responses:**

| Code | Shape |
|---|---|
| `200` | `anyOf` of three list envelopes: `{data: PublicProductListItemResponse[]\|null, total_count, result_count*, total_page, page, per_page}` **or** the same with `PrivateProductListItemResponse[]` **or** `ProductEntityResponse[]`. Which shape is returned depends on context/auth/prefer → **UNCLEAR**. |
| `404` | Not found |
| `422` | `{detail: ValidationError[]}` |

- **Useful response fields (item, public shape `PublicProductListItemResponse`, 33 fields):** `id`, `title`, `price`, `primary_price`, `discount` (untyped `object|null` → **UNCLEAR** fields), `photo`/`photos[]` (`{id, original, xs, sm, md, lg}`), `video`, `status` (`{name, value, description}`), `vendor` (`PublicVendorResponse`), `summary`, `description`, `category`, `inventory`, `net_weight`, `net_weight_decimal`, `packaged_weight`, `preparation_day`, `created_at`, `updated_at`, `location_deployment`, `url`, `published`, `review_count`, `rating`, `sales_count`, `view_count`, `can_add_to_cart`, `has_variation`, `unit_quantity`, `unit_type`, `is_set_for_reminder`, `sku`.
  Private shape adds: `variants[]` (`VariantResponse`), `shipping_area` (`CityResponse[]`), `vendor` = `PrivateVendorResponse`. Entity shape (`ProductEntityResponse`) has raw fields: `id, title, summary, sn_page_id, price, status(int), new_category_id, inventory, net_weight, created_at, updated_at, accepted_at, description, primary_price, packaged_weight, preparation_day, net_weight_decimal, published, location_deployment(int), shipping_area(int[]), shipping_data, virtual, order, creation_tags, sales_count, unit_quantity, unit_type`.
- **Pagination:** offset (`page` default 1, `per_page` default 10; envelope has `total_count`, `total_page`, `result_count`).
- **Illustrative request:** `GET /v1/products?product_title=هدفون&page=1&per_page=10&sort=id:desc`
- **Illustrative response (trimmed):**
  ```json
  {"data":[{"id":123456,"title":"هدفون ...","price":1250000,"primary_price":1400000,
            "inventory":7,"rating":4.6,"review_count":18,"can_add_to_cart":true,
            "has_variation":true,"preparation_day":2,"vendor":{"id":55,"identifier":"my-shop","title":"..."}}],
   "total_count":1,"result_count":1,"total_page":1,"page":1,"per_page":10}
  ```

#### `GET /v2/products` — Read Products Cursor List
- **Location:** `line 701` · tag `Product` · operationId `read_products_cursor_list_v4_products_get` · no description, no security declared.
- **Purpose:** newer (v4 module) cursor-paginated variant of the product list.
- **Parameters:** identical to `GET /v1/products` for `ids, vendor_ids, price, product_title, vendor_title, vendor_mobile, category_id, status, created_at, prefer (default "return=minimal"), sort (default "id:desc"), per_page (default 10)` **plus** `skus` (array), and instead of `page`: `cursor` (integer \| null, "Product ID cursor for pagination - fetch products after this ID").
- **Responses:** `200` `anyOf` of `{data: Public…[]|null, next_cursor: integer|null, per_page: integer default 10, result_count: integer default 0}` or the Private or Entity variant; `404`; `422 {detail: ValidationError[]}`.
- **Pagination:** cursor = last product ID; pass `next_cursor` as `cursor`.
- **Example:** `GET /v2/products?vendor_ids=55&cursor=123456&per_page=10`

#### `GET /v1/vendors/{vendor_id}/products` — Read Vendor Products
- **Location:** `line 1321` · tag `Product` · operationId `read_vendor_products_v3_vendors__vendor_id__products_get` · no description, no security declared.
- **Purpose:** vendor-scoped product list with stock/price/preparation-day range filters (useful to browse one seller's catalog).
- **Parameters:**

| Name | In | Type | Required | Default | Notes |
|---|---|---|---|---|---|
| `vendor_id` | path | integer | **yes** | — | |
| `title` | query | string | no | — | |
| `category` | query | integer[] | no | — | |
| `statuses` | query | array of `ProductStatusInputEnums` | no | — | `2976,2977,3790,2978,4184,3248,3567,3568,4221` |
| `stock[gte]`, `stock[lte]` | query | integer | no | — | Stock range |
| `preparation_day[gte]`, `preparation_day[lte]` | query | integer | no | — | |
| `price[gte]`, `price[lte]` | query | integer | no | — | Currency unit not documented → **UNCLEAR** |
| `ids`, `without_tags`, `skus` | query | array | no | — | |
| `label_filters`, `exclude_label_filters` | query | string (JSON object) | no | — | label group key → list of label values |
| `without_label_groups` | query | string[] | no | — | |
| `illegal_free_shipping_for_iran`, `illegal_free_shipping_for_same_city` | query | integer | no | — | |
| `page` | query | integer | no | `1` | |
| `per_page` | query | integer \| null | no | `10` | |
| `variants_flatting` | query | boolean \| null | no | `true` | Flatten variants into rows |
| `is_wholesale` | query | boolean | no | — | |
| `sort` | query | string \| null | no | `"id:desc"` | |

- **Responses:** `200 {data: VendorProductResponse[]|null, total_count, result_count*, total_page, page, per_page}`; `404`; `422 {detail: ValidationError[]}`.
- **Useful `VendorProductResponse` fields:** `id, category_id, title, price, photo, status, inventory, primary_price, is_product_for_revision, revision, preparation_day, published, shipping_data {illegal_for_iran, illegal_for_same_city}, net_weight, packaged_weight, net_weight_decimal, variant[] (VariantResponse), unit_quantity, unit_type, sku, discount (object|null), is_wholesale`.
- **Pagination:** offset (`page`, `per_page`, `total_count`, `total_page`).
- **Example:** `GET /v1/vendors/55/products?stock[gte]=1&price[lte]=5000000&per_page=20&sort=id:desc`

**Search-related gaps:** autocomplete/suggest — **NOT FOUND**; image/visual search — **NOT FOUND**; "similar products"/recommendations — **NOT FOUND**; search result fields — **UNCLEAR** (empty schema).

---

### 2.2 Step 2 — Categories & attributes

#### `GET /v1/categories` — Read Categories
- **Location:** `line 2908` · tag `Category` · operationId `read_categories_v3_categories_get` · no description, no security.
- **Purpose:** full category tree (levels 1–2 hierarchy nested via `children`).
- **Parameters:** none.
- **Response `200`:** `{data: CategoryLV12Response[]}` where `CategoryLV12Response = {id, title, max_preparation_days: integer|null, children: CategoryLV12Response[]|null, unit_type: UnitTypeResponse|null}` and `UnitTypeResponse = {id, title, value, name}`.
- **Errors:** `404` Not found. (No 422 declared.)
- **Pagination:** none (full tree).
- **Illustrative response (trimmed):** `{"data":[{"id":10,"title":"کالای دیجیتال","max_preparation_days":3,"children":[{"id":101,"title":"هدفون","children":[],"unit_type":null}],"unit_type":null}]}`

#### `GET /v1/categories/{category_id}` — Read Category
- **Location:** `line 2932` · tag `Category` · operationId `read_category_v3_categories__category_id__get` · no description, no security.
- **Parameters:** `category_id` (path, integer, **required**).
- **Response `200`:** `{id, title, max_preparation_days: integer|null, children: CategoryLV12Response[]|null, unit_type: UnitTypeResponse|null}`.
- **Errors:** `404`, `422 {detail: ValidationError[]}`.
- **Example:** `GET /v1/categories/101` → `{"id":101,"title":"هدفون","max_preparation_days":2,"children":[],"unit_type":null}`

#### `GET /v1/categories/{category_id}/attributes` — Read Category Attribute
- **Location:** `line 2814` · tag `Category` · operationId `read_category_attribute_v3_categories__category_id__attributes_get` · no description, no security.
- **Purpose:** attribute groups (filters/specs) for a category; when `product_id`/`vendor_id` are passed, `selected_values` presumably reflects that product's/vendor's values.
- **Parameters:**

| Name | In | Type | Required | Default | Notes |
|---|---|---|---|---|---|
| `category_id` | path | integer | **yes** | — | |
| `product_id` | query | integer \| null | no | — | |
| `vendor_id` | query | integer \| null | no | — | |
| `exclude_multi_selects` | query | boolean \| null | no | `true` | |

- **Response `200`:** `{data: AttributeGroupResponse[]}`; `AttributeGroupResponse = {title, attributes: AttributeResponse[]}`; `AttributeResponse = {id, unit: string|null, type: EnumResponse|null, title, value: string|null, selected_values: AttributeValueResponse[]|null, required: boolean|null}`; `AttributeValueResponse = {id, title, value, attribute_id, order, vendor_id}`.
- **Errors:** `404`, `422 {detail: ValidationError[]}`.
- **Example:** `GET /v1/categories/101/attributes?product_id=123456` → `{"data":[{"title":"مشخصات فنی","attributes":[{"id":5,"title":"نوع اتصال","type":{"name":"multi_select","value":2},"selected_values":[{"id":51,"title":"بلوتوث","value":"bluetooth","attribute_id":5}],"required":true}]}]}`

**Where else category/attribute data appears:** `GET /v1/products/{product_id}` embeds `category` (`CategoryResponse = {id, title, placeholder, parent (recursive), unit_type_id}`), `category_list` (`CategoryListResponse = {id, title, slug}`), `navigation` (`NavigationResponse = {slug, title, categoryIds[], parent}`), `attribute_groups` (same `AttributeGroupResponse`), and `attributes` (`NewAttributeResponse = {id, key, value}`).
**Gaps:** product listing *by category* exists only through `GET /v1/products?category_id=` / `GET /v2/products?category_id=` / `POST /v1/products/search` with `filters.slug` / `filters.groupId` (semantics of `slug` and `groupId` **UNCLEAR**). A dedicated "products in category" endpoint — **NOT FOUND**.

---

### 2.3 Step 3 — Product details, variants, stock, images

#### `GET /v1/products/{product_id}` — Read Product
- **Location:** `line 325` (shared with `PATCH /v1/products/{product_id}`) · tag `Product` · operationId `read_product_v4_products__product_id__get` · no description, no security declared.
- **Purpose:** full product detail (the primary "inspect" call).
- **Parameters:**

| Name | In | Type | Required | Default | Notes |
|---|---|---|---|---|---|
| `product_id` | path | integer | **yes** | — | |
| `prefer` | header | string \| null | no | `"return=minimal"` | Representation preference; allowed values **not documented** → **UNCLEAR**. Schema shows only one response shape (`ReadProductResponse`, 51 fields), which contains vendor PII-capable fields and variant stock. |

- **Response `200`:** `core_a74ad8_api__responses__v4__product_response__ReadProductResponse`:

| Group | Fields |
|---|---|
| Identity / text | `id`, `title`, `summary` (string\|null), `description` (string\|null), `sku` (string\|null), `barcode`, `created_at`, `updated_at`, `view_count` (int\|null), `revision`, `status_changes[]`, `kalabarg {enable, is_bulk}` |
| Pricing | `price` (integer\|null), `primary_price` (integer\|null), `discount` (**untyped object\|null → UNCLEAR fields**), `unit_quantity` (number\|null), `unit_type` (EnumResponse\|null), `is_wholesale` (bool\|null), `is_service_variation` (bool\|null) |
| Media | `photo` (PhotoResponse\|null), `photos[]`, `video` (VideoResponse\|null) |
| Status / purchasability | `status {name, value, description}`, `is_saleable` (bool), `is_showable` (bool), `is_available` (bool), `can_add_to_cart` (bool), `published` (in lists), `is_product_for_revision` (bool\|null), `allow_category_change` |
| Stock / variants | `inventory` (integer), `has_selectable_variation` (bool\|null), `variants[]` (`VariantResponse`: `{id, price, primary_price, stock*, order, properties[{property:{id,title,type}, value:{id,title,value,order}}], sku, discount}`), `variants_selected_index` (int\|null) |
| Social proof | `rating` (number\|null), `review_count` (int\|null) |
| Taxonomy / attributes | `category`, `category_list[]`, `navigation`, `attribute_groups[]`, `attributes[]` |
| Shipping-related | `shipping_area` (CityResponse[]\|null), `packaged_weight` (int\|null), `net_weight` (int), `net_weight_decimal` (number\|null), `preparation_day` (int\|null), `is_free_shipping` (bool), `shipping_data {illegal_for_iran, illegal_for_same_city}` (ShippingDataResponse\|null), `free_shipping {result: bool, meta_data: object\|null}` (FreeShippingResponse\|null), `location_deployment` (EnumResponse\|null) |
| Seller | `vendor` (`PublicVendorResponse` v4 — see §2.4) |
| Other | `packaging_dimensions {height, length, width}`, `is_wholesale` |

- **Errors:** `404` Not found; `422 {detail: ValidationError[]}`.
- **Pagination:** n/a (single resource).
- **Illustrative response (trimmed):**
  ```json
  {"id":123456,"title":"هدفون بی‌سیم ...","price":1250000,"primary_price":1400000,
   "inventory":7,"is_saleable":true,"is_showable":true,"is_available":true,"can_add_to_cart":true,
   "has_selectable_variation":true,
   "variants":[{"id":9001,"price":1250000,"primary_price":1400000,"stock":5,
                "properties":[{"property":{"id":1,"title":"رنگ","type":"select"},"value":{"id":11,"title":"مشکی","value":"black","order":1}}],
                "sku":"HP-BLK","discount":null}],
   "variants_selected_index":0,
   "rating":4.6,"review_count":18,
   "photo":{"id":1,"original":"https://.../orig.jpg","xs":"...","sm":"...","md":"...","lg":"..."},
   "is_free_shipping":false,"free_shipping":{"result":false,"meta_data":null},
   "shipping_data":{"illegal_for_iran":false,"illegal_for_same_city":false},
   "preparation_day":2,"packaged_weight":350,
   "vendor":{"id":55,"identifier":"my-shop","title":"...","score":87,"free_shipping_to_iran":2000000,"free_shipping_to_same_city":null,"shipping_version":1,"shipping_methods":[]},
   "category":{"id":101,"title":"هدفون","placeholder":null,"parent":null,"unit_type_id":null},
   "discount":null}
  ```

**Variants, stock, images — where they live**

| Need | Where | Notes |
|---|---|---|
| Product-level stock | `ReadProductResponse.inventory`; list items `inventory`; `VendorProductResponse.inventory` | integer; semantics (sum of variant stock?) **UNCLEAR** |
| Variant-level stock | `variants[].stock` (required integer) in `ReadProductResponse`, `PrivateProductListItemResponse`, `VendorProductResponse.variant[]` | Public list items (`PublicProductListItemResponse`) have **no** `variants` |
| Variant identity for ordering | `variants[].id` + `properties[].property/value` | No documented cart-add call that consumes variant id (see §2.7) |
| Images | `photo`, `photos[]` → `PhotoResponse {id, original, xs, sm, md, lg}`; `video` → `VideoResponse {id, url, original, thumbnail, hls, width, height, duration}`; vendor `logo`, `covers[]`, `gallery[]` | Upload via `POST /v1/files` (line 6139) |
| Dedicated stock/inventory endpoint | **NOT FOUND** | |
| Product price history (vendor-side) | `GET /v1/products/{product_id}/price-history` (line 1855), query `start_time`, `end_time` (date-time) → `{data: [{change_time, price, discounted_price}]}` | 404, 422 |
| Reminder (notify when back) | `POST` / `DELETE /v1/products/{product_id}/reminders` (line 1934) → `{result: bool}` | 404, 422 |

---

### 2.4 Step 4 — Seller, ratings, reviews

#### `GET /v1/vendors/{vendor_id}` — Read Vendor
- **Location:** `line 2077` (shared with `PATCH /v1/vendors/{vendor_id}`) · tag `Vendor` · operationId `read_vendor_v3_vendors__vendor_id__get` · no description, no security declared.
- **Parameters:** `vendor_id` (path, integer, **required**); `prefer` (header, string \| null, default `"return=minimal"`).
- **Response `200`:** `anyOf` `PublicVendorResponse` (v4) **or** a private vendor shape (same fields **plus** `mobile, address, sheba_number, sheba_owner, sheba_bank, sheba_verified, credit_card_number, postal_code, licenses[], preparation_day_request_documents[], email, secondary_tel, is_mentor, sign_up_journey_state, sign_up_journey_is_done, info_verification_status, referrer_user, activated_at, legal_data, geo_location`). When the private shape is returned is **UNCLEAR** (presumably owner/auth context; `prefer` may influence it).
- **Useful public fields (`PublicVendorResponse` v4):** `id`, `identifier`, `title`, `logo`, `covers[]`, `available_cities[]` (`CityResponse {name, value, province}`), `summary`, `status` (EnumResponse), `city` (CityResponse), `category_type[]`, `user` (`PublicUserResponse`), `is_active`, `notice`, `gallery[]`, `product_count`, `free_shipping_to_iran` (integer\|null), `free_shipping_to_same_city` (integer\|null), `about_your_life`, `about_your_place`, `worth_buy`, `telegram_id`, `telegram_channel`, `instagram`, `eitaa`, `last_activity`, `created_at`, `elapsed_time_from_creation`, `score` (integer\|null), `video`, `shipping_methods` (EnumResponse[]\|null), `product_sort_type`, `home_tab_settings[]`, `shipping_version` (integer\|null).
- **Errors:** `404`, `422 {detail: ValidationError[]}`.
- **Illustrative response (trimmed):** `{"id":55,"identifier":"my-shop","title":"فروشگاه من","score":87,"is_active":true,"city":{"name":"تهران","value":1,"province":null},"free_shipping_to_iran":2000000,"free_shipping_to_same_city":null,"product_count":42,"shipping_methods":[{"name":"own","value":1,"description":null}],"shipping_version":1}`

**Ratings and reviews**

| Need | Status |
|---|---|
| Product rating & review count (aggregates) | **Available** as fields: `ReadProductResponse.rating` (number\|null) & `review_count` (int\|null); list items `rating`, `review_count`, `sales_count`, `view_count`; reels product cards `ProductInRedis.rating`, `review_count` |
| Vendor rating (numeric stars) | **NOT FOUND**. The only score-like field is `PublicVendorResponse.score` (integer\|null); its scale/meaning is not documented → **UNCLEAR**. `search.filters.vendorScore` and `filters.minRating` exist. |
| List reviews / comments for a product or vendor | **NOT FOUND** (no reviews/comments endpoints). `Upload` `file_type` enum contains `review.photo`, which implies reviews exist on the platform but no review API is exposed here. |
| Create a review | **NOT FOUND** |
| Vendor stats (vendor-side) | `POST /v1/users/{user_id}/vendor-stats` (line 11548) — returns `string` (description: daily visit/sales stats of the vendor in last 30 days) |

**Seller-related write endpoints** (not needed by a buyer agent): see §2.12.

---

### 2.5 Step 5 — Shipping methods, cost, delivery, restrictions

**Bottom line:** the document exposes **no buyer-facing shipping-cost quote** (no endpoint that takes a destination + basket and returns the shipping price or the list of selectable shipping methods for an order). The shipping tag is a **vendor logistics configuration** API (profiles → zones → rates), and shipping facts for a product must be assembled from fields on the product/vendor plus three read endpoints below. Shipping cost is only visible **after** an order exists, on `ParcelOfOrderResponse.shipping_cost` (line 4654) and `ParcelSummaryResponse` (vendor side).

**Shipping facts available on other resources**

| Fact | Where | Field(s) |
|---|---|---|
| Free-shipping flag & evaluation | `GET /v1/products/{product_id}` (325) | `is_free_shipping` (bool), `free_shipping {result: bool, meta_data: object\|null}` |
| Shipping restriction (illegal items) | `GET /v1/products/{product_id}` (325), `VendorProductResponse` (1321) | `shipping_data {illegal_for_iran: bool, illegal_for_same_city: bool}` |
| Shipping area (cities the product ships to) | `ReadProductResponse` (325); `PrivateProductListItemResponse` | `shipping_area` (`CityResponse[]`) |
| Preparation time | product detail, list items | `preparation_day` (int\|null) |
| Vendor free-shipping thresholds | `PublicVendorResponse` (325, 2077) | `free_shipping_to_iran` (int\|null), `free_shipping_to_same_city` (int\|null) — **unit not documented → UNCLEAR** |
| Vendor shipping methods / version | `PublicVendorResponse` | `shipping_methods` (`EnumResponse[]`), `shipping_version` (int\|null) |
| Actual charged shipping cost | `GET /v1/customer-orders/{order_id}` (4654), `GET /v1/customer-orders/items/{item_id}` (4924), `GET /v1/vendor-parcels/{parcel_id}` (5244) | `parcels[].shipping_cost` (integer), `parcels[].shipping_method {current: {id,title}, default: {id,title}}`, `is_freight_collect` |
| Delivery estimate on an order | `GET /v1/customer-orders/{order_id}` | `parcels[].estimated_delivery {min_day_at, max_day_at, hint, delivery_hint}`, `estimate_send_at`, `estimate_send {send_at, send_hint}`, `estimate_confirm {confirm_at, confirm_hint}` |
| **Shipping cost quote for a destination / cart** | — | **NOT FOUND** |
| **List of shipping options to choose at checkout** | — | **NOT FOUND** |

#### `GET /v1/shipping/profile-products/{product_id}/shipping-info` — Get Product Shipping Info
- **Location:** `line 10270` · tag `Shipping` · operationId `get_product_shipping_info_v1_products__product_id__shipping_info_get` · no description, **no security declared**.
- **Purpose:** returns the shipping **zones** (titles only) and **free-shipping zones with threshold** defined for a product. It does **not** return costs, delivery times, or whether a given destination is covered by a zone (no destination parameter) → cost quote **NOT FOUND**.
- **Parameters:** `product_id` (path, integer, **required**).
- **Response `200`** (`PublicProductZonesResponse`): `{product_id: int, vendor_id: int, shipping_zones: [{id: int, title: string}], free_shipping_zones: [{id: int, title: string, threshold: integer}]}`.
- **Errors:** `422 {detail: ValidationError[]}` (no 404 declared).
- **Pagination:** none.
- **Illustrative response:** `{"product_id":123456,"vendor_id":55,"shipping_zones":[{"id":10,"title":"تهران و حومه"}],"free_shipping_zones":[{"id":10,"title":"تهران و حومه","threshold":2000000}]}`
- **Note:** `free_shipping_zones[].threshold` — unit **not documented** → **UNCLEAR** (likely basket amount; not stated).

#### `GET /v1/shipping/locations` — Read Locations
- **Location:** `line 10314` · tag `Shipping` · operationId `read_locations_v1_locations_get` · no description, no security declared.
- **Purpose:** nested list of locations (provinces/cities/regions) used by zones; the only destination taxonomy in the document. It is the same `NestedLocationResponse` shape used for vendor zones and `profile/{id}/zones/unrecovered-locations`.
- **Parameters:** none.
- **Response `200`:** `{data: NestedLocationResponse[]}`; `NestedLocationResponse = {id*: int, title*: string, parent_id*: integer, concat_parents*: string, children*: NestedLocationResponse[]|null}`.
- **Errors:** none declared.
- **Illustrative response (trimmed):** `{"data":[{"id":1,"title":"تهران","parent_id":0,"concat_parents":"تهران","children":[{"id":101,"title":"تهران","parent_id":1,"concat_parents":"تهران، تهران","children":[]}]}]}`

#### `GET /v1/shipping/own-rates/delivery-estimates` — Get Delivery Estimates
- **Location:** `line 9528` · tag `Shipping` · operationId `get_delivery_estimates_v1_own_rates_delivery_estimates_get` · Persian description (delivery-time templates used in manual/own rates).
- **Parameters:** `vendor_id` (query, integer\|null, optional — `null` means public templates, per description).
- **Response `200`:** `{data: DeliveryEstimatesResponse[]}`; `DeliveryEstimatesResponse = {id*: int, title*: string (e.g. "امروز", "فردا", "2 تا 3 روز کاری"), estimate_hint*: string, estimate_type*: string}`. The description also mentions `min_estimate`/`max_estimate` fields, which are **not** in the schema → **UNCLEAR**.
- **Errors:** `422 {detail: ValidationError[]}`.
- **Illustrative response:** `{"data":[{"id":1,"title":"2 تا 3 روز کاری","estimate_hint":"...","estimate_type":"working_days"}]}`

#### Vendor-side shipping configuration (not for the buyer agent; all declare no security; amounts in **Toman**)

| Method | Path | Line | Purpose / key inputs → response |
|---|---|---|---|
| GET, POST | `/v1/shipping/profiles` | 8419 | List vendor profiles (`page=1, per_page=10, vendor_id`) → offset envelope `{data: ProfileResponse[], total_count, total_page, result_count, page, per_page, immediate_hint_type}`; create `{title*, vendor_id?}` → 201 `ProfileResponse {id, vendor_id, title, status, is_default, created_at, product_count, immediate_hint_type}` |
| GET, PATCH, DELETE | `/v1/shipping/profiles/{profile_id}` | 8549 | Read / rename `{title?}` / delete (`{message}`) a profile |
| GET, POST | `/v1/shipping/profiles/{profile_id}/zones` | 8690 | List zones (`page=1, per_page=10`) → `{data: ZoneListResponse[], …}` where `ZoneListResponse {id, title, status, locations[{id,title}], created_at, hint, exclude_hint}`; create `{location_ids*: int[]}` → `ZoneResponse` |
| GET | `/v1/shipping/profiles/{profile_id}/zones/unrecovered-locations` | 8826 | Locations not covered by any zone of the profile → `{data: NestedLocationResponse[]}` |
| GET, POST | `/v1/shipping/profiles/{profile_id}/products` | 8871 | List profile products (`product.title[like]`, `never_free_zone_ids`, `conditional_zone_ids`, `sort` default `"id:desc"`, `per_page=10`, `status[eq]`, `inventory`, `preparation_days`, `cursor`) → cursor `{data: ProductsResponse[], total_count, next_cursor, previous_cursor}`; assign `{product_ids?: int[], all_products=false}` → `{assigned_count}` |
| GET, PATCH, DELETE | `/v1/shipping/zones/{zone_id}` | 9119 | Read / update `{location_ids?}` / delete a zone (`{message}`) |
| GET, POST | `/v1/shipping/zones/{zone_id}/carrier-rates` | 9260 | List carrier rates (`page=1, per_page=10`) → `{data: ZoneCarrierResponse[], …}`; create `{auto=false, vendor_carrier_id*, base_cost, additional_cost, is_freight_collect=false, shipping_deadline, shipping_deadline_unit}` → `200 {}` **undocumented**; description: `base_cost` "هزینه پایه (به تومان)", `additional_cost` "هزینه اضافی (به تومان)" |
| GET, POST | `/v1/shipping/zones/{zone_id}/own-rates` | 9394 | List own rates (`page=1, per_page=100`) → `{data: ZonesOwnRatesResponse[], total_count, total_page, page, result_count, per_page}` where `ZonesOwnRatesResponse {id, title, delivery_estimate{id,title,estimate_hint,estimate_type}, cost (Toman), is_freight_collect, shipping_deadline, shipping_deadline_unit, freight_estimated_cost (Toman, per description), min_basket_weight, max_basket_weight, weight_unit, min_basket_price (Toman), max_basket_price (Toman), status, icon, hint, created_at, updated_at}`; create `{delivery_estimate_id*, cost* (Toman), shipping_deadline, shipping_deadline_unit, is_freight_collect=false, freight_estimated_cost, min_basket_weight, max_basket_weight, weight_unit, min_basket_price, max_basket_price}` → `200 {}` **undocumented** |
| GET, PUT, DELETE | `/v1/shipping/own-rates/{own_rate_id}` | 9580 | Read own rate (`ZonesOwnRatesResponse`-like, `cost` Toman); update (same body + `status`); delete (`{message}`) — PUT returns `{}` undocumented |
| GET | `/v1/shipping/vendor-carriers` | 9719 | `status` enum `[1,2]` (1: فعال active, 2: غیرفعال inactive), `vendor_id`, header `prefer` default `"return=full"` → `{data: VendorCarrierResponse[]}` (`id, carrier_id, title, status, type, api_url, config, logo_url, created_at, updated_at`) |
| GET, PATCH, DELETE | `/v1/shipping/carrier-rates/{carrier_rate_id}` | 9811 | Read (`ZoneCarriersResponse {id, status, vendor_carrier, config, hint, …}`), update `{auto=false, base_cost, additional_cost, is_freight_collect=false, shipping_deadline, shipping_deadline_unit}`, delete |
| GET | `/v1/shipping/profile-products` | 9952 | `profile_id[eq]`, `profile_id[ne]`, `product.title[like]`, `sort` default `"id:desc"`, `per_page=10`, `vendor_id`, `status[eq]`, `inventory`, `preparation_days`, `cursor` → `{data: ProductsResponse[], next_cursor, previous_cursor}` |
| DELETE | `/v1/shipping/profile-products/{product_id}` | 10139 | Remove product from shipping profile → `{message}` |
| GET | `/v1/shipping/profile-products/{product_id}/free-shipping-rules` | 10183 | `{profile_id, product_id, default_rule, never_free_zone_ids}` |
| PATCH | `/v1/shipping/profile-products/free-shipping-rules` | 10228 | Batch update (max 300 products): `{product_ids*, default_rule?: "conditional"\|"never_free", never_free_zone_ids?, zone_operation="set" ("add"\|"remove"\|"set"), vendor_id?}` → `{updated_count, updated_product_ids, not_found_product_ids, default_rule, never_free_zone_ids}` |
| GET, PUT | `/v1/shipping/profile-strategy` | 10335 | `vendor_id` → `{id, vendor_id, profiles_combine_type, free_shipping_for_all_basket, created_at, updated_at}`; PUT `{profiles_combine_type?: 1\|2\|3, free_shipping_for_all_basket?, vendor_id?}` (description: 1 = cheapest, 2 = most expensive, 3 = prioritized; `free_shipping_for_all_basket` applies the free-shipping condition to the whole basket instead of per product) |

**Delivery-time semantics:** `shipping_deadline` + `shipping_deadline_unit` on rates; `estimate_type`/`estimate_hint` on delivery estimates. The **allowed values** of `shipping_deadline_unit` and `weight_unit` are not enumerated in the schema (typed `string|null` and `integer|null` respectively) → **UNCLEAR**. Descriptions/examples mention weights in grams ("۱۰۰ تا ۵۰۰۰ گرم") but the unit field value is not listed.

**Gaps (shipping):** buyer shipping quote by destination — **NOT FOUND**; selectable shipping methods for a cart — **NOT FOUND**; delivery-time quote for a cart — **NOT FOUND**; currency of `threshold`/`free_shipping_to_iran`/`free_shipping_to_same_city` — **UNCLEAR**.

---

### 2.6 Step 6 — User profile & addresses

#### `GET /v1/users/me` — Me
- **Location:** `line 9` · tag `User` · operationId `me_v3_users_me_get` · no description · **security `[{"HTTPBearer":[]}]`**.
- **Purpose:** the authenticated user's profile (identity, contact, bank metadata, verification status, linked vendor).
- **Parameters:** `with-out-vendor` (header, boolean, optional, default `false`) — presumably omits the `vendor` object when true (name only; behaviour undocumented → **UNCLEAR**).
- **Response `200`** (private user shape):

| Group | Fields |
|---|---|
| Identity | `id*`, `hash_id*`, `username*` (string\|null), `name*`, `avatar*` (`PhotoResponse`\|null), `marked_type*` (`EnumResponse`\|null), `gender*` (`EnumResponse`\|null), `bio`, `city*` (`CityResponse`\|null), `created_at*`, `last_activity`, `referral_journey_enum*`, `is_banned_in_social*`, `ban_user`, `pro_enabled` |
| Social | `user_follower_count`, `user_following_count` |
| Contact / identity (sensitive) | `email*`, `birthday*`, `national_code*`, `mobile*`, `foreign_citizen_code*`, `info_verification_status*` (`EnumResponse`\|null), `referrer_user_id` |
| Bank (sensitive) | `credit_card_number*`, `credit_card_owner*`, `user_sheba_number*`, `user_sheba_owner*`, `bank_information*`, `bank_information_owner*` |
| Vendor link | `vendor*` (`VendorOfUserResponse`\|null) |

- **Errors:** `404` Not found; `422 {detail: ValidationError[]}`.
- **Pagination:** n/a.
- **Illustrative response (trimmed; PII fields masked):**
  ```json
  {"id":1001,"hash_id":"<hash>","username":"user","name":"<name>","mobile":"09*********",
   "email":null,"national_code":null,"birthday":null,"city":{"name":"تهران","value":1,"province":null},
   "pro_enabled":false,"info_verification_status":null,"vendor":null,
   "credit_card_number":null,"user_sheba_number":null,"referrer_user_id":null}
  ```
- **Note:** `user_id` for the wallet and order endpoints is **not** explicitly documented as `GET /v1/users/me → id`; that the path parameter `{user_id}` accepts the `id` from `/users/me` is an inference (the parameter is simply `integer`) → **UNCLEAR** (no description maps them).

#### Addresses

| Need | Status |
|---|---|
| List / create / update / delete **user shipping addresses** | **NOT FOUND** — no endpoint under `/v1/users/…` or elsewhere manages buyer addresses. |
| Where the user's address appears | Only as **order snapshot** in `GET /v1/customer-orders` → `customer.recipient` (`RecipientOrderResponse {name*, mobile, postal_code, postal_address, latitude, longitude, house_number, house_unit}`) and `customer.city` (`{name, value, province}`) (line 4354/4654). |
| Vendor addresses (seller-side, not buyer) | `GET /v1/vendors/me/addresses` (line 5632), query `limit=10`, `offset=0` → `{result: VendorAddressSummaryResponse[], result_count, total_count}`; errors 422. No security declared. |
| Address selection at checkout | **NOT FOUND** (no checkout endpoint at all). |

#### Other user endpoints (OTP / identity verification)

| Method | Path | Line | Body | Response | Notes |
|---|---|---|---|---|---|
| POST | `/v1/users/{user_id}/mobile-verification-requests` | 60 | none | `{result: bool}` | Sends OTP to the current mobile (per summary). 404, 422. No security declared. |
| POST | `/v1/users/{user_id}/mobile-verification-confirmations` | 105 | `{verification_code*: integer}` | `{result: bool}` | Confirms OTP. 404, 422. |
| POST | `/v1/users/{user_id}/mobile-change-requests` | 160 | `{mobile*: string}` | `{result: bool}` | Requests change to a new mobile number. 404, 422. |
| POST | `/v1/users/{user_id}/mobile-change-confirmations` | 215 | `{mobile*: string, verification_code*: integer}` | `{result: bool}` | 404, 422. |
| PATCH | `/v1/users/{user_id}/verification-requests` | 270 | `{national_code*: string, birthday?: string}` | full private user object (same fields as `/users/me`) | Identity verification (national code + birthday). 404, 422. |

**OTP flags for the agent:** these endpoints are for *verifying an already-identified user's mobile / identity* — they are **not** a login or token-issuance flow (**no endpoint that takes a mobile and returns a token: NOT FOUND**). A Persian shopping agent would still need a **manual step** (user reads SMS OTP and provides `verification_code`) if it ever calls them, and the `user_id` must be known beforehand.

---

### 2.7 Step 7 — Cart / basket

**What exists:** only **two read endpoints** in the legacy `Order` tag, both with **completely undocumented 200 responses (`{}`)** and no security declared:

| Method | Path | Line | Summary / operationId | Parameters | Responses |
|---|---|---|---|---|---|
| GET | `/v1/baskets` | 3983 | Get Active Basket · `get_active_basket_v2_basket_get` | `refresh` (query, bool, default `false`); `source_page` (query, enum `["basket","address","checkout"]`) | `200 {}` **undocumented**; `422 {message: string, errors: [{location, message, type}]}` |
| GET | `/v1/baskets/products/{product_id}/status` | 4038 | Get Product Variation Status · `get_product_variation_status_v2_basket_product__product_id__status_get` | `product_id` (path, int, **required**) | `200 {}` **undocumented**; `422` same shape |

- **Purpose (inferred from names only):** `GET /v1/baskets` returns the caller's active basket; the `source_page` enum (`basket`/`address`/`checkout`) suggests the basket payload carries pricing/shipping/checkout state for that page; `refresh` presumably recomputes it. `…/products/{product_id}/status` returns whether a product (or its variations) is currently in the basket / purchasable. **No description exists → all semantics UNCLEAR.**
- **Auth:** none declared, yet a basket is per-user → token requirement **UNCLEAR**.
- **Pagination:** none declared.
- **Illustrative request:** `GET /v1/baskets?source_page=checkout&refresh=true`
- **Illustrative response:** `{}` (schema is empty — actual fields unknown).
- **What is NOT FOUND (verified by searching all 122 paths for basket/cart/add/remove/update keywords):**
  - Add item / add variation to basket — **NOT FOUND**
  - Update quantity — **NOT FOUND**
  - Remove item / clear basket — **NOT FOUND**
  - Apply / remove coupon on basket — **NOT FOUND**
  - Choose address or shipping method on basket — **NOT FOUND**
  - Convert basket to order / checkout — **NOT FOUND** (see §2.8)

**Consequence:** an agent cannot build a cart through the documented API. `POST /v1/invoices/{invoice_id}/payments` implies an invoice (and therefore an order) already exists and is payable, but nothing in the document creates it.

---

### 2.8 Step 8 — Order & invoice creation

**Order creation (checkout): NOT FOUND.** No endpoint creates an order or invoice from a basket. The only `Order`-tag endpoints are the two basket reads (§2.7), two invoice reads, the payment-creation call, and the payment callback. All have **no security declared** and **200 schema `{}`**.

| Method | Path | Line | Summary / operationId | Parameters / body | Responses |
|---|---|---|---|---|---|
| GET | `/v1/invoices/payable` | 4128 | Get Payable Invoices · `get_payable_invoices_v2_invoice_payable_get` | `page` (query, int, **required**), `per_page` (query, int, **required**) | `200 {}` **undocumented**; `422 {message, errors[{location, message, type}]}` |
| GET | `/v1/invoices/unpaid` | 4177 | Get Payable Invoices · `get_payable_invoices_v2_invoice_unpaid_get` | `invoice_id` (query, int, optional); `status` (query, enum `["saleable","payable","unpaid"]`); `page` (query, int, default `1`); `per_page` (query, int, default `20`); `sort` (query, enum `ASC`\|`DESC`, default `"DESC"`) | `200 {}` **undocumented**; `422` same shape |
| POST | `/v1/invoices/{invoice_id}/payments` | 4078 | Create Payment · `create_payment_v2_invoice__invoice_id__payment_post` | `invoice_id` (path, int, **required**); body (see below) | `200 {}` **undocumented**; `422 {message, errors[{location, message, type}]}` |

#### `POST /v1/invoices/{invoice_id}/payments` — Create Payment
- **Location:** `line 4078` · tag `Order` · no description, no security declared. **This is the only documented payment-initiation call for shopping invoices.**
- **Request body** (`application/json`, required) — `order_70a17f_api__request_models__create_payment_request_model__CreatePaymentRequestModel`:

| Field | Type | Required | Default | Notes |
|---|---|---|---|---|
| `pay_drivers` | object (map: string → `PaymentDriver {amount*: integer (≥0), option_code?: string (2–50 chars)}`) | **yes** | — | Payment "drivers" and the amount to charge through each. **Allowed driver keys/names and the meaning of `option_code` are NOT documented** → **UNCLEAR**. Whether the wallet is one of the drivers is **UNCLEAR**. |
| `callback` | string | **yes** | — | Callback URL (presumably where the gateway returns the user; no format constraint declared). |
| `option_code` | string (2–50 chars) | no | — | Top-level option code (e.g. installment/BNPL option?). Meaning **UNCLEAR**. |
| `national_id` | string | no | — | Buyer national ID (probably for BNPL/installment/credit drivers). |
| `pay_for_pro_subscription` | boolean | no | `false` | Pay for a Pro subscription. |

- **Response `200`:** `{}` — **undocumented**. Whether it returns a gateway redirect URL, a payment id, a status, or nothing cannot be determined from the document → **UNCLEAR**.
- **Pagination:** n/a. **Errors:** `422` only (no 401/403/404 declared).
- **Illustrative request (keys are a guess because no driver names are documented):**
  ```http
  POST /v1/invoices/987654/payments HTTP/1.1
  Host: openapi.basalam.com
  Content-Type: application/json

  {"pay_drivers":{"<driver-name-UNDOCUMENTED>":{"amount":1250000,"option_code":"<UNDOCUMENTED>"}},
   "callback":"https://agent.example.com/pay/return"}
  ```
- **Illustrative response:** `{}` (undocumented).
- **Payment callback endpoints** (same operationId `payment_callback_v2_payment__pay_id__callback_get`, lines 4258, no security, no description):

| Method | Path | Params | Response |
|---|---|---|---|
| GET | `/v1/payments/{payment_id}/callbacks` | `payment_id` (path, int, **required**), `callback` (query, string, **required**) | `200 {}` undocumented; `422 {message, errors}` |
| POST | `/v1/payments/{payment_id}/callbacks` | same | same |

  The `callback` query parameter on these endpoints (likely the gateway return payload/URL, passed through by the payment gateway) has **no description** → **UNCLEAR** whether the agent must call these itself or the gateway does. The duplicate GET/POST registration with one `operationId` is unusual (likely both methods accepted for the same handler).

#### Order / invoice read endpoints (v3, `OrderProcessing` tag)

These are the **only endpoints with fully documented order responses**. All declare **no security** but their Persian descriptions require the `customer.order.read` scope (or admin) — the 401/403/422 error shapes are documented, so a token is in practice expected → how to send it is **UNCLEAR** (presumably the same bearer as `/users/me`).

##### `GET /v1/customer-orders` — customer order list
- **Location:** `line 4354` · operationId `customer_list_orders_v3_customer_orders_get` · description: returns the customer's orders sorted by **payment date**; requires `customer.order.read`; admin sees all.
- **Parameters:**

| Name | In | Type | Required | Default | Notes |
|---|---|---|---|---|---|
| `ids` | query | string | no | — | Filter by order ids (string; format undocumented, likely comma-separated) → **UNCLEAR** |
| `customer_ids` | query | string | no | — | Admin only |
| `vendor_ids`, `product_ids`, `coupon_code` | query | string | no | — | Filters |
| `items.title[like]` | query | string | no | — | Item title search |
| `parcels.statuses` | query | string | no | — | Parcel status codes (see table below) |
| `customer_name[like]` | query | string | no | — | |
| `paid_at[gte]`, `paid_at[lte]` | query | date-time | no | — | |
| `parcels.estimate_send_at[gte]`, `parcels.estimate_send_at[lte]` | query | date-time | no | — | |
| `sort` | query | string | no | `"paid_at:desc"` | |
| `per_page` | query | integer | no | `10` | |
| `cursor` | query | string | no | — | Cursor from `next_cursor` |

- **Response `200`:** `{data: OrderSummaryResponse[], next_cursor: string|null, previous_cursor: string|null}`; `OrderSummaryResponse = {id*, hash_id*, amount_drivers*: {gateway*, credit*, salampay*, other*, total*, other_drivers_detail*: object}, amount*, has_credit*, bnpl_amount*, installment_amount*, coupon_discount*, credit_amount*, paid_at*, coupon_code*, created_at*, customer*: {recipient: RecipientOrderResponse, city: CityResponse|null, user: UserSummaryResponse2}, parcels*: ParcelOfOrderSummaryResponse[], have_pro_discount*}`.
- **Errors:** `401 {http_status: 401, message: "Unauthorized", errors: AuthenticationErrors[]}`, `403 {http_status: 403, message: "Forbidden access.", errors: AuthorizationErrors[]}`, `422 {http_status: 422, message: "Unprocessable entity.", errors: ValidationErrors[]}`.
- **Pagination:** cursor (`next_cursor` / `previous_cursor`), `per_page` default 10.
- **Illustrative response (trimmed):**
  ```json
  {"data":[{"id":987654,"hash_id":"<hash>","amount":1290000,"paid_at":"2026-12-01T10:00:00",
            "coupon_discount":0,"credit_amount":0,"bnpl_amount":0,"installment_amount":0,
            "amount_drivers":{"gateway":1290000,"credit":0,"salampay":0,"other":0,"total":1290000,"other_drivers_detail":{}},
            "customer":{"recipient":{"name":"<name>","city":null},"city":{"name":"تهران","value":1},"user":{"id":1001,"hash_id":"<hash>","name":"<name>"}},
            "parcels":[{"id":555,"total_items_price":1250000,"created_at":"2026-12-01T09:58:00","updated_at":"2026-12-01T09:58:00","estimate_send_at":"2026-12-03T00:00:00","status":{"id":3739,"title":"جدید"},"shipping_method":{"current":{"id":3198,"title":"EXPRESS"},"default":{"id":3198,"title":"EXPRESS"}},"vendor":{"id":55,"identifier":"my-shop","title":"...","city":{"name":"تهران","value":1},"owner":{"id":1,"hash_id":"<hash>","name":"..."}},"items":[]}]}],
   "next_cursor":null,"previous_cursor":null}
  ```
  (Note: `ParcelOfOrderSummaryResponse` has **no** `shipping_cost` or `is_delivered`; those appear only on the detail endpoint's `ParcelOfOrderResponse`.)

**Parcel status values** (from `parcels.statuses` / `statuses` descriptions):

| Value | Name | Persian |
|---|---|---|
| 3739 | NEW_ORDER | جدید |
| 3237 | PREPARATION_IN_PROGRESS | در حال آماده سازی |
| 3238 | POSTED | ارسال شده |
| 5017 | WRONG_TRACKING_CODE | اطلاعات ارسال نادرست |
| 3572 | PRODUCT_IS_NOT_DELIVERED | نرسیده |
| 3740 | PROBLEM_IS_REPORTED | ثبت مشکل شده |
| 4633 | CUSTOMER_CANCEL_REQUEST_FROM_CUSTOMER | درخواست لغو مشتری |
| 5075 | OVERDUE_AGREEMENT_REQUEST_FROM_VENDOR | درخواست توافق تاخیر |
| 3195 | SATISFIED | رضایت |
| 3233 | DEFINITIVE_DISSATISFACTION | عودت وجه کامل |
| 3067 | CANCEL | لغو |
| 6440 | VENDOR_CANCEL_REQUEST | درخواست لغو غرفه دار |

##### `GET /v1/customer-orders/{order_id}` — full order details
- **Location:** `line 4654` · operationId `customer_order_details_v3_customer_orders__order_id__get` · description: full order details (used coupon, items list, …); requires `customer.order.read`.
- **Parameters:** `order_id` (path, integer, **required**).
- **Response `200`** (`OrderResponse`):

| Group | Fields |
|---|---|
| Identity / money | `id*`, `hash_id*`, `amount*`, `amount_drivers* {gateway, credit, salampay, other, total, other_drivers_detail}`, `has_credit*`, `bnpl_amount*`, `installment_amount*`, `coupon_discount*`, `credit_amount*`, `paid_at*`, `created_at*`, `service_fee` (int\|null), `pro_subscription_id`, `pro_subscription_amount` |
| Coupons | `coupon` (`CouponResponse {id, code, results[{id, title, type, value[]}]}`\|null), `coupons` (`InvoiceCouponResponse[]`\|null — `id, vendor_id, code, coupon_type, results, title, title_condition, description, icon, is_collaborative, applied_amount, applied_vendor_product_discount, applied_vendor_delivery_discount, applied_basalam_product_discount, applied_basalam_delivery_discount, …commitments`) |
| Customer | `customer* {recipient: RecipientOrderResponse {name*, mobile, postal_code, postal_address, latitude, longitude, house_number, house_unit}, city: {name, value, province}\|null, user: {id, hash_id, name, avatar}}` |
| Parcels | `parcels*: ParcelOfOrderResponse[]` — `id, total_items_price, estimate_send_at, created_at, updated_at, confirmed_at, estimate_confirm {confirm_at, confirm_hint}, send_at, estimate_send {send_at, send_hint}, estimated_delivery {min_day_at, max_day_at, hint, delivery_hint}, is_confirmed, is_send_date, is_delivered, has_delay, delay_days, shipping_cost, shipping_method {current{id,title}, default{id,title}}, is_freight_collect, status (EnumerationResponse {id,title}\|null), submitted_problems, order_note, vendor {id, identifier, title, city, owner, logo, pro_enabled}, items: ItemOfParcelResponse[] {id, title, quantity, net_weight, weight, price, last_item_status {id, status{id,title}, operator{id,title}, description, created_at, details}, max_refund_amount (number), product {id, name, category_id, photos}, variation {id, properties}|null}, post_receipt {id, tracking_code, final_post_cost, created_at, updated_at, tracking_link, phone_number, attachment, editable, edited}` |

- **Errors:** `401`, `403`, `422` (same envelope shapes as above).
- **Pagination:** n/a.
- **Illustrative response (trimmed):**
  ```json
  {"id":987654,"hash_id":"<hash>","amount":1290000,"paid_at":"2026-12-01T10:00:00","created_at":"2026-12-01T09:58:00",
   "coupon":null,"coupons":[],"coupon_discount":0,"credit_amount":0,"service_fee":0,
   "amount_drivers":{"gateway":1290000,"credit":0,"salampay":0,"other":0,"total":1290000,"other_drivers_detail":{}},
   "customer":{"recipient":{"name":"<name>","mobile":"09*********","postal_code":"**********","postal_address":"<address>"},
               "city":{"name":"تهران","value":1},"user":{"id":1001,"hash_id":"<hash>","name":"<name>"}},
   "parcels":[{"id":555,"total_items_price":1250000,"shipping_cost":40000,"is_confirmed":true,"is_delivered":false,
               "status":{"id":3237,"title":"در حال آماده سازی"},
               "shipping_method":{"current":{"id":3198,"title":"EXPRESS"},"default":{"id":3198,"title":"EXPRESS"}},
               "estimated_delivery":{"min_day_at":"...","max_day_at":"...","hint":"...","delivery_hint":"..."},
               "items":[{"id":777,"title":"هدفون ...","quantity":1,"price":1250000,"max_refund_amount":1250000,
                         "product":{"id":123456,"name":"هدفون ...","category_id":101,"photos":[]},
                         "variation":{"id":9001,"properties":[]}}],
               "vendor":{"id":55,"identifier":"my-shop","title":"...","city":{"name":"تهران","value":1},"owner":{"id":1,"hash_id":"<hash>","name":"..."}}}]}
  ```

##### `GET /v1/customer-orders/items` — customer order items list
- **Location:** `line 4717` · operationId `customer_list_items_v3_customer_items_get` · requires `customer.order.read`; sorted by creation date.
- **Parameters:** `ids`, `order_ids`, `customer_ids` (admin), `product_ids`, `vendor_ids` (string), `created_at[gte]`, `created_at[lte]`, `sort` (default `"created_at:desc"`), `per_page` (default `10`), `cursor`.
- **Response `200`:** `{data: ItemSummaryResponse[], next_cursor, previous_cursor}`; `ItemSummaryResponse = {id*, title*, quantity*, weight*, price*, last_item_status: ItemStatusResponse|null, parcel: ParcelOfItemSummaryResponse, order: OrderOfItemSummeryRepose, product: {id, name, category_id, photos}, variation: {id, properties}|null}`.
- **Errors:** `401`, `403`, `422`.

##### `GET /v1/customer-orders/items/{item_id}` — item details
- **Location:** `line 4924` · operationId `customer_item_details_v3_customer_items__item_id__get` · requires `customer.order.read`.
- **Parameters:** `item_id` (path, integer, **required**).
- **Response `200`:** `{id, title, quantity, weight, price, last_item_status, max_refund_amount (number), product {id, name, category_id, photos}, parcel {id, estimate_send_at, created_at, updated_at, confirmed_at, send_at, delivered_at, is_confirmed, is_send_date, is_delivered, shipping_cost, shipping_method, status, vendor, post_receipt}, order {id, hash_id, paid_at, created_at, customer}, variation {id, properties}|null}`.
- **Errors:** `401`, `403`, `422`.

##### `GET /v1/customer-orders/{order_id}/parcel-hints` — parcel hints
- **Location:** `line 5433` · operationId `customer_order_hint_v3_customer_orders__order_id__parcel_hints_get` · description: complementary info about the current order status for the customer; requires `customer.order.read`.
- **Parameters:** `order_id` (path, integer, **required**).
- **Response `200`:** `{id*: integer, parcels*: ParcelHintResponse[]}` where `ParcelHintResponse = {id*: integer, hint: OrderDetailHint|null}` (the `OrderDetailHint` schema is an open object → fields **UNCLEAR**).
- **Errors:** `401`, `403`, `422`.
- **Agent value:** this is the closest thing to a human-readable status explanation ("what is happening / what to do next") — good for a Persian agent's status replies. Exact `hint` fields **UNCLEAR**.

---

### 2.9 Step 9 — Wallet: balance, history, payment

All 7 Wallet operations declare `security: [{"HTTPBearer": []}]` — the only group besides `/users/me` that consistently declares bearer auth. None has a description. **The document never states that wallet can pay a shopping invoice**; the closest operations are the generic "Spend Credit" (`POST …/expenses`) with rollback. Whether `POST /v1/invoices/{invoice_id}/payments` with a wallet `pay_driver` debits the wallet, or whether the agent is expected to call `expenses` itself, is **UNCLEAR** (and calling `expenses` directly to "pay" an order is **not documented as supported** — see risks in §6).

#### `POST /v1/users/{user_id}/balance` — V2 Balance
- **Location:** `line 5702` · operationId `v2_balance_v2_user__user_id__balance_post` · security `HTTPBearer`.
- **Purpose:** returns wallet balances for the requested balance filters. It is a **POST** because the filter list is in the body.
- **Parameters:** `user_id` (path, integer, **required**).
- **Request body** (`application/json`, required): `{filters*: array<BalanceFilter>}` where each `BalanceFilter = {cash?: boolean|null, settleable?: boolean|null, vendor: boolean = true, customer: boolean = true, gold: boolean = true, salam_tamin: boolean = true}`.
- **Response `200`:** **`array<integer>`** — "parallel array to `filters`" (one integer balance per filter, in order). **Currency unit and ordering are not documented** → **UNCLEAR** (see §4.1).
- **Errors:** `422 {detail: ValidationError[]}` (no 401/403/404 declared).
- **Pagination:** n/a.
- **Illustrative request:** `{"filters":[{"cash":true,"settleable":true,"vendor":false,"customer":true,"gold":false,"salam_tamin":false}]}`
- **Illustrative response:** `[150000]` (one integer; unit undocumented).

#### `GET /v1/users/{user_id}/transactions` — V2 History
- **Location:** `line 5763` · operationId `v2_history_v2_user__user_id__history_get` · security `HTTPBearer`.
- **Purpose:** wallet transaction history (credits and spends, with reasons and references to the related order/payment).
- **Parameters:** `user_id` (path, integer, **required**); `page` (query, integer, default `1`); `per_page` (query, integer, default `50`).
- **Response `200`** (`HistoryPaginationResponse`): `{data*: HistoryItemResponse[], total*, per_page*, current_page*, last_page*, from*, to*}`; `HistoryItemResponse = {time*: date-time, amount*: integer, subtotal*: integer, description*: string|null, main_reference_id*: integer, reason*: ReasonResponse {id, description}|null, references*: ReferenceResponse[] {reference_type_id, reference_id, title, slug}, related_credit*: NewHistoryCreditResponse|null, related_spend*: HistorySpendResponse|null}`.
- **Errors:** `422 {detail: ValidationError[]}`.
- **Pagination:** page-based (`page`, `per_page` default 50; `current_page`, `last_page`, `total`, `from`, `to`).
- **Illustrative response (trimmed):** `{"data":[{"time":"2026-12-01T10:00:05","amount":-1290000,"subtotal":1500000,"description":"...","main_reference_id":987654,"reason":{"id":3,"description":"..."},"references":[{"reference_type_id":1,"reference_id":987654,"title":"...","slug":"order"}]}],"total":1,"per_page":50,"current_page":1,"last_page":1,"from":1,"to":1}`

#### `POST /v1/users/{user_id}/expenses` — Spend Credit
- **Location:** `line 5833` · operationId `spend_credit_v2_user__user_id__spend_post` · security `HTTPBearer`.
- **Purpose (per operationId/summary):** low-level wallet debit ("Spend Credit") against a caller-supplied `reference_id`. **Not documented as an invoice-payment mechanism** → **UNCLEAR** whether a shopping agent may/should use it.
- **Parameters:** `user_id` (path, integer, **required**).
- **Request body** (required): `{reason_id?: integer|null, reference_id*: integer (>0), amount*: integer (>0), description*: string, types?: integer[]|null, settleable?: boolean|null, references?: map<integer>|null, first_spent_from_cash: boolean = false}`.
- **Response `200`** (`SpendResponse`): `{id, created_at, updated_at, deleted_at, amount*, description, user_id*, client_id, reference_id*, reason: ReasonResponse|null, rollback_reason: ReasonResponse|null, items*: SpendItemResponse[] {id, amount, references[], credit}, references*: ReferenceResponse[]}`.
- **Errors:** `422 {detail: ValidationError[]}`.
- **Illustrative request (shape only — do not call for invoice payment without confirmation):** `{"reference_id":987654,"amount":1290000,"description":"پرداخت سفارش","first_spent_from_cash":false}`
- **Illustrative response (trimmed):** `{"id":1,"amount":1290000,"user_id":1001,"reference_id":987654,"items":[],"references":[]}`

#### `GET /v1/users/{user_id}/expenses/{expense_id}` — Show Spend
- **Location:** `line 5890` · operationId `show_spend_v2_user__user_id__spend__spend_id__get` · security `HTTPBearer`.
- **Parameters:** `expense_id` (path, int, **required**), `user_id` (path, int, **required**).
- **Response `200`:** `SpendResponse` (as above). **Errors:** `422`.

#### `DELETE /v1/users/{user_id}/expenses/{expense_id}` — Rollback Spend
- **Location:** `line 5890` · operationId `rollback_spend_v2_user__user_id__spend__spend_id__delete` · security `HTTPBearer`.
- **Parameters:** `expense_id`, `user_id` (path, required); body `{rollback_reason_id*: integer}` (required).
- **Response `200`:** `SpendResponse` with `rollback_reason` populated. **Errors:** `422`.

#### `GET` / `DELETE /v1/users/{user_id}/expenses/by-ref/{reason_id}/{reference_id}` — Show / Rollback Spend By Ref Reason
- **Location:** `line 6010` · operationIds `show_spend_by_ref_reason_v2_user__user_id__spend_by_ref__reason_id___reference_id__get` / `rollback_spend_by_ref_reason_v2_user__user_id__spend_by_ref__reason_id___reference_id__delete` · security `HTTPBearer`.
- **Parameters:** `user_id`, `reason_id`, `reference_id` (path, integer, **required**); DELETE body `{rollback_reason_id*: integer}`.
- **Response `200`:** `SpendResponse`. **Errors:** `422`.
- **Agent relevance:** the `by-ref/{reason_id}/{reference_id}` lookup is a way to check whether a spend already exists for a given business reference (potential duplicate-spend guard) — semantics not documented → **UNCLEAR**.

**Wallet gaps:** paying an invoice with wallet balance — **not documented** (no wallet driver name, no "pay invoice from wallet" endpoint); wallet currency unit — **NOT FOUND**; wallet top-up — **NOT FOUND** (wallet is credited by the platform: sales, refunds, etc.); balance per filter ordering — **UNCLEAR**.

---

### 2.10 Step 10 — Order status & cancellation

**Order status sources (documented):**

| Source | Endpoint | Line | What it gives |
|---|---|---|---|
| Customer order list | `GET /v1/customer-orders` | 4354 | `OrderSummaryResponse` incl. `parcels[].status`, `is_delivered`, `paid_at`, amounts |
| Customer order detail | `GET /v1/customer-orders/{order_id}` | 4654 | Full `OrderResponse` incl. per-parcel `status`, `estimated_delivery`, `post_receipt.tracking_code/tracking_link`, item statuses, `has_delay`, `delay_days` |
| Item status detail | `GET /v1/customer-orders/items/{item_id}` | 4924 | `last_item_status {status, operator, description, created_at, details}` (per-item history entry) |
| Parcel hints | `GET /v1/customer-orders/{order_id}/parcel-hints` | 5433 | Human-oriented hints per parcel |
| Order stats | `GET /v1/orders/stats` | 5307 | Counts only: `resource_count` enum of 15 metrics (`number-of-orders-per-customer`, `number-of-purchases-per-customer`, `total-of-purchase-amount-per-customer`, vendor/admin metrics…) → `{result: integer}`; `vendor_id`, `product_id`, `customer_id`, `coupon_code` filters; 401/403/422 |
| Vendor-side | `GET /v1/vendor-parcels`, `GET /v1/vendor-parcels/{parcel_id}` | 4987, 5244 | `ParcelSummaryResponse` / full parcel (seller view of the same data) |
| Push (webhooks) | `GET /v1/webhooks/events` etc. | 3611 | Event catalog; **event names for order status are not enumerated in the document** → **UNCLEAR** |

**Cancellation / returns / refunds (buyer-side): NOT FOUND.**
- No endpoint to cancel an order or a parcel — **NOT FOUND**.
- No endpoint to request a return/refund — **NOT FOUND**. Refund-related data is only *visible*: `ItemOfParcelResponse.max_refund_amount` (number), `coupon` result commitments, parcel statuses `CUSTOMER_CANCEL_REQUEST_FROM_CUSTOMER` (4633), `CANCEL` (3067), `VENDOR_CANCEL_REQUEST` (6440), `DEFINITIVE_DISSATISFACTION` ("عودت وجه کامل", 3233) — i.e. cancellations exist as **states**, but no API to initiate them is documented.
- No endpoint to change address / shipping method / items after order creation — **NOT FOUND**.

**Vendor-side status transitions (exist, but seller-only; no security declared):**

| Method | Path | Line | Body | Response |
|---|---|---|---|---|
| POST | `/v1/vendor-parcels/{parcel_id}/set-preparation` | 5569 | none | `{result: bool\|string\|object}`; 401/403/422 |
| POST | `/v1/vendor-parcels/{parcel_id}/set-posted` | 5496 | `{tracking_code?: string|null, shipping_method*: integer enum}` | `{result}`; 401/403/422 |

`shipping_method` allowed integer values (from the description): `SPECIAL=3197, EXPRESS=3198, COURIER=3259, TRANSIT=5137, TIPAX=4040, MAHEX=6102, CHAPAR=6101, AMADAST=6110, DECA=6111, CHEETA=6112, BOXIT=6113, SALAM_RESAN=6114, DIGIEXPRESS=7058, TOPIN=7059, PARSI=7060, PINEX=7061, SALAM_GATE=7062, IREX=7075, POSTEX=7076`.

---

### 2.11 Step 11 — Extras: recommendations, similar, autocomplete, image search, reels

| Capability | Status in the document |
|---|---|
| Product recommendations ("for you", related products) | **NOT FOUND** |
| Similar products | **NOT FOUND** |
| Autocomplete / search suggestions | **NOT FOUND** |
| Image / visual search | **NOT FOUND** |
| Search result facets / filters metadata | **NOT FOUND** |
| Reels / short-video discovery with embedded product cards | Exists (`Story` tag) — see below; each reel embeds `products[]` (`story_bec670_ProductInRedis`) |
| Reels keyword search | `GET /v1/reels/search` (line 8178) — query `query*` required; returns reels (`ReelResponse`) with product cards |
| Reels discovery | `GET /v1/reels/discovery` (line 8057; 200 `{}` undocumented) and `GET /v1/stories/discovery` (7385) |
| Product reminder (back-in-stock style) | `POST` / `DELETE /v1/products/{product_id}/reminders` (line 1934) → `{result: bool}`; no security declared; not a recommendation |
| Product price history | `GET /v1/products/{product_id}/price-history` (line 1855) — query `start_time`, `end_time` (date-time) → `{data: [{change_time, price, discounted_price}]}`; vendor-ish utility but readable |
| Category tree / attributes | §2.2 |
| Chat with vendor | `Chat` tag: `GET/POST /v1/chats`, `GET/POST /v1/chats/{chat_id}/messages`, etc. (lines 6202–6796) — possible "ask the seller" feature |
| Vendor stats | `POST /v1/users/{user_id}/vendor-stats` (line 11548) — daily visits/sales of a vendor in last 30 days → `string`; body `Cursor {cursor?, size=12, params?}`; header `authorization` optional |

#### `GET /v1/reels/search` — Reels search (product-bearing content)
- **Location:** `line 8178` · tag `Story` · summary "Search" · operationId `search_api_v3_0_reels_search_get` · no security declared · header params `authorization`, `auth` (both optional, string\|null).
- **Parameters:** `query` (query, string, **required**); `limit` (query, integer, default `20`); `offset` (query, integer, default `0`).
- **Response `200`:** `{good_score*: boolean, reels*: ReelResponse[]}`; each reel embeds `products[]` (`ProductInRedis {id, title, price, user_id, primary_price, photo, video, rating, review_count, inventory, url}`) plus `video`, `user`, `seller_users`, `hashtags`, `like_count`, `seen_count`, `title`, `description`, `summary`, `search_score`, etc. **Errors:** `422 {detail: ValidationError[]}`.
- **Illustrative request:** `GET /v1/reels/search?query=هدفون&limit=20&offset=0`
- **Illustrative response (trimmed):** `{"good_score":true,"reels":[{"id":1,"title":"...","products":[{"id":123456,"title":"هدفون ...","price":1250000,"primary_price":1400000,"rating":4.6,"review_count":18,"inventory":7,"photo":{...}}],"video":{...},"like_count":3}]}`
- **Use for the agent:** optional "show me products from reels about X" feature. Not a replacement for product search; `good_score` semantics undocumented → **UNCLEAR**.

**Reel/product card fields (`ProductInRedis`):** `id, title, price, primary_price, photo, video, rating, review_count, inventory, url, user_id` (currency unit not documented → **UNCLEAR**, same as all product prices).

---

### 2.12 Vendor / seller-side endpoints (not for buyers)

Documented for completeness (all declare no security; all are for authenticated vendors/admins):

| Tag | Endpoints (method path — line) |
|---|---|
| Vendor | `POST /v1/users/{user_id}/vendors` (2022) create vendor; `GET`/`PATCH /v1/vendors/{vendor_id}` (2077); `PATCH /v1/vendors/{vendor_id}/status` (2200); `POST /v1/vendors/{vendor_id}/mobile-change-requests` (2255); `POST /v1/vendors/{vendor_id}/mobile-change-confirmations` (2310) |
| Discount | `POST`/`DELETE /v1/vendors/{vendor_id}/discounts` (2365) — create vendor discount `{product_filter*: {variation_ids, product_ids, status[], stock: Range, price: Range, exclude[], category_id[], title}, discount_percent*: int, decimal_discount_percent?: number, active_days*: int}` → `202 {}`; delete `{product_filter*, …}` |
| Product (write) | `PATCH /v1/products/{product_id}` (325); `PATCH /v1/products/{product_id}/variations/{variation_id}` (980); `POST /v1/vendors/{vendor_id}/products` (1321) create product; `GET`/`POST /v1/vendors/{vendor_id}/batch-jobs` (1093); `GET /v1/vendors/{vendor_id}/batch-jobs/count` (1211); `GET /v1/batch-jobs/{job_id}/failed-items` (1256); `PATCH /v1/vendors/{vendor_id}/products/batch-updates` (1786) → 202; `GET /v1/products/{product_id}/shelves` (1044); reminders (1934) |
| Shelve | `POST /v1/shelves` (2977); `PUT`/`DELETE /v1/shelves/{shelve_id}` (3019); `GET`/`PUT /v1/shelves/{shelve_id}/products` (3113); `DELETE /v1/shelves/{shelve_id}/products/{product_id}` (3223) — all 200 `{}` undocumented |
| Banking | `GET`/`POST /v1/users/{user_id}/bank-accounts` (2469, 200 `{}`); `POST …/bank-accounts/verify-otp` (2597) `{card_number, otp_code}`; `POST …/bank-accounts/verify` (2650); `PATCH`/`DELETE /v1/users/{user_id}/bank-accounts/{bank_account_id}` (2703) — payout/bank info, not needed to pay |
| Shipping | §2.5 (33 ops) |
| OrderProcessing (vendor) | `GET /v1/vendor-parcels` (4987), `GET /v1/vendor-parcels/{parcel_id}` (5244), `POST …/set-preparation` (5569), `POST …/set-posted` (5496), `GET /v1/vendors/me/addresses` (5632), `GET /v1/orders/stats` (5307) |

---

### 2.13 Other tags: Upload, Banking, Chat, Chatbot, Story/Reels, Webhook, Appstore Payment, Explore

#### Upload — `POST /v1/files` (line 6139)
- **Purpose:** upload a file (image/video/etc.) and get its `id` for use in product photos, avatars, covers, chat attachments, review photos, post receipts.
- **Parameters:** header `authorization` (string, **required** — declared as a normal header parameter, not a security scheme).
- **Request body:** `multipart/form-data`, required: `file*` (binary), `file_type*` enum `["product.photo","product.video","user.avatar","user.cover","vendor.cover","vendor.logo","chat.photo","chat.video","chat.voice","chat.file","commercial.photo","salamfund.photo","review.photo","vendor.post_receipt"]`, `thumbnail` (binary), `thumbnail_time`, `custom_unique_name`, `expire_minutes`.
- **Response `200`:** `FileResponse|null` = `{id, file_name, file_name_alone, path, format, mime_type, type, file_type (int), width, height, size, duration, url, urls* (object), created_at, creator_user_id}`.
- **Errors:** 422 (inferred standard). Not needed by a buyer agent except perhaps chat attachments.

#### Webhook (12 ops, lines 3325–3806; all `security: [{"Authorization":[]}]`)

| Method | Path | Line | Purpose / body |
|---|---|---|---|
| GET, POST | `/v1/webhooks/services` | 3325 | List services → paginated `{data: ServiceResource[], result_count, total_count, total_page, page, per_page}`; create `{title*, description*}` → `{id, title, description, is_verified, is_active, created_at}` |
| GET, POST | `/v1/webhooks` | 3395 | List (`service_id`, `event_ids`) → `{data: WebhookResource[], …}`; create `{service_id?, event_ids*: int[], request_headers?, request_method*: "POST"\|"PUT"\|"PATCH", url* (uri), is_active=true, register_me=false, app_ids?}` → `{id, service_id, events[], app_ids, request_headers, request_method, url, is_active, created_at, updated_at}` |
| PATCH, DELETE | `/v1/webhooks/{webhook_id}` | 3509 | Update (`event_ids, request_headers, request_method, url, is_active, app_ids`) → `WebhookResource`; delete → `{id, deleted_at}` |
| GET | `/v1/webhooks/events` | 3611 | Event catalog → `{data: EventResource[], …}` — **event names/codes are not listed in the document** → **UNCLEAR** whether order-status events exist |
| GET | `/v1/webhooks/customers` | 3637 | `page`, `per_page`, `webhook_id` → `{data: ClientResource[], …}` |
| GET | `/v1/webhooks/{webhook_id}/logs` | 3725 | `page`, `per_page` → `{data: WebhookLogResource[], …}` |
| GET, POST, DELETE | `/v1/customers/webhooks` | 3806 | List registered webhooks (`page`, `per_page`, `service_id`); register `{webhook_id*}` → `{id, customer_id, webhook_id, created_at, updated_at}`; unregister `{webhook_id*, customer_id?}` → `{webhook_id, customer_id, deleted_at}` |

Webhook purpose: developer/partner event subscriptions (the `app_ids` field mentions app subscription events). It is the only push mechanism in the document; buyer order-status push is **not confirmed**.

#### Chat (9 ops, lines 6202–6796) — buyer↔vendor messaging

| Method | Path | Line | Notes |
|---|---|---|---|
| GET, POST | `/v1/chats/{chat_id}/messages` | 6202 | Get messages: `message_id`, `limit=20`, `order` enum `["desc","asc"]` default `"desc"`, `cmp` enum `["lte","lt","gte","gt","bt"]` default `"lt"` → `{data: {messages: MessageResourceV3[], chat_banner}}`; send message (body per JSON line 6202) |
| PATCH, DELETE | `/v1/chats/messages` | 6407 | Edit / delete a message |
| GET, POST, DELETE | `/v1/chats` | 6505 | List chats / get-or-create private chat / delete chats |
| POST | `/v1/chats/messages/forward` | 6727 | Forward message |
| GET | `/v1/chats/unseen-count` | 6796 | Unseen chat count |

Chat endpoints carry extra header parameters (`X-User-Session`, `X-Client-Info`, `X-Creation-Tags`, `User-Agent`, `X-Forwarded-For`, `X-Real-IP`) with no security scheme and no description → **UNCLEAR** auth.

#### Chatbot (9 ops, lines 6817–7117)
Telegram-Bot-API-style bot management under `/v1/bots/{token}/…`: `getMe` (6817), `getWebhookInfo` (6903), `deleteWebhook` (6989), `logOut` (7117) — each available as GET and POST (deleteWebhook also DELETE). **No `sendMessage`/`getUpdates` endpoint → NOT FOUND.** Low relevance to a shopping agent.

#### Story / Reels (13 ops, lines 7203–8325)
`GET /v1/users/me/stories` (7203), `POST /v1/stories` (7310), `GET /v1/stories/discovery` (7385), `POST /v1/reels` (7541), `GET /v1/users/me/reels` (7616), `GET /v1/users/{user_id}/reels` (7726), `PUT`/`DELETE /v1/reels/{reel_id}` (7819), `POST /v1/reels/{reel_id}/likes` (7975), `GET /v1/reels/discovery` (8057), `GET /v1/reels/search` (8178), `GET /v1/reels/categories` (8272), `GET /v1/feeds/hashtags` (8325). Header params `authorization`/`auth` optional on most. Only `reels/search` (and discovery) are useful to a buyer agent.

#### Appstore Payment (18 ops, lines 10427–11548) — **third-party app payment gateway, not shop checkout**

This is a payment gateway for developers of Basalam "apps" (plans, subscriptions, discount codes for apps). It is **not** the mechanism for paying a shopping-cart invoice. Amounts are **Rial** (explicitly documented). Two credentials: `APIKeyHeader` (`authorization` header = API key) for `/v1/pay/*`, plus header `X-Gateway-Secret` (schema: optional; description: required for pre-transactions, "کلید مخفی درگاه پرداخت. از پنل توسعه‌دهندگان دریافت کنید."). Plans/subscriptions/discount-codes use `Authorization` bearer (developer token).

| Method | Path | Line | Purpose / key details |
|---|---|---|---|
| GET | `/v1/pay/methods` | 10427 | Active payment methods of the gateway; `include_disabled=false` → `200 {}` **undocumented** |
| GET | `/v1/pay/transactions` | 10492 | Transaction history; `page=1, per_page=10, status?, from_date?, to_date?` → `{data: TransactionResource[], result_count, total_count, total_page, page, per_page}`; `TransactionResource` fields include `id, hash_id, gateway_id, reference_id, amount (Rial), description, callback_url, user_id, mobile, methods_data[{id, amount}], status {id, title, slug}, pay_url (only pending), meta_data, fees[{fee_type: customer_fee\|merchant_fee, payer_id, …}], created_at` |
| GET | `/v1/pay/transactions/unverified` | 10620 | Transactions paid but not verified (status `unverified`, id=5); `page`, `per_page` |
| GET | `/v1/pay/transactions/{hash_id}/inquiry` | 10700 | Live inquiry of a transaction status from Basalam; updates local record → `TransactionResource` |
| POST | `/v1/pay/transactions/{hash_id}/verify` | 10766 | Manually verify an `unverified` transaction → `TransactionResource` |
| POST | `/v1/pay/pre-transactions` | 10832 | **Create a pre-transaction** (platform pay-page flow). Body: `{reference_id*: string (max 255, unique — "شناسه یکتای سفارش در سیستم شما — نباید تکراری باشد"), amount*: integer (Rial; min 10,000 = 1,000 Toman; max 100,000,000,000), description?, callback_url* (http/https), app_id?, plan_id?, user_id?, discount_code?, payment_method?: "wallet"\|"vendor_balance"\|"online_payment" (suggestion for default selection)}` → `PreTransactionResource {hash_id, pay_url ("لینک هدایت کاربر به صفحه پرداخت پلتفرم"), order {amount, customer_fee, customer_fee_percentage, merchant_fee, merchant_fee_percentage, total_fee, total_amount (all Rial)}, expired_at (ISO 8601), gateway, app, pay_methods[{id,title,driver,enabled}], suggested_payment_method, plan, discount}` |
| GET | `/v1/plans` | 10899 | Developer's plans → `{data: PlanResource[], …}` |
| GET | `/v1/plans/subscriptions` | 10926 | `plan_id`, `status` (1=pending, 2=trial, 3=active, 4=grace_period, 5=cancelled, 6=expired, 7=refunded), `customer_id`, `page=1`, `per_page=20` → `{data: PlanSubscriptionResource[], …}` |
| GET | `/v1/plans/subscriptions/{subscription_id}` | 11046 | Subscription detail |
| PATCH | `/v1/plans/subscriptions/{subscription_id}/extend` | 11094 | `{new_period_end*: date-time}` (must be later than current) |
| PATCH | `/v1/plans/subscriptions/{subscription_id}/disable-auto-renew` | 11152 | Turns off auto-renew only |
| GET, POST | `/v1/discount-codes` | 11200 | List (`app_id`); create `{app_ids*, code*, title?, discount_type*: "percentage"\|"fixed" (Rial), discount_value*, max_discount_amount?, starts_at?, ends_at?, max_usage_count?, plan_ids?, user_ids?, pro_users_only=false}` |
| GET, PATCH, DELETE | `/v1/discount-codes/{discount_code_id}` | 11302 | Detail / update / soft-delete (`{success, message}`) |
| POST | `/v1/discount-codes/{discount_code_id}/activate` | 11452 | Activate |
| POST | `/v1/discount-codes/{discount_code_id}/deactivate` | 11500 | Deactivate |

**Agent relevance:** none for paying a shopping order. It is documented here because a reader might mistake `pay_url` / `payment_method: "wallet"` for the shop checkout — it is a separate developer gateway. The **only** relevant lessons are the Rial unit convention and the `reference_id` uniqueness rule.

#### Explore — `POST /v1/users/{user_id}/vendor-stats` (line 11548)
- **Parameters:** `user_id` (path, int, **required**), `city_id` (query, int?), `ignore_visibility_window` (query, bool, default `false`), `authorization` (header, optional).
- **Request body:** `Cursor|null` (`explore_972c97_Cursor`: `{cursor?, size=12, params?}` — per dump).
- **Response `200`:** `string` (a serialized payload, per description: daily visits & sales of the vendor in the last 30 days). 404, 422. Vendor-side analytics; not for buyers.

---

## 3. Purchase flow with field → parameter mapping

> **Feasibility verdict:** an end-to-end "search → inspect → order → pay with wallet" flow **cannot be completed using only the documented API**. Three required links are missing: **token acquisition (login)**, **cart mutation + checkout (order/invoice creation)**, and a **documented wallet-payment call for invoices**. The table below shows every step, what the document provides, how fields chain between calls, and which steps need a **browser redirect**, **OTP**, or **manual user action**.

### 3.1 Step-by-step chain

| # | Step | Endpoint (line) | Auth as declared | Input comes from | Output used next | Flag |
|---|---|---|---|---|---|---|
| 0 | **Obtain a user access token** | **NOT FOUND** | — | — | Bearer token for `/users/me`, wallet, orders | **MANUAL / EXTERNAL** — no login, OTP-login, refresh, or token endpoint exists. The agent cannot authenticate a Basalam user by itself. |
| 1 | Search products | `POST /v1/products/search` (3283) | none declared | User's Persian query → `q` | Product IDs from the (undocumented) response | ⚠ response shape **UNCLEAR** — verify how to read IDs |
| 1b | (Fallback) list/filter products | `GET /v1/products` (440) or `GET /v2/products` (701) | none declared | `product_title`, `category_id`, `vendor_ids`, `ids`, `price` (unit **UNCLEAR**) | `data[].id` | — |
| 2 | Show product details | `GET /v1/products/{product_id}` (325) | none declared | `data[].id` (or search item id) → path `product_id` | `title, price, primary_price, inventory, variants[], rating, review_count, is_saleable, can_add_to_cart, has_selectable_variation, vendor.id, category.id, is_free_shipping, free_shipping.result, shipping_data, shipping_area, preparation_day` | — |
| 2b | Choose variant | (no endpoint) | — | `variants[].id`, `variants[].stock`, `properties[]` | Variant ID must be supplied to a cart-add call | **NOT FOUND** — no documented call consumes `variants[].id` |
| 3 | Seller info | `GET /v1/vendors/{vendor_id}` (2077) | none declared | `product.vendor.id` → path `vendor_id` | `title, score, is_active, city, free_shipping_to_iran, free_shipping_to_same_city, shipping_methods, product_count` | — |
| 4 | Category / attributes | `GET /v1/categories/{category_id}` (2932), `GET /v1/categories/{category_id}/attributes?product_id=` (2814) | none declared | `product.category.id` → `category_id`; `product.id` → `product_id` | Attribute groups / values for filtering and display | — |
| 5 | Shipping info for the product | `GET /v1/shipping/profile-products/{product_id}/shipping-info` (10270) | none declared | `product.id` → path `product_id` | `shipping_zones[{id,title}]`, `free_shipping_zones[{id,title,threshold}]` | ⚠ zones only; **no cost / no destination lookup** |
| 5b | Destination lookup | `GET /v1/shipping/locations` (10314) | none declared | — | Location tree (`id, title, parent_id, children`) | ⚠ cannot be combined with shipping-info to get a cost |
| 5c | **Shipping cost quote / choose shipping method** | **NOT FOUND** | — | — | — | **BLOCKED** — cost is only visible on an existing order (`parcels[].shipping_cost`) |
| 6 | Identify the user | `GET /v1/users/me` (9) | **`HTTPBearer`** | Bearer token (from step 0) | `id` (→ `user_id` for wallet calls), `mobile` (for OTP flows), `name` | **MANUAL** — token needed |
| 7 | (Optional) Verify mobile / identity | `POST /v1/users/{user_id}/mobile-verification-requests` (60) → `…/mobile-verification-confirmations` (105) `{verification_code}`; `PATCH /v1/users/{user_id}/verification-requests` (270) `{national_code, birthday}` | none declared | `user_id` from step 6 | `{result: bool}` / user object | **OTP / MANUAL** — user must read SMS and type the code; these do **not** log the user in |
| 8 | **Add to cart** | **NOT FOUND** | — | Product id + variant id + quantity | — | **BLOCKED** |
| 8b | Read active basket (read-only) | `GET /v1/baskets` (3983) `?refresh&source_page` | none declared | — | `{}` **undocumented** | ⚠ response **UNCLEAR** |
| 8c | Check a product's basket status (read-only) | `GET /v1/baskets/products/{product_id}/status` (4038) | none declared | `product.id` → path `product_id` | `{}` **undocumented** | ⚠ response **UNCLEAR** |
| 9 | **Checkout → create order / invoice** | **NOT FOUND** | — | — | `invoice_id` / `order_id` | **BLOCKED** — no endpoint creates an order/invoice from a basket |
| 9b | Read payable / unpaid invoices | `GET /v1/invoices/payable?page&per_page` (4128); `GET /v1/invoices/unpaid?invoice_id&status&page&per_page&sort` (4177) | none declared | pagination; `status` ∈ `saleable`/`payable`/`unpaid` | `{}` **undocumented** — presumably contains `invoice_id` | ⚠ response **UNCLEAR**; `page` and `per_page` are **required** on `/payable` |
| 10 | **Check wallet balance** (if paying by wallet) | `POST /v1/users/{user_id}/balance` (5702) | **`HTTPBearer`** | `user_id` from step 6 → path; body `{filters:[{cash?, settleable?, vendor:false, customer:true, gold:false, salam_tamin:false}]}` | `array<integer>` parallel to filters (unit **UNCLEAR**) | — |
| 10b | Wallet history | `GET /v1/users/{user_id}/transactions?page&per_page` (5763) | **`HTTPBearer`** | `user_id` | `data[].{time, amount, subtotal, reason, references, main_reference_id}` | — |
| 11 | **Pay the invoice** | `POST /v1/invoices/{invoice_id}/payments` (4078) | none declared | `invoice_id` from step 9b (undocumented field); body `pay_drivers: {"<driver>": {amount, option_code?}}`, `callback` (return URL), optional `option_code`, `national_id`, `pay_for_pro_subscription` | `200 {}` **undocumented** | **BROWSER REDIRECT (probable) / MANUAL** — body has a `callback` URL and "drivers", which strongly suggests a gateway redirect flow, but the response is undocumented so the redirect URL field (if any) is **UNCLEAR**. **Wallet driver name is NOT documented.** |
| 11b | Payment callback | `GET`/`POST /v1/payments/{payment_id}/callbacks?callback=` (4258) | none declared | `payment_id`, `callback` — source **UNCLEAR** (gateway return or agent?) | `{}` **undocumented** | **MANUAL / UNCLEAR** — who calls this and what `callback` contains is not documented |
| 12 | **Order status** | `GET /v1/customer-orders` (4354) `?cursor&per_page&sort=paid_at:desc`; `GET /v1/customer-orders/{order_id}` (4654) | none declared; description requires scope `customer.order.read` | `data[].id` → path `order_id` | `amount, paid_at, amount_drivers{gateway,credit,salampay,other,total}, coupon_discount, credit_amount, parcels[].{status, shipping_cost, shipping_method, estimated_delivery, is_confirmed, is_delivered, items[], post_receipt}` | — (needs user token in practice; how to send it **UNCLEAR**) |
| 12b | Status hints | `GET /v1/customer-orders/{order_id}/parcel-hints` (5433) | none declared | `order_id` | `parcels[].hint {variant, entities, type}` | — |
| 13 | **Cancel / return / refund** | **NOT FOUND** | — | — | — | **BLOCKED** |
| — | (If wallet spend were used) | `POST /v1/users/{user_id}/expenses` (5833); `GET …/expenses/by-ref/{reason_id}/{reference_id}` (6010); `DELETE …/expenses/{expense_id}` (5890) | **`HTTPBearer`** | `user_id`, `reference_id`, `amount`, `description` | `SpendResponse {id, amount, reference_id, items[], references[]}` | ⚠ **NOT documented as invoice payment** — do not use as a substitute for step 11 without confirmation |

### 3.2 Field → parameter mapping (response field of one call → request field of the next)

| Source endpoint | Source field | Target endpoint | Target field | Transformation / notes |
|---|---|---|---|---|
| `POST /v1/products/search` | *(unknown — response schema `{}`)* | `GET /v1/products/{product_id}` | path `product_id` | Must first confirm how search returns product IDs → **UNCLEAR** |
| `GET /v1/products` / `GET /v2/products` | `data[].id` | `GET /v1/products/{product_id}` | path `product_id` | integer |
| `GET /v1/products` / `GET /v2/products` | `data[].vendor.id` | `GET /v1/vendors/{vendor_id}` | path `vendor_id` | integer |
| `GET /v2/products` | `next_cursor` | `GET /v2/products` | query `cursor` | cursor = last product ID |
| `GET /v1/products/{product_id}` | `id` | `GET /v1/categories/{category_id}/attributes` | query `product_id` | integer |
| `GET /v1/products/{product_id}` | `category.id` | `GET /v1/categories/{category_id}`, `GET /v1/categories/{category_id}/attributes` | path `category_id` | integer |
| `GET /v1/products/{product_id}` | `variants[].id`, `variants[].stock`, `variants[].properties[].property.id` / `value.id` | *(no cart-add endpoint)* | — | **NOT FOUND** |
| `GET /v1/products/{product_id}` | `id` | `GET /v1/shipping/profile-products/{product_id}/shipping-info` | path `product_id` | integer |
| `GET /v1/products/{product_id}` | `id` | `GET /v1/baskets/products/{product_id}/status` | path `product_id` | integer |
| `GET /v1/products/{product_id}` | `is_free_shipping`, `free_shipping.result`, `shipping_data.illegal_for_iran`, `shipping_data.illegal_for_same_city`, `preparation_day` | — | — | Display-only; no downstream call consumes them |
| `GET /v1/users/me` | `id` | `POST /v1/users/{user_id}/balance`, `GET /v1/users/{user_id}/transactions`, `POST /v1/users/{user_id}/expenses` | path `user_id` | **Inferred** (parameter is plain `integer`, no description links it to `/users/me`) → **UNCLEAR** |
| `GET /v1/users/me` | `mobile` | `POST /v1/users/{user_id}/mobile-change-requests` | body `mobile` | Only for changing mobile; verification uses `user_id` only |
| `POST /v1/users/{user_id}/mobile-verification-requests` | `result` (bool) | `POST /v1/users/{user_id}/mobile-verification-confirmations` | body `verification_code` (from **user/SMS**, not from the API) | **OTP / manual** |
| `GET /v1/invoices/payable` / `GET /v1/invoices/unpaid` | *(unknown — response schema `{}`; presumably an invoice id)* | `POST /v1/invoices/{invoice_id}/payments` | path `invoice_id` | **UNCLEAR** |
| `POST /v1/baskets`… | — | — | — | **No cart/checkout endpoint exists** |
| `POST /v1/invoices/{invoice_id}/payments` | *(unknown — response schema `{}`)* | `GET`/`POST /v1/payments/{payment_id}/callbacks` | path `payment_id`, query `callback` | **UNCLEAR** whether the response even contains a `payment_id` |
| `POST /v1/invoices/{invoice_id}/payments` | body `pay_drivers.<driver>.amount` | — | — | Unit **UNCLEAR**; driver names **NOT FOUND**; amount likely must equal invoice payable amount (not documented) |
| `GET /v1/customer-orders` | `data[].id` | `GET /v1/customer-orders/{order_id}`, `GET /v1/customer-orders/{order_id}/parcel-hints` | path `order_id` | integer (use `id`, not `hash_id`) |
| `GET /v1/customer-orders` | `next_cursor` | `GET /v1/customer-orders` | query `cursor` | cursor string |
| `GET /v1/customer-orders/{order_id}` | `parcels[].items[].id` | `GET /v1/customer-orders/items/{item_id}` | path `item_id` | integer |
| `GET /v1/customer-orders/{order_id}` | `customer.recipient.*` | — | — | Display-only (address snapshot; **no address book API**) |
| Wallet `transactions` | `data[].main_reference_id`, `references[].reference_id` | `GET /v1/customer-orders/{order_id}` | path `order_id` | Presumed to reference the order/payment; mapping **UNCLEAR** |
| Appstore `POST /v1/pay/pre-transactions` | `pay_url` | User's browser | — | **BROWSER REDIRECT** to the platform pay page (separate developer gateway — not shop checkout) |
| Appstore `POST /v1/pay/pre-transactions` | `hash_id` | `GET /v1/pay/transactions/{hash_id}/inquiry`, `POST /v1/pay/transactions/{hash_id}/verify` | path `hash_id` | string |

### 3.3 Steps that need a browser redirect, OTP, or manual action

| Type | Step | Detail |
|---|---|---|
| **Token / login (manual, external)** | 0 | No token-issuance endpoint; the agent must be handed a ready bearer token by the operator/user or run outside this API. |
| **Browser redirect (documented, but for the developer gateway)** | Appstore `POST /v1/pay/pre-transactions` → `pay_url` | Only documented redirect. **Not** the shopping-cart payment. |
| **Browser redirect (probable, undocumented)** | 11 — invoice payment | The `callback` field + `pay_drivers` model implies redirect to a payment gateway page, but the response is `{}` so the URL field is **UNCLEAR**. |
| **OTP (manual)** | 7 — mobile verification / mobile change | `verification_code` must come from the user's SMS. |
| **OTP (manual)** | Banking — `POST /v1/users/{user_id}/bank-accounts/verify-otp` `{card_number, otp_code}` (2597) | Bank card OTP; not needed to pay. |
| **Manual user confirmation** | Before step 11 (pay) | Any payment must be explicitly confirmed by the user; the API has no "quote/confirm" step, and no idempotency key, so the agent must confirm the invoice id and amount first. |
| **OTP (manual)** | Vendor mobile change (2255/2310) | Seller-side only. |

### 3.4 Minimum viable flow with the documented API (if Basalam grants access)

1. **Operator supplies a user bearer token** (not obtainable here) and the agent validates it with `GET /v1/users/me` (HTTPBearer).
2. **Find products** with `POST /v1/products/search` (confirm response shape) or fall back to `GET /v1/products?product_title=…`.
3. **Inspect** with `GET /v1/products/{product_id}` (+ vendor, category, attributes, shipping-info) and present price/variants/stock/rating/free-shipping flags to the user in Persian.
4. **Add to cart and check out are not available.** The user must complete basket/checkout in the Basalam app/web; the agent can then **read** invoices (`GET /v1/invoices/payable|unpaid`), **read** the order (`GET /v1/customer-orders`), **read** the wallet (`POST …/balance`, `GET …/transactions`), and **initiate payment** (`POST /v1/invoices/{invoice_id}/payments`) — but the last step's result/callback handling is undocumented and cannot be safely automated end-to-end without Basalam confirmation.

---

## 4. Critical details

### 4.1 Rial vs Toman — every price / amount field

The document is **inconsistent**: only shipping-configuration amounts and Appstore Payment amounts carry an explicit unit. For all shopping amounts (products, orders, wallet) the unit is **not documented**.

| Area | Field(s) | Documented unit | Evidence |
|---|---|---|---|
| **Product** | `price`, `primary_price` (detail, lists, vendor product list), `variants[].price`, `variants[].primary_price`, `price-history.price`, `price-history.discounted_price` | **NOT FOUND** | No description/example states Rial or Toman for any product price field |
| **Product** | `discount` (object\|null on product, variant, list item) | **UNCLEAR** | Untyped object, no fields documented |
| **Product** | `unit_quantity`, `net_weight`, `packaged_weight`, `net_weight_decimal`, `packaging_dimensions` | n/a (not money) | weights/dimensions, units not specified |
| **Search filters** | `filters.minPrice` (default 0), `filters.maxPrice` | **NOT FOUND** | No unit in schema; example absent |
| **Vendor** | `free_shipping_to_iran`, `free_shipping_to_same_city` | **NOT FOUND** | Plain `integer\|null`; presumably a basket-amount threshold but unit not stated |
| **Vendor discount** | `discount_percent`, `decimal_discount_percent` | n/a (percent) | — |
| **Shipping (vendor config)** | own-rate `cost` | **Toman** | Description: "هزینه ارسال (به تومان)" |
| **Shipping (vendor config)** | own-rate `freight_estimated_cost` | **Toman** | Description: "به تومان" |
| **Shipping (vendor config)** | own-rate `min_basket_price`, `max_basket_price` | **Toman** | Description: "حداقل/حداکثر قیمت سبد (به تومان)" |
| **Shipping (vendor config)** | carrier-rate `base_cost`, `additional_cost` | **Toman** | Description: "هزینه پایه (به تومان)", "هزینه اضافی (به تومان)" |
| **Shipping** | `free_shipping_zones[].threshold` (`shipping-info`) | **UNCLEAR** | Field exists, no description; sibling Toman fields suggest Toman but not stated |
| **Wallet** | `POST …/balance` → `array<integer>` | **NOT FOUND** | No description |
| **Wallet** | `HistoryItemResponse.amount`, `subtotal`; `SpendResponse.amount`; `SpendItemResponse.amount` | **NOT FOUND** | No description |
| **Order (v3)** | `OrderResponse` / `OrderSummaryResponse`: `amount`, `amount_drivers.gateway`, `.credit`, `.salampay`, `.other`, `.total`, `bnpl_amount`, `installment_amount`, `coupon_discount`, `credit_amount`, `service_fee`, `pro_subscription_amount`, `ParcelOfOrderResponse.shipping_cost`, `total_items_price`, `items[].price`, `max_refund_amount`, `post_receipt.final_post_cost`, `have_pro_discount` | **NOT FOUND** | No field descriptions at all in these schemas |
| **Order coupons** | `InvoiceCouponResponse.applied_amount`, `applied_vendor_product_discount`, `applied_vendor_delivery_discount`, `applied_basalam_product_discount`, `applied_basalam_delivery_discount` | **NOT FOUND** | No descriptions |
| **Legacy invoice payment** | `pay_drivers.<key>.amount` | **NOT FOUND** | `PaymentDriver.amount` is `integer` with `gte: 0` only |
| **Appstore Payment** | pre-transaction `amount` | **Rial** | "مبلغ کل به ریال — حداقل ۱۰٬۰۰۰ ریال (۱۰۰۰ تومان)، حداکثر ۱۰۰٬۰۰۰٬۰۰۰٬۰۰۰ ریال" |
| **Appstore Payment** | `order.amount`, `customer_fee`, `merchant_fee`, `total_fee`, `total_amount`, `customer_fee_percentage`, `merchant_fee_percentage` | **Rial** (amounts) / percent (percentages) | Schema descriptions: "(ریال)" |
| **Appstore Payment** | `TransactionResource.amount`, `fees[].amount` | **Rial** | "مبلغ کل به ریال" |
| **Appstore Payment** | `discount_type: "fixed"` → `discount_value`, `max_discount_amount` | **Rial** | "مبلغی به ریال" |
| **Appstore Payment** | plan `price`, `effective_price` | **Rial** | per schema descriptions (Rial) |

**Practical guidance for the architect:** treat **all shopping prices/amounts as unit-unknown** until Basalam confirms. Do not convert or display "تومان" unless the unit is confirmed — a 10× error is possible in either direction. A single **read-only** live probe of `GET /v1/products/{id}` and `POST /v1/products/search` with known products would likely settle it (e.g. compare with the Basalam storefront); that probe was **not performed** (§5.4). The only safe anchor inside the document is: Appstore amounts are Rial (1 Toman = 10 Rial; min pre-transaction 10,000 Rial = 1,000 Toman) and shipping-config amounts are Toman.

### 4.2 Do search results include stock, shipping cost, and ratings?

| Question | Answer |
|---|---|
| `POST /v1/products/search` — does it return stock, shipping cost, ratings? | **UNCLEAR.** The 200 response schema is `{}` (empty) — no fields are documented. The request only tells us the engine *filters* on `freeShipping`, `minRating`, `vendorScore`, `minPrice`/`maxPrice`, `sameCity`, so the index almost certainly contains rating, price and a free-shipping flag, but **nothing about the response shape is guaranteed**. |
| Fallback `GET /v1/products` / `GET /v2/products` — public list item (`PublicProductListItemResponse`, 33 fields) | **Stock:** yes — `inventory` (product-level integer) and `can_add_to_cart` (bool). **Ratings:** yes — `rating` (number\|null), `review_count` (int\|null); also `sales_count`, `view_count`. **Shipping cost:** **NO** — not present. Has `preparation_day`, `vendor` (`free_shipping_to_iran`, `free_shipping_to_same_city`, `shipping_methods`, `score`), `discount`. **No** `variants`, `shipping_data`, `is_free_shipping`, `free_shipping`, `shipping_area`. |
| Private list item (`PrivateProductListItemResponse`) | Adds `variants[]` (with per-variant `stock`, `price`), `shipping_area`; vendor becomes `PrivateVendorResponse`. When the private shape is returned is **UNCLEAR** (context/`prefer`). |
| `GET /v1/vendors/{vendor_id}/products` (`VendorProductResponse`) | `inventory`, `variant[]` (with `stock`), `shipping_data {illegal_for_iran, illegal_for_same_city}`, `preparation_day`, `discount` — **no** `rating`/`review_count`. |
| `GET /v1/products/{product_id}` (detail) | Everything: `inventory`, `variants[].stock`, `rating`, `review_count`, `is_free_shipping`, `free_shipping {result, meta_data}`, `shipping_data`, `shipping_area`, `preparation_day`. Still **no shipping cost**. |
| Where a shipping **cost** can be seen at all | Only on an existing order: `parcels[].shipping_cost` in `GET /v1/customer-orders/{order_id}` (4654) and `GET /v1/customer-orders/items/{item_id}` (4924); vendor side `ParcelSummaryResponse`. |
| `POST /v1/reels/search` product cards (`ProductInRedis`) | `price`, `primary_price`, `rating`, `review_count`, `inventory` — no shipping cost. |

**Conclusion:** in the documented API, a search/list result can carry **product-level stock and ratings** (via the `GET /v1/products`/`/v2/products` fallback) but **never a shipping cost**; variant-level stock and free-shipping/restriction flags require the detail call. The actual search endpoint's payload is unknown.

### 4.3 Idempotency and duplicate-payment protection

| Mechanism | Status |
|---|---|
| `Idempotency-Key` header or equivalent on `POST /v1/invoices/{invoice_id}/payments` | **NOT FOUND** |
| Statement that paying an already-paid invoice is rejected | **NOT FOUND** (no description for the endpoint) |
| Duplicate protection on `POST /v1/payments/{payment_id}/callbacks` (GET and POST share one `operationId`) | **NOT FOUND**; no description; response `{}` → retry semantics **UNCLEAR** |
| Duplicate protection on `POST /v1/users/{user_id}/expenses` (wallet spend) | **NOT FOUND** as an idempotency guarantee; however the API exposes `GET …/expenses/by-ref/{reason_id}/{reference_id}` (lookup by business reference) and `DELETE …/expenses/{expense_id}` / `DELETE …/expenses/by-ref/…` with `{rollback_reason_id}` (rollback). `reference_id` is required and `> 0`. Whether a second `POST` with the same `reference_id` is rejected is **UNCLEAR**. |
| Appstore `POST /v1/pay/pre-transactions` | **`reference_id` is explicitly unique**: "شناسه یکتای سفارش در سیستم شما — نباید تکراری باشد" (your system's unique order id — must not repeat). This is the **only** documented duplicate-protection rule, and it applies to the developer gateway, not to shop invoices. |
| Appstore transaction verification | `unverified` status (id=5) + `inquiry` / `verify` endpoints allow reconciliation of paid-but-unconfirmed transactions — a pattern Basalam uses for its own gateway; the shopping-invoice payment has **no equivalent documented**. |
| Wallet `transactions` | `main_reference_id` and `references[]` allow the agent to reconcile a wallet movement to a business object after the fact. |

**Architect's takeaway:** the agent must implement its own duplicate-payment guard: (1) re-read `GET /v1/invoices/payable` / `unpaid` and `GET /v1/customer-orders` before any retry; (2) never auto-retry `POST /v1/invoices/{invoice_id}/payments` on timeout without checking state; (3) persist a local payment attempt log keyed by `invoice_id` + amount; (4) require explicit user confirmation for each payment.

### 4.4 Overlaps between old and new services (and other duplications)

| Area | Older / legacy | Newer | Overlap & guidance |
|---|---|---|---|
| **Orders: create/pay vs read** | `Order` tag (module v2): `GET /v1/baskets` (3983), `GET /v1/baskets/products/{product_id}/status` (4038), `POST /v1/invoices/{invoice_id}/payments` (4078), `GET /v1/invoices/payable` (4128), `GET /v1/invoices/unpaid` (4177), `GET`/`POST /v1/payments/{payment_id}/callbacks` (4258). All 200 responses are `{}`. | `OrderProcessing` tag (v3): `GET /v1/customer-orders` (4354), `…/{order_id}` (4654), `…/items` (4717), `…/items/{item_id}` (4924), `…/{order_id}/parcel-hints` (5433), `GET /v1/orders/stats` (5307), `GET /v1/vendor-parcels*` (4987, 5244), `POST …/set-preparation` (5569), `POST …/set-posted` (5496), `GET /v1/vendors/me/addresses` (5632). Rich documented schemas + 401/403/422 envelopes. | They are **complementary** (v2 writes/pays, v3 reads), not substitutes — but the naming misleads: "unpaid invoices" lives under `/v1/invoices/unpaid` (legacy) while "orders" lives under `/v1/customer-orders` (v3). **Use v3 for all status display; use v2 only for `POST …/payments`.** `OrderResponse.amount_drivers` (`gateway, credit, salampay, other, total`) is the closest documented breakdown of how an order was paid. |
| **Product lists** | `GET /v1/products` (440, module v3, **offset** pagination `page`/`per_page`) | `GET /v2/products` (701, module v4, **cursor** = product ID) | Same filters; v2 adds `skus` and `cursor`. Response is an `anyOf` of Public / Private / Entity shapes in both. Prefer `/v2/products` for stable paging; both are readable. |
| **Product detail vs lists** | Lists return `PublicProductListItemResponse` / `PrivateProductListItemResponse` / `ProductEntityResponse` | `GET /v1/products/{product_id}` (325, v4 module) returns `ReadProductResponse` (51 fields) | Only the detail has `variants[].stock`, `is_free_shipping`, `free_shipping`, `shipping_data`, `shipping_area`, `rating` (lists also have rating). |
| **Vendor product list** | `GET /v1/vendors/{vendor_id}/products` (1321, v3) returns `VendorProductResponse` (has `variant[]`, `shipping_data`, no rating) | `GET /v1/products?vendor_ids=` (440) / `/v2/products?vendor_ids=` | Vendor list is better for stock/price ranges within one seller; catalog lists better for cross-vendor search fallback. |
| **Search** | — | `POST /v1/products/search` (3283, "ai_engine api v2.0") | Only search endpoint; response undocumented. |
| **Categories** | `GET /v1/categories` (2908) → LV1–2 tree with nested `children` | `GET /v1/categories/{category_id}` (2932) → single node with `children`; `GET /v1/categories/{category_id}/attributes` (2814) | Overlapping: the full tree is available from both `/categories` and recursively from `/categories/{id}`. |
| **Auth schemes** | `HTTPBearer` (8 ops: `/users/me`, Wallet) | `Authorization` (24 ops: Webhook, Appstore plans/discount-codes) and `APIKeyHeader` (`authorization` header, 6 ops: Appstore `/v1/pay/*`) | Three schemes for what is probably the same kind of bearer token (plus raw `authorization` header params on Upload/Story/Explore and `X-Gateway-Secret`). **129 of 167 ops declare no security at all.** See §1.3. |
| **Reels / stories discovery** | `GET /v1/stories/discovery` (7385) | `GET /v1/reels/discovery` (8057) | Two discovery endpoints (both list reels/stories); 200 `{}` on `/v1/reels/discovery`. |
| **Vendor read** | `GET /v1/vendors/{vendor_id}` (2077) `anyOf` Public/Private | — | One endpoint, two shapes depending on context/`prefer` → **UNCLEAR** which is returned when. |
| **Wallet** | — | `v2` module (`v2_balance`, `v2_history`, `spend_credit_v2_…`) | Only one version exposed (v2). |
| **Shipping** | — | Profiles/zones model (`/v1/shipping/profiles*`, `profile-strategy.profiles_combine_type` 1/2/3) + carrier model (`vendor-carriers`, `carrier-rates`) | Both live under the same tag; `vendor.shipping_version` on the vendor suggests versioned shipping behaviour. Buyer-side quote missing for both. |
| **Banking vs Wallet** | `Banking` tag: bank card / SHEBA registration with OTP (2469–2703) | `Wallet` tag (5702–6010) | Banking is for payout/settlement accounts, **not** for paying. |

---

## 5. Project environment

### 5.1 Existing files

The project folder `C:\Users\Amirhossein\Desktop\agent task1` contains **exactly one file**:

| File | Size | Role |
|---|---|---|
| `openai_document.json` | 979,764 bytes | The OpenAPI 3.1.0 source document (the only input) |
| `API_REPORT.md` | this file | Deliverable produced by this analysis |

There are **no** source files, tests, scripts, notebooks, README, license, Dockerfile, CI config, or lock files.

### 5.2 Language / framework

**NOT FOUND** — no application code, no `package.json`, `requirements.txt`, `pyproject.toml`, `go.mod`, `Cargo.toml`, `composer.json`, `*.csproj`, or any other project manifest exists. The stack for the shopping agent is not yet chosen.

### 5.3 SDKs and dependencies

**NOT FOUND** — no SDKs, client libraries, or dependencies are declared or vendored in the project. The document does not name an official Basalam SDK either (it is a raw OpenAPI 3.1 document; a client could be generated from it, but none is present).

### 5.4 Configuration, environment variables, credentials, live check

| Item | Status |
|---|---|
| Config files (`.env`, `.env.*`, `config.*`, `settings.*`, `*.ini`, `*.yaml`, `*.toml`) | **NOT FOUND** — none in the project |
| Environment variable **names** used by the project | **NOT FOUND** — no config exists to read names from |
| Environment variable names mentioned by the API document | **NOT FOUND** — the document does not reference any environment variables |
| Credentials already configured (bearer token, API key, `X-Gateway-Secret`, Basalam account) | **NOT FOUND** — none present; no secrets were printed, stored, or transmitted during this analysis |
| **Live read-only check** | **SKIPPED** — per instructions, the live check is only performed if credentials are already configured in the project; none are. **Zero HTTP requests were made** against `https://openapi.basalam.com`. All statements in this report come from static analysis of `openai_document.json`. |

**Tooling observed on the machine** (environment, not project configuration): Node.js `v22.15.1`, Python `3.13.3`, Windows PowerShell `5.1.19041.6456`. Analysis scripts were run from the OS temp directory only; nothing was added to the project except this report.

**If credentials are supplied later — proposed 5-call read-only probe (not executed):**

| # | Call | Purpose | Read-only? |
|---|---|---|---|
| 1 | `POST /v1/products/search` `{"q":"هدفون","rows":3}` | Confirm the undocumented search response shape (IDs, price unit, rating, stock, shipping hints) | Yes (search) |
| 2 | `GET /v1/products?product_title=هدفون&per_page=3` | Confirm list envelope + `PublicProductListItemResponse` fields | Yes |
| 3 | `GET /v1/products/{id}` (id from call 1/2) | Confirm `ReadProductResponse`, variant stock, price unit vs storefront | Yes |
| 4 | `GET /v1/users/me` (with the provided bearer token) | Confirm token validity and `id` used as `user_id` | Yes |
| 5 | `POST /v1/users/{user_id}/balance` `{"filters":[{"cash":true,"settleable":true,"vendor":false,"customer":true,"gold":false,"salam_tamin":false}]}` | Confirm wallet balance unit/array semantics | Yes (read) |

No create/update/pay/cancel call should be made until the gaps in §6 are resolved.

---

## 6. Gaps, risks, and open questions

### 6.1 Capability gap summary

| # | Needed capability | Status in document |
|---|---|---|
| 1 | Login / token issuance (OTP-login, refresh, revoke) | **NOT FOUND** — only post-login mobile/identity verification endpoints exist |
| 2 | Add to cart / update quantity / remove item | **NOT FOUND** — only read-only `GET /v1/baskets` and product status |
| 3 | Apply coupon to basket | **NOT FOUND** |
| 4 | Checkout: create order / invoice from basket | **NOT FOUND** |
| 5 | Buyer shipping-cost quote / selectable shipping methods for a cart | **NOT FOUND** — only per-product zone info and post-order `shipping_cost` |
| 6 | Buyer address book (list/create/update/delete addresses) | **NOT FOUND** — only order address snapshot and vendor addresses |
| 7 | Wallet payment of a shopping invoice | **NOT DOCUMENTED / UNCLEAR** — `pay_drivers` names unknown; `expenses` is a generic spend API not documented for invoices |
| 8 | Payment result shape / redirect URL / callback contract | **UNCLEAR** — `POST …/payments` returns `{}`; callbacks undocumented |
| 9 | Order cancellation / return / refund initiation | **NOT FOUND** — states exist, no API to trigger |
| 10 | Product reviews list / create review | **NOT FOUND** — only aggregate `rating` and `review_count` |
| 11 | Recommendations / similar products / autocomplete / image search | **NOT FOUND** |
| 12 | Product search response schema | **UNCLEAR** — `{}` |
| 13 | Currency unit for product, order, wallet amounts | **NOT FOUND** |
| 14 | Rate limits / quotas | **NOT FOUND** |
| 15 | Sandbox / test environment | **NOT FOUND** — production only |
| 16 | Idempotency / duplicate-payment protection | **NOT FOUND** for invoice payments (only Appstore `reference_id` uniqueness) |
| 17 | Dedicated stock/inventory endpoint | **NOT FOUND** (stock available on product detail/list) |
| 18 | Order-status webhook events for buyers | **UNCLEAR** — webhook event catalog endpoint exists but event names are not in the document |

### 6.2 Risks

| Risk | Severity | Detail & mitigation |
|---|---|---|
| **Cannot complete a purchase end-to-end** | Critical | Cart mutation, checkout, and wallet-payment details are absent. The agent can only *assist* (search, compare, inspect, read invoices/orders, possibly initiate payment). Mitigation: scope phase 1 as a research/assistant agent; confirm with Basalam whether buyer APIs exist outside this "filtered" document. |
| **10× money errors (Rial vs Toman)** | Critical | Product/order/wallet units undocumented; shipping config is Toman; Appstore is Rial. Mitigation: do not label units in UI until confirmed by Basalam or a live probe; centralize a currency module with an explicit `unitConfirmed` flag; never mix shipping-config Toman values with order amounts. |
| **Double payment** | High | No idempotency key on `POST /v1/invoices/{invoice_id}/payments`; no documented rejection of duplicate payment. Mitigation: local attempt log, state re-read before retry, explicit user confirmation, never blind-retry on timeout. |
| **Wrong wallet API use** | High | `POST /v1/users/{user_id}/expenses` (Spend Credit) will debit the user's wallet against an arbitrary `reference_id`; it is **not** documented as invoice payment. Calling it to "pay" an order could take money without settling the order. Mitigation: do not call it; treat as out of scope until Basalam confirms. |
| **Auth ambiguity (`security=null` on 129/167 ops)** | High | Key buyer endpoints (orders, baskets, invoices, shipping-info) declare no security, yet the v3 order descriptions require a user scope and return 401/403. Whether a bearer token is accepted/required and in what header for those ops is **UNCLEAR**. Mitigation: always send `Authorization: Bearer <token>` on user-data calls; treat 401/403 as auth errors; verify with Basalam. |
| **Production-only testing** | High | No sandbox. Any write call (payment, wallet spend, profile change) hits production and involves real money. Mitigation: no write calls until the flow is confirmed; prefer read-only calls; use test accounts only if Basalam provides them. |
| **Search unusable as documented** | Medium | `POST /v1/products/search` has no response schema, and its filter units (`minPrice`, `maxPrice`, `freeShipping`, `sameCity`, `slug`, `groupId`) are undocumented. Mitigation: use `GET /v2/products` with `product_title` as fallback; confirm search shape via one read-only probe. |
| **PII exposure** | Medium | Responses contain `mobile`, `national_code`, `birthday`, `email`, bank card/SHEBA, full recipient address (`RecipientOrderResponse`), vendor owner info. Mitigation: redact/mask in logs and LLM context; never persist; comply with data-minimization. |
| **Rate limits unknown** | Medium | No 429 or quota documented. Mitigation: client-side throttling, exponential backoff on 5xx, cache product/category data. |
| **No cancellation path** | Medium | If a user changes their mind after payment, the agent cannot cancel; must direct the user to Basalam support/app. |
| **Vendor/admin endpoints in the same document** | Medium | Many endpoints mutate products, discounts, shipping profiles, bank accounts, and vendor parcels with **no security declared**. Mitigation: allow-list endpoints in the agent; never expose vendor/admin operations to the shopping agent. |
| **Undocumented `prefer` header semantics** | Low | `prefer: return=minimal` (default) vs `return=full` (vendor-carriers) and Public/Private/Entity `anyOf` shapes. Mitigation: parse defensively (optional fields), request minimal by default. |
| **Persian text / HTML in descriptions** | Low | Some descriptions contain HTML and Persian Markdown tables; display strings such as parcel status `title` are Persian already. Mitigation: use `title` values for user-facing labels; keep a local translation map keyed by status code. |

### 6.3 Open questions (for Basalam / product owner)

1. **Buyer authentication:** how does a third-party agent obtain and refresh a user bearer token (OAuth2? API key per user? partner program)? Which scopes exist and how are they granted?
2. **Security declarations:** why do baskets, invoices, payments, customer-orders, and shipping-info declare no `security`? Is `Authorization: Bearer <token>` accepted/required on them?
3. **Cart & checkout:** are there buyer endpoints to add/update/remove basket items, apply coupons, set address/shipping method, and create an order/invoice that are omitted from this "filtered" document? If not, is there a partner/deep-link flow (e.g., a URL that opens the Basalam app with a product/variant pre-filled)?
4. **Wallet payment:** how should an agent pay an invoice with wallet balance? Is there a wallet `pay_driver` name for `POST /v1/invoices/{invoice_id}/payments`? What are the allowed `pay_drivers` keys and `option_code` values, and what does the `200` response contain (redirect URL? payment id? status?)?
5. **Payment callback:** who calls `GET`/`POST /v1/payments/{payment_id}/callbacks?callback=…` — the gateway or the client? What is `callback` (a URL, a token, a base64 payload)? Is there signature verification? Is it idempotent?
6. **Duplicate payment:** is a second `POST /v1/invoices/{invoice_id}/payments` for a paid invoice rejected? Is an idempotency key supported?
7. **Currency:** for `product.price`, `primary_price`, `variants[].price`, order `amount`, `shipping_cost`, wallet balance/transactions — Rial or Toman? Same question for `vendor.free_shipping_to_iran`, `free_shipping_to_same_city`, and `shipping-info.free_shipping_zones[].threshold`.
8. **Search:** what is the response schema of `POST /v1/products/search`? Units and allowed values for `filters.minPrice`, `maxPrice`, `freeShipping`, `sameCity`, `slug`, `groupId`? Is `rows` capped?
9. **`GET /v1/baskets` / `…/products/{product_id}/status`:** what do they return, and are they intended for third-party buyers?
10. **Addresses:** is there a buyer address-book API (list/create/select) for checkout?
11. **Shipping quote:** is there a buyer-facing shipping-cost/delivery-time quote endpoint by destination and basket? Can `shipping-info` zones be resolved to costs for a location from `/v1/shipping/locations`?
12. **Order lifecycle:** how can a buyer cancel an order or request a return/refund via API? Which webhook events exist for order/parcel status changes (list of event ids from `GET /v1/webhooks/events`)?
13. **Reviews:** is there a read API for product/vendor reviews (not just counts)?
14. **Wallet:** what is the unit and ordering of `POST /v1/users/{user_id}/balance` results? Is `{user_id}` the `id` returned by `GET /v1/users/me`? What does `POST …/expenses` do to an order (if anything), and is `reference_id` unique per user?
15. **Rate limits, quotas, and sandbox:** what are the limits, and is there a test environment or test accounts for integration?
16. **`prefer` header:** what values are supported (`return=minimal`, `return=full`, others), and when do list endpoints return Public vs Private vs Entity shapes?
17. **Legacy vs v3 orders:** is the legacy `Order` v2 tag (`/v1/baskets`, `/v1/invoices/*`) the intended API for third-party checkout, or is there a newer replacement not included in this document?
18. **Appstore Payment scope:** confirm it is strictly for app/plan payments and not usable for shopping-cart invoices.

---

## Appendix A — Complete endpoint inventory (all 167 operations, with JSON line numbers)

Sorted by JSON line number. `line N` = 1-based line in `openai_document.json` where the path key `"/path": {` is declared (all methods of a path share the line). Auth = security declared on the operation (`—` = none declared; no global security exists). For detailed cards see §2; vendor-side/admin groups are summarized in §2.12–2.13.

| Line | Method | Path | Tag | Auth declared | Summary |
|---:|---|---|---|---|---|
| 9 | GET | `/v1/users/me` | User | HTTPBearer | Me |
| 60 | POST | `/v1/users/{user_id}/mobile-verification-requests` | User | — (none declared) | Confirm Current User Mobile Request |
| 105 | POST | `/v1/users/{user_id}/mobile-verification-confirmations` | User | — (none declared) | Confirm Current User Mobile Confirm |
| 160 | POST | `/v1/users/{user_id}/mobile-change-requests` | User | — (none declared) | Change User Mobile Request |
| 215 | POST | `/v1/users/{user_id}/mobile-change-confirmations` | User | — (none declared) | Change User Mobile Confirm |
| 270 | PATCH | `/v1/users/{user_id}/verification-requests` | User | — (none declared) | User Verification Request |
| 325 | GET | `/v1/products/{product_id}` | Product | — (none declared) | Read Product |
| 325 | PATCH | `/v1/products/{product_id}` | Product | — (none declared) | Patch Update Product |
| 440 | GET | `/v1/products` | Product | — (none declared) | Read Products List |
| 701 | GET | `/v2/products` | Product | — (none declared) | Read Products Cursor List |
| 980 | PATCH | `/v1/products/{product_id}/variations/{variation_id}` | Product | — (none declared) | Patch Update Product Variation |
| 1044 | GET | `/v1/products/{product_id}/shelves` | Product | — (none declared) | Read Product Shelves |
| 1093 | GET | `/v1/vendors/{vendor_id}/batch-jobs` | Product | — (none declared) | Read Vendor Bulk Action Requests |
| 1093 | POST | `/v1/vendors/{vendor_id}/batch-jobs` | Product | — (none declared) | Create Vendor Bulk Action Request |
| 1211 | GET | `/v1/vendors/{vendor_id}/batch-jobs/count` | Product | — (none declared) | Vendor Bulk Action Counts |
| 1256 | GET | `/v1/batch-jobs/{job_id}/failed-items` | Product | — (none declared) | Read Unsuccessful Products In Bulk Action |
| 1321 | GET | `/v1/vendors/{vendor_id}/products` | Product | — (none declared) | Read Vendor Products |
| 1321 | POST | `/v1/vendors/{vendor_id}/products` | Product | — (none declared) | Create Product |
| 1786 | PATCH | `/v1/vendors/{vendor_id}/products/batch-updates` | Product | — (none declared) | Batch Update |
| 1855 | GET | `/v1/products/{product_id}/price-history` | Product | — (none declared) | Read Product Price History |
| 1934 | POST | `/v1/products/{product_id}/reminders` | Product | — (none declared) | Create Product Reminder |
| 1934 | DELETE | `/v1/products/{product_id}/reminders` | Product | — (none declared) | Delete Product Reminder |
| 2022 | POST | `/v1/users/{user_id}/vendors` | Vendor | — (none declared) | Create Vendor |
| 2077 | GET | `/v1/vendors/{vendor_id}` | Vendor | — (none declared) | Read Vendor |
| 2077 | PATCH | `/v1/vendors/{vendor_id}` | Vendor | — (none declared) | Update Vendor |
| 2200 | PATCH | `/v1/vendors/{vendor_id}/status` | Vendor | — (none declared) | Update Vendor |
| 2255 | POST | `/v1/vendors/{vendor_id}/mobile-change-requests` | Vendor | — (none declared) | Change Vendor Mobile Request |
| 2310 | POST | `/v1/vendors/{vendor_id}/mobile-change-confirmations` | Vendor | — (none declared) | Change Vendor Mobile Confirm |
| 2365 | POST | `/v1/vendors/{vendor_id}/discounts` | Discount | — (none declared) | Create Vendor Discount |
| 2365 | DELETE | `/v1/vendors/{vendor_id}/discounts` | Discount | — (none declared) | Delete Vendor Discount |
| 2469 | GET | `/v1/users/{user_id}/bank-accounts` | Banking | — (none declared) | Read User Card List |
| 2469 | POST | `/v1/users/{user_id}/bank-accounts` | Banking | — (none declared) | Create User Bank Information |
| 2597 | POST | `/v1/users/{user_id}/bank-accounts/verify-otp` | Banking | — (none declared) | Verify Bank Information Otp |
| 2650 | POST | `/v1/users/{user_id}/bank-accounts/verify` | Banking | — (none declared) | Verify Bank Information |
| 2703 | PATCH | `/v1/users/{user_id}/bank-accounts/{bank_account_id}` | Banking | — (none declared) | Update Bank Information |
| 2703 | DELETE | `/v1/users/{user_id}/bank-accounts/{bank_account_id}` | Banking | — (none declared) | Update Bank Information |
| 2814 | GET | `/v1/categories/{category_id}/attributes` | Category | — (none declared) | Read Category Attribute |
| 2908 | GET | `/v1/categories` | Category | — (none declared) | Read Categories |
| 2932 | GET | `/v1/categories/{category_id}` | Category | — (none declared) | Read Category |
| 2977 | POST | `/v1/shelves` | Shelve | — (none declared) | Create Shelve |
| 3019 | PUT | `/v1/shelves/{shelve_id}` | Shelve | — (none declared) | Update Shelve |
| 3019 | DELETE | `/v1/shelves/{shelve_id}` | Shelve | — (none declared) | Delete Shelve |
| 3113 | GET | `/v1/shelves/{shelve_id}/products` | Shelve | — (none declared) | Products List Shelve |
| 3113 | PUT | `/v1/shelves/{shelve_id}/products` | Shelve | — (none declared) | Update Shelve Products |
| 3223 | DELETE | `/v1/shelves/{shelve_id}/products/{product_id}` | Shelve | — (none declared) | Delete Product |
| 3283 | POST | `/v1/products/search` | Search | — (none declared) | Product Search |
| 3325 | GET | `/v1/webhooks/services` | Webhook | Authorization | Get Services |
| 3325 | POST | `/v1/webhooks/services` | Webhook | Authorization | Create Service |
| 3395 | GET | `/v1/webhooks` | Webhook | Authorization | Get Webhooks |
| 3395 | POST | `/v1/webhooks` | Webhook | Authorization | Create Webhook |
| 3509 | PATCH | `/v1/webhooks/{webhook_id}` | Webhook | Authorization | Update Webhook |
| 3509 | DELETE | `/v1/webhooks/{webhook_id}` | Webhook | Authorization | Delete Webhook |
| 3611 | GET | `/v1/webhooks/events` | Webhook | Authorization | Get Webhooks Events |
| 3637 | GET | `/v1/webhooks/customers` | Webhook | Authorization | Get Webhook Customers |
| 3725 | GET | `/v1/webhooks/{webhook_id}/logs` | Webhook | Authorization | Webhook Logs |
| 3806 | GET | `/v1/customers/webhooks` | Webhook | Authorization | Customer Webhooks Registered On |
| 3806 | POST | `/v1/customers/webhooks` | Webhook | Authorization | Customer Register On Webhook |
| 3806 | DELETE | `/v1/customers/webhooks` | Webhook | Authorization | Customer Unregister From Webhook |
| 3983 | GET | `/v1/baskets` | Order | — (none declared) | Get Active Basket |
| 4038 | GET | `/v1/baskets/products/{product_id}/status` | Order | — (none declared) | Get Product Variation Status |
| 4078 | POST | `/v1/invoices/{invoice_id}/payments` | Order | — (none declared) | Create Payment |
| 4128 | GET | `/v1/invoices/payable` | Order | — (none declared) | Get Payable Invoices |
| 4177 | GET | `/v1/invoices/unpaid` | Order | — (none declared) | Get Payable Invoices |
| 4258 | GET | `/v1/payments/{payment_id}/callbacks` | Order | — (none declared) | Payment Callback |
| 4258 | POST | `/v1/payments/{payment_id}/callbacks` | Order | — (none declared) | Payment Callback |
| 4354 | GET | `/v1/customer-orders` | OrderProcessing | — (none declared) | لیست سفارشات مشتری |
| 4654 | GET | `/v1/customer-orders/{order_id}` | OrderProcessing | — (none declared) | جزئیات کامل یک سفارش |
| 4717 | GET | `/v1/customer-orders/items` | OrderProcessing | — (none declared) | لیست آیتم های مشتری |
| 4924 | GET | `/v1/customer-orders/items/{item_id}` | OrderProcessing | — (none declared) | جزئیات کامل یک آیتم سفارش |
| 4987 | GET | `/v1/vendor-parcels` | OrderProcessing | — (none declared) | لیست سفارش های غرفه دار |
| 5244 | GET | `/v1/vendor-parcels/{parcel_id}` | OrderProcessing | — (none declared) | جزئیات کامل یک سفارش |
| 5307 | GET | `/v1/orders/stats` | OrderProcessing | — (none declared) | تعداد سفارشات |
| 5433 | GET | `/v1/customer-orders/{order_id}/parcel-hints` | OrderProcessing | — (none declared) | اطلاعات کمکی سفارش |
| 5496 | POST | `/v1/vendor-parcels/{parcel_id}/set-posted` | OrderProcessing | — (none declared) | تایید ارسال |
| 5569 | POST | `/v1/vendor-parcels/{parcel_id}/set-preparation` | OrderProcessing | — (none declared) | تایید سفارش |
| 5632 | GET | `/v1/vendors/me/addresses` | OrderProcessing | — (none declared) | لیست آدرس های غرفه |
| 5702 | POST | `/v1/users/{user_id}/balance` | Wallet | HTTPBearer | V2 Balance |
| 5763 | GET | `/v1/users/{user_id}/transactions` | Wallet | HTTPBearer | V2 History |
| 5833 | POST | `/v1/users/{user_id}/expenses` | Wallet | HTTPBearer | Spend Credit |
| 5890 | GET | `/v1/users/{user_id}/expenses/{expense_id}` | Wallet | HTTPBearer | Show Spend |
| 5890 | DELETE | `/v1/users/{user_id}/expenses/{expense_id}` | Wallet | HTTPBearer | Rollback Spend |
| 6010 | GET | `/v1/users/{user_id}/expenses/by-ref/{reason_id}/{reference_id}` | Wallet | HTTPBearer | Show Spend By Ref Reason |
| 6010 | DELETE | `/v1/users/{user_id}/expenses/by-ref/{reason_id}/{reference_id}` | Wallet | HTTPBearer | Rollback Spend By Ref Reason |
| 6139 | POST | `/v1/files` | Upload | — (none declared) | Create File |
| 6202 | GET | `/v1/chats/{chat_id}/messages` | Chat | — (none declared) | Get Messages |
| 6202 | POST | `/v1/chats/{chat_id}/messages` | Chat | — (none declared) | Send Message |
| 6407 | PATCH | `/v1/chats/messages` | Chat | — (none declared) | Edit Message |
| 6407 | DELETE | `/v1/chats/messages` | Chat | — (none declared) | Delete Message |
| 6505 | GET | `/v1/chats` | Chat | — (none declared) | Get Chats |
| 6505 | POST | `/v1/chats` | Chat | — (none declared) | Get Or Create Private Chat |
| 6505 | DELETE | `/v1/chats` | Chat | — (none declared) | Delete Chats |
| 6727 | POST | `/v1/chats/messages/forward` | Chat | — (none declared) | Send Forward Message |
| 6796 | GET | `/v1/chats/unseen-count` | Chat | — (none declared) | Get Unseen Chat Count |
| 6817 | GET | `/v1/bots/{token}/getMe` | Chatbot | — (none declared) | Get Me |
| 6817 | POST | `/v1/bots/{token}/getMe` | Chatbot | — (none declared) | Get Me |
| 6903 | GET | `/v1/bots/{token}/getWebhookInfo` | Chatbot | — (none declared) | Get Webhook Info |
| 6903 | POST | `/v1/bots/{token}/getWebhookInfo` | Chatbot | — (none declared) | Get Webhook Info |
| 6989 | GET | `/v1/bots/{token}/deleteWebhook` | Chatbot | — (none declared) | Delete Webhook |
| 6989 | POST | `/v1/bots/{token}/deleteWebhook` | Chatbot | — (none declared) | Delete Webhook |
| 6989 | DELETE | `/v1/bots/{token}/deleteWebhook` | Chatbot | — (none declared) | Delete Webhook |
| 7117 | GET | `/v1/bots/{token}/logOut` | Chatbot | — (none declared) | Log Out |
| 7117 | POST | `/v1/bots/{token}/logOut` | Chatbot | — (none declared) | Log Out |
| 7203 | GET | `/v1/users/me/stories` | Story | — (none declared) | My Stories V3 |
| 7310 | POST | `/v1/stories` | Story | — (none declared) | Create Story |
| 7385 | GET | `/v1/stories/discovery` | Story | — (none declared) | Discovery |
| 7541 | POST | `/v1/reels` | Story | — (none declared) | Create Reel |
| 7616 | GET | `/v1/users/me/reels` | Story | — (none declared) | My Reels |
| 7726 | GET | `/v1/users/{user_id}/reels` | Story | — (none declared) | Get User Reels |
| 7819 | PUT | `/v1/reels/{reel_id}` | Story | — (none declared) | Update Reel |
| 7819 | DELETE | `/v1/reels/{reel_id}` | Story | — (none declared) | Delete Reel |
| 7975 | POST | `/v1/reels/{reel_id}/likes` | Story | — (none declared) | Like Reel |
| 8057 | GET | `/v1/reels/discovery` | Story | — (none declared) | Reels Discovery |
| 8178 | GET | `/v1/reels/search` | Story | — (none declared) | Search |
| 8272 | GET | `/v1/reels/categories` | Story | — (none declared) | Get Active Categories Tree |
| 8325 | GET | `/v1/feeds/hashtags` | Story | — (none declared) | Hashtag Feed |
| 8419 | GET | `/v1/shipping/profiles` | Shipping | — (none declared) | Read Vendor Profiles |
| 8419 | POST | `/v1/shipping/profiles` | Shipping | — (none declared) | Create Profile |
| 8549 | GET | `/v1/shipping/profiles/{profile_id}` | Shipping | — (none declared) | Get Profile |
| 8549 | PATCH | `/v1/shipping/profiles/{profile_id}` | Shipping | — (none declared) | Update Profile |
| 8549 | DELETE | `/v1/shipping/profiles/{profile_id}` | Shipping | — (none declared) | Delete Profile |
| 8690 | GET | `/v1/shipping/profiles/{profile_id}/zones` | Shipping | — (none declared) | Read Profile Zones |
| 8690 | POST | `/v1/shipping/profiles/{profile_id}/zones` | Shipping | — (none declared) | Create Profile Zone |
| 8826 | GET | `/v1/shipping/profiles/{profile_id}/zones/unrecovered-locations` | Shipping | — (none declared) | Read Profile Uncovered Locations |
| 8871 | GET | `/v1/shipping/profiles/{profile_id}/products` | Shipping | — (none declared) | Get Profile Products |
| 8871 | POST | `/v1/shipping/profiles/{profile_id}/products` | Shipping | — (none declared) | Create Profile Products |
| 9119 | GET | `/v1/shipping/zones/{zone_id}` | Shipping | — (none declared) | Get Zone |
| 9119 | PATCH | `/v1/shipping/zones/{zone_id}` | Shipping | — (none declared) | Update Zone |
| 9119 | DELETE | `/v1/shipping/zones/{zone_id}` | Shipping | — (none declared) | Delete Zone |
| 9260 | GET | `/v1/shipping/zones/{zone_id}/carrier-rates` | Shipping | — (none declared) | Read Zone Carriers |
| 9260 | POST | `/v1/shipping/zones/{zone_id}/carrier-rates` | Shipping | — (none declared) | Create Zone Carrier Rate |
| 9394 | GET | `/v1/shipping/zones/{zone_id}/own-rates` | Shipping | — (none declared) | Read Zone Own Rates |
| 9394 | POST | `/v1/shipping/zones/{zone_id}/own-rates` | Shipping | — (none declared) | Create Zone Own Rates |
| 9528 | GET | `/v1/shipping/own-rates/delivery-estimates` | Shipping | — (none declared) | Get Delivery Estimates |
| 9580 | GET | `/v1/shipping/own-rates/{own_rate_id}` | Shipping | — (none declared) | Get Own Rate |
| 9580 | PUT | `/v1/shipping/own-rates/{own_rate_id}` | Shipping | — (none declared) | Update Own Rates |
| 9580 | DELETE | `/v1/shipping/own-rates/{own_rate_id}` | Shipping | — (none declared) | Delete Own Rate |
| 9719 | GET | `/v1/shipping/vendor-carriers` | Shipping | — (none declared) | Read Vendor Carriers |
| 9811 | GET | `/v1/shipping/carrier-rates/{carrier_rate_id}` | Shipping | — (none declared) | Get Carrier Rate |
| 9811 | PATCH | `/v1/shipping/carrier-rates/{carrier_rate_id}` | Shipping | — (none declared) | Update Carrier Rate |
| 9811 | DELETE | `/v1/shipping/carrier-rates/{carrier_rate_id}` | Shipping | — (none declared) | Delete Carrier Rate |
| 9952 | GET | `/v1/shipping/profile-products` | Shipping | — (none declared) | Read Profile Products |
| 10139 | DELETE | `/v1/shipping/profile-products/{product_id}` | Shipping | — (none declared) | Delete Profile Product |
| 10183 | GET | `/v1/shipping/profile-products/{product_id}/free-shipping-rules` | Shipping | — (none declared) | دریافت تنظیمات ارسال رایگان محصول |
| 10228 | PATCH | `/v1/shipping/profile-products/free-shipping-rules` | Shipping | — (none declared) | بروزرسانی دسته‌ای قوانین ارسال رایگان محصولات |
| 10270 | GET | `/v1/shipping/profile-products/{product_id}/shipping-info` | Shipping | — (none declared) | Get Product Shipping Info |
| 10314 | GET | `/v1/shipping/locations` | Shipping | — (none declared) | Read Locations |
| 10335 | GET | `/v1/shipping/profile-strategy` | Shipping | — (none declared) | Read Profile Strategy |
| 10335 | PUT | `/v1/shipping/profile-strategy` | Shipping | — (none declared) | Create Profile Strategy |
| 10427 | GET | `/v1/pay/methods` | Appstore Payment | APIKeyHeader | لیست روش‌های پرداخت |
| 10492 | GET | `/v1/pay/transactions` | Appstore Payment | APIKeyHeader | تاریخچه تراکنشات |
| 10620 | GET | `/v1/pay/transactions/unverified` | Appstore Payment | APIKeyHeader | تراکنشات تایید نشده |
| 10700 | GET | `/v1/pay/transactions/{hash_id}/inquiry` | Appstore Payment | APIKeyHeader | استعلام وضعیت تراکنش |
| 10766 | POST | `/v1/pay/transactions/{hash_id}/verify` | Appstore Payment | APIKeyHeader | تایید دستی تراکنش |
| 10832 | POST | `/v1/pay/pre-transactions` | Appstore Payment | APIKeyHeader | ایجاد پیش‌تراکنش |
| 10899 | GET | `/v1/plans` | Appstore Payment | Authorization | لیست پلن‌های من |
| 10926 | GET | `/v1/plans/subscriptions` | Appstore Payment | Authorization | اشتراک‌های پلن‌های من |
| 11046 | GET | `/v1/plans/subscriptions/{subscription_id}` | Appstore Payment | Authorization | جزئیات اشتراک فروخته‌شده |
| 11094 | PATCH | `/v1/plans/subscriptions/{subscription_id}/extend` | Appstore Payment | Authorization | افزایش زمان انقضای اشتراک |
| 11152 | PATCH | `/v1/plans/subscriptions/{subscription_id}/disable-auto-renew` | Appstore Payment | Authorization | خاموش‌کردن تمدید خودکار اشتراک |
| 11200 | GET | `/v1/discount-codes` | Appstore Payment | Authorization | لیست کدهای تخفیف |
| 11200 | POST | `/v1/discount-codes` | Appstore Payment | Authorization | ایجاد کد تخفیف |
| 11302 | GET | `/v1/discount-codes/{discount_code_id}` | Appstore Payment | Authorization | جزئیات کد تخفیف |
| 11302 | PATCH | `/v1/discount-codes/{discount_code_id}` | Appstore Payment | Authorization | ویرایش کد تخفیف |
| 11302 | DELETE | `/v1/discount-codes/{discount_code_id}` | Appstore Payment | Authorization | حذف کد تخفیف |
| 11452 | POST | `/v1/discount-codes/{discount_code_id}/activate` | Appstore Payment | Authorization | فعال کردن کد تخفیف |
| 11500 | POST | `/v1/discount-codes/{discount_code_id}/deactivate` | Appstore Payment | Authorization | غیرفعال کردن کد تخفیف |
| 11548 | POST | `/v1/users/{user_id}/vendor-stats` | Explore | — (none declared) | آمار بازدید و فروش غرفه |

**Counts by method:** GET 80, POST 47, PATCH 16, DELETE 19, PUT 5. **Counts by declared security:** none 129, `Authorization` 24, `HTTPBearer` 8, `APIKeyHeader` 6. **Paths:** 122. **Operations:** 167. **Component schemas:** 403.

---

## Appendix B — Schema quick reference

Selected schemas most relevant to the shopping agent (names as in `components.schemas`; `*` = required; `|null` = nullable). For the full 403 schemas see the source JSON.

### B.1 Product

| Schema | Fields |
|---|---|
| `core_a74ad8_ReadProductResponse` (detail, `GET /v1/products/{product_id}`) | `id*, title*, summary, description, sku, barcode, created_at, updated_at, view_count, revision, status_changes[], kalabarg, price, primary_price, discount (object), unit_quantity, unit_type, is_wholesale, is_service_variation, photo, photos[], video, status {name, value, description}, is_saleable, is_showable, is_available, can_add_to_cart, published, is_product_for_revision, allow_category_change, inventory*, has_selectable_variation, variants[] (VariantResponse), variants_selected_index, rating, review_count, category (CategoryResponse), category_list[] (CategoryListResponse), navigation (NavigationResponse), attribute_groups[] (AttributeGroupResponse), attributes[] (NewAttributeResponse {id, key, value}), shipping_area[] (CityResponse), packaged_weight, net_weight*, net_weight_decimal, preparation_day, is_free_shipping, shipping_data (ShippingDataResponse), free_shipping (FreeShippingResponse), location_deployment, vendor (v4 PublicVendorResponse), packaging_dimensions {height, length, width}` |
| `core_a74ad8_VariantResponse` | `id*, price, primary_price, stock*, order, properties[] {property: {id, title, type}, value: {id, title, value, order}}, sku, discount` |
| `core_a74ad8_PublicProductListItemResponse` | `id, title, price, photo, photos, video, status, vendor, summary, category, inventory, net_weight, created_at, updated_at, description, primary_price, packaged_weight, preparation_day, net_weight_decimal, location_deployment, url, published, review_count, rating, sales_count, view_count, can_add_to_cart, has_variation, discount, unit_quantity, unit_type, is_set_for_reminder, sku` (33 fields) |
| `core_a74ad8_PrivateProductListItemResponse` | public fields + `variants[]`, `shipping_area[]`, private `vendor` |
| `core_a74ad8_ProductEntityResponse` | `id*, title*, summary*, sn_page_id*, price*, status* (int), new_category_id*, inventory*, net_weight*, created_at*, updated_at*, accepted_at*, description*, primary_price*, packaged_weight*, preparation_day*, net_weight_decimal*, published*, location_deployment* (int), shipping_area (int[]), shipping_data, virtual, order, creation_tags, sales_count, unit_quantity, unit_type` |
| `core_a74ad8_VendorProductResponse` | `id*, category_id, title*, price*, photo*, status*, inventory*, primary_price, is_product_for_revision, revision, preparation_day, published, shipping_data, net_weight*, packaged_weight*, net_weight_decimal, variant[] (VariantResponse), unit_quantity, unit_type, sku, discount, is_wholesale` |
| `core_a74ad8_PhotoResponse` | `id*, original*, xs*, sm*, md*, lg*` |
| `core_a74ad8_VideoResponse` | `id*, url*, original*, thumbnail*, hls*, width*, height*, duration*` |
| `core_a74ad8_FreeShippingResponse` | `result*: boolean, meta_data: object|null` |
| `core_a74ad8_ProductShippingData` / `ShippingDataResponse` | `illegal_for_iran*: boolean, illegal_for_same_city*: boolean` |
| `core_a74ad8_CategoryLV12Response` | `id*, title*, max_preparation_days, children: CategoryLV12Response[]|null, unit_type: UnitTypeResponse|null` |
| `core_a74ad8_CategoryListResponse` | `id*, title*, slug*` |
| `core_a74ad8_CategoryResponse` | `id*, title*, placeholder, parent: CategoryResponse|null, unit_type_id: EnumResponse|null` |
| `core_a74ad8_AttributeGroupResponse` | `title*, attributes*: AttributeResponse[]` |
| `core_a74ad8_AttributeResponse` | `id*, unit, type: EnumResponse|null, title*, value, selected_values: AttributeValueResponse[]|null, required*` |
| `core_a74ad8_AttributeValueResponse` | `id*, title*, value*, attribute_id*, order, vendor_id` |
| `core_a74ad8_EnumResponse` | `{name, value, description}` (generic enum wrapper; exact fields per dump) |

### B.2 Vendor

| Schema | Fields |
|---|---|
| `core_a74ad8_api__responses__v4__vendor_response__PublicVendorResponse` | `id, identifier, title, logo, covers[], available_cities[] (CityResponse {name, value, province}), summary, status, city, category_type[], user (PublicUserResponse), is_active, notice, gallery[], product_count, free_shipping_to_iran, free_shipping_to_same_city, about_your_life, about_your_place, worth_buy, telegram_id, telegram_channel, instagram, eitaa, last_activity, created_at, elapsed_time_from_creation, score, video, shipping_methods[] (EnumResponse), product_sort_type, home_tab_settings[], shipping_version` |
| `core_a74ad8_PublicUserResponse` | `id, hash_id, username, name, avatar, marked_type, user_follower_count, user_following_count, gender, bio, city, created_at, last_activity, referral_journey_enum, is_banned_in_social, ban_user, pro_enabled, vendor` |
| Private vendor (inline `anyOf` of `GET /v1/vendors/{vendor_id}`) | public fields + `mobile, address, sheba_number, sheba_owner, sheba_bank, sheba_verified, credit_card_number, postal_code, licenses[], preparation_day_request_documents[], email, secondary_tel, is_mentor, sign_up_journey_state, sign_up_journey_is_done, info_verification_status, referrer_user, activated_at, legal_data, geo_location` |

### B.3 Order (v3) / Wallet

| Schema | Fields |
|---|---|
| `OrderSummaryResponse` (`GET /v1/customer-orders`) | `id*, hash_id*, amount_drivers* {gateway*, credit*, salampay*, other*, total*, other_drivers_detail*}, amount*, has_credit*, bnpl_amount*, installment_amount*, coupon_discount*, credit_amount*, paid_at*, coupon_code*, created_at*, customer* {recipient, city, user}, parcels*: ParcelOfOrderSummaryResponse[], have_pro_discount*` |
| `ParcelOfOrderSummaryResponse` | `id*, total_items_price*, created_at*, updated_at*, estimate_send_at, status: {id, title}|null, shipping_method* {current{id,title}, default{id,title}}, vendor*: VendorResponse2, items*` |
| `OrderResponse` (`GET /v1/customer-orders/{order_id}`) | summary fields + `coupon: CouponResponse|null, coupons: InvoiceCouponResponse[]|null, service_fee, pro_subscription_id, pro_subscription_amount, parcels*: ParcelOfOrderResponse[]` |
| `ParcelOfOrderResponse` | `id*, total_items_price*, estimate_send_at, created_at*, updated_at*, confirmed_at*, estimate_confirm* {confirm_at, confirm_hint}, send_at, estimate_send {send_at, send_hint}|null, estimated_delivery {min_day_at, max_day_at, hint, delivery_hint}|null, is_confirmed*, is_send_date*, is_delivered*, has_delay, delay_days*, shipping_cost*, shipping_method* {current, default}, is_freight_collect*, status, submitted_problems, order_note, vendor*, items*: ItemOfParcelResponse[], post_receipt: PostReceiptResponse|null` |
| `ItemOfParcelResponse` | `id*, title*, quantity*, net_weight, weight*, price*, last_item_status: ItemStatusResponse|null, max_refund_amount* (number), product* {id, name, category_id, photos[]}, variation: {id, properties[]}|null` |
| `ItemStatusResponse` | `id*, status* {id, title}, operator* {id, title}, description, created_at*, details: object|null` |
| `PostReceiptResponse` | `id*, tracking_code, final_post_cost, created_at*, updated_at*, tracking_link, phone_number, attachment, editable*, edited*` |
| `RecipientOrderResponse` | `name*, mobile, postal_code, postal_address, latitude, longitude, house_number, house_unit` |
| `CouponResponse` | `id*, code*, results*: CouponResultResponse[] {id*, title*, type, value*: any[]}` |
| `InvoiceCouponResponse` | `id, vendor_id, code, coupon_type, results[], title, title_condition, description, icon, is_collaborative, applied_amount, applied_vendor_product_discount, applied_vendor_delivery_discount, applied_basalam_product_discount, applied_basalam_delivery_discount, vendor_product_commitment, basalam_product_commitment, vendor_shipping_commitment, …` |
| `VendorAddressSummaryResponse` (`GET /v1/vendors/me/addresses`) | vendor address summary (see JSON line 5632 response schema) |
| `wallet_402c5a_HistoryItemResponse` | `time*, amount*, subtotal*, description*, main_reference_id*, reason: {id, description}|null, references*: {reference_type_id, reference_id, title, slug}[], related_credit, related_spend` |
| `SpendResponse` (`POST …/expenses`) | `id, created_at*, updated_at*, deleted_at, amount*, description, user_id*, client_id, reference_id*, reason, rollback_reason, items*: {id, amount, references[], credit}[], references*` |

### B.4 Payment / auth / errors

| Schema | Fields |
|---|---|
| `order_70a17f_api__request_models__create_payment_request_model__CreatePaymentRequestModel` | `pay_drivers*: map<string, PaymentDriver {amount*: int ≥0, option_code?: string 2–50}>, callback*: string, option_code?: string 2–50, national_id?: string, pay_for_pro_subscription: bool = false` |
| `order_70a17f_ValidationError` (legacy Order tag) | `location*: string, message*: string, type*: string` |
| `core_a74ad8_ValidationError` (FastAPI-style) | `loc*: (string\|integer)[], msg*: string, type*: string, input?, ctx?` |
| OrderProcessing error envelopes | `401 {http_status: 401, message: "Unauthorized", errors: AuthenticationErrors[]}`; `403 {http_status: 403, message: "Forbidden access.", errors: AuthorizationErrors[]}`; `422 {http_status: 422, message: "Unprocessable entity.", errors: ValidationErrors[]}` |
| Appstore `PreTransactionResource` | `hash_id, pay_url, order {amount, customer_fee, customer_fee_percentage, merchant_fee, merchant_fee_percentage, total_fee, total_amount}, expired_at, gateway, app, pay_methods[{id, title, driver, enabled}], suggested_payment_method, plan, discount` |
| Appstore `TransactionResource` | `id, hash_id, gateway_id, reference_id, amount (Rial), description, callback_url, user_id, mobile, methods_data[{id, amount}], status {id, title, slug}, pay_url (pending only), meta_data, fees[{fee_type: customer_fee\|merchant_fee, payer_id, …}], created_at` |
| `upload_76ee3d_FileResponse` | `id*, file_name*, file_name_alone*, path*, format, mime_type, type*, file_type* (int), width, height, size*, duration, url, urls*: map<string>, created_at*, creator_user_id*` |
| `shipping_31211b_NestedLocationResponse` | `id*, title*, parent_id*, concat_parents*, children*: NestedLocationResponse[]|null` |
| `shipping_31211b_PublicProductZonesResponse` | `product_id*, vendor_id*, shipping_zones*: {id, title}[], free_shipping_zones*: {id, title, threshold}[]` |
| `shipping_31211b_ZonesOwnRatesResponse` | `id*, title*, delivery_estimate* {id, title, estimate_hint, estimate_type}, cost, is_freight_collect*, shipping_deadline, shipping_deadline_unit, freight_estimated_cost*, min_basket_weight, max_basket_weight, weight_unit, min_basket_price, max_basket_price, status*, icon*, hint*, created_at*, updated_at*` |
| `order_processing_20624a_OrderDetailHint` (parcel hints) | `variant*, entities*, type` (open object — exact contents **UNCLEAR**) |
| `story_bec670_ProductInRedis` | `id*, title*, price*, user_id, primary_price, photo*, video, rating*, review_count*, inventory, url` |

---

*End of report. All findings derive solely from `openai_document.json`; no network calls were made and no credentials exist in the project.*
