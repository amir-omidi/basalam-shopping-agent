# Milestone 6 — Intelligent Product Selection Report

| | |
|---|---|
| **Date** | 2026-12-30 |
| **Milestone** | M6 — Intelligent Product Selection |
| **Status** | **Complete for the requested offline scope.** Evidence-rich documented detail facts, fact/judgment separation guidance, uncertainty handling, confirmed-saleability enforcement on recommendations, bounded detail output, and honest fallback behavior are implemented and covered by deterministic offline tests. |
| **Repository** | `C:\Users\Amirhossein\IdeaProjects\basalam-shopping-agent` |
| **Baseline** | `main`, HEAD `dab9e4a feat: complete milestone 5 product discovery`; changes are uncommitted. |
| **Constraints preserved** | Java 17, Maven, JDK `HttpClient`, Jackson, JUnit 5 only; no Spring/DB/new frameworks/dependencies; no new endpoints, allowlist entries, or tools; no hardcoded shopping workflows or gift/gaming/birthday heuristics; no live Basalam/LLM/payment calls; no commit/branch change/reset/clean/stash. |

---

## 1. Baseline and Design Summary

Milestone 5 left product selection with a thin detail record: the LLM saw availability flags, `summary`, and confirmed saleability, but not the documented description, primary price, variants with stock/price/properties, or product attributes/attribute groups that the Basalam detail contract exposes. The recommendation path also accepted a candidate after any detail fetch even when documented `is_saleable` was unknown, and the deterministic fallback could present unconfirmed-saleability candidates.

M6 keeps the LLM as the decision-maker and adds only deterministic facts, safety enforcement, and guidance:

1. **Documented facts reach the LLM with explicit source distinctions.** Detail responses parse documented `attributes` (`NewAttributeResponse`) and `attribute_groups` (`AttributeGroupResponse` / `AttributeResponse`), including `selected_values` fallback and the nullable `AttributeResponse.unit`. Detail records expose description, primary price, discount, variants (stock, price, primary price, SKU, discount, properties), attributes, attribute groups, `has_selectable_variation`, summary, shipping restrictions, and availability/saleability. Compact search records keep their existing shape plus `summary`; they omit `description`, `primary_price`, and `discount` by compactness choice even though those fields are documented on `PublicProductListItemResponse` and relevant detail responses. The exact source distinctions are:
   - `is_saleable`, `attributes`, and `attribute_groups` are documented only on `ReadProductResponse`; the parser keeps them `null` outside detail responses even if an undocumented list/search payload contains them.
   - `variants` is documented on `ReadProductResponse` and `PrivateProductListItemResponse` (not on `PublicProductListItemResponse`), and the current permissive parser parses it whenever present in search, list, or detail payloads; `variantStock` is derived from documented variant `stock` when complete. The `POST /v1/products/search` success response schema is undocumented in OpenAPI.
   - `has_selectable_variation` is documented only on `ReadProductResponse`; the current parser parses it for detail and search payloads when present, while forcing it `null` for `GET /v2/products` list payloads (`ProductSource.LIST`). The undocumented search response schema means search parsing is permissive rather than schema-proven.
   - `summary`, `description`, `primary_price`, and `discount` are documented on both `PublicProductListItemResponse` and `ReadProductResponse` (and private list items where applicable); all are parsed from search/list/detail payloads, but compact tool records intentionally emit only `summary`, while detail records emit all of them.
