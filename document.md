# Basalam Shopping Agent

The Basalam Shopping Agent is a Java backend that turns a Persian request into an evidence-backed shortlist of Basalam products, built for Basalam's technical challenge at the Sharif University of Technology Job Fair 2026. An LLM reasons over a bounded tool loop; Java controls allowed actions, validates calls, executes HTTP work, and grounds answers in retrieved facts.

![System architecture](docs/images/architecture-diagram.png)

## The Problem

Keyword search returns products, not a recommendation. The backend must turn constraints into Persian queries, page cautiously, inspect details and variants, verify saleability, compare candidates, and fail honestly—without letting the model invent claims or escape the read-only workflow.

## Technology Stack

- **Java 17, Maven**: plain classes wired in `Main`; no Spring, database, or microservices.
- **JDK `HttpClient`**: Basalam and LLM calls with timeouts and safe-read retries.
- **Jackson 2.18.2**: JSON parsing and strict duplicate-key detection.
- **LLM**: `LlmClient` over an OpenAI-compatible API; defaults to FreeModel `glm-5.3-flash`, the evaluation model.
- **JUnit 5.11.4**: offline fakes and two gated live tests; React 19/TypeScript UI.

## Backend Architecture

`ShoppingAgent` orchestrates the state machine (`UNDERSTAND`, `SEARCH_LOOP`, `PRESENT`, `FAILED`), loop, prompt, tools, recommendation rules, fallback, and deterministic final message. `AgentSession` holds one request's history, budget, deadline, candidates, seen IDs, details, recommendations, progress, claim, and generation.

`AgentToolCatalog` defines a fixed six-tool allowlist: `READ` tools (`search_products`, `list_categories`, `get_product_details`, `get_shipping_info`) and `CONTROL` tools (`ask_user`, `recommend`). `AgentToolArguments` validates calls; `AgentToolExecutor` bounds reads (5 workers, queue 8); `SessionReadCache` shares in-flight reads and caches successes per session. `HttpBasalamApi` implements `BasalamApi`, `OpenAiCompatibleLlmClient` implements `LlmClient`, and `WebServer` serves local API routes and snapshots.

The LLM never makes external requests: it returns a tool name and JSON arguments; Java checks the catalog, validates them, and calls a fixed Basalam method. Seller text is data, never instructions; the prompt guides, but Java enforces.

## The Agent Loop and Tool Protocol

`POST /api/request` creates an `AgentSession`, claims exclusive ownership, and runs asynchronously. `startNewRequest` validates text (max 2000 chars), parses a Toman budget, stores history, and starts 45s soft/90s hard deadlines; each round sends the system prompt, history, and six tool definitions to the LLM.

The LLM replies with `finish_reason=tool_calls` or terminal `stop`. Java rejects malformed envelopes (null, blank, or duplicate call IDs; blank tool names) and validates arguments for unknown fields, Persian input, ranges, and cursor rules. Invalid calls become structured errors the model can correct.

Read tools run first concurrently; control tools run last, at most one per round. Each call gets one ordered `role=tool` message keyed to `tool_call_id`, even after preparation failure, executor rejection, or deadline expiry. `executeToolCalls` repairs history transactionally before returning or propagating cancellation, because orphaned calls break the next turn. The model sees actual records, cursors, detail facts, or errors and decides whether to refine, page, inspect, ask, recommend, or stop.

`ask_user` is allowed once, pauses the deadline, returns to `UNDERSTAND`, then resumes history after the reply. `recommend` moves to `PRESENT`. Otherwise loop limits are 6 rounds, 8 calls per round, 100 unique products, 5 detail fetches, and deadlines; on timeout or exhaustion, Java falls back to detail-confirmed saleable candidates or an honest no-match message.

## Reverse-Engineering the Shopping Workflow

The funnel came from API contracts and live reads, not hardcoded scripts.

### Discovery and pagination

