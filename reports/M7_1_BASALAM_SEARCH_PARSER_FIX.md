# M7.1 — Basalam Product Search Parser Fix and Live Re-evaluation

| | |
|---|---|
| **Date** | 2026-12-30 |
| **Milestone** | M7.1 — Fix real Basalam product search parsing, validate live, and re-run the M7 read-only scenario |
| **Status** | **Completed and live-validated.** Live `POST /v1/products/search` responses are now parsed; the original Persian end-to-end read-only scenario produced real products, details, and 3 evidence-grounded recommendations. |
| **Repository** | `C:\Users\Amirhossein\IdeaProjects\basalam-shopping-agent` |
| **Baseline** | `main`, HEAD `6f3cf1db10274c0c211ae6b356107bc42154aef5`; M7 readiness/results reports and M7 log entry preserved. |
| **Historical M7 verdict** | **FAIL** remains unchanged in `reports/M7_LIVE_EVALUATION_RESULTS.md`; M7.1 is recorded as a separate follow-up. |
| **Scope** | Read-only Basalam operations only. No basket, checkout, order, payment, wallet mutation, or external write. No app `/api/select`, `/api/refresh-checkout`, `/api/confirm`, or `/api/verify` calls. Real payment configuration unchanged and fail-closed. No secrets printed or recorded. No stage/commit/branch/reset/clean/stash/revert. |

---

## 1. Summary

The M7 live failure was caused by the search parser requiring `id` + `title` on product objects. The real `POST /v1/products/search` response uses a top-level `products` array whose product objects use `id` + `name` and a mix of camelCase/PascalCase fields (`primaryPrice`, `canAddToCart`, `IsAvailable`, `categoryTitle`, `preparationDays`, `isFreeShipping`, `stock`) plus an object-shaped `rating` (`average`, `count`) and `MEDIUM`/`SMALL` photo keys. Because none of the live products matched the old `id` + `title` check, `parseSearchResponse` skipped all of them and returned an unrecognized `PARSE` result.

M7.1 updates `HttpBasalamApi` to recognize and parse the observed search envelope while preserving documented listing/detail contracts, detail-only saleability/attribute semantics, cursor/offset separation, cache keys, caps, and fail-closed behavior for malformed responses. Live validation now returns parsed products, and the original Persian scenario completed with real LLM/API calls and 3 recommendations.

---

## 2. Contract vs. Observed Live Behavior

### 2.1 Documented contract (from `reports/openai_document.json`)

| Endpoint | Documented behavior |
|---|---|
| `POST /v1/products/search` | Request schema `search_06a943_ProductSearchModel` (`q`, `rows`, `start`, `filters`, `spellCheck`). Documented 200 response schema is empty (`{}`); product result shape is not specified. |
| `GET /v2/products` | Cursor listing with documented `data`, `next_cursor`, `per_page`, `result_count`. `PublicProductListItemResponse` uses `title`, `price`, `primary_price`, `photo`, `photos`, `vendor`, `category`, `inventory`, `can_add_to_cart`, `rating`, `review_count`, etc. |
| `GET /v1/products/{id}` | `ReadProductResponse` uses `title` and documents `is_saleable`, `is_showable`, `is_available`, `attributes`, `attribute_groups`, `variants`, `discount`, `has_selectable_variation`, `summary`, `description`, etc. |

The documented search 200 schema does not define the live product object shape, so the parser must not assume `POST /v1/products/search` returns the same shape as `GET /v2/products`.

### 2.2 Observed live search response (sanitized diagnostics)

