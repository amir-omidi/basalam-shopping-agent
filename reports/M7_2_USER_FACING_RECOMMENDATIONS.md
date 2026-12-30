# M7.2 — User-Facing Recommendations (Structured State, Rial Prices, Direct URLs, Grounded Persian Output)

| | |
|---|---|
| **Date** | 2026-12-30 |
| **Milestone** | M7.2 — expose actual recommended products as structured frontend-consumable data and make the Persian final response present real recommendations |
| **Status** | **Implemented, audit-remediated (D1–D5), and offline-verified.** No live Basalam or LLM calls were made in this milestone. |
| **Repository** | `C:\Users\Amirhossein\IdeaProjects\basalam-shopping-agent` |
| **Baseline** | `main`, HEAD `eeefb1c` (`fix: support live Basalam product search response`); historical M7 FAIL and M7.1 artifacts preserved unchanged. |
| **Scope** | Offline code/tests/docs only. No new endpoint, no new dependency, no checkout/payment/order mutation. M6 selection/saleability rules preserved. |
| **Regression input** | Exact historical Persian input, used as an offline regression reference only: «یه ماگ سرامیکی با طرح گیمینگ می‌خوام؛ اگر چند گزینه مناسب پیدا کردی، از بینشون مقایسه کن و بهترین گزینه‌ها رو پیشنهاد بده.» |

---

## 0. Audit Remediation Summary (D1–D5)

The first M7.2 draft failed an internal safety audit. All five defects were fixed in the same uncommitted working tree:

| ID | Defect | Fix |
|---|---|---|
| **D1 (Critical)** | Recommendation reasons were forwarded from the LLM without verification, so they could claim wrong/Toman prices, unsupported materials/dimensions/weight/inventory/shipping, fabricated URLs, tag-wrapped unsupported claims, or injected newlines. Simply rewriting «تومان» was rejected as insufficient. | `ShoppingAgent.groundedRecommendationReason()` normalizes the reason to one line, returns exactly that validated string (never a stripped copy), rejects any `<`/`>` markup, URLs, all ASCII/Persian digits, currency tokens, negation tokens (`نیست`، `بدون`، `ناموجود`، `نه`، `غیر`) that could hide contradictions such as «موجود نیست» or «بدون پنبه», and any factual token not backed by detail-confirmed product evidence; subjective relevance wording is accepted only from a small closed vocabulary. Rejected reasons are replaced by the deterministic, rial-formatted `fallbackReason()`. `AgentToolArguments` also collapses control characters/newlines before length checks. The contradictory `72764927` regression fixture reason was corrected. |
| **D2 (High)** | Search/list variants (and attributes/groups/summary) could be merged into a detail-loaded product and then exposed as detail-confirmed. | `Product` now carries explicit provenance flags (`variantsDetailConfirmed`, `attributesDetailConfirmed`, `attributeGroupsDetailConfirmed`, `summaryDetailConfirmed`, `descriptionDetailConfirmed`). The parser sets them only for detail-source arrays/fields; the builder defaults them from `detailLoaded && field != null`; `mergeDetail` preserves list values but never upgrades their provenance when the detail response omits the field; `copyWithId` preserves flags. `detailRecord`, `view`, the Persian message, and D1 fact-token collection only expose these fields when both detail-loaded and provenance-confirmed, otherwise emitting `null` plus `search_or_list` evidence level. |
| **D3 (High)** | Characteristic summary only used flat detail attributes and falsely implied absent characteristics when detail data existed under groups/variants/description. | `characteristicSummary()` now includes detail-confirmed flat attributes, attribute-group attributes, and variant property values (deduplicated, bounded to 4 items) and appends an explicit truncation note when more verified characteristics exist. Detail-confirmed summary/description are displayed in the Persian message. The “characteristics not recorded” note is emitted only when no confirmed characteristics, summary, or description exist; list/search-only data produces an honest “only in list/search and not confirmed by detail” note. |
| **D4 (High)** | URL validation only existed in the parser (and allowed non-default ports); direct `Product` construction, checkout instructions/links, `/api/state`, and the frontend could still carry untrusted-host URLs. | `ProductUrl.validateOrNull` also rejects any explicit port. `Product`'s compact constructor canonicalizes `productUrl` for every construction path (including the legacy constructor). `ProductUrl.sanitizeUntrustedUrls` replaces untrusted URL-like tokens in checkout instructions with `[لینک نامعتبر حذف شد]`. `CheckoutStart` canonicalizes `productLink` and sanitizes `instructions`; `ManualCheckoutGateway` and `MockCheckoutGateway` validate the link; `view()` revalidates/sanitizes checkout fields and product URLs. The frontend uses `safeProductUrl` (http(s), no credentials/port/control characters, exact `basalam.com`/`www.basalam.com`, non-root path) for recommendation and checkout product links; `safeUrl` remains for generic media/redirect URLs and rejects non-http(s). |
| **D5 (Medium)** | `availability.confirmed` trusted any `saleable=true` even without detail evidence; search/list-derived `available`/`canAddToCart`/`showable`/`published`/`inventory`/`variantStock` could appear as detail-confirmed after a detail merge; and opaque `discount` payloads were unbounded. | `availability.confirmed` remains `detailLoaded && saleable==true`. `Product` now also carries detail-provenance flags for those six availability fields (`inventoryDetailConfirmed`, `variantStockDetailConfirmed`, `canAddToCartDetailConfirmed`, `showableDetailConfirmed`, `availableDetailConfirmed`, `publishedDetailConfirmed`); the parser sets them only for detail responses, builder defaults from `detailLoaded && field != null`, `mergeDetail` preserves supplied detail values/flags without upgrading search/list values, and `copyWithId` preserves flags. `view()` and `detailRecord()` expose the six top-level values only when detail-confirmed (otherwise `null`), while `availabilityEvidence`/`availability_evidence` labels any retained search/list values as `search_or_list`/unconfirmed; `compactRecord` labels inventory with `inventory_evidence_level`. `availability.confirmed`, `saleable`/`saleabilityEvidence`, and legacy `Product.saleabilityStatus()` semantics are unchanged. Product and variant `discount` payloads pass through `boundedDiscount()` (depth 4, 20 keys, 20 array items, 50 nodes, 200-char strings/80-char keys) and set `discount_truncated` when anything was dropped. |