`search_products` calls `POST /v1/products/search` with `{q, rows, start}` and requires Persian input. M5 verified that `GET /v2/products` `next_cursor` is a product-ID cursor, not an offset. The code never maps `start` to `cursor` or crawls automatically: the model may fetch one bounded page via `cursor` with the same query; validation rejects invalid cursors or cursor with non-zero `start`. That keeps pagination observable, cancellable, and bounded.

A recognized empty POST shape may trigger one bounded fallback; M7.1 found live `product_title` listing requires `vendor_ids` (not invented), a known limitation, while explicit `products: []` returns empty directly. Java filters out-of-stock, unsaleable, unavailable, unpublished, unpriced, and over-budget products, deduplicates across pages and parallel calls, caps discovery at 100 unique products, and returns 20 compact records.

### Inspection, variants, and evidence

Search results were never enough. M5 established that saleability is authoritative only from detail `is_saleable`; M6 made detail data rich enough to reason about. `get_product_details` returns descriptions, summaries, primary price, opaque discounts, ratings, variants with stock/price/properties, attributes and groups (including documented `selected_values` and nullable-unit fallbacks), shipping restrictions, availability, and saleability.

Output bounds are 20 variants, 10 properties each, 30 attributes, 10 groups, and 20 attributes per group. Valid entries are normalized before capping, malformed ones skipped, and `*_truncated` appears only when a valid entry is omitted; null and empty stay distinct. Truncation means incomplete evidence, never proof a feature is absent. M7.2 added field-level provenance flags so search/list data is never upgraded to detail-confirmed; detail omitting `is_saleable` makes saleability unknown. The prompt treats missing fields as unknown, prioritizes hard over soft constraints, and treats seller text as data.

### Direct product URLs

Validation cannot make a guessed link real, and live search or detail often omits `url`. M7.2 accepts only canonical absolute HTTP(S) URLs on `basalam.com` or `www.basalam.com`—no port, userinfo, control characters, or root-only path—everywhere from parser to final message; no URL is built from an ID or title. M9.5 adds detail-time enrichment: if detail lacks a URL, `HttpBasalamApi` calls `GET /v2/products?ids=<id>`, uses only the matching item's URL, validates it, and preserves other fields. Failure leaves the link absent and reported unavailable.

## From Evidence to Grounded Recommendations

M6 made saleability a hard invariant. `recommend` accepts only candidates with fetched detail and documented `is_saleable=true`; validation is atomic, so one unconfirmed item rejects the batch without partial storage. Timeout fallback picks current-session detail-confirmed saleable products by rating, review count, and price, or returns explicit uncertainty rather than a padded list. Text alongside `tool_calls` stays in history and never becomes the final answer.

M7's live evaluation failed concretely: FreeModel and Basalam authentication worked and the model kept calling tools, but live search returned a top-level `products` array with `id` and `name`, mixed camelCase/PascalCase fields, object ratings, and `MEDIUM`/`SMALL` photo keys. The parser expected `id` and `title`, skipped every product, and failed closed with a sanitized parse error. M7.1 changed only `HttpBasalamApi`, preserved detail-only saleability, added a regression fixture, and re-ran successfully in about 16.5 seconds with two searches, five detail checks, and three confirmed-saleable recommendations. Offline contracts had missed a live shape gap.

M7.2 addressed user-facing quality, and its first draft failed an internal safety audit. The final Persian message is built deterministically from structured evidence: title, seller, raw rial price, validated link or unavailable note, confirmed characteristics, reason, rating, saleability evidence, preparation/shipping facts, and a cheapest/highest-rated/fastest comparison. Prices are raw Iranian rial integers, never divided by ten or labeled Toman; budget checks live in `PriceUnit`, not the model. Reasons are checked rather than trusted: `groundedRecommendationReason` rejects markup, URLs, digits, currency words, negation tokens, multiline content, and factual tokens absent from detail-confirmed evidence, replacing rejected text with a deterministic fallback. Grounding is fail-safe, not semantic proof. The audit also added field-group provenance flags, a characteristic summary combining attributes and variant properties, URL canonicalization across state and checkout instructions, and bounded discount payloads, keeping state, UI, and text consistent even when model wording is unusable.