| Observation | Evidence |
|---|---|
| Transport / JSON | `POST /v1/products/search` returned HTTP 200, `application/json; charset=utf-8`, valid JSON object. |
| Top-level envelope | Root keys include `products`, `meta`, `metadata`, `correction`, `facets`; the product collection is the top-level `products` array. |
| Product identity/title | Products use `id` and `name`; no `title` field was present in the sampled live search products. |
| Observed product fields | `id`, `name`, `price`, `primaryPrice`, `photo` (`MEDIUM`, `SMALL`), `photos` (`[]`), `vendor` (`id`, `name`, plus extra fields), `categoryId` (`0` in sample), `categoryTitle`, `IsSaleable`, `IsAvailable`, `canAddToCart`, `has_variation`, `stock`, `rating` (`average`, `count`, `signals`), `preparationDays`, `isFreeShipping`, `status` (`id`, `title`), and other search-specific fields. |
| Absent in sampled search products | `title`, `url`, `summary`, `description`, `attributes`, `variants`, `discount`, `published`, `is_showable`/`IsShowable` were not present in the sampled search product. |
| Explicit empty search | An impossible query returned `products: []` with `meta.count = 0` — a valid explicit empty envelope. |
| Pagination observation | `rows=1,start=0` returned 2 products; `rows=2,start=0` returned 3; `rows=3,start=0` returned 4; `rows=5,start=0` returned 6, including a boosted tag match (`prefix_basalam_tag_boost`). `start=1` skipped the first result. The parser does not invent extra truncation semantics beyond the returned `products` array. |

### 2.3 Observed live listing/fallback diagnostics

| Request | Observed result |
|---|---|
| `GET /v2/products` with no query, or `per_page=5`, or `vendor_ids=1&per_page=5` | HTTP 200 with the documented cursor envelope. |
| `GET /v2/products?product_title=ماگ` (with or without `per_page`/`sort`) | HTTP 400 `{"message":"product_title requires vendor_ids"}`. |
| `GET /v2/products?vendor_ids=1&product_title=ماگ...` | HTTP 200 with empty `data`. |
| `GET /v1/products?product_title=ماگ&per_page=5` | HTTP 422. |

This disproves the earlier assumption that the production fallback query (`product_title=...&per_page=...&sort=id:desc`) works live without `vendor_ids`. No vendor ID was invented. The live explicit empty search shape (`products: []`) now returns an empty result without triggering fallback. Legacy fallback rules for previously recognized empty shapes (`{}`, `[]`, `{"data":[]}`) were left intact to preserve existing documented/tested behavior, but remain a known limitation for live listing calls until the listing parameter contract is revisited.

---

## 3. Root Cause

`HttpBasalamApi.parseSearchResponse` used the generic `scanProducts` path, and `looksLikeProduct` required both non-null `id` and `title`. The live search envelope's product objects have `id` and `name` instead of `title`, so every product was skipped. With no products found and no recognized empty shape, `searchProductsPage` threw sanitized `BasalamException.Kind.PARSE` (`Basalam response shape could not be parsed.`). This matches the M7 live failure.

---

## 4. Production Changes

Only `src/main/java/com/basalam/basalam/HttpBasalamApi.java` was changed.

### 4.1 Search envelope parsing

- Recognizes the explicit top-level `products` array:
  - Non-empty `products`: parses entries as search products; if none normalize, fails closed with `PARSE`.
  - Explicit empty `products: []`: treated as a legitimate empty search result (`ProductSearchPage([], null, false)`) without listing fallback.
- Preserves fail-closed behavior for malformed `products` values (for example `products: null`, a string, an object, or arrays containing only invalid entries).
- Keeps legacy recognized-empty fallback behavior for `{}`, `[]`, and `{"data":[]}` and keeps offset `start` distinct from listing cursor `cursor`.

### 4.2 Product field normalization

- `looksLikeProduct` is source-aware: search products accept `id` + `title` or `id` + `name`; documented `GET /v2/products` listing parsing still requires `id` + `title`.
- Product title falls back from blank `title` to `name`.
- Added observed camelCase/PascalCase aliases while preserving documented snake_case precedence:
  - `primary_price` / `primaryPrice`
  - `inventory` / `stock`
  - `can_add_to_cart` / `canAddToCart`
  - `is_showable` / `IsShowable`
  - `is_available` / `IsAvailable`
  - `has_variation` / `hasVariation`
  - `has_selectable_variation` / `hasSelectableVariation`
  - `preparation_day` / `preparationDays`
  - `is_free_shipping` / `isFreeShipping`
  - vendor name from `title` or `name`
  - top-level `categoryTitle` fallback when no `category.title` exists