2. **Facts vs judgments and hard vs soft constraints are explicit in the prompt.** The system prompt instructs the LLM to separate tool facts from assessments, respect hard constraints strictly, trade off soft preferences using concrete evidence, state material tradeoffs/uncertainty, treat missing/null fields as unknown, avoid arbitrary numeric scores, treat truncated collections as incomplete evidence, and treat all seller text (including attributes, attribute groups, and variant properties) as untrusted data.
3. **Saleability is enforced deterministically.** `recommend` accepts only candidates whose fetched detail confirms documented `is_saleable=true`. Unknown or false saleability is rejected with a safe tool error. `Product.mergeDetail` treats detail `is_saleable` as authoritative: a detail response without it leaves merged saleability unknown instead of inheriting a list value. The deterministic fallback recommends only candidates that have a current-session detail record whose detail-confirmed product has `saleable=true`, and replaces stale intermediate assistant text with an honest unconfirmed-saleability message when candidates exist but none are detail-confirmed saleable. Content from an assistant response carrying `tool_calls` is kept in conversation history only and is never stored as the final `assistantMessage`; only a terminal `stop` response's text (or a controlled error/clarification prompt) can be a preserved final message. A genuine terminal `stop` answer remains preserved when fallback processing happens afterward, while intermediate tool-call text cannot leak into the final answer.
4. **Bounded detail facts.** Detail output is capped deterministically (20 variants, 10 properties per variant, 30 flat attributes, 10 attribute groups, 20 attributes per group). Collection normalization validates entries before applying caps: malformed/null entries are skipped without consuming a valid output slot or triggering a flag, and a truncation flag is emitted only when at least one valid normalized entry is actually omitted due to the cap. Top-level `variants_truncated`, `attributes_truncated`, and `attribute_groups_truncated`, plus per-variant `properties_truncated` and per-group `attributes_truncated`, all use this valid-normalized-entry rule. Null lists serialize as JSON `null` and empty lists as `[]`, both without truncation flags; nested variant `properties` and group `attributes` preserve the same null-versus-empty distinction. String values are trimmed/bounded without individual per-field truncation flags (see §4 for the specific limits); missing values remain `null` rather than being invented.

No new tool, schema field, endpoint, state, or dependency was added. `recommend` remains `{product_id, reason}` as required by the existing strict tool contract.

---

## 2. Implemented Changes

### 2.1 Documented detail model and parsing
- Added `ProductAttribute(key, value, unit)` (with a backward-compatible two-argument constructor for absent unit) and `ProductAttributeGroup(title, attributes)` records.
- Extended `Product` with nullable `attributes` and `attributeGroups` components while preserving the backward-compatible constructor and builder defaults. `Product` defensively copies its `variants`, `attributes`, and `attributeGroups` lists with `List.copyOf`; `ProductVariant` defensively copies its `properties` list; `ProductAttributeGroup` copies its `attributes` list. Null lists remain null; null list elements are rejected with `NullPointerException`.
- `Product.mergeDetail` preserves list attributes when detail attributes are absent (`null`) and replaces them when detail provides a list (including empty). Saleability is detail-authoritative: `d.saleable` is used directly, so a detail response without `is_saleable` produces unknown (`null`) rather than preserving a list-level value.
- `HttpBasalamApi.parseProduct` parses `attributes` and `attribute_groups` only for detail responses; list/search records keep them `null` and `is_saleable` is also forced `null` outside detail. `variants` is parsed from search/list/detail payloads whenever present; `has_selectable_variation` is parsed from search/detail payloads when present and forced `null` for list (`GET /v2/products`) payloads.
- Flat attributes require non-blank `key`/`value`; incomplete entries are skipped. Flat `NewAttributeResponse` attributes have no documented unit, so their `unit` is `null`.
- Attribute groups require a title and array of attributes. A group attribute uses its documented direct `value` when present; otherwise it uses documented `selected_values` in order, preferring a non-blank `title` and falling back to the raw `value`, joined with `، ` and bounded to 300 characters. Entries with no recoverable value are skipped rather than guessed. The documented nullable `unit` is preserved and bounded to 120 characters without normalization.

### 2.2 Detail tool output for evidence-based selection
- `compactRecord` now includes `summary` when available while omitting the richer fields (`description`, `primary_price`, `discount`, `variants`, `attributes`, `attribute_groups`, `has_selectable_variation`, etc.) by compactness choice. `summary`, `description`, `primary_price`, and `discount` are documented on `PublicProductListItemResponse` (and private list items where applicable) as well as `ReadProductResponse`; the parser can retain them on the underlying `Product` for search/list sources, but only `summary` is emitted in compact tool output. `variants` and `has_selectable_variation` are not emitted in compact output either; see §1 for their exact documented source distinctions.
- `detailRecord` exposes `description`, `primary_price_raw`, `primary_price_display`, `discount`, `has_selectable_variation`, and bounded `variants`, `attributes`, and `attribute_groups`, alongside existing availability/saleability/shipping fields. `purchasable` is never emitted.
- Variant records expose `id`, `stock`, `price_raw`, `price_display`, `primary_price_raw`, `discount`, `sku`, and documented property/value pairs. A variant's `properties` is JSON `null` when unknown/absent (`ProductVariant.properties == null`), `[]` when explicitly empty, and a bounded array otherwise; `properties_truncated` is emitted only when valid properties are omitted by the cap. Attribute records expose `key`, `value`, and nullable `unit`; groups expose `title` and bounded `attributes` with the same null/empty/truncation convention.
- All collection caps normalize and validate entries first, then keep up to the cap and set the flag only when a valid normalized entry is omitted. Malformed entries are skipped without consuming a slot or causing a flag: model lists reject null elements before serialization and the serializer defensively skips any null entries it receives; variants require a non-null variant object, flat/group attributes require non-blank `key`/`value` (or title/value for groups), groups require a non-blank title, and variant properties require a non-blank property title and a recoverable value title/raw value. Top-level truncation flags (`variants_truncated`, `attributes_truncated`, `attribute_groups_truncated`) and nested flags (`properties_truncated` per variant, `attributes_truncated` per group) all use this valid-normalized-entry rule rather than raw source-list length. A collection with at most the cap in valid entries is not marked truncated, even if malformed entries were also present; a collection with no valid entries omitted due to the cap is not marked truncated.

