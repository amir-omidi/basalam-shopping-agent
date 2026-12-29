# Milestone 5 — Basalam Product Discovery Report

| | |
|---|---|
| **Date** | 2026-12-30 |
| **Milestone** | M5 — Basalam Product Discovery (including M5 cursor-pagination corrective patch) |
| **Status** | **Complete for the requested offline scope.** Product search, documented cursor continuation on `GET /v2/products`, category discovery, detail inspection, saleability semantics, deduplication, and the 100-distinct-product cap are implemented and covered by deterministic offline tests. |
| **Repository** | `C:\Users\Amirhossein\IdeaProjects\basalam-shopping-agent` |
| **Baseline** | `main`, HEAD `8981005 chore: complete milestone 4.1 reliability hardening`; changes are uncommitted. |
| **Constraints preserved** | Java 17, Maven, JDK `HttpClient`, Jackson, JUnit 5 only; no Spring/DB/new frameworks/dependencies; no new endpoints or allowlist changes; no orders/checkout/payment expansion; no live Basalam/LLM calls; no commit/branch change/reset/clean/stash. |

---

## 1. OpenAPI Contract Verified

Authoritative source: `reports/openai_document.json`, `GET /v2/products` (`read_products_cursor_list_v4_products_get`).

- **Request cursor parameter**: query parameter `cursor`, `"in": "query"`, `"required": false`, schema `anyOf` `integer`/`null`, description `"Product ID cursor for pagination - fetch products after this ID"` (`reports/openai_document.json` lines 871–888; name at line 873).
- **Preserved listing filters**:
  - `product_title`: optional query string/null (`lines 759–774`).
  - `per_page`: optional query integer/null, default `10` (`lines 890–905`).
  - `sort`: optional query string/null, default `"id:desc"` (`lines 907–922`).
- **Response cursor metadata**: `next_cursor` is nullable integer on the cursor list response schemas, e.g. `core_a74ad8_PrivateCursorProductListResponse` (`lines 12612–12650`, `next_cursor` at `12628–12638`), alongside `data` (array/null), `per_page`, and `result_count`. The same response schema family is referenced at lines 12612, 13539, and 14071.
- **Contract conclusion**: the request-side `cursor` parameter is explicitly documented, so Phase 2–4 cursor continuation was implemented. It is a product-ID cursor, not an offset; `POST /v1/products/search` continues to use `{q, rows, start}` only, and `start` is never mapped to `cursor`.

---

## 2. Pagination Flow

### 2.1 Initial search without cursor
- `search_products` without `cursor` follows the existing POST flow: `POST /v1/products/search` with JSON body exactly `{q, rows, start}` (validated bounds preserved).
- Non-empty recognized POST results return `source: "search"` with no cursor metadata.
- A recognized-empty successful POST response may run the existing single bounded fallback: `GET /v2/products?product_title=<q>&per_page=<rows>&sort=id:desc` (no `cursor`, no `start`). The tool result reports `source: "listing_fallback"` and includes `next_cursor` only when the response provides one.

### 2.2 Subsequent page requested by the LLM
- The LLM decides whether another page is needed. There is no automatic crawl and no recursive/multi-page loop inside one API call.
- Each tool invocation fetches at most one bounded page. For a cursor continuation, `search_products` with `q`, `rows`, and `cursor` calls `BasalamApi.listProductsByCursor(...)`; `HttpBasalamApi` sends exactly one `GET /v2/products` with `product_title=<q>&per_page=<rows>&sort=id:desc&cursor=<cursor>`.
- Cursor continuations never trigger `POST /v1/products/search`, and cursor plus a non-zero `start` is rejected before any HTTP call.
- Invalid/non-positive/non-integer cursors and malformed `next_cursor` metadata fail closed (`IllegalArgumentException` before HTTP for request arguments; `BasalamException.Kind.PARSE` for malformed response metadata). Cursor responses with `next_cursor: null` are accepted as end-of-pages.
- The tool result reports `source: "listing_cursor"` for continuation pages and exposes `next_cursor` only when non-null; missing cursor metadata is not described as an available next page.

---

## 3. Implemented Changes