- Rating parsing supports the observed object shape (`rating.average`, `rating.count`) in addition to documented scalar rating and `review_count`; documented `review_count` takes precedence.
- Photo parsing supports observed `MEDIUM`/`SMALL` keys in addition to documented `md`/`lg`/`sm`/`original`/`xs`/`url`.

### 4.3 Preserved semantics

- Search/list saleability remains unknown (`saleable = null`, `saleabilityStatus = "unknown"`), even when an undocumented `IsSaleable` appears in search results. Only detail `is_saleable` is authoritative.
- Search/list availability flags remain source-scoped: `showable` and `available` remain `null` for documented listing records; search can use the observed `IsAvailable` alias; `published` remains null when absent.
- Detail-only parsing for `is_saleable`, `attributes`, and `attribute_groups` is unchanged; `detailLoaded` is still true only for detail responses.
- `SearchKey`, `SessionReadCache`, cursor continuation, 100-distinct-product cap, truncation semantics, error sanitization, and HTTP client behavior were not changed.
- No configuration, payment, or dependency changes.

---

## 5. Deterministic Regression Tests

Added `src/test/resources/fixtures/synthetic_products_search_live_shape.json` using synthetic sanitized values with the observed live envelope/field structure, and extended `src/test/java/com/basalam/HttpBasalamApiTest.java`:

- `searchParsesObservedLiveSearchProductsEnvelope`: parses `products` + `name`, camelCase/PascalCase aliases, vendor `name`, top-level `categoryTitle`, object rating, `MEDIUM`/`SMALL` photo keys, explicit nulls, and asserts `IsSaleable` does not become confirmed saleability; also verifies only `POST /v1/products/search` is called with `{q, rows, start}`.
- `searchExplicitEmptyProductsArrayIsLegitimateEmptyWithoutFallback`: `products: []` (with and without metadata) returns an empty non-fallback page and never calls `GET /v2/products`.
- `searchLiveProductsEnvelopeFailsClosedForMalformedProducts`: malformed `products` values/entries fail closed with `PARSE` and no fallback or message leakage.
- `searchLiveProductsEnvelopeParsesValidEntriesAndPrefersTitleOverName`: mixed valid/invalid entries keep valid products and prefer `title` when both `title` and `name` exist.
- `listResponseStillRequiresDocumentedTitleField`: listing parsing remains strict to documented `title`.
- Updated `searchRecognizedEmptyResponsesTriggerDocumentedFallback` to retain legacy fallback cases while excluding the newly explicit live empty `products: []` shape.

Full Maven test suite result: **285 tests, 0 failures, 0 errors, 2 skipped** (the 2 skipped are pre-existing gated tests).

---

## 6. Live Validation After Fix

Executed with the production `HttpBasalamApi` and configured environment; sanitized output only.

| Check | Observed result |
|---|---|
| `searchProductsPage("ماگ", 5, 0)` | Succeeded in ~1016 ms; returned 6 parsed products; `fallback=false`; `nextCursor=null`. |
| Parsed live sample fields | First result: `id=37447280`, non-empty parsed title (120 chars), `price=2580000`, `primaryPrice=2580000`, `rating=4.6`, `reviewCount=241`, `inventory=1810`, `canAddToCart=true`, `saleable=null`, `saleability=unknown`, `available=true`, `showable=null`, `published=null`, `hasVariation=true`, `imageUrlPresent=true`, vendor/category present, `preparationDays=5`, `freeShipping=false`, `detailLoaded=false`, `variants/attributes/attributeGroups=null`. |
| Explicit empty search (`ماگخیلیعجیبغیرموجود۱۲۳۴۵۶۷۸۹`) | Succeeded in ~130 ms; returned 0 products; `fallback=false`; `nextCursor=null`; no listing fallback call. |
| Detail enrichment | Production `getProductDetails` succeeded for returned products; E2E fetched 5 product details and only detail-confirmed saleability was used. |

---

## 7. Original Persian End-to-End Scenario Re-run