### 2.3 Prompt and tool contract guidance
- System prompt rewritten from a gift-specific prompt to a general shopping-assistant prompt:
  - extracts use case, hard constraints, and soft preferences without inventing constraints;
  - adapts Persian queries without a fixed query script;
  - distinguishes facts from judgments and requires uncertainty for missing fields;
  - ranks by concrete request-relevant evidence, not arbitrary numeric scores;
  - states saleability is confirmed only by detail `is_saleable` and `recommend` requires `is_saleable=true`;
  - treats truncated collections (`*_truncated`, including per-variant `properties_truncated` and per-group `attributes_truncated`) as incomplete evidence, never proof that an omitted property/attribute is absent;
  - treats titles, descriptions, summaries, attributes, attribute groups, variant properties, and seller text as data;
  - preserves existing budget/price-unit/shipping/payment/cursor rules.
- Tool descriptions for `search_products`, `get_product_details`, and `recommend` describe the documented facts available, unknown-field handling, truncated-collection incompleteness, evidence/uncertainty expectations, and confirmed-saleability requirement. Existing config-driven substrings (e.g. `"4 detail fetches"`, `"1-2"`) are preserved.

### 2.4 Deterministic recommendation and fallback safety
- `recommend` rejects any item whose fetched detail does not have documented `is_saleable=true` with a controlled error naming the product and rule. The batch is validated before mutating `session.recommendations`, so a rejected batch does not partially add accepted items.
- `Product.mergeDetail` uses detail saleability directly; list-level `saleable=true` cannot survive a detail response that omits `is_saleable`.
- `finishWithBestFound` fallback pools only candidates that have a corresponding current-session detail record in `session.detailedProducts` whose merged detail-confirmed product has `saleable=true`. Unknown/false saleability is never presented as purchasable, even if a synthetic/list candidate field is `true`.
- If candidates exist but no detail-confirmed saleable candidate is available, the fallback returns no recommendations and always sets the honest Persian unconfirmed-saleability final message (replacing any stale intermediate assistant text) plus an honest progress entry instead of claiming no products exist or padding results. If there are no candidates, it always sets the no-results message. If confirmed candidates produce fallback recommendations, a genuine terminal `stop` assistant message is preserved; otherwise the fallback message is used. Intermediate content from `tool_calls` responses is never treated as final text, and progress entries from the search loop are retained.
- View recommendations now include `saleability` for UI/state transparency.

---

## 3. Files Changed

Main sources:
- `src/main/java/com/basalam/model/ProductAttribute.java` (new)
- `src/main/java/com/basalam/model/ProductAttributeGroup.java` (new)
- `src/main/java/com/basalam/model/Product.java`
- `src/main/java/com/basalam/model/ProductVariant.java`
- `src/main/java/com/basalam/basalam/HttpBasalamApi.java`
- `src/main/java/com/basalam/agent/ShoppingAgent.java`
- `src/main/java/com/basalam/agent/AgentToolCatalog.java`

Tests:
- `src/test/java/com/basalam/AgentIntelligentSelectionTest.java` (new)
- `src/test/java/com/basalam/HttpBasalamApiTest.java`
- `src/test/java/com/basalam/ProductModelTest.java`
- `src/test/java/com/basalam/AgentSearchTest.java`
- `src/test/resources/fixtures/synthetic_product_detail_documented.json`