### 3.1 API and search pagination
- `ProductSearchPage(List<Product> products, Integer nextCursor, boolean fallback)` carries one bounded page and optional cursor metadata.
- `BasalamApi` gained default `searchProductsPage(...)` overloads (preserving existing implementations and `searchProducts(...)` compatibility) plus `listProductsByCursor(...)` for documented `GET /v2/products` continuation.
- `HttpBasalamApi.searchProducts(...)` delegates to `searchProductsPage(...).products()`; existing offset search behavior is preserved.
- `HttpBasalamApi.listProductsByCursor(...)` validates query/rows/cursor before HTTP, preserves listing filters, parses `data` and nullable integer `next_cursor`, and fails closed on unrecognized shapes or malformed cursor metadata. Optional `per_page`/`result_count` response fields are tolerated when present but are not required, stored, or validated.
- `POST /v1/products/search` body remains exactly `{q, rows, start}`; no undocumented parameters were added.

### 3.2 Tool schema, routing, and agent output
- `AgentToolArguments.Search` is `Search(String q, int rows, int start, Integer cursor)`.
- `search_products` schema retains `q`/`rows`/`start` with unchanged semantics and adds optional integer `cursor` (`minimum: 1`) mapped to the documented query parameter. `additionalProperties` remains false; no undocumented filters/parameters were added.
- `validateSearch` rejects invalid cursor types/ranges and rejects cursor combined with a non-zero `start`.
- Tool description and system prompt distinguish `start` as the `POST /v1/products/search` offset from `cursor` as `GET /v2/products` listing continuation; they state that the LLM decides whether another page is needed and that one call fetches at most one page.
- `ShoppingAgent.prepareSearch` routes cursor requests to `listProductsByCursor` and non-cursor requests to `searchProductsPage`; tool output exposes `source` (`search`, `listing_fallback`, or `listing_cursor`) and conditional `next_cursor`.

### 3.3 Cursor-aware session cache
- `SessionReadCache.SearchKey` is `SearchKey(String q, int rows, int start, Integer cursor)`, so different cursors produce distinct entries and initial/subsequent pages never share an entry.
- Identical query+cursor in the same session reuses completed cache entries and shares in-flight loads; sessions remain isolated; `resetForNewRequest()` clears the cursor-page cache; failures/cancellations are not cached as success (existing `SessionReadCache` guarantees preserved).
- Category, detail, and shipping caches and their reset behavior remain intact.

### 3.4 Unique-product cap and deduplication
- The 100-distinct-product cap applies across all queries, offset searches, initial fallback pages, cursor pages, parallel calls, and duplicate IDs across pages.
- IDs are registered in `seenProductIds` once before exclusion; duplicates do not consume cap; no IDs/candidates beyond the cap are registered or processed.
- `prepareSearch` checks the cap before scheduling a new uncached request and returns a safe error without calling `BasalamApi` once exhausted; cached or already in-flight requests may still be served but apply-stage capping prevents processing/registering beyond the cap. Already-scheduled parallel requests in the same round may finish in flight, while independent searches remain parallel (not serialized).

### 3.5 Documented `is_saleable` semantics and supporting changes
- `HttpBasalamApi.parseProduct` reads `is_saleable` only for `ProductSource.DETAIL`; search/list/entity records keep `saleable = null` and `saleabilityStatus() == "unknown"` even if an undocumented payload contains the field.
- Compact/detail tool records expose `saleable` and `saleability`; unknown is never emitted as a purchasable flag.
- `Product.isOutOfStock()` (used by `ShoppingAgent.exclusionReason`) treats non-positive aggregate `inventory` as out of stock unless `variantStock` is positive. `variantStock` is computed from the sum of variant `stock` whenever a complete non-empty `variants` array is present in the parsed product payload, regardless of source (search/list/detail); positive `variantStock` evidence is therefore not enforced as detail-only. When detail variants are present, `Product.mergeDetail` replaces both `variants` and `variantStock` with the detail values.
- `FakeBasalamApi` gained deterministic cursor-page hooks (`cursorPages`, `cursorCalls`, `cursorErrors`, latches/barriers) and fallback metadata while preserving existing default behavior.

---

## 4. Files Changed

Main sources:
- `src/main/java/com/basalam/basalam/ProductSearchPage.java` (new)
- `src/main/java/com/basalam/basalam/BasalamApi.java`
- `src/main/java/com/basalam/basalam/HttpBasalamApi.java`
- `src/main/java/com/basalam/model/Product.java`
- `src/main/java/com/basalam/agent/AgentSession.java`
- `src/main/java/com/basalam/agent/AgentToolArguments.java`
- `src/main/java/com/basalam/agent/SessionReadCache.java`
- `src/main/java/com/basalam/agent/ShoppingAgent.java`
- `src/main/java/com/basalam/agent/AgentToolCatalog.java`