---

## 1. Root Cause of the Generic / Non-Actionable Final Response

1. **Generic final assistant text:** `ShoppingAgent.ensureRecommendationFinalMessage()` only filled `session.assistantMessage` when it was null/blank with the fixed sentence `بر اساس جست‌وجوی انجام‌شده، این پیشنهادها را برای شما آماده کردم.`. The M7.1 scenario produced 3 real recommendations in state, but the user saw only this sentence. Conversely, non-blank LLM `stop` content was assigned directly to `assistantMessage` and could omit or contradict the structured recommendations.
2. **Generic fallback text:** `finishWithBestFound()` used the generic sentence `بر اساس بهترین نتایج موجود، این پیشنهادها را در نظر بگیرید.` even when confirmed recommendations existed.
3. **Insufficient structured recommendation exposure:** `/api/state` recommendations had `id`, `title`, `priceRaw`, `priceDisplay`, `rating`, `reviewCount`, `reason`, `saleability`, `imageUrl`, `productUrl`, `vendor`, `freeShipping`, `preparationDays`, but no explicit currency/unit fields, no seller ID/category, no structured availability/saleability evidence, no preparation/shipping object, no verified detail attributes/groups/variants, and no search-vs-detail evidence marker. Missing fields were simply omitted in places rather than represented explicitly.
4. **Currency mislabeling:** product-facing `priceDisplay` used `config.priceUnit.format(raw)`. With the previous default `UNKNOWN`, the historical state showed `4,800,000 (واحد نامشخص)`. The Basalam contract and historical artifact prices are raw Iranian rial integers; no `/10` conversion or Toman label is valid for product prices.
5. **Unvalidated product URLs:** `HttpBasalamApi.parseProduct` accepted any raw `url` string from responses without scheme/host validation; detail responses document no `url` field, and the live search sample omitted `url`. Missing URLs therefore cannot be reconstructed or guessed.

