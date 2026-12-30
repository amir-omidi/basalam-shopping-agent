# M8 — Backend Hardening and Agent Reliability

| | |
|---|---|
| **Date** | 2026-12-30 |
| **Milestone** | M8 — backend hardening and agent reliability verification/fixes across B1–B8 |
| **Status** | **Implemented and offline-verified.** All focused regression paths pass; no live Basalam or LLM calls were made. |
| **Repository** | `C:\Users\Amirhossein\IdeaProjects\basalam-shopping-agent` |
| **Baseline** | `main`, HEAD `a2299a0d5c9ed6ab8dba512516a2ac4545c601a6` (M7.2 committed); clean working tree at M8 start. |
| **Scope** | Offline Java/tests/docs only. No Spring Boot, database, Hibernate, Redis, infrastructure, new LLM SDK, microservice, ranking engine, ML, monitoring, load test, frontend change, real payment, new Basalam endpoint, dependency, secret, or `.env` inspection. |
| **Preserved behavior** | M6/M7/M7.1/M7.2 selection, saleability, provenance/URL validation, rial formatting, and grounded Persian recommendation behavior. |

---

## 1. Executive Summary

M8 hardens the existing `ShoppingAgent` and verifies the already-present reliability mechanisms across the eight required areas (B1–B8). Inspection confirmed that the existing bounded loop, strict argument validation, per-session cache, clarification state machine, recommendation invariants, sanitizer, and concurrency claims were already implemented and covered. Four concrete gaps were fixed with minimal, local changes in `ShoppingAgent.java`, without changing the LLM's role as decision-maker or adding hardcoded shopping workflows/ranking:

1. **Causal cursor termination:** `next_cursor` that does not advance (equals the requested cursor) or points back to a cached/in-flight listing page for the same query/rows/start is no longer re-exposed; pagination stops with an explicit bounded note.
2. **Agent-boundary user input bounds:** `startNewRequest` and `handleUserReply` now enforce the same 2000-character limit as the HTTP layer and reject null/blank request text before mutating session state.
3. **Malformed tool-call envelopes:** tool-call batches with null/blank/duplicate IDs, null calls, or null/blank tool names fail closed with the existing sanitized malformed-LLM error before the assistant message is recorded or any tool is executed.
4. **Focused regression tests:** new tests cover cursor non-progress/cycle behavior, repeated search caching, detail failure preserving candidates, multiple malformed tool-call envelopes, and oversized/blank direct request/reply handling without state mutation.

All existing M6/M7/M7.1/M7.2 contracts remain intact. Full verification: **310 tests, 0 failures, 0 errors, 2 skipped** (the two pre-existing gated live tests) — **BUILD SUCCESS**.

---

## 2. Scope, Baseline, and Constraints

- **Baseline recorded before edits:** branch `main`, HEAD `a2299a0d5c9ed6ab8dba512516a2ac4545c601a6`, clean status; prior full suite was 305 tests.
- **Work type:** implementation hardening with minimal concrete fixes plus focused regression tests; no broad audit-only rewrite and no weakening/changing of existing tests.
- **Unchanged architecture:** Java 17/Maven, JDK `HttpClient`, Jackson, existing Basalam endpoints, existing tools/schemas, existing bounded shared executor, existing `ErrorSanitizer`, existing checkout/payment safety boundaries.
- **LLM role preserved:** the LLM still decides tool calls and recommendations; Java enforces deterministic validation, bounded execution, cache/cap invariants, tool-history pairing, saleability rules, and safe failure handling. No keyword-based ranking or hardcoded shopping flow was introduced.
- **No forbidden changes:** no dependency additions, no config/`.env` changes, no new endpoints, no live network validation, no real payments, no commits/staging.

---

## 3. B1 — Agent Loop Reliability

**Verified existing mechanisms:**

- The LLM/tool loop is bounded by `maxLlmRounds`; each round is bounded by `maxToolCallsPerRound`; the shared `AgentToolExecutor` is bounded.
- Tool calls are prepared/executed and closed with exactly one matching `role=tool` result per assistant call in original order, including tool failures, partial failures, preparation exceptions, executor rejection, deadline expiry, and interruption (`ToolHistoryIntegrityTest`, `AgentExecutionSafetyTest`).
- Multi-tool rounds and mixed read/control calls preserve ordering and association; duplicate explicit IDs are rejected by the OpenAI-compatible parser; missing IDs are synthesized at the parser boundary (`LlmClientTest`).
- Finish reasons (`tool_calls`, `stop`, `length`, `content_filter`, unknown/null compatibility) terminate normally or fail safely; soft/hard deadlines and cancellation stop further work (`AgentLoopReliabilityTest`, `CancellationPropagationTest`).
- Recoverable tool failures return sanitized `{"error": ...}` records and do not abort the loop; detail/search retries remain bounded.
- Repeated identical normalized searches are served from the per-session cache rather than re-executed; repeated cursor requests are cached as well.