Reports:
- `reports/M6_INTELLIGENT_PRODUCT_SELECTION.md` (new)
- `reports/log.md` (M6 entry appended; prior history preserved)

---

## 4. Behavior and Safety

- **OpenAPI compliance:** all newly parsed/exposed product facts are documented (`description`, `primary_price`, untyped `discount` object, `attributes`/`attribute_groups` on `ReadProductResponse`, nullable `AttributeResponse.unit`, `variants`, `has_selectable_variation`, etc.). `discount` remains an opaque JSON object, matching the documented untyped schema. No undocumented API parameters or fields were added. `summary`, `description`, `primary_price`, and `discount` are documented on both `PublicProductListItemResponse` and `ReadProductResponse`; compact records intentionally emit only `summary`, while detail records emit all of them. `is_saleable`, `attributes`, and `attribute_groups` are forced `null` outside detail responses. `variants` is parsed whenever present on search/list/detail payloads (documented on `ReadProductResponse` and `PrivateProductListItemResponse`; not on `PublicProductListItemResponse`), and `has_selectable_variation` is parsed on detail/search payloads when present and forced `null` on `GET /v2/products` list payloads; the search response schema is undocumented, so that search-side parsing is permissive.
- **Unknown vs false:** nullable parsing is preserved; missing detail facts appear as JSON `null` in tool output so the LLM sees them as unknown rather than inferred. Null and explicitly empty collections remain distinct for top-level `variants`/`attributes`/`attribute_groups`, nested variant `properties`, and nested group `attributes`.
- **Saleability:** only detail-level `is_saleable=true` can be recommended; `mergeDetail` is detail-authoritative for saleability; fallback requires a current-session detail record with `saleable=true`; search/list records remain `saleable=null` / `saleability=unknown`; no `purchasable` field is emitted.
- **Final assistant message:** content from an assistant response with `tool_calls` is stored only as conversation history and never assigned to `session.assistantMessage`; only a terminal `stop` response's content (or a controlled error/clarification prompt) becomes the preserved final assistant text. A clarification prompt is cleared when the user reply resumes the request, and unconfirmed/empty fallback always replaces stale text with the honest fallback message. Genuine terminal `stop` text is preserved when fallback processing happens afterward and confirmed recommendations exist. Search-loop progress history is retained through all fallback branches.
- **Bounds, truncation, and caching:** detail facts remain within existing detail fetch limits, session caches, deadlines, cancellation, and session isolation. Collection caps normalize/validate entries first and emit the explicit top-level and nested flags described in §2.2 only when valid normalized entries are actually omitted; malformed/null entries are skipped without consuming slots or triggering flags. Null lists and empty lists serialize distinctly with no flags. String bounds are enforced without individual per-field flags:
  - parser-side: `summary` 500, `description` 2000, flat/group attribute key/title/group title/unit/variant selected-value title/raw value 120, attribute value 300, joined `selected_values` value 300;
  - serializer-side: attribute key/unit, group title, variant property name/value 120; attribute value 300. `summary` and `description` are emitted as parsed (bounded by the parser).
  - `Product` top-level lists and `ProductVariant.properties` are defensively copied with `List.copyOf` (null lists preserved; null elements rejected), matching `ProductAttributeGroup`; `discount` remains an opaque `JsonNode` and is not deep-copied as an immutable structure. The cached product is not mutated by agent code, but the report does not claim deep immutability for opaque JSON fields.
- **No scoring/workflows:** no numeric ranking score, hardcoded gift/gaming/birthday workflow, or new heuristic was added.

---

## 5. Tests Added

All tests are deterministic and offline using existing fakes/local fixtures; no live Basalam, LLM, or payment calls were made.

- `HttpBasalamApiTest`:
  - extended synthetic detail fixture assertions for documented `attributes` and `attribute_groups` (including `selected_values` fallback);
  - verifies list responses do not expose detail-only attributes/groups, and malformed/incomplete attribute/group entries are skipped without inventing values;
  - verifies nullable `AttributeResponse.unit` parsing/preservation, direct `value` precedence over `selected_values`, multiple selected values with title-preferred/raw-value fallback joined by `، `, null vs empty vs missing attributes/groups, and parser-side string bounds;
  - verifies search/list payloads parse documented `variants` (including variant stock/properties), search payloads parse `has_selectable_variation` while list payloads force it `null`, and detail-only `is_saleable`/`attributes`/`attribute_groups` remain `null` outside detail responses (`searchAndListParseVariantsAndSearchParsesSelectableVariationWhileDetailOnlyFieldsStayNull`), alongside existing detail-only assertions in `parsesSaleableOnlyFromDocumentedDetailResponse`, `searchPageReturnsSearchProductsWithoutListingFallbackMetadata`, and `detailAttributesAndGroupsSkipIncompleteEntriesAndStayDetailOnly`.