---

## 2. Architecture and Data Flow

```
Basalam search/list/detail JSON
        │  HttpBasalamApi.parseProduct
        │  - reads only the actual `url` field (never constructs one)
        │  - ProductUrl.validateOrNull(raw url)  ->  valid Basalam URL or null
        │  - sets per-field detail provenance flags only for detail responses
        │  - Product.mergeDetail keeps list/search values but preserves their
        │    non-detail provenance when detail omits the field
        ▼
ShoppingAgent candidates / detailedProducts
        │  M6 rules unchanged: filter, saleability from detail only,
        │  recommend only when detail.is_saleable == true
        │  recommendation reasons validated against detail facts or replaced
        ▼
session.recommendations (Recommendation(productId, grounded reason))
        │
        ├─► agent.view(session)  -> /api/state (existing endpoint, extended fields)
        │       recommendations[] + explicit currency/evidence/shipping/attributes/variants
        │       all URLs revalidated, search/list data never labelled detail
        │
        └─► buildRecommendationFinalMessage(session)
                deterministic grounded Persian text from the same evidence:
                products, rial prices, sellers, validated links or explicit unavailable note,
                verified characteristics/summary/description or honest unknown note,
                grounded reasons, saleability evidence, preparation/shipping,
                and multi-option comparison
```

The frontend continues to use `/api/state` (no new endpoint). Existing keys and response behavior are preserved; the UI already renders `priceDisplay`, `vendor`, `productUrl` (via `safeProductUrl`), `imageUrl`, etc., and now receives consistent rial strings plus richer optional fields.

---

## 3. Contract Changes (`/api/state` and tool-facing records)

### 3.1 Top-level `/api/state`

- Preserved: `sessionId`, `state`, `busy`, `mockMode`, `awaitingUser`, `assistantMessage`, `error`, `progress`, `budgetToman`, `realPaymentEnabled`, `missingPaymentSettings`, `usage`, `recommendations`, `selectedProduct` (when present), `checkout`.
- Product-facing currency is now explicit and always rial:
  - `priceUnit: "RIAL"`, `priceUnitLabel: "ریال"`, `currency: "IRR"`, `currencyLabel: "ریال"`.

### 3.2 Recommendation entries (backward-compatible extension)

All previous keys remain: `id`, `title`, `priceRaw`, `priceDisplay`, `rating`, `reviewCount`, `reason`, `saleability`, `imageUrl`, `productUrl`, `vendor`, `freeShipping`, `preparationDays`.

Added where supported by available evidence:

| Field | Meaning |
|---|---|
| `currency`, `currencyLabel`, `priceUnit`, `priceUnitLabel` | Explicit `IRR` / `ریال` / `RIAL` for product prices. |
| `priceDisplay` | Always raw number + `ریال` (e.g. `4,800,000 ریال`); raw `priceRaw` is unchanged. |
| `saleable`, `detailLoaded`, `evidenceLevel` | `true/false/null` (only detail-confirmed saleability is exposed; otherwise `null`/`unknown`), detail flag, and `detail` vs `search` evidence level. |
| `saleabilityEvidence` | Structured evidence object: `source`, `detailLoaded`, `field: is_saleable`, `value`, `status`, `confirmedSaleable`, `confirmedUnsaleable`, `note`. Values are `null`/`unknown` unless detail-loaded. |
| `availability` | Structured availability: `saleability`, `saleable`, `source` (`detail_is_saleable` vs `search_or_list_unknown`), `confirmed` (`detailLoaded && is_saleable == true`), and the six detail-gated availability values below. |
| `available`, `canAddToCart`, `showable`, `published`, `inventory`, `variantStock` | Top-level nullable availability facts; detail-confirmed only (null when only search/list data exists). Original search/list values remain available in `availabilityEvidence` with an explicit `search_or_list`/unconfirmed label. |
| `availabilityEvidence` | Per-field `{value, source, confirmed}` evidence for the six availability fields, so retained search/list values are explicitly labeled instead of masquerading as detail-confirmed. |
| `vendorId`, `category`, `summary` | Seller ID, category title, bounded summary (only when detail-confirmed; otherwise `null`). |
| `shipping` | `preparationDays`, `freeShipping`, `illegalIran`, `illegalSameCity` (alongside existing top-level flat keys). |
| `attributes`, `attributeGroups`, `variants` | Bounded verified detail evidence, with explicit `null` when no detail evidence exists; `*Truncated` flags only when bounded data was actually dropped. |
| `attributesEvidenceLevel`, `attributeGroupsEvidenceLevel`, `variantsEvidenceLevel` | `detail` when detail-confirmed; `search_or_list` when only list/search data exists; omitted/null when no data exists. |