**M8 fixes:**

- In the `tool_calls` branch, the message must pass `hasValidToolCallEnvelope` before being appended to history or executed.
- Malformed envelopes now terminate in `FAILED` with `ErrorSanitizer.malformedLlmFailure()` as both `error` and `assistantMessage`, with no tool execution and only the original user history entry.
- Direct request input validation occurs before reset/claim mutation; invalid input leaves a fresh session unchanged and releases any claim.

**Focused regression coverage:** `M8BackendReliabilityTest.malformedToolCallIdsAndNamesFailSafelyWithoutExecution`, `M8BackendReliabilityTest.cursorThatDoesNotAdvanceIsNotReExposedAndRepeatedSearchStaysCached`, plus existing `ToolHistoryIntegrityTest`, `AgentLoopReliabilityTest`, and `AgentExecutionSafetyTest`.

---

## 4. B2 — Tool Calling Correctness

**Verified existing mechanisms:**

- Strict tool allowlist and schemas (`AgentToolCatalog`, `AgentToolArguments`): unknown tool names, malformed/non-object JSON, missing/extra fields, Persian query requirement, rows 1–50, start 0–1000, positive cursor, cursor combined with non-zero start, positive product IDs, `ask_user` question bounds, and recommendation delta/count/reason/ID checks are validated deterministically.
- Invalid tool name or malformed arguments return structured sanitized tool errors without executing unsafe work.
- Tool history pairs every assistant call ID with exactly one tool result ID in original call order.
- `OpenAiCompatibleLlmClient` synthesizes missing tool-call IDs (`call_synth_N`) and rejects duplicate explicit IDs; M8 additionally rejects malformed envelopes coming from any `LlmClient` implementation (including fakes/custom clients).

**M8 fix:** `hasValidToolCallEnvelope` rejects null/blank/duplicate IDs, null calls, and null/blank names before any assistant message or tool execution.

**Focused coverage:** existing `AgentToolCatalogTest`, `AgentSearchTest`, `ToolHistoryIntegrityTest`, `LlmClientTest`; new M8 malformed-envelope test loops over null ID, blank ID, duplicate ID, and blank name cases.

---

## 5. B3 — Search Reliability and Pagination

**Verified existing mechanisms:**

- Persian queries pass through unchanged (only trim/normalization required for cache keys); no translation or keyword ranking was added.
- Empty search versus malformed response is distinguished: recognized empty search/list responses follow the documented fallback contract (`POST /v1/products/search` then bounded `GET /v2/products` only for recognized-empty/fallback conditions); malformed/unrecognized payloads fail closed with sanitized `BasalamException.Kind.PARSE`.
- Offset search (`rows`/`start`) and listing cursor pagination (`cursor`, `next_cursor`) keep documented semantics; cursor pages carry `source=listing_cursor` and initial fallback carries `source=listing_fallback`.
- Per-session `SessionReadCache` is success-only, shares in-flight loads, cancels on deadline/interruption, does not cache failures, and is keyed by query/rows/start/cursor.
- Pagination deduplicates products across pages, reports already-seen counts, and enforces the 100-unique-product cap in both preparation and application; blocked/duplicate pages cannot push past the cap.
- Identical normalized searches across rounds are served from cache; same-round identical searches share one in-flight call; different keys are isolated.

**M8 fix:** `applySearchResult` now guards exposed `next_cursor`:

- If `next_cursor` equals the cursor just requested, it is omitted and a note says pagination stopped because the cursor did not advance.
- If `next_cursor` points to a cursor already cached or in-flight for the same query/rows/start=0, it is omitted and a note says pagination stopped because it would repeat a previous listing page.
- Pagination notes combine with existing cap/already-seen notes using `; ` and do not remove existing fields or behavior.

**Focused coverage:** existing `AgentExecutionSafetyTest` (cache, retries, parallel searches, cap, cursor isolation) and `AgentSearchTest` (cursor path, dedupe, cap, fallback); new M8 tests for non-advancing cursor, A→B→A cursor cycle, and repeated identical search served from cache.

---

## 6. B4 — Product Detail Retrieval

**Verified existing mechanisms:**

