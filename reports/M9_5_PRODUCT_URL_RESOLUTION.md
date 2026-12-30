# M9.5 — Product URL Resolution

| | |
|---|---|
| **Date** | 2026-12-30 |
| **Milestone** | M9.5 — narrow internal product URL enrichment for discovered products |
| **Status** | **Implemented and offline-verified.** No live Basalam or LLM calls were made in this milestone. |
| **Baseline** | `main`, HEAD `a2299a0d5c9ed6ab8dba512516a2ac4545c601a6`; pre-existing uncommitted M8/M9/investigation work preserved. |
| **Scope** | Existing `HttpBasalamApi` + `Product` + offline tests/docs only. No new dependency, HTTP client, cache, database, endpoint, LLM tool, frontend change, checkout/payment change, ranking change, or URL construction. |

---

## 1. Root Cause

The investigation in `reports/BASALAM_PRODUCT_URL_INVESTIGATION.md` established two separate issues behind the invalid `/p/1001`, `/p/1002`, and `/p/2001` links:

1. **The M9 `/p/<id>` links were synthetic fixture data.** `M9HumanEvaluationTest` assigns synthetic product IDs and `TestData.product(...)` supplies `https://basalam.com/p/<id>`. Those IDs do not exist on the live site, and `/p/<existing-id>` is only a legacy redirect route, not a canonical product URL.
2. **Production discovery had no authoritative URL source.** The observed live `POST /v1/products/search` response has no `url` field, and `GET /v1/products/{id}` detail responses also omit `url`. The documented `GET /v2/products` list response does expose a nullable `url`, and the existing `AllowList` already permits `GET /v2/products`. The existing client used that endpoint for listing fallback but did not request discovered products by `ids`.

`ProductUrl.validateOrNull` is a syntax/host/path validator; it is not a reachability proof. Passing validation does not make a fixture ID exist on Basalam. The fix therefore had to obtain the URL from an authoritative API response rather than construct or infer it.

---

## 2. Approach

The smallest appropriate integration point is the existing detail fetch inside `HttpBasalamApi.getProductDetails`, after the detail response has been fetched and parsed:

- If the parsed detail already has a valid `productUrl`, no enrichment request is made.
- If `productUrl` is absent, `HttpBasalamApi` makes one best-effort call using its existing `send(...)` path:
  `GET /v2/products?ids=<productId>`
- The URL is read only from the response `data[]` item whose `id` matches the requested product ID, then validated with the existing `ProductUrl.validateOrNull`.
- The URL is merged into the existing `Product` with `Product.withResolvedProductUrl`, which preserves every other field, all detail-provenance flags, existing URL values, saleability, availability, inventory, variants, attributes, seller data, and `detailLoaded`.
- No URL is constructed from product ID, vendor identifier, title, slug, or any other field.

The search/list/pagination path, LLM tool catalog, agent decisions, recommendations, and checkout/payment flows were not changed.

### Files changed in M9.5

- `src/main/java/com/basalam/basalam/HttpBasalamApi.java`
  - Added detail-time `resolveProductUrl(long, CancellationToken)` best-effort enrichment.
  - Added call from `getProductDetails` only when `detail.productUrl() == null`.
- `src/main/java/com/basalam/model/Product.java`
  - Added `withResolvedProductUrl(String)`, returning `this` when the candidate is missing/invalid or when a valid URL already exists; otherwise returns a full immutable copy preserving every field and provenance flag.
- `src/test/java/com/basalam/HttpBasalamApiTest.java`
  - Added offline local-HTTP-server enrichment, failure, timeout, existing-URL, and recommendation-continuation regression tests.
- `src/test/java/com/basalam/ProductModelTest.java`
  - Added URL merge/provenance preservation and existing/invalid URL regression tests.
- `reports/M9_5_PRODUCT_URL_RESOLUTION.md` — this report.
- `reports/log.md` — appended concise M9.5 milestone entry.

Pre-existing uncommitted M8/M9/investigation files were left untouched. Nothing was staged or committed.

---

## 3. Exact Integration Point

`HttpBasalamApi.getProductDetails(long productId, CancellationToken cancellation)`:

1. Existing `GET /v1/products/{productId}` request and `parseProduct(node, DETAIL)` parsing remain unchanged.
2. Existing ID preservation (`parsed.id() == productId ? parsed : copyWithId(...)`) remains unchanged.
3. New condition:
   - if `detail.productUrl() != null`, return detail unchanged; no `/v2/products` request occurs.
   - otherwise call `resolveProductUrl(productId, token)` and apply `detail.withResolvedProductUrl(...)`.

`resolveProductUrl` uses only the existing authenticated HTTP `send` method and existing allow-listed route, strict JSON parsing, ID matching (`long` or numeric text via existing helper), and `ProductUrl.validateOrNull`. The response must be an object with a `data` array containing an object item whose `id` matches the requested product ID. Missing/empty/mismatched/malformed responses yield `null`.

`Product.withResolvedProductUrl` returns `this` unchanged when the incoming URL is missing/invalid or when `productUrl` is already non-null. Otherwise it constructs the full 42-field record with only `productUrl` replaced by the validated value; it does not set `detailLoaded` or any provenance/saleability flag itself.

---

## 4. Failure Behavior

All of the following are non-fatal and leave the original detail `Product` intact with no fabricated URL:

- empty `data` array (`{"data":[]}`)
- missing `url` field
- explicit `url: null`
- missing product `id` in the response item
- response item with a different product `id`
- invalid/disallowed URL (host, scheme, port, userinfo, control characters, root/blank path, etc.)
- HTTP error status (e.g. 404/500/503)
- timeout / network failure
- malformed JSON or unrecognized response shape
- any other `RuntimeException` from the best-effort enrichment path