Missing values are serialized as explicit `null` (e.g., absent URL, absent attributes/variants, absent vendor/inventory). No raw internal Java objects are exposed; all values are primitives, strings, lists, or maps.

### 3.3 Tool-facing records

- `compactRecord`, `detailRecord`, variants, and search output include `currency` / `currency_label`; product/variant price displays use `PriceUnit.RIAL.format(raw)`.
- `detailRecord` exposes `variants`/`attributes`/`attribute_groups` only when the corresponding detail provenance flag is true; otherwise it emits `null` plus `*_evidence_level: search_or_list`. Summary/description are similarly null unless detail-confirmed. The six availability fields (`inventory`, `can_add_to_cart`, `available`, `showable`, `published`, `variants_stock`) are emitted only when detail-confirmed, otherwise `null` alongside `availability_evidence` labeling any retained search/list values as `search_or_list` and unconfirmed; `compactRecord` includes `inventory_evidence_level` (`detail` vs `search_or_list`).
- `detailRecord` and variant records bound `discount` payloads and add `discount_truncated` when truncated.
- Search output top-level `price_unit` is `RIAL` with explicit `currency: IRR` and `currency_label: ریال`.
- `recommend` validates each reason against detail-grounded facts; reasons containing markup/angle brackets, digits, currency claims, URLs, negation tokens, or unsupported factual tokens are replaced with the deterministic fallback rather than trusted. Reason input is normalized to a single line before the 300-char check, and only the exact validated normalized string is returned.
- `recommend` caps, `MAX_RECOMMENDATIONS`, detail limits, and selection ordering are unchanged.

---

## 4. Persian User-Facing Output Improvements

`buildRecommendationFinalMessage(session, bestFound)` constructs the final message deterministically from `session.recommendations` and the detailed/candidate `Product` records so it cannot omit or contradict structured state. For each recommendation it includes:

- Actual product title and seller/vendor.
- Actual raw price formatted in rial (never Toman, never divided by 10).
- Direct link only if a validated Basalam URL exists; otherwise the explicit limitation `لینک مستقیم: در داده‌های فعلی در دسترس نیست`.
- Verified detail characteristics from flat attributes, attribute groups, and detail-confirmed variant properties, deduplicated and capped at 4 entries. When more verified entries exist, it appends `… (فهرست ویژگی‌ها کوتاه شده است)`.
- If no confirmed characteristics exist: an honest note that supplementary data exists only in list/search and is not confirmed by detail, or that supplementary characteristics such as material are not recorded. The “not recorded” sentence is never shown when confirmed characteristics, summary, or description exist.
- Detail-confirmed summary and description excerpts (bounded, single-line) when present.
- The validated recommendation reason (grounded or deterministic fallback), rating/review count when present, detail-confirmed saleability evidence (`is_saleable=true`), and evidence level (`detail` vs `search`).
- Preparation days and free-shipping status when present.

For multiple options it appends a concise structured comparison derived from the same facts:

- Cheapest option and difference from the most expensive option (in rial).
- Highest recorded rating (with review count).
- Fastest preparation time.