- Product ID validation requires a positive ID; invalid IDs fail safely as tool errors.
- Detail calls are deduplicated/cached per session with in-flight sharing; retries/attempts and detail failure records are bounded; failures are not cached as success and do not remove search candidates.
- Successful details merge into existing candidates with M7.2 provenance flags preserved; missing detail fields never upgrade search/list evidence to detail-confirmed; unavailable/invalid URLs remain `null`.
- Partial detail failures preserve candidates and never mark them detail-loaded/saleable; fallback/recommendation paths only use detail-confirmed saleability.
- Attempt/detail budgets and cache isolation are covered by `AgentExecutionSafetyTest` and `AgentSearchTest`.

**M8 verification/fix:** no production change was needed beyond the existing behavior; a focused regression test now explicitly proves that a timed-out detail lookup leaves the candidate in `session.candidates`, records a sanitized failure, leaves no detailed product or recommendation, and makes the final message state that saleability was not confirmed without presenting the candidate title as purchasable.

**Focused coverage:** `M8BackendReliabilityTest.detailFailurePreservesCandidateAndNeverPresentsUnconfirmedSaleability`; existing detail cache/retry/budget tests.

---

## 7. B5 — Clarification (`ask_user`)

**Verified existing mechanisms:**

- At most one `ask_user` per request is accepted; question text is bounded (Persian, max 500 after normalization) and pending question state stores question ID/text.
- Session enters `UNDERSTAND` + `awaitingUser`; deadline is paused while waiting; pending question data is exposed safely in state.
- Replies require an awaiting user, `UNDERSTAND` state, non-null/non-blank pending question ID, and active deadline/claim; duplicate or expired replies are rejected without mutation.
- Valid replies add the user message, update budget if present, clear pending question/assistant prompt, resume the deadline, and continue the same conversation context; no answer is invented by Java.

**M8 fix:** `handleUserReply` now rejects replies longer than 2000 characters at the agent boundary (same limit as `WebServer`) in addition to blank rejection, before mutating history/pending/budget/deadline. `startNewRequest` likewise rejects null/blank/oversized text before reset.

**Focused coverage:** `M8BackendReliabilityTest.oversizedRequestAndReplyAreRejectedWithoutSessionMutation` proves invalid direct request/reply leaves history, state, pending question, budget, busy/claim, and LLM requests untouched, then a valid reply preserves context and completes; existing clarification tests in `AgentLoopReliabilityTest`/`AgentSearchTest` remain green.

---

## 8. B6 — Recommendation Invariants

**Verified existing mechanisms (no M8 behavior change):**

- `recommend` accepts only candidates that exist, have loaded details, and have detail-confirmed `is_saleable == true`; batch validation rejects invalid/duplicate IDs, bad counts, or unsupported reasons.
- Recommendation reasons remain grounded via existing M7.2 deterministic validation/fallback; no digits/currency/URLs/negation/unsupported factual claims are invented.
- Final Persian recommendation messages are built deterministically from structured recommendation evidence (titles, sellers, rial prices, validated URLs or explicit unavailable note, verified characteristics/limitations, comparison, and evidence level); contradictory/generic LLM text is not presented as grounded output.
- Fallback (`finishWithBestFound`) only recommends detail-confirmed saleable products; unconfirmed-saleability candidates are not presented as purchasable.
- M6/M7.2 selection and saleability rules are untouched; no new ranking/keyword heuristics were added.

**Focused coverage:** existing `M7_2UserFacingRecommendationsTest`, `AgentIntelligentSelectionTest`, `AgentClaimHardeningTest`, plus M8 detail-failure test confirming an unconfirmed candidate is never recommended or shown as a grounded product recommendation.

---

## 9. B7 — Error Handling, Recovery, and Safe Failures

**Verified existing mechanisms:**

- Centralized `ErrorSanitizer` maps tool, LLM, HTTP, request/reply/checkout/payment unexpected failures to allowlisted/redacted public messages; raw exception text, secrets, response bodies, and markers do not leak into `error`, `assistantMessage`, tool records, or `/api/state` (`AgentLoopReliabilityTest`, `AgentExecutionSafetyTest`, `WebServerLifecycleTest`).
- Recoverable tool failures return structured error objects and allow the LLM to retry/choose another action within bounds; non-recoverable malformed LLM responses fail closed.
- Cache/detail failures are not cached as success and can be retried; deadline/cancellation/interruption paths clean up work and record sanitized or interrupted outcomes; claim release occurs in `finally`.

**M8 verification/fix:** malformed tool-call envelopes now fail closed through `ErrorSanitizer.malformedLlmFailure()` before any risky execution/history mutation; the new detail-failure test asserts a raw secret marker in the underlying API exception never appears in tool output, failure map, state, or final message.