- `ProductModelTest`:
  - old constructor/builder defaults for new fields remain `null`;
  - `mergeDetail` preserves list attributes when detail omits them and replaces them when detail provides values (including empty lists);
  - `mergeDetail` saleability is detail-authoritative (detail `null` becomes merged `null` even when list was `true`; detail `true`/`false` propagate);
  - defensive copies reject later caller mutation for `Product` lists, `ProductVariant.properties`, and `ProductAttributeGroup.attributes`; null lists stay null and null elements are rejected; `ProductAttribute` unit is nullable and backward-compatible.
- `AgentSearchTest`:
  - existing max-rounds and soft-deadline fallback tests now fetch detail confirmation for the fallback candidates, preserving their original round/deadline/recommendation assertions without weakening M5 coverage.
- `AgentIntelligentSelectionTest` (new):
  - detail tool output exposes description, primary price/discount, variants with stock/price/properties, attributes/attribute groups (including `unit`), summary, and saleability while compact search records omit the richer detail fields;
  - missing facts remain explicit `null` and unconfirmed saleability is rejected by `recommend` with a safe error;
  - fallback recommends only detail-confirmed saleable candidates, rejects list-only `saleable=true` and detail-null saleability, never recommends explicit `saleable=false`, replaces stale intermediate assistant text with the honest unconfirmed-saleability message, does not preserve nonblank `tool_calls` content as final assistant text when confirmed candidates exist, preserves genuine terminal `stop` assistant text when confirmed-candidate fallback occurs, clears a clarification prompt after a user reply so it cannot leak into fallback text, and uses the no-results message for empty candidates;
  - `recommend` batch rejection is atomic and does not partially mutate recommendations;
  - detail output is bounded with top-level and nested truncation flags, at-cap collections are unflagged, empty and null collections serialize distinctly without flags (including nested variant `properties` null vs empty), and string bounds are enforced;
  - malformed entries before/among valid nested variant properties, group attributes, and top-level attributes/groups are skipped without consuming cap slots or triggering flags unless valid entries are actually omitted; exact-valid-at-cap and over-cap cases are covered;
  - system prompt and tool descriptions contain the evidence/uncertainty/no-numeric-score/saleability/truncated-collection guidance;
  - cached detail results retain rich facts and reset clears the session cache.

Existing M4/M4.1/M5 tests were retained without weakening; the two M5 fallback tests were extended to include detail confirmation, and the existing `mergeDetail` null-field expectation was corrected for detail-authoritative saleability.

---

## 6. Verification

- `mvn clean test` (Maven 3.10.3, JDK 17): **280 tests, 0 failures, 0 errors, 2 skipped, BUILD SUCCESS**.
- Skipped tests are the existing explicitly gated live tests: `BasalamLiveAuthTest` and `FreeModelLiveConnectivityTest`.
- `git diff --check`: clean (only LF/CRLF line-ending warnings from Git).
- No live API/LLM calls or real payment/cart/order actions were performed.
- No commit, branch change, reset, clean, stash, or discard of user changes was performed.

---

## 7. Remaining Limitations

1. Live Basalam behavior for detail `attributes`/`attribute_groups`, discount shapes, and variant property variations remains unverified because live calls are disabled.
2. `discount` is passed through as the documented untyped JSON object; M6 does not interpret or compute discount arithmetic.
3. The LLM remains responsible for interpreting hard/soft constraints and writing evidence-based reasons; deterministic code enforces only unambiguous rules (budget, stock, availability flags, price presence, saleability, bounds, and strict tool validation).
4. Recommendation evidence quality depends on the configured LLM and on which documented detail fields Basalam actually returns; missing fields are surfaced as unknown rather than guessed.
5. The deterministic fallback is intentionally conservative and may return no recommendations when candidates lack confirmed saleability, even if the LLM could have selected them after fetching details.