Behavior in non-recommendation paths is preserved: no-results and unconfirmed-saleability messages remain honest, and terminal text without recommendations is preserved. When recommendations exist, contradictory/generic LLM text is replaced by the grounded deterministic message (the original LLM message remains in history if it was a terminal assistant message; it is never shown as the grounded recommendation output).

System prompt updates require Persian concise answers grounded in tool facts, rial-only price wording with no conversion, and product links only when returned by tool output as `url`.

---

## 5. Price and Currency Rules

- Basalam product prices are raw Iranian rial (IRR) integers.
- Product-facing displays (`view()`, recommendation final message, compact/detail/variant records, fallback reasons, invoice/wallet displays in state) always use `PriceUnit.RIAL.format(raw)` — raw number preserved, label `ریال`.
- No Toman label and no `/10` or `*10` conversion for product display.
- `AppConfig` now defaults `BASALAM_PRICE_UNIT` to `RIAL`; legacy/blank/`UNKNOWN`/unrecognized values resolve to `RIAL` for runtime behavior. An explicit `TOMAN` value remains parseable for configuration compatibility (existing config tests), but product-facing output remains rial. `PriceUnit` enum legacy semantics (`UNKNOWN.format`, `toToman`, `parse`) remain intact for existing unit tests.
- `.env.example` now documents `BASALAM_PRICE_UNIT=RIAL`. The local ignored `.env` was not edited or committed.

---

## 6. Direct Product URL Source and Validation

### 6.1 Authoritative evidence inspected

- `PublicProductListItemResponse` / `PrivateProductListItemResponse` document a nullable `url` string field (no route/format constraint documented).
- `ReadProductResponse` (detail) has **no** `url` field.
- `POST /v1/products/search` documented 200 schema is empty (`{}`); the sampled M7.1 live search products had no `url`.
- Existing fixtures containing `url` use `https://basalam.com/p/<id>`; no authoritative evidence was found for constructing URLs from IDs, titles, slugs, or routes. Therefore no URL is ever constructed or guessed.

### 6.2 Validation rules (`ProductUrl.validateOrNull`)

Accepted only when all are true:

- Non-null, non-blank after trimming; no internal whitespace or ISO control characters.
- Parses as an absolute hierarchical URI.
- No userinfo; scheme is `http` or `https` (case-insensitive).
- No explicit port (`uri.getPort() == -1`).
- Host is exactly `basalam.com` or `www.basalam.com` (case-insensitive).
- Raw path is non-empty and not just `/`.

Otherwise returns `null`. The same validator is used in the HTTP parser, `Product` compact constructor (covering direct builder/legacy construction), tool records, structured recommendation/selected-product view, checkout `productLink`, checkout instructions sanitizer, and Persian final-message builder. `Product.mergeDetail` preserves search/list URL when detail has none; a detail URL (if actually returned and valid) takes precedence.

Checkout instructions pass through `ProductUrl.sanitizeUntrustedUrls`, which replaces URL-like tokens (`http(s)://`, `ftp://`, `www.`, `javascript:`, `data:`, `vbscript:`, `file:`, protocol-relative `//`) that fail canonical validation with `[لینک نامعتبر حذف شد]` while preserving valid Basalam URLs. `view()` revalidates checkout `productLink` and re-sanitizes checkout instructions before serialization.

Frontend: recommendation and checkout product links use `safeProductUrl` (same host/path/port/userinfo/control-character constraints). `safeUrl` remains scheme-restricted http(s) for product images and payment redirect URLs, which may legitimately live on non-Basalam hosts.

---

## 7. Evidence and Honesty Rules