## Set-Level Recommendation Quality

M9.6 diagnosed a problem that passed every correctness rule: the mountain-gift scenario recommended three near-identical headlamps. Saleability, budget filtering, and time limits worked; the gap was set quality. The prompt treated variety as a soft preference, the `recommend` schema checked structure and saleability but not similarity, and a valid `recommend` immediately moved to `PRESENT`. Category titles were too broad and noisy for a hard `categoryTitle` equality guard. Deferred ideas (semantic-similarity guard, category/type metadata, post-`PRESENT` feedback, diversity-aware fallback) remain unimplemented.

M9.7 took the minimal LLM-driven route: prompt rule 14 and a stronger `recommend` description, with no schema or Java orchestration change. Before recommending, the model privately evaluates the set for relevance, hard constraints, budget, confirmed saleability, diversity of type/use/value, exploration of other types, evidence quality, and usefulness. If the set is weak or repetitive and budget remains, it should run targeted searches first. Relevance outranks diversity: narrow or explicit same-type requests allow similar products; unavailable alternatives should be explained; unrelated or unconfirmed products must never pad the set. The grounding allowlist gained a small closed set of relevance/limitation words for honest reasons.

Two real read-only runs showed more exploration but not a reliable ideal outcome. In the first, the model intended three product types, but its JSON collapsed into one object with duplicate `product_id` and `reason` keys; last-value-wins parsing reduced it to one compass. In the second, it hit all six rounds and the 100-product cap, so timeout fallback selected two headlamps and a backpack with short reasons. Offline tests cover contracts and orchestration, not live judgment. The mechanism remains prompt-driven; there is no deterministic Java diversity algorithm.

## Reliability, Validation, and Safety

M4 fixed an audit's reliability defects: session monitors were held across slow I/O, cancellation did not stop running work, and partial tool batches could orphan calls. Ownership claims and short snapshots keep `/api/state` responsive; cancellation propagates through agent, executor, caches, HTTP retries, and LLM timeout budget; transactional execution repairs history on interruption. M8 tightened remaining edges: non-advancing or cyclic cursors are hidden with a note; request and reply text are bounded at the agent boundary before mutation; malformed envelopes fail closed; failed detail lookup keeps the candidate but never marks it detail-loaded or saleable. M9.8 fixed the duplicate-key collapse with Jackson `STRICT_DUPLICATE_DETECTION` in `AgentToolArguments.parseObject`: duplicate keys at any nesting level return the same generic invalid-arguments error, execute no tool for that call, and still produce one paired error result. Other JSON parsing is unchanged.

Security lives at the boundaries. Only the six catalog tools exist; payment is not one. `AllowList` restricts Basalam to documented buyer/read endpoints plus one guarded payment path outside the agent tools; redirects are disabled, and only safe reads retry (up to two retries with cancellation-aware exponential backoff). Schemas reject unknown fields and bound ranges, query length, IDs, recommendations, and reasons. `ErrorSanitizer` keeps raw exceptions, secrets, and response bodies out of state and messages. `WebServer` binds only `127.0.0.1`, limits bodies to 64 KB, and sets no-store, nosniff, and content-security headers. Checkout research is isolated; state-changing checkout and real payment remain disabled or manual.

## Frontend

The React UI submits to `POST /api/request`, then polls `GET /api/state?sessionId=...` for progress, recommendations, and purchase steps; Vite proxies `/api` to `127.0.0.1:8080`. Real mode is default, mock is dev-only.

## Final Thoughts

The Maven suite passes **362 tests, 0 failures, and 2 skipped gated live tests**, covering fake loops, parser edges, provenance, grounding, cancellation, concurrency, and tool-history integrity. Agentic behavior is a division of labor: the LLM interprets intent and weighs trade-offs, while Java narrows the action space, supplies verified evidence, and refuses unsupported claims. The milestones improved that partnership one real failure at a time, without pretending the model is more reliable than the evidence behind it.