---

## 10. B8 — Session/Context Isolation and Concurrency

**Verified existing mechanisms:**

- Each `AgentSession` owns its history, caches, detail attempts/failures/pending, clarification state, budget, progress, and results; no static/shared shopping state.
- `SessionReadCache` keys include query/rows/start/cursor and are per session; success-only caching plus in-flight sharing/cancellation is session-scoped; reset clears cached reads without affecting other sessions.
- Operation claims/`runGeneration` prevent stale/foreign/concurrent operations from mutating a session; `/api/state` snapshots are consistent and polling is not blocked by slow LLM/tool/checkout I/O (`AgentReliabilityTest`, `AgentClaimHardeningTest`, `WebServerReplyResponseTest`).
- Same-session parallel search calls share safe bounded work; concurrent independent sessions proceed independently; shared executor remains bounded and reusable after saturation/cancellation; session cache isolation is covered by `AgentExecutionSafetyTest`.

**M8 fix:** direct input validation occurs before `resetForNewRequest` and before adding history, preventing malformed/oversized input from partially mutating or cross-contaminating session state; claims are still released on invalid input.

---

## 11. Verification, Tests, Limitations, Documentation, and Git State

### Focused regression tests added

`src/test/java/com/basalam/agent/M8BackendReliabilityTest.java` (5 tests, all offline via `FakeLlmClient`/`FakeBasalamApi`/`RecordingGateway`):

1. `cursorThatDoesNotAdvanceIsNotReExposedAndRepeatedSearchStaysCached`
2. `cursorCycleBackToPreviousPageStopsPagination`
3. `detailFailurePreservesCandidateAndNeverPresentsUnconfirmedSaleability`
4. `oversizedRequestAndReplyAreRejectedWithoutSessionMutation`
5. `malformedToolCallIdsAndNamesFailSafelyWithoutExecution`

Existing coverage mapped to B1–B8 was inspected and executed unchanged: `AgentLoopReliabilityTest` (19), `AgentExecutionSafetyTest` (24), `ToolHistoryIntegrityTest` (6), `AgentSearchTest` (23), `M7_2UserFacingRecommendationsTest` (12), plus `AgentIntelligentSelectionTest`, `AgentReliabilityTest`, `AgentClaimHardeningTest`, `AgentToolCatalogTest`, `LlmClientTest`, `HttpBasalamApiTest`, web lifecycle/reply tests, etc. No existing test was weakened or modified.

### Test results

- **Focused run:** `mvn -q -Dtest=M8BackendReliabilityTest,AgentLoopReliabilityTest,AgentExecutionSafetyTest,ToolHistoryIntegrityTest,AgentSearchTest,M7_2UserFacingRecommendationsTest test` — **89 tests, 0 failures, 0 errors, 0 skipped**, including `M8BackendReliabilityTest` 5/5 passing (Maven 3.10.3, JDK 17).
- **Full run:** `C:\Program Files\Apache\Maven\apache-maven-3.10.3\bin\mvn.cmd clean test` — **310 tests, 0 failures, 0 errors, 2 skipped** (34 test report files; skipped remain the pre-existing gated live tests `BasalamLiveAuthTest` and `FreeModelLiveConnectivityTest`), **BUILD SUCCESS**.

### Limitations / honest notes

- No live Basalam or LLM verification was performed in M8; all tests are offline fakes/local tests and the two live-gated tests remain skipped by design.
- Cursor safety is enforced for non-advancing cursors and cycles through previously cached/in-flight cursor pages for the same query/rows/start key; it does not add a new persistent cursor-history store or change the Basalam cursor contract.
- Existing M7.2/M6 limitations remain unchanged (e.g., conservative reason grounding, URL only when authoritatively returned, offline test determinism limits, no new backend infrastructure).
- Direct agent input validation mirrors the existing HTTP 2000-character boundary; no new config variable was introduced.

### Documentation and Git state

- New report: `reports/M8_BACKEND_RELIABILITY.md`.
- Updated progress log: `reports/log.md` (M8 entry appended; historical sections untouched).
- Production change: `src/main/java/com/basalam/agent/ShoppingAgent.java` only.
- New test: `src/test/java/com/basalam/agent/M8BackendReliabilityTest.java`.
- Git checks: `git diff --check` clean (only LF/CRLF advisory warnings); branch `main`, HEAD unchanged at `a2299a0d5c9ed6ab8dba512516a2ac4545c601a6`; nothing staged or committed; historical reports untouched.