- Detail-level evidence (`evidenceLevel=detail`) is only claimed when `Product.detailLoaded()` is true **and** the field's detail-provenance flag is true; attributes, attribute groups, variants, summary, description, `is_saleable`, and the six availability fields (`inventory`, `variantStock`, `canAddToCart`, `showable`, `available`, `published`) are exposed as detail only from detail data where supported. Search/list data is never upgraded to detail-confirmed; any retained search/list availability value is explicitly labeled `search_or_list`/unconfirmed in evidence objects.
- Search/list-level records are clearly marked `search` with `availability.source=search_or_list_unknown`; top-level `saleable` and availability fields are `null`, `saleability` is `unknown`, and `availability.confirmed` is `false` even if an undocumented list payload contains `is_saleable=true`.
- M6 saleability enforcement is untouched: `recommend` rejects any product without detail-confirmed `is_saleable=true` (atomic batch rejection), and `finishWithBestFound` only recommends detail-confirmed saleable products.
- Recommendation reasons are validated, not merely rewritten: unsupported facts, digits/currency amounts, URLs, and multi-line content cause the deterministic grounded fallback reason to be used.
- Missing attributes (for example, ceramic material not present in detail attributes/description evidence) are not invented; the final message explicitly states that supplementary characteristics such as material are not recorded only when no confirmed characteristic/summary/description exists.
- Missing/invalid URLs are `null` in state and explicitly described as unavailable in the Persian message; no search URL or guessed slug is substituted.
- Opaque discount objects are bounded before serialization to tool/view output, with an explicit truncation flag.

---

## 8. Tests and Results

### New / updated tests

- `src/test/java/com/basalam/ProductUrlTest.java` (new, 5 tests):
  - accepts canonical Basalam `/p/...` URLs (including `www`, query, uppercase host);
  - rejects null/blank, malformed, scheme/opaque/userinfo, root-only, untrusted hosts/suffix lookalikes, subdomain, ports, whitespace/control characters, `data:`/`javascript:`;
  - verifies `Product` builder and legacy constructor canonicalize untrusted URLs to `null`;
  - verifies `CheckoutStart`, manual gateway, and mock gateway reject/sanitize untrusted product URLs and instructions;
  - verifies explicit `null` serialization in structured JSON.
- `src/test/java/com/basalam/M7_2UserFacingRecommendationsTest.java` (new, 12 tests):
  - exact M7.1 Persian scenario with `53482927`, `72764927`, `19676383` reconstructed as offline synthetic regression fixtures: verifies structured `/api/state` fields, explicit nulls, legacy keys, rial displays `4,800,000 ریال` / `5,640,000 ریال` / `2,740,000 ریال`, preserved valid URL, rejected untrusted URL, attributes/variants evidence vs absent evidence, grounded Persian text with seller/reason/links/limitations/comparison, natural-language vs structured consistency, and no `تومان`;
  - explicit `TOMAN` config compatibility and default/UNKNOWN→RIAL mapping; raw rial number is not divided or mislabeled, and contradictory LLM intermediate text is not shown as the final message;
  - unconfirmed saleability candidate is never recommended or presented as purchasable;
  - D1 regression: unsupported material/dimensions/weight/inventory/free-shipping claims, Toman price claim, injected newline/URL are rejected and replaced by deterministic rial-formatted reasons; structured view/final message contain none of those claims;
  - D1 markup/negation regression: final recommendation, `/api/state`, and user-facing message assert deterministic fallback for «<قیمت ۹۹۹ تومان> گزینه مناسب», «<جنس چرم> گزینه مناسب», «موجود نیست» against a saleable detail, and «بدون پنبه» against detail-confirmed cotton, while valid Persian reasons and newline/control normalization are preserved and final state/message are consistent;
  - D2 regression: search/list variants, attributes, groups, and summary are not exposed as detail-confirmed when detail omits them (`null` + `search_or_list`), while detail-provided variants/attributes/groups/summary are exposed with `detail` provenance and preserved grounded reason;
  - D3 regression: characteristic summary includes detail attributes, group attributes, and variant properties; truncation is explicitly noted; summary/description are shown; no false “not recorded” claim;
  - D4 regression: `/api/state` serialization revalidates checkout links and sanitizes untrusted URL tokens in instructions;
  - D5 regression: list-only `saleable=true` without detail produces `saleable=null`, `saleability=unknown`, `availability.confirmed=false`, and null/unknown `saleabilityEvidence`; a search/list product with `inventory=5`, `can_add_to_cart=true`, `is_available=true`, `published=true`, etc. merged with a detail response supplying only `is_saleable=true` exposes none of those six fields as detail-confirmed in `detailRecord`/`view` (values stay labeled `search_or_list` in evidence), while a detail response supplying availability preserves those values with `detail` provenance; oversized/deeply nested discount payloads are bounded in product detail, variant records, and state view with `discount_truncated`.