`resolveProductUrl` catches `RuntimeException` and returns `null`. The detail request itself remains successful because the primary detail response was already parsed. Existing valid detail URLs are preserved and avoid the extra request entirely. Recommendation and final-message behavior continue normally; when no authoritative URL exists, the existing user-facing fallback “link unavailable in current data” remains in effect.

---

## 5. Required Regression Coverage

All tests are deterministic and offline (local `HttpServer` or in-memory fakes; no live network or real LLM).

| # | Required case | Covering test(s) |
|---|---|---|
| 1 | Successful enrichment | `HttpBasalamApiTest.detailUrlEnrichmentUsesAuthoritativeIdsQueryAndPreservesDetailData` |
| 2 | Missing URL | `HttpBasalamApiTest.detailUrlEnrichmentLeavesUrlAbsentForEmptyMissingNullInvalidAndUnmatchedResponses` |
| 3 | Null URL | same test above |
| 4 | Empty response | same test above |
| 5 | ID not found | same test above (mismatched ID, plus missing ID) |
| 6 | Invalid URL | same test above |
| 7 | HTTP failure | `HttpBasalamApiTest.detailUrlEnrichmentHttpFailureAndTimeoutKeepOriginalDetailNonFatal` |
| 8 | Timeout | same test above |
| 9 | Data/provenance preservation | `HttpBasalamApiTest.detailUrlEnrichmentUsesAuthoritativeIdsQueryAndPreservesDetailData`, `ProductModelTest.withResolvedProductUrlAddsUrlAndPreservesEveryFieldAndProvenanceFlag` |
| 10 | No ID fabrication / no fabricated link | `HttpBasalamApiTest.detailUrlEnrichmentLeavesUrlAbsentForEmptyMissingNullInvalidAndUnmatchedResponses`, `ProductModelTest.withResolvedProductUrlPreservesExistingUrlAndIgnoresMissingOrInvalidCandidates`, plus recommendation-continuation test |
| 11 | Existing valid URL preservation | `HttpBasalamApiTest.detailUrlEnrichmentPreservesExistingValidUrlWithoutExtraRequest`, `ProductModelTest.withResolvedProductUrlPreservesExistingUrlAndIgnoresMissingOrInvalidCandidates` |
| 12 | Enrichment failure does not prevent recommendation | `HttpBasalamApiTest.enrichmentFailureDoesNotPreventOfflineRecommendationOrFabricateLink` |

Additional assertions in these tests verify request method/query (`GET /v2/products`, `ids=<id>`), auth/accept headers, exactly one detail and one enrichment request on success, zero enrichment requests when a valid detail URL exists, preservation of fields such as price/discount/rating/vendor/category/inventory/variants/attributes/groups/detail flags, and no `https://basalam.com` URL in a product when enrichment returns no valid match.

---

## 6. Test Results

Command:

`mvn clean test` (Maven 3.10.3 / JDK 17, Windows PowerShell)

Result:

- **Tests run: 318**
- **Failures: 0**
- **Errors: 0**
- **Skipped: 2** (the two pre-existing gated live tests: `BasalamLiveAuthTest`, `FreeModelLiveConnectivityTest`)
- **BUILD SUCCESS**

Prior baseline was 311 tests; 7 focused offline tests were added. No existing tests were weakened or updated, and no live API calls were made.

---

## 7. Remaining Limitations

- **No live API verification was performed in M9.5.** The fix relies on the documented/observed `GET /v2/products?ids=...` response shape and existing URL validation; offline tests use synthetic local-server responses.
- Enrichment is performed during detail retrieval, not during search/list. Products that are never detailed continue to have no URL unless a search/list response itself supplies one. This intentionally avoids adding extra per-result requests or changing search/pagination semantics.
- A product whose detail already contains a valid URL is not re-checked against `/v2/products`; the existing authoritative detail value wins and no extra request is made.
- Enrichment failure/timeout is deliberately silent and best-effort; callers receive the detail with URL absent rather than an enrichment error.
- `ProductUrl` checks URL syntax/host/path only; it does not guarantee the remote page returns HTTP 200.
- The M9 human-evaluation fixture report still contains synthetic `/p/<id>` examples as historical evaluation data, with the explanatory note that they are not production links. No historical M9 report content was rewritten.

---

## 8. Separate Read-Only Live API Verification (Not Run Here)

These steps are for a separate manual verification with a valid token and network access; do not run them as part of the offline test suite and do not print secrets:

1. Set `BASALAM_ACCESS_TOKEN` (or `BASALAM_TOKEN`) in the shell/session without committing or logging it.
2. Pick a known existing product ID, or first run a read-only search:
   `curl -sS -H "Authorization: Bearer $BASALAM_TOKEN" -H "Accept: application/json" "https://openapi.basalam.com/v1/products/search" ...`
   (or use `GET /v2/products?ids=<known-id>`).
3. Verify enrichment endpoint directly:
   `curl -sS -D - -H "Authorization: Bearer $BASALAM_TOKEN" -H "Accept: application/json" "https://openapi.basalam.com/v2/products?ids=<known-id>"`
   Confirm HTTP 200, product ID in `data[]`, and a `url` on `basalam.com` with a non-root product path.
4. Optionally run the application's read-only check via the existing `HttpBasalamApi.getProductDetails(id)` against the real base URL (or a temporary local harness using the same env credentials) and confirm the returned `Product.productUrl()` equals the API-returned URL and that missing/invalid URLs remain null.
5. Do not invoke basket, checkout, order, or payment write endpoints during this verification, and do not commit credentials or live response secrets.