- **Exact Persian input (unchanged):**

> یه ماگ سرامیکی با طرح گیمینگ می‌خوام؛ اگر چند گزینه مناسب پیدا کردی، از بینشون مقایسه کن و بهترین گزینه‌ها رو پیشنهاد بده.

- Submitted via `POST http://127.0.0.1:8080/api/request` with `{"text": "<input>"}` and polled only via `GET /api/state?sessionId=<sessionId>`. No other app endpoint was called.
- Startup confirmed `LLM provider: freemodel`, `LLM model: glm-5.3-flash`, Basalam token configured (hidden), real payment disabled/fail-closed, `ENABLE_REAL_PAYMENT=false`, `MAX_PAYMENT_AMOUNT=0`, checkout mode `manual`.
- Observed state flow: `UNDERSTAND` → `SEARCH_LOOP` → `PRESENT` in ~16.5 seconds; `error=null`; `awaitingUser=false`.
- Usage: `promptTokens=18051`, `completionTokens=408`, `totalTokens=18459`.
- Progress entries (9) showed two successful searches (`12` and `13` displayable results) and 5 product detail checks, then `پیشنهادها آماده شد: 3 محصول.`.
- Final recommendations: 3 products, all with `saleability=confirmed_saleable` from detail data, bounded public titles/prices:
  - `53482927` — «ماگ سرامیکی گیمینگ طرح رد دد 2», `priceRaw=4800000`
  - `72764927` — «ماگ سرامیک اساسین کرید گیمینگ کد 175», `priceRaw=5640000`
  - `19676383` — «ماگ طرح بازی جی تی ای GTA V کد gtav-48», `priceRaw=2740000`
- Final assistant message was Persian (`بر اساس جست‌وجوی انجام‌شده، این پیشنهادها را برای شما آماده کردم.`); recommendations were present in state.
- No fallback or payment operation occurred. `payment-attempts.log` remained absent; app process was stopped and port `8080` confirmed free.

---

## 8. Mutation Boundary and Final Checks

- Local app endpoints invoked: `POST /api/request`, `GET /api/state` only.
- Forbidden endpoints not invoked: `/api/select`, `/api/refresh-checkout`, `/api/confirm`, `/api/verify`.
- Basalam calls were read-only search/detail/listing diagnostics only; no basket, checkout, order, payment, or wallet mutation.
- No API keys, tokens, Authorization headers, or account/personal data were printed or written to reports/fixtures. Live product evidence in this report is bounded/sanitized.
- `git diff --check` clean; nothing staged or committed; existing M7 historical FAIL report preserved with a separate M7.1 follow-up appended.

---

## 9. Remaining Limitations / Follow-ups

- `GET /v2/products` with `product_title` currently requires `vendor_ids` live (HTTP 400 otherwise). The production fallback query still lacks `vendor_ids`, so legacy fallback shapes may fail live; no vendor IDs are invented, and broad all-product listing without `product_title` is not used as a substitute for search. This should be revisited if the fallback path needs to be live-reliable.
- Search results may contain more entries than `rows` due to boosted tag matches observed live; the parser returns the parsed `products` array as-is and does not invent truncation.
- `IsSaleable` in search results remains intentionally ignored for saleability; detail `is_saleable` remains the only confirmed source.

---

## 10. Execution Artifact — Exact M7.1 Live Scenario Output

> Recovered from the preserved `/api/state` execution artifact (`m7_1_scenario_state.json`, captured during the successful M7.1 live run). Values below are copied verbatim from that artifact; no product information was invented. The artifact does not preserve raw detail tool payloads, product attributes, variant arrays, or product URLs (`productUrl` is `null`), so those are not reconstructed here.

### Original Persian user request (verbatim)

> یه ماگ سرامیکی با طرح گیمینگ می‌خوام؛ اگر چند گزینه مناسب پیدا کردی، از بینشون مقایسه کن و بهترین گزینه‌ها رو پیشنهاد بده.

### Exact final Persian response shown to the user