Tests:
- `src/test/java/com/basalam/HttpBasalamApiTest.java`
- `src/test/java/com/basalam/AgentSearchTest.java`
- `src/test/java/com/basalam/agent/AgentToolCatalogTest.java`
- `src/test/java/com/basalam/agent/AgentExecutionSafetyTest.java`
- `src/test/java/com/basalam/ProductModelTest.java`
- `src/test/java/com/basalam/support/FakeBasalamApi.java`

Reports:
- `reports/M5_PRODUCT_DISCOVERY.md` (new/updated)
- `reports/log.md` (M5 and corrective-patch entries appended)

---

## 5. Tests

All tests are deterministic and offline using existing infrastructure/`FakeBasalamApi` and the local `HttpServer` test fixture; no live Basalam, LLM, or payment calls were made.

### 5.1 API-level cursor tests (`HttpBasalamApiTest`)
- Search page without fallback metadata (`source`/POST behavior, unknown saleability).
- One bounded fallback exposing `next_cursor` without auto-pagination and without `start`→`cursor`.
- Nullable `next_cursor` parsing and malformed cursor metadata fail-closed (string, fractional, boolean, array, object, zero, negative).
- Cursor continuation sends `GET /v2/products` with encoded `product_title`, preserved `per_page`/`sort=id:desc`, and exact `cursor=<n>`; never calls `POST /v1/products/search`; never sends `start`.
- Cursor response products/next-cursor parsing, null cursor end-of-pages, malformed cursor metadata fail-closed, and invalid cursor/query/rows rejected before network.
- Existing POST body exactness, fallback, error/timeout/cancellation, and detail/category/shipping tests retained without weakened assertions.

### 5.2 Agent/tool/cache/cap tests (`AgentSearchTest`, `AgentToolCatalogTest`, `AgentExecutionSafetyTest`)
- Schema exposes `cursor` with minimum 1 alongside `q`/`rows`/`start`; strict validation accepts cursor continuations, rejects invalid cursor values and cursor+non-zero `start`, and rejects invalid combinations without API calls.
- LLM requests subsequent pages via `search_products` cursor argument; continuation reaches the cursor API path, exposes `next_cursor` in structured English tool output, and does not restart POST search.
- Deduplication across cursor pages; cursor-aware cache distinctness, same-key in-flight sharing, session isolation, reset clearing, and failure-not-cached retry behavior.
- Cap enforced across cursor pages with new uncached page rejected after exhaustion; parallel search+cursor cannot register more than 100 products; cached repeat behavior preserved.
- Existing category/detail/shipping cache, saleability, tool-history, cancellation, deadline, and payment-safety tests remain intact.

### 5.3 Verification results
- `mvn clean test` (Maven 3.10.3, JDK 17): **247 tests, 0 failures, 0 errors, 2 skipped, BUILD SUCCESS**.
- Skipped tests are the existing explicitly gated live tests: `BasalamLiveAuthTest` and `FreeModelLiveConnectivityTest`.
- `git diff --check`: clean (only LF/CRLF line-ending warnings from Git).
- No live API/LLM calls or real payment/cart/order actions were performed.
- No commit, branch change, reset, clean, stash, or discard of user changes was performed.

---

## 6. Remaining Limitations

1. `POST /v1/products/search` still has an empty/undocumented `200` response schema in `reports/openai_document.json`; parsing remains defensive and unverified against live Basalam because live calls are disabled and prior Phase 0 network attempts timed out.
2. Cursor continuation is intentionally one bounded page per tool call; the LLM decides whether to request another page. No automatic multi-page crawl and no conversion from `start` offsets to product-ID cursors are performed.
3. Cursor metadata is parsed as a positive Java `int` (documented integer schema); malformed/non-positive/out-of-int-range `next_cursor` fails closed. Live Basalam behavior for cursor responses, filters, and edge values remains unverified.
4. The 100-product cap rejects new uncached requests once `seenProductIds` reaches the limit; independent searches already scheduled together in the same LLM round can still finish in flight before the first result is applied, but apply-stage capping guarantees registered IDs, candidates, and returned records never exceed 100.
5. Saleability is confirmed only when documented `is_saleable` is present in product detail; search/list records remain `unknown` and are not presented as confirmed purchasable.
6. Price unit remains `UNKNOWN` by default with conservative budget/display behavior; live search result quality and catalog availability remain unverified.
7. The prior plan line 509 (“do not expose cursor”) was superseded by the explicit corrective task after the documented request-side `cursor` contract was verified; cursor is now exposed only with strict validation and documented-parameter routing.