- `src/test/java/com/basalam/ProductModelTest.java` (extended): mergeDetail tracks detail provenance flags (attributes/groups/variants/summary/description and the six availability fields) and never upgrades list-only fields; detail-supplied availability remains detail-confirmed; legacy `saleabilityStatus()` expectations preserved.
- `src/test/java/com/basalam/HttpBasalamApiTest.java` (extended):
  - search response with valid, `www`, missing, malformed, untrusted-host, and root-only URLs parses to the valid URL or `null` respectively; no guessed URL;
  - parser sets detail provenance flags only for detail responses and keeps search/list flags false; parsed search availability merged with a saleability-only detail stays search/list-labeled and unconfirmed;
- `src/test/java/com/basalam/agent/AgentToolCatalogTest.java` (extended): recommendation reason newlines/control characters normalize to a single line.
- `src/test/java/com/basalam/WebServerTest.java` (extended): static UI contains `safeProductUrl` guard; raw `<img ...>` recommendation reason is rejected in favor of the grounded rial fallback.
- Existing test expectation updates (contract updates, not weakening):
  - `AgentIntelligentSelectionTest.fallbackReplacesTerminalAssistantMessageWithGroundedRecommendationWhenDeadlineExpires` now asserts the grounded Persian recommendation message replaces generic/terminal text while still keeping the terminal message in history;
  - `AgentSearchTest` asserts tool search output `price_unit=RIAL` plus explicit `currency=IRR`/`currency_label=ریال`.
- Existing M4/M4.1/M5/M6 tests (saleability, selection, limits, retries, session behavior, checkout/payment safety) continue to run unchanged and pass.

### Full verification

- `mvn clean test` (Maven 3.10.3, JDK 17): **305 tests, 0 failures, 0 errors, 2 skipped** (the two pre-existing gated live tests: `BasalamLiveAuthTest`, `FreeModelLiveConnectivityTest`), BUILD SUCCESS. This supersedes the earlier 302-test remediation count and the initial 292-test count; the final pass added 2 D1/D5 regressions in `M7_2UserFacingRecommendationsTest` and 1 parser provenance test in `HttpBasalamApiTest`.
- `git diff --check`: clean (only LF/CRLF advisory warnings).
- No staged or committed changes; historical M7 FAIL and M7.1 docs preserved unchanged.

---

## 9. Limitations / Honest Notes

- No live Basalam/LLM validation was performed in M7.2; the M7.1 historical state did not preserve raw detail payloads, attributes, variants, or product URLs, so the regression test reconstructs an equivalent synthetic dataset offline.
- Direct URLs are only available when the authoritative API response itself returns a valid Basalam `url` on the expected host. For search responses without `url` and detail responses (which document no `url`), the recommendation exposes `productUrl: null` and the Persian output explicitly says the link is unavailable; no URL is guessed.
- Reason grounding uses a conservative allow-list over detail-confirmed facts and closed relevance wording, exact normalized-string validation, angle-bracket rejection, and conservative negation-token rejection; nuanced LLM phrasing or legitimate negated wording outside that vocabulary falls back to the deterministic grounded reason. This is intentional fail-safe behavior, not semantic proof of arbitrary Persian sentences.
- `PriceUnit.TOMAN` remains accepted from explicit configuration for backward compatibility, but user-facing product recommendations and records always present raw amounts as `ریال`.
- Product titles, reasons, attributes, and seller text remain seller/LLM-derived data; the system prompt and deterministic message enforce evidence grounding, but no new live validation of upstream data quality was performed.