> بر اساس جست‌وجوی انجام‌شده، این پیشنهادها را برای شما آماده کردم.

- Final state: `PRESENT`; `error`: `None`; `awaitingUser`: `False`.
- Price unit: `UNKNOWN`; the exact `priceDisplay` values below include `(واحد نامشخص)`, so the actual currency was not confirmed by the API/config.

### Exact recommendations

#### Recommendation 1

- **Exact product name:** ماگ سرامیکی گیمینگ طرح رد دد 2
- **Basalam product ID:** `53482927`
- **Product URL:** not preserved (`productUrl` is `null` in the state artifact)
- **Actual price returned:** `priceRaw=4800000`; exact `priceDisplay`: `4,800,000 (واحد نامشخص)`
- **Vendor (from artifact):** ایران تِک
- **Rating / review count:** `0.0` / `0`
- **Free shipping / preparation days:** `False` / `1`
- **Confirmed saleability evidence:** state artifact records `saleability: confirmed_saleable` (the agent's detail-confirmed saleability status).
- **Exact recommendation reason generated by the agent:** طرح رد دد 2، سرامیک با چاپ رنگی مقاوم، وزن 345 گرم و ابعاد مشخص؛ فقط 1 عدد موجود و آماده‌سازی 1 روزه.
- **Attributes / variants:** raw attributes and variant information were not preserved in the state artifact; only the facts stated in the exact reason above are preserved.

#### Recommendation 2

- **Exact product name:** ماگ سرامیک اساسین کرید گیمینگ کد 175
- **Basalam product ID:** `72764927`
- **Product URL:** not preserved (`productUrl` is `null` in the state artifact)
- **Actual price returned:** `priceRaw=5640000`; exact `priceDisplay`: `5,640,000 (واحد نامشخص)`
- **Vendor (from artifact):** فروشگاه آپادانا 🍀
- **Rating / review count:** `0.0` / `0`
- **Free shipping / preparation days:** `False` / `4`
- **Confirmed saleability evidence:** state artifact records `saleability: confirmed_saleable` (the agent's detail-confirmed saleability status).
- **Exact recommendation reason generated by the agent:** ماگ سرامیک اساسین کرید با ابعاد و وزن مشخص، موجودی 5 عدد؛ ارزان‌تر از نسخه دیگر فروشگاه و آماده‌سازی 4 روزه.
- **Attributes / variants:** raw attributes and variant information were not preserved in the state artifact; only the facts stated in the exact reason above are preserved.

#### Recommendation 3

- **Exact product name:** ماگ طرح بازی جی تی ای GTA V کد gtav-48
- **Basalam product ID:** `19676383`
- **Product URL:** not preserved (`productUrl` is `null` in the state artifact)
- **Actual price returned:** `priceRaw=2740000`; exact `priceDisplay`: `2,740,000 (واحد نامشخص)`
- **Vendor (from artifact):** چاپین (چاپ هدیه برای شما ✅)
- **Rating / review count:** `5.0` / `1`
- **Free shipping / preparation days:** `False` / `1`
- **Confirmed saleability evidence:** state artifact records `saleability: confirmed_saleable` (the agent's detail-confirmed saleability status).
- **Exact recommendation reason generated by the agent:** ارزان‌ترین گزینه (طرح GTA V) با امتیاز 5 از 1 نظر و موجودی 30 عدد؛ اما سرامیک بودن در توضیحات مستند نشده.
- **Attributes / variants:** raw attributes and variant information were not preserved in the state artifact; only the facts stated in the exact reason above are preserved.

### Five products whose details were inspected

From the exact `progress` entries in the state artifact:

- `جزئیات محصول 53482927 بررسی شد.`
- `جزئیات محصول 72764927 بررسی شد.`
- `جزئیات محصول 19676383 بررسی شد.`
- `جزئیات محصول 7822336 بررسی شد.`
- `جزئیات محصول 19795853 بررسی شد.`

Inspection order: `53482927`, `72764927`, `19676383`, `7822336`, `19795853`. Exact names/details for `7822336` and `19795853` were not preserved in the artifact and are not reconstructed.

