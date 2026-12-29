# M3 Architecture Audit — Deep Architectural Review

| | |
|---|---|
| **Date** | 2026-12-29 |
| **Mode** | Audit-only. No production code, test, configuration, dependency, or environment changes were made. |
| **Report scope** | Entire M3 implementation in the current working tree, with emphasis on the agent loop, session lifecycle, concurrency, deadlines, caching, error handling, LLM protocol, and application lifecycle. |
| **Repository** | `C:\Users\Amirhossein\IdeaProjects\basalam-shopping-agent` |
| **Baseline** | Branch `main`, HEAD `4729af83474258db88c7be9c350af73772dccdbb` (`feat: harden agent loop deadlines and response handling`, 2026-12-29). |
| **Evidence convention** | **[PROVEN]** directly observed in source or offline tests. **[POTENTIAL]** consequence of a code path that depends on an interleaving, malformed provider input, configuration, or unverified external behavior. **[UNVERIFIED]** cannot be established from local code/tests. |

---

## 1. Executive Summary

The M3 implementation is materially stronger than a prototype: it has a provider-independent LLM boundary, explicit allowlisted tool catalog and Java-side argument validation, a deterministic `finish_reason` policy, per-session read caches with in-flight deduplication, bounded tool execution, monotonic soft/hard deadlines with injectable clocks, and a centralized sanitizer for the primary tool/LLM/HTTP error paths. The offline suite passes: **182 tests, 0 failures, 0 errors, 2 skipped** (gated live tests).

However, the audit found **no Critical issues**, **3 High**, **7 Medium**, and **4 Low** findings. The most important risks are:

1. **The session monitor is held across the entire LLM/tool loop.** `ShoppingAgent.startNewRequest()` and `handleUserReply()` synchronize on `session` while running network waits (up to the hard deadline), and `view()` uses the same monitor. Consequently `/api/state` polling and other session operations block during active work, and repeated polling can accumulate blocked threads in the unbounded cached HTTP pool.
2. **Tool deadline cancellation does not cancel the underlying tool work.** `ShoppingAgent.awaitAndApply()` cancels the cache's *result* future, not the executor's submitted task. `AgentToolExecutor.submit()` never interrupts or stops the running task, and `HttpBasalamApi.send()` continues its own HTTP timeout/retry loop independently of the session deadline. The caller returns at the deadline, but background calls can continue consuming shared executor slots and Basalam quota.
3. **Interrupted or unexpectedly failing tool batches leave incomplete history.** `ShoppingAgent` appends the assistant message containing `tool_calls` before execution, while `executeToolCalls()` appends tool results only after the execution try/catch completes. Interruption (and an unexpected runtime failure during preparation or control execution) therefore leaves assistant `tool_calls` messages with missing tool results and can leave scheduled work uncleaned.

The architecture is close to suitable for the next development phase **provided the P0 items are addressed first**. The current design is understandable and testable, but its concurrency and cancellation boundaries need tightening before richer product features (for example M3.5/more tools) increase load and state complexity.

---

## 2. Verified Project Baseline

Commands run during this audit (no live calls):

```text
git branch --show-current
main

git rev-parse HEAD
4729af83474258db88c7be9c350af73772dccdbb

git log --oneline -12
4729af8 feat: harden agent loop deadlines and response handling
319daa8 feat: add session search caching and bounded tool execution
5408911 feat: add dynamic tool catalog and strict argument validation
650c5f6 feat: harden LLM tool calling response protocol
f9a0839 docs: document Milestone 3 agent architecture
ce016e8 feat: expand Basalam product and variant data model
...
```

- **M3.4 commit present:** Yes. HEAD `4729af8` contains the M3.4 work described in the previous milestone.
- **Working tree:** Clean (`git status --short` produced no entries). No uncommitted changes were present or included.
- **Git state:** Not modified during the audit (no checkout, reset, stash, commit, or amend).
- **Test command:** `mvn clean test` using `C:\Program Files\Apache\Maven\apache-maven-3.10.3\bin\mvn.cmd`.
- **Test result:** **182 tests run, 0 failures, 0 errors, 2 skipped**, BUILD SUCCESS. Skipped tests are the explicitly gated `BasalamLiveAuthTest` and `FreeModelLiveConnectivityTest`.
- **Whitespace check:** `git diff --check` produced no output.
- **No live Basalam/LLM calls:** Confirmed by test execution (all network-facing tests are gated or use fakes/local fixtures) and by the `FreeModelToolCallingIntegrationTest` using a local mock server.
- **Strict audit rule:** Only `reports/M3_ARCHITECTURE_AUDIT.md` was created and a concise entry was appended to `reports/log.md`.

---

## 3. Architecture Overview

### 3.1 Main components

| Component | Responsibilities | Key files |
|---|---|---|
| Web/API layer | Loopback HTTP server, session map, JSON request/reply/state and checkout endpoints, async task submission, HTML security headers | `WebServer.java`, `Main.java` |
| Agent orchestrator | Session lifecycle, LLM loop, finish-reason policy, tool preparation/execution, deadlines, recommendations, checkout/payment guards, UI snapshot | `ShoppingAgent.java` |
| Session/state | Per-request mutable state, history, progress, candidates, caches, detail accounting, payment/checkout state | `AgentSession.java`, `AgentState.java`, `Recommendation.java` |
| Deadline | Monotonic elapsed-time tracking with pause/resume for user waits | `Deadline.java` |
| Tool catalog/validation | Six allowlisted tools and config-driven schemas; strict Java parsing/validation of arguments | `AgentToolCatalog.java`, `AgentToolArguments.java` |
| Tool execution | Shared bounded read-only executor; daemon workers; queue with abort policy; close/cancel support | `AgentToolExecutor.java` |
| Read cache | Per-session success cache and in-flight deduplication for search/categories/shipping/details | `SessionReadCache.java` |
| LLM transport | Provider-independent `LlmClient`; OpenAI-compatible chat/tool-calling client; response/finish-reason parsing; timeout-aware overload | `LlmClient.java`, `OpenAiCompatibleLlmClient.java`, `FreeModelLlmClient.java`, `LlmResponse.java`, `LlmMessage.java`, `LlmToolCall.java` |
| Error handling | Allowlisted user/tool/LLM/HTTP messages and display text cleaning | `ErrorSanitizer.java` |
| Basalam API | Allowlisted read/write endpoints with token-in-header only, strict parsing and bounded safe-read retries | `AllowList.java`, `HttpBasalamApi.java`, `BasalamApi.java` |
| Checkout/payment | Separate post-presentation flow with guarded payment; not exposed as LLM tools | `ManualCheckoutGateway.java`, `MockCheckoutGateway.java`, `PaymentService.java`, `PaymentAttemptLog.java` |
| Config | Env/.env parsing and validation for limits, timeouts, provider selection | `AppConfig.java`, `DotEnv.java` |

### 3.2 High-level flow

`WebServer` creates an `AgentSession` per `/api/request` and submits `ShoppingAgent.startNewRequest()` to its cached thread pool. `ShoppingAgent` resets the session, builds a monotonic `Deadline`, enters `runSearchLoop()`, sends system prompt + full per-session history + tool catalog to `LlmClient`, applies the `finish_reason` policy, validates and executes tool calls, appends ordered `tool` history messages, and either continues, presents, asks the user, or fails. Read tools use per-session `SessionReadCache` and the shared bounded `AgentToolExecutor`. Checkout/payment endpoints operate only after `PRESENT` and never call the LLM.

---

## 4. Component-by-Component Review

### A. Session lifecycle and state management

**Ownership and normal lifecycle.** `WebServer` owns the `sessions` map (`WebServer.java:37`). A new `/api/request` always creates a fresh `AgentSession` (`WebServer.java:132-143`), so independent requests are isolated at the session level and `/api/request` never reuses an old session. `ShoppingAgent.startNewRequest()` resets the same session object and runs the loop (`ShoppingAgent.java:81-104`). `handleUserReply()` resumes a paused `UNDERSTAND` session (`ShoppingAgent.java:106-144`). Checkout transitions are guarded by `AgentState` (`AgentState.java:19-34`).

**Strengths.** Pending question metadata is cleared on reset and successful reply (`AgentSession.java:71-112`, `ShoppingAgent.java:129-134`). `/api/reply` validates awaiting/state/pending-question/busy/deadline before claiming the session (`WebServer.java:162-180`). Caches and counters are cleared at reset (`AgentSession.java:80-99`).

**Weaknesses.**
- The session monitor is held across all network/tool work because `startNewRequest()` and `handleUserReply()` wrap `runSearchLoop()` in `synchronized (session)`. `view()` uses the same monitor (`ShoppingAgent.java:1286-1288`), and `WebServer.handleState()` calls `view()` on an HTTP pool thread (`WebServer.java:111-119`). This is the primary High finding (**M3-AUDIT-001**).
- `startNewRequest()` sets `session.busy = true` before `resetForNewRequest()`, but reset sets `busy = false` (`ShoppingAgent.java:81-85`; `AgentSession.java:98`). The active loop therefore reports not-busy; the coarse monitor currently masks external HTTP races, but this is a proven state-consistency defect and will surface if the lock is narrowed (**M3-AUDIT-004**).
- `AgentSession` exposes most mutable state as public fields and mutable collections, while `WebServer` writes two fields directly in async catch blocks without holding the session lock (`WebServer.java:235-237, 264-266, 288-290`). This weakens the intended synchronization boundary (**M3-AUDIT-008**).
- `handleUserReply()` relies on a paused deadline for expiry. Because `Deadline.pause()` excludes user wait time, a pending question effectively has no expiry in normal flow (**M3-AUDIT-005**).
- `selectProduct()` mutates `selectedProduct` and transitions to `SELECTED` before `gateway.beginCheckout()` (`ShoppingAgent.java:155-165`). If `beginCheckout()` throws an unexpected runtime exception, WebServer's `/api/select` handler only catches `IllegalStateException | IllegalArgumentException` (`WebServer.java:204-217`); the outer handler returns 500 while the session remains in `SELECTED` with no valid checkout continuation (`AgentState.java:22-23`). This is a concrete partial-mutation path included in **M3-AUDIT-008**.
- Session map eviction is opportunistic and only runs when a new request arrives and the map exceeds 50 entries (`WebServer.java:134-142`). There is no strict cap or periodic cleanup.

**Contradictory states / stale resume.** The explicit `AgentState` graph prevents most invalid transitions and `handleUserReply` rejects expired/non-awaiting/duplicate replies. However, because `FAILED` and `DONE` are terminal and new sessions are created per `/api/request`, stale replies can only affect a session if the same session ID is still externally reachable; the pending-question/state checks reject them. The main lifecycle weakness is the asynchronous WebServer acknowledgment and busy-flag handling (**M3-AUDIT-004**), not stale cross-request mutation.

### B. Tool executor and concurrency model

**Boundedness.** `AgentToolExecutor` enforces fixed `maxConcurrent` workers and a fixed `ArrayBlockingQueue` with `AbortPolicy`; all threads are daemon threads (`AgentToolExecutor.java:40-62`). Submission and shutdown are coordinated by `lifecycleLock`; shutdown rejects new work with controlled `RejectedException` messages; `close()` completes pending futures exceptionally and calls `shutdownNow()` (`AgentToolExecutor.java:64-127`). Tests cover capacity rejection, queue saturation, and close (`AgentExecutionSafetyTest.java:734-847, 981-1024`).

**Weaknesses.**
- The executor is global to the `ShoppingAgent` instance, so all sessions share 5 workers and 8 queue slots by default (`ShoppingAgent.java:63-66`; `AppConfig.java:19-21`). One request can submit up to `maxToolCallsPerRound` read tasks in a batch before waiting (`ShoppingAgent.java:628-645`), so concurrent sessions can starve or reject each other (**M3-AUDIT-009**).
- Cancellation is not propagated to the actual running task: `AgentToolExecutor.submit()` checks `future.isDone()` only once at task entry (`AgentToolExecutor.java:74-85`) and does not interrupt the worker when the *caller's* result future is cancelled. `SessionReadCache` exposes a different `result` future (`SessionReadCache.java:39-81`), and `ShoppingAgent.awaitAndApply()` cancels that result future (`ShoppingAgent.java:831-875`). The underlying `api.searchProducts`/detail/shipping call and its retry loop continue (**M3-AUDIT-002**).
- `HttpBasalamApi.send()` applies its own per-attempt request timeout and retry/backoff loop (`HttpBasalamApi.java:241-300`) with no awareness of the session's remaining hard budget; `sleepBackoff()` sets the interrupt flag on interruption but the retry loop itself is not deadline-aware (`HttpBasalamApi.java:314-319`). Tool execution is therefore only bounded from the *agent caller's* point of view.
- Executor ownership is clear at the `ShoppingAgent` boundary, but the WebServer's own executor and the per-call checkout pool are separate unbounded lifecycles (**M3-AUDIT-006, M3-AUDIT-013**).

**Failure/exception cleanup.** `SessionReadCache` removes in-flight entries on normal/failed submission completion and skips caching cancelled results (`SessionReadCache.java:51-80`), and tests cover failure retry and clear-while-in-flight (`AgentExecutionSafetyTest.java:894-978`). However, a cancelled `result` remains in `inFlight` until the underlying task actually finishes, and a new call during that window receives the already-cancelled future with `reused=true`; there is also a narrow check/complete race (**M3-AUDIT-011**).

### C. Deadline and timeout architecture

**Strengths.** `Deadline` uses a `LongSupplier` monotonic clock (default `System::nanoTime`), tracks active time only, pauses during user waits, is synchronized, and clamps remaining time at zero (`Deadline.java:16-71`). `runSearchLoop()` checks max rounds and deadlines before each LLM round, after LLM response, after tool calls, and in `finishWithBestFound` paths (`ShoppingAgent.java:360-478`). `callLlmWithDeadline()` polls the future at min(remaining hard, 50 ms), rechecks the injected clock, restores interrupt status, and cancels/interrupts on abandonment (`ShoppingAgent.java:501-557`). `OpenAiCompatibleLlmClient.chat(request, timeoutMs)` clamps the HTTP request timeout to `min(config.llmTimeoutMs, timeoutMs)` with a floor of 1 ms (`OpenAiCompatibleLlmClient.java:67-90`). `awaitAndApply()` polls tool futures against the hard deadline and discards late results before applying state (`ShoppingAgent.java:826-885`). Existing tests cover soft/hard expiry, bounded caller waits, late tool completion, and interrupt preservation (`AgentLoopReliabilityTest.java:460-723`).

**Gaps.**
- Tool HTTP work/retries are not clamped to remaining hard time and are not cancelled (see **M3-AUDIT-002**). The deadline guarantees the *agent loop returns* near the hard deadline for its waiting points, but does not guarantee that no Basalam work continues after it. The intended "end-to-end request budget" is therefore partial, not strict.
- `LlmClient.chat(LlmRequest, long)` has a default implementation that delegates to unbounded `chat(request)` (`LlmClient.java:6-13`). The in-repo OpenAI-compatible client overrides it, but any new provider using the default can block its worker beyond the caller's hard wait (the daemon worker is abandoned; the agent still returns at its deadline). This is a provider-extension risk (**M3-AUDIT-002/M3-AUDIT-010**).
- Soft expiry checks occur before new operations and after LLM/tool completion, as designed, but a tool started just before soft expiry may still run until hard expiry and is then discarded. This is a coherent policy but can waste work; it is documented as a limitation rather than a contradiction.
- `SEARCH_SOFT_DEADLINE_MS`, `SEARCH_HARD_DEADLINE_MS`, and other timeout settings are not validated for positivity or `soft <= hard`; `Deadline` accepts arbitrary values and `AppConfig` exposes them without checks (`AppConfig.java:82-87`; `Deadline.java:16-20`) (**M3-AUDIT-012**).
- `HttpBasalamApi` has no way to receive remaining timeout or a cancellation token; per-attempt `HTTP_REQUEST_TIMEOUT_MS` and retry count are transport-only config (`HttpBasalamApi.java:250-255`). This is a real architectural gap between the deadline layer and the HTTP layer.

### D. `SessionReadCache` and in-flight deduplication

**Strengths.** Caches are per-session and cleared on reset (`AgentSession.java:36-39, 80-83`). Search key is `(q.strip(), rows, start)` (`SessionReadCache.java:16-20`; `ShoppingAgent.java:740-741`). Successful empty results are cached because loaders return empty lists and failures complete exceptionally; failed loads are removed from in-flight and not cached (`SessionReadCache.java:51-80`; tested in `AgentExecutionSafetyTest.java:209-270, 894-941`). Top-level result snapshots use `List.copyOf`, and `Product`/`Category`/`ShippingInfo` are records. In-flight sharing is lock-protected and keyed by `result` identity (`SessionReadCache.java:39-68`). Detail/category/shipping caches are session-local and reply preserves them (`AgentExecutionSafetyTest.java:341-399, 433-496`).

**Weaknesses and complexity.**
- Cancelled result future retention and the cancellation-vs-completion race (**M3-AUDIT-011**).
- The cache stores `Product`, `Category`, and `ShippingInfo` objects whose nested collections/trees are not deeply immutable: `Category.children`, `ShippingInfo.shippingZones/freeShippingZones`, and `Product.variants/discount` are parser-built mutable objects (`Category.java:5`, `ShippingInfo.java:5-14`, `Product.java:14-43`, `HttpBasalamApi.java:513-564, 567-579`). Current projections do not expose/mutate these fields, so impact is limited, but the "defensive snapshot" is shallow.
- Search normalization is whitespace-only. Persian/Arabic character variants or Unicode normalization differences produce distinct keys and duplicate API calls; this is a cache-efficiency/consistency gap, not a correctness breach.
- Detail accounting is split across `AgentSession` (`detailRequested`, `detailAttempts`, `detailFailures`, `detailPending`, `detailFetchAttempts`; `AgentSession.java:34, 40-43`) and manual rollback/recording in `ShoppingAgent.prepareDetails()`/`awaitAndApply()` (`ShoppingAgent.java:762-809, 826-899`). `detailRequested` is written but never read anywhere in main source, and duplicate detail calls for the same product in one batch can return inconsistent results when the first detail application excludes the product from candidates (`ShoppingAgent.java:998-1017`); see **M3-AUDIT-011**.

The cache separates result caching from in-flight dedup reasonably well at the `SessionReadCache` level. Attempt tracking and terminal failure tracking are not encapsulated and are mixed into session/orchestrator logic, which is the main maintainability burden in this area.

### E. Error handling and information disclosure

**Strengths.** `ErrorSanitizer` maps `BasalamException` kinds, `LlmException` codes/statuses, timeouts, interruptions, and cancellation to fixed messages (`ErrorSanitizer.java:19-37, 111-165`). Agent tool errors use `{"error":"..."}` (`ShoppingAgent.java:1255-1267`); LLM failures use allowlisted Persian messages (`ShoppingAgent.java:379-393, 480-491`); `/api/state` and top-level HTTP errors use generic public messages (`WebServer.java:103-108`); `ManualCheckoutGateway.readableError` uses an allowlist (`ManualCheckoutGateway.java:190-206`). Tests verify sanitization against Basalam/Llm/runtime secrets, error bodies, paths, and injection markers (`AgentLoopReliabilityTest.java:195-216, 251-292, 360-459, 803-851`). Tokens are header-only in transport and private vendor fields are not projected into agent records (`HttpBasalamApi.java:258-264, 509-563`).

**Weaknesses.**
- `ErrorSanitizer.safeDisplayMessage()` is not an allowlist: it accepts arbitrary raw text and only strips control characters, truncates to 300 chars, and applies `Bearer`/`key=value` regexes (`ErrorSanitizer.java:98-109, 184-198`). It is used on `CheckoutException` messages (`ShoppingAgent.java:1278-1280`) and on arbitrary `IllegalArgumentException` messages at the WebServer top level (`WebServer.java:103-105`) and select handler (`WebServer.java:211-214`). Paths, stack traces, arbitrary JSON bodies, or unlabelled secrets in such messages would pass through. Current main agent paths mostly pre-map exceptions, so this is a boundary-hardening issue (**M3-AUDIT-007**).
- `OpenAiCompatibleLlmClient.parseHttpError()` reads the raw provider response body and embeds a sanitized `detail` (up to 500 chars) in `LlmException.getMessage()` (`OpenAiCompatibleLlmClient.java:108-148`); `parseResponse()` wraps Jackson `IOException` as a cause whose message may include a response snippet (`OpenAiCompatibleLlmClient.java:257-259`). `LlmException` itself is not logged in the web path, and `ErrorSanitizer` does not copy its message, but `FreeModelConnectivityCheck` prints `LlmException.getMessage()` and raw I/O messages to stdout (`FreeModelConnectivityCheck.java:101, 107-110, 131-139`). This creates a non-centralized disclosure path for provider internals in CLI/diagnostics and future callers (**M3-AUDIT-007**).
- Agent tool validation messages include model-supplied unknown field names (`AgentToolArguments.java:189-211`) through `prepareTool()`'s `IllegalArgumentException` handling (`ShoppingAgent.java:713-717, 734-736`). `safeFieldName` limits length/control chars but does not strip instruction-like text; it is returned to the LLM as a tool result (not directly to the user), so this is low severity but demonstrates that "allowlist" is not universal.
- There is no internal diagnostic logging layer separating operator diagnostics from sanitized user errors; no stack trace/secret logging was found in source, but failures are effectively opaque to operators.

### F. LLM tool-calling protocol and agent loop

**Strengths.** `LlmResponse` carries and normalizes `finish_reason` (`LlmResponse.java:3-22`). `OpenAiCompatibleLlmClient` validates response object/choices/message shape, rejects duplicate explicit tool-call IDs within a response, harmonizes missing IDs with a client-instance incrementing counter, and preserves arguments (`OpenAiCompatibleLlmClient.java:228-350`). `ShoppingAgent.runSearchLoop()` handles `stop`, `tool_calls`, `length`, `content_filter`, missing, and unknown finish reasons deterministically; `stop` never executes calls; malformed/null responses fail without tool execution; tool results are appended in original `tool_calls` order; mixed read+control batches execute reads first and reject multiple valid controls deterministically while preserving unrelated reads (`ShoppingAgent.java:401-492, 621-699`). `AgentToolCatalog` is the single tool allowlist and schema source; `AgentToolArguments` strictly validates JSON object, fields, types, ranges, Persian requirements, duplicate IDs, and recommendation caps (`AgentToolCatalog.java:21-122`, `AgentToolArguments.java:42-224`).

**Weaknesses.**
- Tool-call count and response body size are not bounded at the LLM transport/parser boundary. A provider can return a very large `tool_calls` array or body; `parseResponse()` parses it all, `runSearchLoop()` stores the entire assistant message in history before `executeToolCalls()` applies the per-round cap, and the next LLM request serializes all those tool calls. The per-round cap prevents execution but not context/memory growth (**M3-AUDIT-010**).
- Tool-call ID uniqueness is enforced only within one response (`OpenAiCompatibleLlmClient.java:280-303`), and synthesized IDs are unique only against the current response/tracked counter. Cross-round duplicate IDs (provider reusing an ID, or an explicit ID colliding with an earlier synthetic ID) are not checked against `session.history`; history may contain ambiguous `tool_call_id`s (**M3-AUDIT-010**). Live provider behavior is **[UNVERIFIED]**.
- `parseToolCalls()` ignores the `type` field and does not validate that `function` has no unexpected structure; non-object `arguments` are accepted if textual/object/array/null (`OpenAiCompatibleLlmClient.java:272-330`). Argument JSON is then validated by `AgentToolArguments`, so unsafe execution is still blocked, but protocol diagnostics are looser.
- The loop is mostly a clear state machine, but termination and history consistency depend on side effects inside `executeToolCalls()`: on interruption or unexpected runtime failure, the assistant tool-call message is already stored while tool result messages are skipped (**M3-AUDIT-003**). `runSearchLoop()` also relies on outer `startNewRequest()`/`handleUserReply()` catches for unexpected exceptions, which masks context but still leaves partial state.
- State transitions `transitionTo()` are explicit, but many lifecycle decisions (`busy`, awaiting, deadline, pending metadata, cache clear) are coordinated through mutable fields rather than a small explicit session lifecycle API.

### G. Application and resource lifecycle

`Main` constructs `HttpBasalamApi`, `LlmClient`, gateway, `PaymentService`, `ShoppingAgent`, and `WebServer`; it registers a shutdown hook calling `server.stop()` (`Main.java:49-71`). `WebServer.stop()` calls `server.stop(0)`, `executor.shutdownNow()`, then `agent.close()` (`WebServer.java:64-68`). `AgentToolExecutor.close()` is idempotent, completes active futures exceptionally, and calls `shutdownNow()` (`AgentToolExecutor.java:114-127`); `ShoppingAgent.close()` delegates to it (`ShoppingAgent.java:68-71`). Tests cover direct `agent.close()` cancellation and controlled shutdown error (`AgentExecutionSafetyTest.java:981-1024`).

Weaknesses:
- `WebServer`'s executor is `Executors.newCachedThreadPool()` (unbounded, non-daemon threads) and each LLM call creates a new daemon `Thread` in `callLlmWithDeadline()` (`WebServer.java:36`, `ShoppingAgent.java:505-514`). `ManualCheckoutGateway.loadInvoiceForProduct()` creates a new cached thread pool per checkout load (`ManualCheckoutGateway.java:50-89`). There is no central executor/client ownership or concurrency cap for `/api/request` sessions (**M3-AUDIT-006**).
- `WebServer.stop()` uses `shutdownNow()` without `awaitTermination`, and active-request shutdown behavior is not covered by HTTP-level tests. Best-effort `HttpClient` calls may continue in daemon or checkout non-daemon threads; thread/resource leak risk is real for checkout pools (**M3-AUDIT-013**).
- `PaymentService.pending` is an unbounded `ConcurrentHashMap` keyed by confirmation ID (`PaymentService.java:48, 58-69`); expired confirmations are only removed when that confirmation is submitted, and `confirm()` does not validate `pc.sessionId()` against the `sessionId` argument (the current `ShoppingAgent.confirmPayment()` per-session check mitigates cross-session use) (**M3-AUDIT-014**).
- A failed `executor.submit()` after `session.busy = true` leaves `busy` stuck because submission is outside the try/finally that resets it in WebServer handlers (**M3-AUDIT-004**).

---

## 5. Cross-Cutting Scenario Analysis

Each scenario uses actual methods and state mutations in the current code.

### Scenario 1 — Normal request with multiple read tools followed by a recommendation

1. `/api/request` creates a new `AgentSession` (`WebServer.handleNewRequest`, `WebServer.java:121-148`), stores it, and submits `ShoppingAgent.startNewRequest` on the WebServer executor.
2. `startNewRequest` holds `synchronized(session)`, sets `busy=true`, calls `resetForNewRequest()` (which resets `busy=false`, a state-consistency defect noted in **M3-AUDIT-004**), sets request/budget/history/deadline, transitions `UNDERSTAND -> SEARCH_LOOP`, and enters `runSearchLoop()` (`ShoppingAgent.java:81-103`). External handlers are blocked by the monitor, which masks the busy-flag defect during this flow.
3. `runSearchLoop` builds system prompt + history + tool catalog and calls `callLlmWithDeadline()` (`ShoppingAgent.java:377-378`). `OpenAiCompatibleLlmClient.chat(request, timeoutMs)` clamps the HTTP timeout.
4. LLM returns `finish_reason=tool_calls` with multiple read calls (for example search + details/shipping). The assistant message is appended to `session.history` (`ShoppingAgent.java:425`), then `executeToolCalls()` prepares all calls in order (`ShoppingAgent.java:628-645`). `SessionReadCache.getOrLoad` submits tasks to the shared `AgentToolExecutor`; detail attempts/budgets are recorded in `prepareDetails()`.
5. Read tasks run concurrently but `awaitAndApply()` awaits them in call order and applies results sequentially (`ShoppingAgent.java:661-673, 826-885`). `applySearchResult` filters/caps candidates and updates `seenProductIds`/`candidates`; `applyDetailResult` merges details and updates `detailedProducts`; tool results are appended in the original call order (`ShoppingAgent.java:691-698`).
6. After the round, loop rechecks deadline/awaiting/state, sends another LLM request with full history. When the model calls `recommend`, validation runs in `prepareTool` and `recommend()` validates candidates/detail membership, replaces recommendations, transitions to `PRESENT`, and sets a deterministic final message (`ShoppingAgent.java:1053-1076`); no additional LLM round is made.
7. Success state: `PRESENT`, history has assistant/tool pairs in order, caches hold per-session results, `finally` pauses deadline, and `startNewRequest` finishes with `busy=false` (it was already cleared by reset at step 2, per **M3-AUDIT-004**). The response is consistent on the happy path. **Caveat:** any concurrent `/api/state` poll during steps 3-6 blocks on the session monitor (**M3-AUDIT-001**).

### Scenario 2 — Two identical concurrent search calls in the same session

1. Within one LLM tool_calls round, `executeToolCalls()` preparation loops over both calls before awaiting any (`ShoppingAgent.java:628-645`).
2. First `prepareSearch()` calls `SessionReadCache.getOrLoad(key, ...)`; the cache creates `result`, stores it in `inFlight`, and submits the loader to `AgentToolExecutor` (`SessionReadCache.java:39-81`). Second identical `SearchKey` finds the existing in-flight future and returns `reused=true, scheduled=false` (`SessionReadCache.java:44-47`).
3. Both `PreparedTool`s share the same `result` future. `awaitAndApply` awaits it twice; second call sees a completed future. `applySearchResult` runs twice sequentially: the first adds products to `seenProductIds`/`candidates`; the second sees duplicates and returns the "already seen" note (`ShoppingAgent.java:933-996`). Tool results are appended in original ID order; history IDs are preserved.
4. Success: one API call, both tool results present, `cached` output only for the reused call in supported projections. If the shared loader fails, both get the same controlled error, cache does not store the failure, and retry can schedule a new load. Cancellation/deadline behavior retains the cancelled future in `inFlight` until the loader finishes and does not interrupt the loader (**M3-AUDIT-002, M3-AUDIT-011**).

### Scenario 3 — Two independent requests running in separate sessions

1. Each `/api/request` creates a separate `AgentSession` (`WebServer.java:132-133`); caches and session histories are per-session and cleared only on that session's reset.
2. Both sessions submit `startNewRequest` tasks to the shared unbounded WebServer cached executor (`WebServer.java:36, 143`) and share the single `AgentToolExecutor` owned by `ShoppingAgent` (`ShoppingAgent.java:63-66`).
3. Session A and Session B can run LLM calls concurrently (each on its own daemon LLM worker thread from `callLlmWithDeadline`) and schedule read tasks into the same bounded executor. Session-level state/history/caches do not collide because each operation holds its own `session` monitor.
4. Failure/capacity: if Session A schedules a large read batch, Session B may receive controlled `tool execution capacity reached` errors even though its own request is healthy (**M3-AUDIT-009**). Both sessions' HTTP `/api/state` polling can block on their own session monitors while active (**M3-AUDIT-001**). There is no per-session concurrency cap and no hard cap on number of WebServer sessions (**M3-AUDIT-006**). No cross-session data leakage was found in cache or session structures; isolation is per-object, though operational interference remains.

### Scenario 4 — A tool call that times out but completes later

1. LLM returns a read tool call; `prepareSearch`/`prepareDetails`/etc. schedules the loader. The loop reaches `awaitAndApply(session, p)` (`ShoppingAgent.java:826-885`).
2. While waiting, hard deadline expires (or soft expires first; `awaitAndApply` waits only against hard). The loop cancels `p.future()` (the `SessionReadCache` result future) and returns `{"error":"search deadline reached; tool not executed"}` (`ShoppingAgent.java:831-839`). `executeToolCalls` appends the assistant message and error tool result; `runSearchLoop` sees deadline expiry, calls `finishWithBestFound()` (`ShoppingAgent.java:436-445, 1084-1112`).
3. The executor worker keeps running because `AgentToolExecutor` is not tied to the result future, and `HttpBasalamApi` may continue retries (`HttpBasalamApi.java:250-298`). When it finishes later, `SessionReadCache` computes `cancelled = result.isCancelled()`, removes the in-flight entry, and skips `completed.put` when cancelled (`SessionReadCache.java:51-68`); `result.complete(value)` is skipped for a cancelled future, so late completion does not mutate session candidates/cache in the normal deadline path. The tool's return value is discarded.
4. Final state: request returns safely at deadline, `PRESENT` with best-found/no-results, candidates unchanged. The existing tests `toolCompletionAfterDeadlineDoesNotMutateSessionState` (`AgentLoopReliabilityTest.java:545-581`) and `toolWaitIsBoundedByDeadlineAndSharedExecutorRemainsUsable` (`583-665`) verify caller-visible invariants; the latter explicitly releases the blocked tool and checks the shared executor remains usable, but neither asserts that the underlying task was cancelled/stopped or that retries cease. Thus the background task still occupies an executor slot and may still perform Basalam HTTP work after the deadline (**M3-AUDIT-002**), and there is a narrow cancellation/completion race (**M3-AUDIT-011**). If a new request reused the same session and reset cleared `inFlight`, the late task cannot populate `completed` because `inFlight.get(key) == result` fails, but it can still complete the old result future.

### Scenario 5 — Session receives `ask_user`, waits, then receives a valid reply

1. LLM returns `tool_calls` with `ask_user`; `prepareTool` validates Persian question; `executeToolCalls` runs reads first and the single control last; `executeControl` checks `askUserCount < 1`, increments it, sets `awaitingUser=true`, `pendingQuestionId`/`pendingQuestion`, `assistantMessage`, pauses `deadline`, and transitions `SEARCH_LOOP -> UNDERSTAND` (`ShoppingAgent.java:1027-1047`).
2. Tool result `{"status":"waiting_for_user"}` is appended; `runSearchLoop` sees `awaitingUser` and returns; its `finally` pauses deadline again; `startNewRequest` finally clears `busy` and releases the session monitor (`ShoppingAgent.java:436-438, 494-498, 99-102`).
3. `/api/reply` reads JSON, looks up session by ID, validates awaiting/state/pending id/busy/deadline under `synchronized(session)`, sets `busy=true`, submits the reply task, returns 200 (`WebServer.java:150-190`).
4. The task calls `handleUserReply`: revalidates under lock, strips reply, adds user message to history, parses optional budget update, clears `awaitingUser`/pending fields, resumes deadline, adds progress, calls `runSearchLoop` (which transitions back to `SEARCH_LOOP` and resumes) (`ShoppingAgent.java:106-144, 352-359`). Session ID/history/caches are preserved; next LLM request includes the full history (assistant ask_user call, waiting tool result, user reply).
5. Success state: normal continuation, second `ask_user` rejected by limit. Failure path: before submission, WebServer returns 409/400; if submission rejects or the agent throws after 200, see **M3-AUDIT-004**. Because deadline is paused while waiting, the deadline never expires during this wait in normal flow (**M3-AUDIT-005**).

### Scenario 6 — A reply arriving after the session deadline

1. In normal paused-awaiting flow, `executeControl(ask_user)` called `deadline.pause()` after verifying deadline was not expired (`ShoppingAgent.java:676-679, 1039-1041`). While paused, `Deadline.elapsedNanos()` uses only `accumulatedNanos`, so `remainingSoft/Hard` and `softExpired/hardExpired()` do not advance with wall clock (`Deadline.java:22-59`).
2. Therefore `/api/reply`'s expiry check (`WebServer.java:174-177`) and `handleUserReply`'s `deadlineExpired` check (`ShoppingAgent.java:114-116`) only reject if the deadline was already expired before pause or was externally mutated. The test for expired reply manually installs an expired `Deadline` into the session after ask_user (`AgentLoopReliabilityTest.java:784-790`), which demonstrates this reachability gap.
3. If the deadline *is* expired, both layers reject: WebServer returns 409 without setting busy or submitting; `handleUserReply` throws `IllegalStateException` before mutating history/pending metadata; no new LLM request occurs, and no reply text is written to history/view. If a reply arrives after a valid earlier reply has already resumed/completed, `awaitingUser`/state/pending checks reject it (duplicate protection).
4. There is no independent wall-clock TTL for pending questions; abandoned sessions stay in `WebServer.sessions` until opportunistic cleanup (size >50 and >30 min idle) and their pending metadata/deadline remain. This is a lifecycle/UX decision gap (**M3-AUDIT-005**), not a cross-session security leak.

### Scenario 7 — Executor queue saturation during a tool-calling round

1. `runSearchLoop` accepts a `tool_calls` round and appends assistant message; `executeToolCalls` prepares up to `maxToolCallsPerRound` calls and `prepare*` submits read tasks to the shared `AgentToolExecutor` (`ShoppingAgent.java:621-645, 739-824`).
2. If `maxConcurrent` workers and queue are full (default 5 + 8, or smaller in tests), `ThreadPoolExecutor.AbortPolicy` throws `RejectedExecutionException`; `AgentToolExecutor.submit` catches it, removes active future, increments `rejectedCount`, and completes the submission future exceptionally with `RejectedException(CAPACITY_ERROR)` (`AgentToolExecutor.java:64-95`).
3. `SessionReadCache.getOrLoad` attaches `whenComplete`; the rejected future completes the cache result exceptionally, removes in-flight, and records no cached value (`SessionReadCache.java:70-80`). `awaitAndApply` receives `ExecutionException`, and for non-`RejectedException` only calls `recordDetailFailure`—it does not record detail failure for capacity rejections (`ShoppingAgent.java:850-860`), so detail budget rollback in `prepareDetails` applies only where `loaded.reused() || !loaded.scheduled()` rolled counters back before execution (`ShoppingAgent.java:795-803`). The tool result becomes `{"error":"tool execution capacity reached; try fewer parallel tool calls"}`; other successful tool calls still apply and history IDs stay in order.
4. The test `boundedExecutorRejectsSaturationWithControlledErrorsAndLaterRetrySucceeds` verifies this controlled behavior and later retry (`AgentExecutionSafetyTest.java:734-802`). The architectural problem is availability/fairness across sessions and burst scheduling, not data corruption (**M3-AUDIT-009**).

### Scenario 8 — A failed LLM request after previous successful tool executions

1. After one or more successful rounds, `session.history` contains prior assistant/user/tool messages and `session.candidates`/caches hold accumulated results. `runSearchLoop` calls `callLlmWithDeadline()` for the next round (`ShoppingAgent.java:370-378`).
2. **Deadline timeout:** `callLlmWithDeadline` throws `DeadlineWaitException`; loop catches it and calls `finishWithBestFound(session, "search deadline reached")` (`ShoppingAgent.java:379-381, 1084-1112`). Existing recommendations/candidates are preserved; best-found recommendations are generated if none exist; state becomes `PRESENT`; prior candidate/cache/history state remains consistent; no new tool work after that point.
3. **LLM RuntimeException:** outer catch checks interrupt (`Thread.currentThread().isInterrupted() || isInterruptedLlm(e)`) -> interrupt flag/fail sanitized; else if deadline expired -> best-found fallback; else `fail(session, ErrorSanitizer.llmUserMessage(e))` -> `FAILED`, sanitized assistant/error/progress (`ShoppingAgent.java:382-395, 1269-1276`). Usage/round count are only updated after a non-null valid response (`ShoppingAgent.java:405-406`); failed call does not increment usage/searchRounds. If error response is null/message null -> malformed failure; `length`/`content_filter`/unknown/malformed -> controlled `FAILED` without mutating history for that response (`ShoppingAgent.java:401-491`). Partial prior tool state is not rolled back, which is reasonable best-found behavior. No raw error text is added to history/view on these paths, provided sanitizer boundaries hold; see **M3-AUDIT-007** for exception-message caveats.

### Scenario 9 — A session reset while an operation is still in flight

1. Through the HTTP UI, `/api/request` always creates a **new** session and never calls `resetForNewRequest()` on a session with active work (`WebServer.java:132-143`), so normal reset-during-flight does not occur via HTTP.
2. Through the public `ShoppingAgent.startNewRequest(session, ...)` API, calling it on a session whose previous request returned at deadline while a tool task is still running is possible. `startNewRequest` synchronizes on `session` (the old request has already released it), calls `resetForNewRequest()` which clears caches/maps/state (`AgentSession.java:71-112`), and starts a new loop with a new `Deadline`.
3. The old tool task still holds references to the old `SessionReadCache.result` and the old `AgentSession`; `SessionReadCache.clear()` cleared its `inFlight`, so when the old task completes it finds `inFlight.get(key) == result` false and does not insert into `completed` (`SessionReadCache.java:51-62`). `result.complete(value)` still occurs if the old result was not cancelled; old `PreparedTool` is no longer awaited, so no old result is applied to the new request's `candidates`/`history`. New cache reads are isolated. However, the old task still competes for the shared executor (**M3-AUDIT-002**), and if the old request was still alive on another thread (not possible through normal lock ownership, but possible if a caller violates the API contract), `session` monitor prevents concurrent loop mutation.
4. There is no explicit cancellation/ownership token per session generation; safety relies on cancelled-result checks and the session lock. This should be made explicit in remediation.

### Scenario 10 — Unexpected exception during a partially executed tool batch

1. `runSearchLoop` appends assistant `msg` with `toolCalls` to `session.history` (`ShoppingAgent.java:425`) and calls `executeToolCalls(session, msg.toolCalls())` in a try that catches only `RequestInterruptedException` (`ShoppingAgent.java:429-435`).
2. **During preparation:** `executeToolCalls` loops over calls and calls `prepareTool()` (`ShoppingAgent.java:628-645`). `prepareTool` catches `IllegalArgumentException` but not unexpected `RuntimeException` from cache/executor/session operations. If an unexpected exception occurs after earlier calls were prepared/scheduled, execution never reaches the execution loop or the final history-append loop (`ShoppingAgent.java:661-698`); previously scheduled futures continue running, `detailPending`/attempt counters may remain, and no tool results are appended for any call. The exception propagates to `startNewRequest`/`handleUserReply` catch, which sets `state=FAILED` and a generic sanitized error (`ShoppingAgent.java:97-98, 137-138`). History now ends with an assistant `tool_calls` message and no matching `tool` messages.
3. **During execution (interruption):** `awaitAndApply` throws `RequestInterruptedException`; `executeToolCalls` catch cancels every prepared future and clears `detailPending`, then rethrows before the history-append loop (`ShoppingAgent.java:682-689`). `runSearchLoop` restores interrupt status and fails (`ShoppingAgent.java:431-434`). Again the assistant `tool_calls` message has no tool results. The existing interruption test checks state/error/candidates/sanitization and worker termination (`AgentLoopReliabilityTest.java:668-723`) but does not assert history tool call/result pairing.
4. **During execution (controlled tool exception):** normal `ExecutionException` is converted to `errorJson` by `awaitAndApply`, so the batch completes and history is ordered/complete; `applyReadResult` also catches its own `RuntimeException` (`ShoppingAgent.java:850-880`). **During control execution:** `executeControl` is not wrapped in per-call try/catch inside the loop; an unexpected runtime exception (for example an invalid state transition or implementation bug) also skips history append for all calls.
5. Impact is limited in the normal HTTP flow because the session becomes terminal `FAILED` and will not send the malformed history to another LLM call; reset clears history. Nevertheless, this violates the protocol invariant and leaves background tasks uncleaned, which matters for diagnostics, future retry/resume features, and resource lifecycle (**M3-AUDIT-003**). No secret leakage was found in this path because the outer failure uses a generic sanitized message.

---

## 6. Findings by Severity

**Summary:** Critical: 0 · High: 3 · Medium: 7 · Low: 4.

### High

#### M3-AUDIT-001 — Session monitor is held across the entire LLM/tool loop
- **Severity:** High
- **Components:** `ShoppingAgent`, `AgentSession`, `WebServer`
- **References:** `ShoppingAgent.startNewRequest()` (`ShoppingAgent.java:81-104`), `ShoppingAgent.handleUserReply()` (`106-144`), `ShoppingAgent.runSearchLoop()` (`352-499`), `ShoppingAgent.view()` (`1286-1381`), `WebServer.handleState()` (`WebServer.java:111-119`), `WebServer.handleReply()` (`162-190`), `WebServer.handleSelect()` (`204-218`)
- **Description:** Both request entry points hold `synchronized(session)` while executing the full loop, including blocking LLM/tool waits up to `hardDeadlineMs` (default 90 s). `view()`, `/api/state`, `/api/reply` checks, and selection use the same monitor.
- **Concrete scenario:** UI polls `/api/state` every 300 ms while a request is searching. The first poll acquires/waits on the session monitor; it cannot return current progress or `busy/awaitingUser` until the entire loop returns or pauses for `ask_user`. Repeated polls each block a thread in `Executors.newCachedThreadPool()`.
- **Actual impact:** UI freezes/progress disappears during long requests; unbounded cached-pool threads can pile up waiting on the monitor; timeout/failure state is not visible promptly; other session operations are delayed.
- **Recommended correction:** Hold the session lock only for short state mutations/snapshots. Run the LLM/tool loop outside the monitor with an explicit per-session operation claim (`busy`/operation ID/atomic state transitions); make `view()` read a consistent immutable snapshot via a short-lived lock or volatile snapshot. Add concurrent state-polling tests.
- **Status:** **[PROVEN]** by code inspection; no test currently polls state during an active loop.

#### M3-AUDIT-002 — Deadline/cancellation does not stop underlying tool work or HTTP retries
- **Severity:** High
- **Components:** `ShoppingAgent`, `SessionReadCache`, `AgentToolExecutor`, `HttpBasalamApi`, `LlmClient`
- **References:** `ShoppingAgent.awaitAndApply()` (`ShoppingAgent.java:826-885`), `ShoppingAgent.callLlmWithDeadline()` (`501-557`), `SessionReadCache.getOrLoad()` (`SessionReadCache.java:32-82`), `AgentToolExecutor.submit()` (`AgentToolExecutor.java:64-95`), `HttpBasalamApi.send()`/`sleepBackoff()` (`HttpBasalamApi.java:241-320`), `LlmClient.chat()` default (`LlmClient.java:6-13`)
- **Description:** Tool deadline expiry cancels the `SessionReadCache` result future, not the executor task. Executor tasks do not observe caller cancellation or interrupt tokens; `HttpBasalamApi.send()` runs synchronous `HttpClient.send` with per-attempt timeout and retry/backoff independent of session deadline. LLM cancellation is better (`worker.interrupt()` plus transport timeout clamp), but the default `LlmClient` timeout overload delegates to unbounded `chat(request)` for any provider that does not override it.
- **Concrete scenario:** A search tool blocks in `api.searchProducts()` when the hard deadline expires. The agent returns best-found at the deadline, but the tool thread keeps running and may continue through `HTTP_MAX_RETRIES` attempts/backoff (each with `HTTP_REQUEST_TIMEOUT_MS`, default 20 s) after the request ended. Multiple timed-out sessions can keep worker slots occupied and continue external read calls after their deadline.
- **Actual impact:** The deadline is not an end-to-end request budget; background work consumes the bounded shared executor, delays unrelated sessions, continues Basalam API traffic, and can outlive the session that requested it. The existing test (`AgentLoopReliabilityTest.java:583-665`) verifies the caller returns and late results do not mutate state, but explicitly releases the blocked tool and does not verify cancellation of underlying work.
- **Recommended correction:** Add cooperative cancellation/deadline ownership to tool execution (e.g., propagate cancellation to the executing task/thread or use a cancellation token checked by HTTP retry loops and `HttpClient` async cancel), pass remaining hard budget into `BasalamApi`/HTTP request timeouts, stop retries/backoff after cancellation/deadline, and make provider `chat(request, timeoutMs)` contract explicit (or require override) for deadline-aware clients. Keep best-effort language accurate and test actual task interruption/termination and fewer retries after deadline.
- **Status:** **[PROVEN]** by code inspection; late HTTP behavior with real JDK `HttpClient` is **[UNVERIFIED]** without live/integration timing tests, but the task-continuation path is directly visible.

#### M3-AUDIT-003 — Partial batch failures/interruption leave orphan assistant tool calls and uncleaned scheduled work
- **Severity:** High
- **Components:** `ShoppingAgent`
- **References:** `ShoppingAgent.runSearchLoop()` (`ShoppingAgent.java:425-435`), `ShoppingAgent.executeToolCalls()` (`621-699`), `ShoppingAgent.awaitAndApply()` (`826-885`), `ShoppingAgent.prepareTool()` (`705-737`)
- **Description:** The assistant message containing `tool_calls` is appended before execution. `executeToolCalls()` catches only `RequestInterruptedException` inside the execution loop and rethrows before its final history-append loop. Preparation (`prepareTool`/`prepareSearch`/cache/executor calls) is not wrapped in try/finally; an unexpected runtime exception there or in `executeControl()` also skips all tool result appends and cleanup.
- **Concrete scenario:** LLM returns two valid read calls; the first schedules a search, then preparation of the second throws an unexpected `RuntimeException` (or a thread interruption arrives during awaiting). The request transitions to `FAILED` via the outer catch. `session.history` contains the assistant message with both `tool_calls` IDs but zero corresponding `role=tool` messages; first task may still run and `detailPending`/`detailAttempts` may be partially mutated.
- **Actual impact:** Protocol history invariant is broken (assistant `tool_calls` must be followed by one tool result per call ID). Current terminal `FAILED` state prevents a normal next LLM call and reset clears it, but this is fragile for future retry/resume/export features and causes resource/state cleanup leaks. Existing interruption test checks state/error/candidates but not history pairing (`AgentLoopReliabilityTest.java:668-723`).
- **Recommended correction:** Make batch execution transactional around protocol invariants: in `finally`, ensure every assistant tool call receives exactly one sanitized tool result (including interruption/unexpected failure), cancel/cleanup all scheduled futures and detail pending entries in `finally`, and wrap preparation/control exceptions into controlled per-call errors or consistent failure with completed history. Add tests asserting assistant/tool ID pairing after interruption and unexpected preparation/control exceptions.
- **Status:** **[PROVEN]** for interruption path and preparation/control exception control flow; unexpected preparation exception is **[POTENTIAL]** depending on injected/failing collaborator.

### Medium

#### M3-AUDIT-004 — Busy lifecycle is inconsistent: reset clears busy during active request and submission rejection can stick it
- **Severity:** Medium
- **Components:** `WebServer`, `ShoppingAgent`, `AgentSession`
- **References:** `ShoppingAgent.startNewRequest()` (`ShoppingAgent.java:81-104`), `AgentSession.resetForNewRequest()` (`AgentSession.java:71-112, especially 98`), `WebServer.handleNewRequest()` (`WebServer.java:121-148`), `handleReply()` (`150-190`), `handleRefreshCheckout()` (`221-243`), `handleConfirm()` (`245-272`), `handleVerify()` (`274-296`), `beginBusy()`/`endBusy()` (`298-313`), top-level `handle()` (`78-109`), `ShoppingAgent.handleUserReply()` (`106-144`)
- **Description:** `startNewRequest()` sets `session.busy = true` (`ShoppingAgent.java:83`), then immediately calls `resetForNewRequest()`, which sets `busy = false` (`AgentSession.java:98`), so the session's own busy flag is false throughout the active LLM/tool loop. Today the coarse `synchronized(session)` monitor masks most concurrent HTTP handlers (they block until the loop ends), but the flag violates its contract, is read without locking by session cleanup, and will become an immediate race if the lock is narrowed as recommended in P0. Separately, `/api/reply`, `/api/refresh-checkout`, `/api/confirm`, and `/api/verify` set `busy=true` and then call `executor.submit(...)` outside any rejection cleanup; the HTTP handler returns 200 `{"ok":true}` immediately. The reply task has `try/finally` but no catch around `agent.handleUserReply()`; later exceptions are swallowed into the ignored `Future`. `/api/request` inserts the session before submission and leaves it in the map if submission is rejected.
- **Concrete scenario:** During a normal request, `session.busy` is false even though `runSearchLoop()` is active; direct/public callers or any future non-blocking view/claim path observe the wrong status. During server shutdown, `WebServer.stop()` calls `executor.shutdownNow()`, then an HTTP request races in: `beginBusy` sets `busy=true`, `executor.submit` throws `RejectedExecutionException`, top-level handler returns 500, but `session.busy` stays true. Or `/api/reply` passes HTTP pre-check, returns 200, then `agent.handleUserReply` throws (e.g., state/deadline changed between check and task execution); the client sees success while the reply is dropped and only busy resets.
- **Actual impact:** Incorrect/inconsistent busy status during every active request; stuck busy state after submission rejection makes future session actions return 409 permanently; clients receive false-success for async operations; orphan sessions accumulate on submission failure.
- **Recommended correction:** Do not clear the operation claim inside reset (or claim busy after reset through one lifecycle API); keep busy/reset/release atomic and aligned with the operation lock. Wrap submit in try/catch and roll back `busy`/session registration on rejection; return a meaningful accepted/error contract (or perform validation/claim atomically inside the task and surface outcome); catch/log sanitized task failures and set explicit error state; add rejection/shutdown and async-failure tests.
- **Status:** **[PROVEN]** for the reset-clearing-busy bug and submission rejection control flow; external race manifestation is currently masked by the coarse monitor, and rejection timing is **[POTENTIAL]** depending on concurrency with shutdown.

#### M3-AUDIT-005 — Pending-question expiry is effectively unreachable/unbounded; stale sessions retained
- **Severity:** Medium
- **Components:** `Deadline`, `ShoppingAgent`, `WebServer`
- **References:** `Deadline.pause()`/`resume()`/`elapsedNanos()` (`Deadline.java:22-35, 65-71`), `ShoppingAgent.executeControl()` (`ShoppingAgent.java:1039-1041`), `handleUserReply()` (`114-116, 132-134`), `WebServer.handleReply()` (`174-177`), `WebServer.sessions` cleanup (`WebServer.java:134-142`)
- **Description:** `ask_user` pauses the deadline when deadline is not expired. Paused time is excluded from elapsed time, so soft/hard expiry checks for replies never trigger during a normal user wait. There is no independent wall-clock TTL for pending questions; session map cleanup is opportunistic. The expired-reply test manually replaces `session.deadline` with an already-expired paused `Deadline` (`AgentLoopReliabilityTest.java:784-790`).
- **Concrete scenario:** A user triggers `ask_user`, closes the browser, and returns days later with the old session ID. Because the deadline was paused non-expired, `/api/reply` accepts the reply and resumes the original search with the remaining budget; the session remains in `WebServer.sessions` unless 50+ sessions and idle cleanup happen.
- **Actual impact:** Ambiguous product behavior and dead/untested expiry validation path; abandoned sessions/pending questions retained; budget semantics allow arbitrarily delayed resume. Current behavior may be intentional ("exclude user wait"), but it must be explicit and consistent with the reply-expiry contract.
- **Recommended correction:** Decide product policy and encode it: either add a separate wall-clock pending-question/session TTL checked by `handleUserReply` and cleanup, or remove/document the misleading deadline-expiry reply check as unreachable and define cleanup. Add tests that use a real pause/late-reply clock path rather than swapping `Deadline`.
- **Status:** **[PROVEN]** by code inspection and test inspection.

#### M3-AUDIT-006 — Unbounded request/LLM/thread resources and opportunistic session retention
- **Severity:** Medium
- **Components:** `WebServer`, `ShoppingAgent`, `ManualCheckoutGateway`
- **References:** `WebServer` executor/sessions (`WebServer.java:36-37, 132-143`), `ShoppingAgent.callLlmWithDeadline()` per-call thread (`ShoppingAgent.java:505-514`), `ManualCheckoutGateway.loadInvoiceForProduct()` per-call pool (`ManualCheckoutGateway.java:49-90`), `AgentToolExecutor` shared pool (`AgentToolExecutor.java:55-61`)
- **Description:** WebServer uses an unbounded cached thread pool and creates a new daemon thread for every LLM call; checkout loads create a new cached pool per call. There is no cap on concurrent `/api/request` sessions or LLM calls, and session map cleanup only executes in `handleNewRequest` when size >50 and only evicts idle >30 min (limit size-30); sessions under 50 or all recent/busy are never evicted.
- **Concrete scenario:** A local script opens many `/api/request` requests; each starts a WebServer pool thread and LLM worker thread; sessions beyond 50 that are busy/recent remain; all requests compete for the bounded tool executor. Or repeated checkout refreshes leak per-call pools/threads if `HttpClient` calls block despite `shutdownNow`.
- **Actual impact:** Local resource exhaustion/thread proliferation, noisy-neighbor failures, memory retention of JSON histories/caches, non-deterministic shutdown behavior. Loopback binding limits remote exposure but does not eliminate local/resource risk.
- **Recommended correction:** Introduce bounded/owned executors for request and LLM work (or a semaphore/queue with 503/backpressure), use a single provider LLM `HttpClient`/execution strategy, remove per-checkout pool creation, and enforce session TTL/hard cap with dedicated cleanup. Add load and eviction tests.
- **Status:** **[PROVEN]** by code inspection.

#### M3-AUDIT-007 — Sanitization is only partially allowlisted; raw provider detail remains in exceptions/CLI
- **Severity:** Medium
- **Components:** `ErrorSanitizer`, `ShoppingAgent`, `OpenAiCompatibleLlmClient`, `WebServer`, `FreeModelConnectivityCheck`
- **References:** `ErrorSanitizer.safeDisplayMessage()` (`ErrorSanitizer.java:98-109, 184-198`), `ShoppingAgent.sanitizeCheckoutMessage()` (`ShoppingAgent.java:1278-1280`), `prepareTool()` (`713-717, 734-736`), `OpenAiCompatibleLlmClient.parseHttpError()`/`parseResponse()` (`OpenAiCompatibleLlmClient.java:108-148, 228-260`), `WebServer.handle()` validation catch (`WebServer.java:103-105`), `FreeModelConnectivityCheck` stdout (`FreeModelConnectivityCheck.java:101, 107-110, 131-139`)
- **Description:** The known agent/LLM/tool error paths are allowlisted, but `safeDisplayMessage` is regex-based redaction of arbitrary strings (only `Bearer`/key-value patterns, control chars, 300-char cap), used on checkout messages and arbitrary `IllegalArgumentException` messages. `OpenAiCompatibleLlmClient` embeds up to 500 chars of sanitized raw provider error body in `LlmException.getMessage()` and wraps Jackson parse exceptions as causes whose messages can include response snippets. `FreeModelConnectivityCheck` prints raw exception messages/I/O errors to stdout. Model-supplied unknown field names are echoed into validation errors.
- **Concrete scenario:** A provider returns an error JSON message containing a filesystem path, stack-like text, or a secret not matching the regex; connectivity CLI prints it, or a future caller logs/serializes `LlmException.getMessage()`. Or an unexpected `IllegalArgumentException` from a collaborator reaches WebServer top-level saying `failed reading C:\secrets\config with value abc`; `safeDisplayMessage` passes the path/text through because it only redacts patterns. Current main UI/LLM paths mostly map to allowlisted messages and tests verify marker redaction, so no proven main-path credential leak was found.
- **Actual impact:** Potential sensitive information disclosure at secondary/diagnostic boundaries; inconsistent error-handling guarantees; operator diagnostics lack a safe channel.
- **Recommended correction:** Make all externally visible messages truly allowlist-based (map exception type/code to fixed strings; use generic fallback rather than regex cleaning arbitrary text); keep raw provider body only in bounded, redacted internal diagnostic records (never in exception user messages/CLI stdout unless explicit sanitized code); validate/model-controlled field names as fixed placeholders or strict identifiers; add adversarial sanitizer tests across WebServer, CLI, checkout, LLM parse/error, and validation.
- **Status:** **[PROVEN]** for construction/CLI output paths; main-path exploit is **[POTENTIAL]** and not demonstrated.

#### M3-AUDIT-008 — Public mutable session state and direct unsynchronized WebServer writes; partial selection mutation
- **Severity:** Medium
- **Components:** `AgentSession`, `ShoppingAgent`, `WebServer`, `AgentState`
- **References:** `AgentSession` fields/collections (`AgentSession.java:26-69`), `ShoppingAgent.selectProduct()` (`ShoppingAgent.java:146-173`), `WebServer` async catch blocks (`WebServer.java:235-237, 264-266, 288-290`), cleanup reads (`WebServer.java:136-142`), `ShoppingAgent.view()` (`1286-1381`)
- **Description:** Most session fields and collections are public/non-volatile and only some mutators are synchronized. WebServer directly writes `checkoutMessage`/`paymentMessage` and calls `addProgress` from executor tasks outside `synchronized(session)` while `view()` may read concurrently. Session cleanup reads `busy`/`updatedAtMs` without locking. `selectProduct()` sets `selectedProduct` and transitions `PRESENT -> SELECTED` before `gateway.beginCheckout()`; a runtime exception leaves the session in `SELECTED` with no supported transition to `CHECKOUT` because `WebServer` only catches `IllegalStateException | IllegalArgumentException`, and session methods require `PRESENT` to reselect.
- **Concrete scenario:** Concurrent `/api/state` poll and `/api/refresh-checkout` catch block races on message/progress visibility; or a gateway implementation throws from `beginCheckout`; session becomes stuck `SELECTED` with `selectedProduct` set and no checkout instructions, and subsequent select/refresh calls fail.
- **Actual impact:** Stale/partial UI state, data races/visibility bugs, invalid lifecycle state after partial failure; encapsulation fragile as features grow.
- **Recommended correction:** Make mutable fields private and route all reads/writes through synchronized snapshot/mutator methods; have WebServer call agent methods for error/progress updates under lock. Make `selectProduct` failure-atomic (validate/prepare before mutating, or transition to `FAILED` / rollback on beginCheckout failure) and handle failures consistently. Test concurrent view/write and failed checkout start.
- **Status:** **[PROVEN]** for direct unsynchronized writes and partial mutation path; race manifestation is **[POTENTIAL]** depending on interleaving.

#### M3-AUDIT-009 — Shared global executor lacks per-session isolation/fairness; eager batch scheduling amplifies starvation
- **Severity:** Medium
- **Components:** `AgentToolExecutor`, `SessionReadCache`, `ShoppingAgent`
- **References:** `ShoppingAgent` creates one executor (`ShoppingAgent.java:63-66`), `executeToolCalls()` preparation loop schedules all reads before awaiting (`628-673`), `awaitAndApply()` (`826-885`), `AgentToolExecutor` ThreadPoolExecutor/AbortPolicy (`AgentToolExecutor.java:40-95`)
- **Description:** All sessions share one fixed pool (default 5 workers/8 queue). A single round can schedule up to `MAX_TOOL_CALLS_PER_ROUND` (default 8) read tasks before awaiting any, consuming all workers/part of queue. There is no per-session quota, fairness, or priority; queue saturation rejects tasks from healthy unrelated sessions with `CAPACITY_ERROR`.
- **Concrete scenario:** Session A sends a tool_calls round with 8 different searches while Session B sends one detail request. A occupies all 5 workers and 3 queue slots; B's call may fill remaining queue or be rejected if A/B timing saturates queue (especially with smaller configured limits, as in tests with 1/1). B returns a controlled capacity error even though its request is valid and independent.
- **Actual impact:** Cross-session availability interference/noisy-neighbor failures; predictable capacity errors but poor isolation; background deadline tasks worsen occupancy (see M3-AUDIT-002). No data leak or unbounded queue, and queue limits are enforced correctly.
- **Recommended correction:** Add per-session/request execution quota or fair bounded scheduling, consider limiting lazy scheduling to the number of workers/await-in-order rather than eagerly scheduling entire batch, expose explicit backpressure, and tests with two concurrent sessions competing under tiny capacity.
- **Status:** **[PROVEN]** by code inspection; cross-session failure timing is **[POTENTIAL]** but directly enabled by configuration.

#### M3-AUDIT-010 — LLM protocol lacks response/tool-call size caps and cross-round tool ID uniqueness
- **Severity:** Medium
- **Components:** `OpenAiCompatibleLlmClient`, `LlmResponse`, `ShoppingAgent`
- **References:** `OpenAiCompatibleLlmClient.chat()` response handling (`OpenAiCompatibleLlmClient.java:89-95`), `parseResponse()` (`228-260`), `parseToolCalls()` (`272-305`), `assignToolCallIds()` (`332-350`), `ShoppingAgent.runSearchLoop()` history append (`ShoppingAgent.java:411-430`), `ShoppingAgent.executeToolCalls()` cap (`621-645`)
- **Description:** Provider response body is read fully via `BodyHandlers.ofString` with no size bound. `parseToolCalls`/`parseResponse` do not limit number/length of tool calls, and `ShoppingAgent` stores the full assistant `tool_calls` message in history before the per-round execution cap is applied; the next LLM request serializes all of them. Duplicate explicit IDs are rejected only within one response; there is no check against earlier history IDs, and synthetic `call_synth_N` IDs only avoid collisions within the current response. `type` on tool calls is not validated.
- **Concrete scenario:** A misbehaving provider returns a huge `tool_calls` array (or repeated tool-call IDs across two rounds, or explicit `call_synth_1` after a previous synthesized ID). The agent executes only capped calls locally, but stores/retries with an oversized/ambiguous assistant message; downstream provider may reject the conversation or token limits explode. Repeated IDs make tool result association ambiguous in history.
- **Actual impact:** Context/token exhaustion, memory pressure from unbounded bodies, malformed conversation history across rounds; execution safety remains enforced by Java validation/local cap. Live provider likelihood is **[UNVERIFIED]**.
- **Recommended correction:** Enforce maximum response bytes and maximum tool calls/argument/name sizes at the transport/parser boundary; validate `type` and structure; choose deterministic policy for excessive/malformed calls (reject response before history mutation); enforce unique tool-call IDs across the session/client or synthesize deterministically with session-wide collision checking; add parser/history tests.
- **Status:** **[PROVEN]** parser lacks limits/global check; provider behavior is **[UNVERIFIED]**.

### Low

#### M3-AUDIT-011 — Cache/detail edge cases and shallow snapshot immutability
- **Severity:** Low
- **Components:** `SessionReadCache`, `ShoppingAgent`, `AgentSession`, model records
- **References:** `SessionReadCache.getOrLoad()` (`SessionReadCache.java:39-82`), `ShoppingAgent.prepareDetails()` (`762-809`), `applyDetailResult()` (`998-1025`), `applyReadResult()` (`914-927`), `SessionReadCache.SearchKey`/search prep (`SessionReadCache.java:16-20`; `ShoppingAgent.java:739-741`), `Category.java:5`, `ShippingInfo.java:5-14`, `Product.java:14-43`
- **Description:** (a) A cancelled `result` stays in `inFlight` until underlying task finishes; duplicate calls during that window receive `reused=true` cancelled future; the check `result.isCancelled()` and subsequent `result.complete`/cache insert are not atomic with external cancellation, so a late completion can cache a value after cancellation in a narrow race. (b) `detailRequested` is dead state; attempt/failure/pending rollback is manual; duplicate detail calls for the same product in one batch: first `applyDetailResult` may exclude/remove candidate, second then sees `existing == null` and returns "no longer in candidates" error instead of same excluded result (`ShoppingAgent.java:998-1017`). (c) `List.copyOf` snapshots are shallow; nested `Category.children`, `Product.variants`/`discount`, `ShippingInfo` lists are mutable parser objects; expansion/other callers could mutate cached data. (d) Search key normalization is only `strip()`, not Unicode/Persian character normalization, causing avoidable duplicate calls.
- **Concrete scenario:** Tool result future is cancelled at deadline while loader completes; in a race where `cancelled` is observed false just before cancellation, value enters `completed`; or a retry in the same request receives a permanently cancelled future. Duplicate detail calls in one round for a product excluded by detail yield inconsistent tool results. Persian yeh/kaf variants miss cache and trigger duplicate API calls.
- **Actual impact:** Minor correctness/efficiency edge cases; no cross-session leak observed; current projections do not expose mutable nested fields, so data exposure risk is low, but future enrichment could make shallow snapshots unsafe.
- **Recommended correction:** Remove cancelled future from `inFlight` or tag/replace it on cancellation so retries can start fresh (with generation token to avoid late completion), make cancellation/cache insert atomic under lock, add cancellation/race tests; encapsulate detail tracking in a small session component (remove dead field, define duplicate excluded semantics); deep-copy/immutabilize cached model lists/trees or document immutable contract; normalize search key iff Persian query semantics require it (with tests).
- **Status:** **[PROVEN]** for cancelled-future retention, dead field, duplicate-excluded path, and shallow collections; race behavior is **[POTENTIAL]**.

#### M3-AUDIT-012 — Deadline/timeout config values are not validated
- **Severity:** Low
- **Components:** `AppConfig`, `Deadline`, `OpenAiCompatibleLlmClient`, `HttpBasalamApi`
- **References:** `AppConfig` constructor validation (`AppConfig.java:77-88`), env parsing (`154-160`), `Deadline` constructor (`Deadline.java:16-20`), `OpenAiCompatibleLlmClient.chat()` clamp (`OpenAiCompatibleLlmClient.java:71-84`), `HttpBasalamApi.send()` (`HttpBasalamApi.java:254-255`)
- **Description:** Only `MAX_TOOL_CALLS_PER_ROUND`, `MAX_CONCURRENT_TOOL_EXECUTIONS`, and `TOOL_EXECUTION_QUEUE_CAPACITY` use `validatePositive`. `SEARCH_SOFT_DEADLINE_MS`, `SEARCH_HARD_DEADLINE_MS`, `LLM_TIMEOUT_MS`, `HTTP_CONNECT_TIMEOUT_MS`, `HTTP_REQUEST_TIMEOUT_MS`, and `HTTP_MAX_RETRIES` are accepted as-is; `Deadline` accepts negative soft/hard or hard < soft. `OpenAiCompatibleLlmClient` floors effective timeout at 1 ms; `HttpBasalamApi` passes `Duration.ofMillis(httpRequestTimeoutMs)` to `HttpRequest.Builder.timeout` (JDK rejects non-positive durations at request build time).
- **Concrete scenario:** Misconfigured `SEARCH_HARD_DEADLINE_MS=-1` makes every request immediately expire with fallback; `HTTP_REQUEST_TIMEOUT_MS=0` causes an unexpected `IllegalArgumentException` when a tool runs; soft > hard or hard < soft yields surprising behavior.
- **Actual impact:** Misconfiguration fails late/inconsistently or silently collapses deadline; operator error risk, not a security issue.
- **Recommended correction:** Validate deadlines/timeouts/retry counts at `AppConfig.build()` (positive and ordering `soft <= hard` plus sensible bounds), optionally validate in `Deadline` constructor; add config tests.
- **Status:** **[PROVEN]** by code inspection.

#### M3-AUDIT-013 — Shutdown is best-effort without await/central ownership; active-request shutdown untested
- **Severity:** Low
- **Components:** `WebServer`, `ShoppingAgent`, `AgentToolExecutor`, `ManualCheckoutGateway`, `Main`
- **References:** `WebServer.stop()` (`WebServer.java:64-68`), WebServer cached executor (`36`), `AgentToolExecutor.close()` (`AgentToolExecutor.java:114-127`), `ManualCheckoutGateway.loadInvoiceForProduct()` per-call pool (`ManualCheckoutGateway.java:49-90`), `Main` shutdown hook (`Main.java:65-67`)
- **Description:** `stop()` calls `server.stop(0)`, `executor.shutdownNow()`, then `agent.close()`; none awaits termination and per-checkout executor pools are owned by the checkout call, not application lifecycle. Running tool/LLM/checkout calls are interrupted best-effort; non-daemon checkout pool threads could delay JVM exit if HTTP does not respond to interrupt. No test exercises `WebServer.stop()` while an HTTP request/session is active.
- **Concrete scenario:** Process shutdown during an active manual checkout invoice load or tool HTTP call leaves worker/checkout threads finishing/interrupted without join; test suite only closes `ShoppingAgent` directly (`AgentExecutionSafetyTest.java:981-1024`).
- **Actual impact:** Potential shutdown delay/thread leaks and non-deterministic cleanup; no data corruption found in current paths.
- **Recommended correction:** Centralize shared HTTP client/executors in application lifecycle; remove per-call pools; define shutdown ordering and bounded `awaitTermination`; add shutdown-during-active-request/tool tests and verify no late mutation/leaks.
- **Status:** **[PROVEN]** for code paths; actual JVM hang/leak is **[POTENTIAL]** depending on blocking HTTP behavior.

#### M3-AUDIT-014 — Payment confirmation map retention and missing session binding check in `PaymentService`
- **Severity:** Low
- **Components:** `PaymentService`, `ManualCheckoutGateway`
- **References:** `PaymentService.pending` (`PaymentService.java:48`), `prepareConfirmation()` (`58-69`), `confirm()` (`75-119`), `verify()` (`213-233`), `ManualCheckoutGateway.verifyPaid()` catch-all (`ManualCheckoutGateway.java:158-160`)
- **Description:** Expired confirmations remain in `pending` until someone attempts that confirmation; there is no timer/prune. `confirm()` validates ID/expiry/invoice/product/amount but does not check `pc.sessionId().equals(sessionId)`; current `ShoppingAgent.confirmPayment()` requires `session.pendingConfirmation.confirmationId()` to match the session’s stored confirmation, so normal path mitigates cross-session use, but `PaymentService` API alone lacks binding check. `verifyPaid` catches all exceptions and returns false, hiding operational errors internally.
- **Concrete scenario:** Long-lived process with many far-future confirmation expirations accumulates map entries; direct `PaymentService.confirm(otherSessionId, knownConfirmationId, ...)` would pass session mismatch check if other guards match. Not reachable through current HTTP/session flow because pending confirmation is per-session.
- **Actual impact:** Bounded low memory growth over process life; defense-in-depth gap in payment service; verification failures look like "not paid" and remain `UNVERIFIED` (safe outcome, reduced observability).
- **Recommended correction:** Add session ID validation in `PaymentService.confirm`, prune expired confirmations opportunistically/periodically, surface sanitized verification failure diagnostics separately from definitive not-paid; add focused tests.
- **Status:** **[PROVEN]** for retention/missing check; cross-session exploit is **[POTENTIAL]** only for direct API misuse, not current WebServer flow.

---

## 7. Architecture Quality Assessment

| Area | Assessment | Evidence and rationale |
|---|---|---|
| Session isolation | Needs Improvement | New session per `/api/request` and per-session caches/history are good (`WebServer.java:132-143`, `AgentSession.java`); but coarse session monitor across I/O, public mutable state, shared global executor, and opportunistic map cleanup weaken isolation. |
| Concurrency safety | Needs Improvement | Session lock serializes operations usefully, but holds across LLM/tool waits and WebServer writes some fields outside it; cancellation does not propagate to running tasks; no per-session fairness. |
| Executor lifecycle | Needs Improvement | Bounded pool/queue, controlled rejection, daemon threads, idempotent close are solid (`AgentToolExecutor.java`); no actual task cancellation/interrupt, no await termination, and separate unbounded WebServer/checkout/LLM thread lifecycles. |
| Deadline reliability | Needs Improvement | Monotonic pause-aware `Deadline`, boundary checks, hard-wait polling, and LLM HTTP timeout clamp are good; tool HTTP work/retries not deadline-aware/cancelled, default LLM overload ignores timeout, pending-question expiry unreachable, config deadline values unvalidated. |
| Cache correctness | Acceptable | Per-session caches, normalized whitespace keys, failure exclusion, top-level snapshots, in-flight sharing and clear behavior are well-tested; cancelled future retention/race, shallow nested immutability, detail tracking complexity, and narrow normalization remain. |
| Error handling | Needs Improvement | Main agent/tool/LLM/HTTP paths are allowlisted and tested; `safeDisplayMessage` is regex-based rather than allowlist, raw provider detail/cause remains in exceptions/CLI, and there is no structured internal diagnostic layer. |
| Security boundaries | Acceptable | Loopback-only server, textContent rendering, allowlisted tools/endpoints, token header-only, no credentials/commerce tools, conservative validation and HTML/JSON escaping are sound; provider/CLI exception detail and model-controlled field echo require hardening. |
| LLM protocol correctness | Acceptable | Explicit finish-reason policy, ordered assistant/tool results, deterministic mixed control/read policy, strict Java argument validation and malformed response rejection are strong; history pairing breaks on unexpected interruption/failure, response tool-call count/size unbounded, cross-round ID uniqueness absent. |
| Testability | Strong | Deterministic offline tests (fakes, local mock HTTP, injected clock, latches, controlled futures), package-private seams, 182 passing tests; gaps are concurrency/polling/WebServer async/shutdown/protocol-edge cases. |
| Maintainability | Needs Improvement | `ShoppingAgent` carries many responsibilities (loop, deadline workers, tool orchestration, cache/detail budgeting, projections, snapshotting, checkout/payment guards); manual detail accounting and direct WebServer field writes increase cognitive load. |
| Extensibility | Acceptable | Provider-independent `LlmClient`, catalog/config-driven tool definitions, and strict validation make adding tools/providers feasible; adding a tool still touches catalog + argument validation + orchestrator dispatch, and default timeout overload can silently bypass deadline unless implementers override. |

### Architectural decisions to preserve

- Explicit `finish_reason` switch with deterministic compatibility/unknown policy and no tool execution on `stop`, `length`, `content_filter`, or malformed responses (`ShoppingAgent.runSearchLoop`).
- Single allowlisted `AgentToolCatalog` + strict Java `AgentToolArguments` validation; do not rely on model-provided schemas alone.
- Deterministic mixed batch policy: reads in order first, at most one control last; tool results appended in original assistant `tool_calls` order and IDs.
- Monotonic, pause-aware `Deadline` with injectable clock; soft/hard distinction; deadline checks before/after key boundaries; late-result discard before session mutation.
- Per-session `SessionReadCache` with success-only caching, in-flight sharing, and defensive top-level snapshots; keep caches per session and preserve them across `/api/reply`.
- Provider-independent `LlmClient`/`OpenAiCompatibleLlmClient`; keep OpenAI-compatible transport isolated and timeout-aware overload.
- Central sanitized messages for the primary agent/tool/LLM/HTTP paths and `{"error":"..."}` tool result shape.
- Bounded daemon tool executor with controlled rejection instead of unbounded queue/executors for tools.
- Loopback-only web server, JSON textContent rendering, CSP/security headers, no commerce/credential tools.
- Deterministic offline tests with injected clocks/fakes/latches.

### Unnecessary complexity and mixed responsibilities

- `ShoppingAgent` is a ~1,380-line orchestrator combining search loop, deadline worker management, tool preparation/execution, result projections, cache/detail attempt accounting, checkout/payment guards, and UI view snapshotting. It is readable method-by-method but has many reasons to change; `view()` and checkout/payment methods make the class a de facto application service.
- Detail attempt/failure/pending/requested state (`AgentSession.java:34-43`) plus manual increment/rollback in `prepareDetails()` (`ShoppingAgent.java:762-809`) and failure recording in `awaitAndApply()`/`recordDetailFailure()` is the most intricate state bookkeeping; `detailRequested` is dead.
- `ErrorSanitizer` mixes true allowlist mapping with regex-based display sanitization (`safeDisplayMessage`), and callers use both differently; boundary ownership is ambiguous.
- `WebServer` directly reads/writes `AgentSession` fields (`busy`, messages, progress) instead of going through an agent/session lifecycle API.
- `SessionReadCache` returns a separate `result` future from the executor's submission future, which is convenient for sharing but obscures cancellation ownership and creates the detached-cancellation problem.

### Missing abstractions

- **Session operation/lifecycle coordinator**: short lock/atomic state transition plus immutable snapshot; explicitly owns busy/awaiting/operation generation and prevents concurrent mutation without holding monitor across I/O.
- **Cooperative cancellation/deadline token** shared by agent loop, tool tasks, and HTTP retry loops (with documented best-effort semantics), plus executor-level timing/termination.
- **Structured internal diagnostics** (sanitized error code/category + optional redacted operator diagnostics) separate from user-visible messages.
- **Detail budget/tracking component** encapsulated in session/domain rather than scattered maps and manual rollback.
- **Bounded request/provider concurrency policy** at WebServer/LLM boundary.

### Abstractions that would add unnecessary complexity

Do not introduce Spring/Hibernate/JPA/DB, a full event-sourcing/state-machine framework, reactive streams, a generic plugin/dependency-injection framework, per-session thread pools, or a separate agent framework. The current single orchestrator + small focused classes (`Deadline`, `AgentToolExecutor`, `SessionReadCache`, catalog/arguments, `ErrorSanitizer`) is the right size; targeted encapsulation and cancellation/ownership boundaries are sufficient.

---

## 8. Missing Test Coverage

The suite is strong for offline deterministic behavior and covers the main M3.4 policy (19 tests in `AgentLoopReliabilityTest`, 23 in `AgentExecutionSafetyTest`, plus existing agent/web/deadline/payment suites). Important gaps:

1. **Concurrent state polling during active loop:** no test polls `/api/state` (or calls `agent.view`) while a slow LLM/tool is in progress; would expose the monitor-blocking behavior (**M3-AUDIT-001**).
2. **Actual cancellation propagation:** tests verify caller returns at deadline and late result does not mutate state, but explicitly release the blocked fake tool and never assert that the underlying task is interrupted/retries stop or that executor work is not left running after hard deadline (**M3-AUDIT-002**).
3. **History protocol invariant under failure/interruption:** interruption test does not assert every assistant `tool_calls` ID has a matching `role=tool` result; no test injects unexpected runtime failure during preparation or control execution (**M3-AUDIT-003**).
4. **WebServer async lifecycle:** no HTTP test for duplicate concurrent `/api/reply`, invalid/expired reply through HTTP, 200 response followed by async failure, submission rejection/busy rollback on shutdown, `busy` remaining true during an active `startNewRequest` loop (currently false because reset clears it), or `WebServer.stop()` during an active request (**M3-AUDIT-004, M3-AUDIT-013**).
5. **Pending-question expiry/cleanup:** expired reply test manually swaps `Deadline` while paused; no test proves an actual wall-clock/pause late-reply policy, no test of >50 sessions eviction/retention or bounded map behavior (**M3-AUDIT-005, M3-AUDIT-006**).
6. **Cross-session contention:** no test with two sessions competing for the shared tool executor and asserting fairness/isolation or capacity failure behavior under realistic batches (**M3-AUDIT-009**).
7. **Sanitizer adversarial matrix:** existing tests cover markers, paths, tokens in selected paths; missing tests for `safeDisplayMessage` with arbitrary paths/stack traces/raw JSON/unlabelled secrets, provider HTTP error body in `LlmException`/connectivity CLI, and validation field-name echo (**M3-AUDIT-007**).
8. **LLM protocol edge cases:** no tests for oversized tool-call arrays/response bodies, cross-round duplicate tool-call IDs or synthetic-ID collision, missing/invalid `type`, or global history ID uniqueness (**M3-AUDIT-010**).
9. **Cache cancellation/race:** no test cancels an in-flight result future and then retries the same key while loader still running; no deterministic race test for cancel-vs-complete cache insertion, duplicate detail calls where first excludes product, Unicode variant search normalization, or nested immutable snapshot (**M3-AUDIT-011**).
10. **Config/deadline validation:** no tests for invalid/negative soft/hard/LLM/HTTP timeout/retry env values or `soft > hard` (**M3-AUDIT-012**).
11. **Shutdown/resource lifecycle:** no HTTP-level shutdown test, thread termination assertions, or payment confirmation cleanup test (**M3-AUDIT-013, M3-AUDIT-014**).
12. **State mutation atomicity:** no test for `selectProduct` failing in `beginCheckout` leaving `SELECTED`, or concurrent `view` with WebServer catch writes (**M3-AUDIT-008**).

---

## 9. Recommended Remediation Roadmap

No remediation is implemented in this audit milestone.

### P0 — Must fix before next development phase

1. **Narrow session locking and remove unsynchronized direct writes (M3-AUDIT-001, M3-AUDIT-008).**
   - *Why:* Unblocks `/api/state` polling/progress visibility, prevents cached-thread-pool accumulation and race/partial-selection states; foundational for any new session state/tools.
   - *Components:* `ShoppingAgent`, `AgentSession`, `WebServer`, `AgentState`.
   - *Actions:* Move loop execution outside `synchronized(session)`; short critical sections/atomic operation claim; synchronized snapshot for `view()`; encapsulate all session mutations; make `selectProduct` failure-atomic; add polling/concurrency tests.

2. **Propagate tool cancellation/deadline into executor and HTTP layers; stop retries/work after deadline (M3-AUDIT-002).**
   - *Why:* Makes the hard deadline a real resource/request boundary, frees shared workers, stops post-deadline Basalam reads, and closes the biggest gap between intended and actual behavior.
   - *Components:* `AgentToolExecutor`, `SessionReadCache`, `ShoppingAgent`, `HttpBasalamApi`, `LlmClient`/`OpenAiCompatibleLlmClient`.
   - *Actions:* Cooperative cancellation token/future interrupt propagation, deadline-aware HTTP timeout/retry/backoff, explicit timeout contract for `LlmClient` implementations; tests verifying interruption/no post-deadline retries.

3. **Guarantee complete tool-call/tool-result history and cleanup in all failure/interruption paths (M3-AUDIT-003).**
   - *Why:* Preserves protocol invariants and prevents task/state leaks if future retry/resume/export or additional tools rely on history; core reliability requirement.
   - *Components:* `ShoppingAgent.executeToolCalls`, `runSearchLoop`, `awaitAndApply`, detail pending cleanup.
   - *Actions:* `try/finally` transaction over batch results/cleanup; append sanitized tool result for every call or avoid adding assistant message until consistent; cancel/clear all futures on any exit; tests for interruption/unexpected preparation/control exceptions.

4. **Fix WebServer async accept/busy lifecycle and transaction rollback on submission failure (M3-AUDIT-004).**
   - *Why:* Eliminates permanently stuck sessions and false-success HTTP responses at shutdown/races; keeps `/api/request` and `/api/reply` contracts consistent.
   - *Components:* `WebServer`, `ShoppingAgent.handleUserReply`.
   - *Actions:* Restore the busy invariant (reset currently clears `busy` during an active request), wrap submissions/rejections, reset busy/remove session on failure, catch async errors and update sanitized session error/state, define response contract; HTTP/shutdown tests.

### P1 — Should fix soon

5. **Harden sanitization to true allowlist and remove raw provider detail from externally visible exceptions/CLI (M3-AUDIT-007).**
   - *Why:* Prevents secondary-boundary disclosure of provider bodies, paths, stack traces, or secrets and makes the sanitization guarantee auditable.
   - *Components:* `ErrorSanitizer`, `OpenAiCompatibleLlmClient`, `FreeModelConnectivityCheck`, `WebServer`, `ShoppingAgent`, checkout/validation boundaries.
   - *Actions:* Fixed category-to-message mapping everywhere; sanitized error codes in exceptions; separate redacted diagnostics; adversarial tests.

6. **Define and enforce pending-question/session expiry and cleanup (M3-AUDIT-005, M3-AUDIT-006).**
   - *Why:* Clarifies stale-reply semantics, bounds memory/session retention, and prevents indefinitely resumable old sessions confusing contract/tests.
   - *Components:* `Deadline`, `ShoppingAgent`, `WebServer.sessions`, `AgentSession`.
   - *Actions:* Explicit pending-question TTL or documented no-expiry policy plus hard session cap/TTL cleanup; tests with pause/late replies and map eviction.

7. **Bound and isolate request/LLM/tool concurrency (M3-AUDIT-006, M3-AUDIT-009).**
   - *Why:* Prevents local resource exhaustion and cross-session noisy-neighbor failures as new features add tool calls/requests.
   - *Components:* `WebServer` executor, `ShoppingAgent.callLlmWithDeadline`, `AgentToolExecutor`, `ManualCheckoutGateway`.
   - *Actions:* Bounded request admission/LLM execution, shared HTTP clients, per-session tool quota/fair scheduling or lazy batch scheduling, remove per-call checkout pools; load/contention tests.

8. **Add protocol size limits and global tool-call ID uniqueness (M3-AUDIT-010).**
   - *Why:* Prevents context/memory exhaustion and ambiguous history under hostile/misbehaving providers before adding more LLM capabilities.
   - *Components:* `OpenAiCompatibleLlmClient`, `LlmResponse`, `ShoppingAgent`.
   - *Actions:* Bounded response body/tool-call count/argument size; structural validation; deterministic rejection before history mutation; session-wide ID uniqueness/collision policy; parser tests.

9. **Harden deadline/timeout config validation (M3-AUDIT-012).**
   - *Why:* Avoids silent immediate expiration or runtime `Duration` errors from misconfigured env; cheap and prevents operational surprises.
   - *Components:* `AppConfig`, `Deadline`.
   - *Actions:* Validate positive deadlines/timeouts/retries and `soft <= hard`; config tests.

10. **Harden cache/cancellation edge cases (M3-AUDIT-011).**
    - *Why:* Prevents cancelled future reuse/stale cache insertion after cancellation; reduces complexity around detail budgets.
    - *Components:* `SessionReadCache`, `ShoppingAgent.prepareDetails/applyDetailResult`, model records.
    - *Actions:* Generation/token removal on cancellation, atomic cache insert, fresh retry after cancellation; encapsulate detail accounting/remove dead field; define duplicate excluded behavior; deep immutability or documented contract; tests.

### P2 — Can be deferred

11. **Centralize application shutdown ownership/termination and payment confirmation cleanup (M3-AUDIT-013, M3-AUDIT-014).**
    - *Why:* Reduces thread/resource leak risk and long-lived process memory growth; important for production hardening but less immediate than P0/P1 while running local/loopback.
    - *Components:* `Main`, `WebServer`, `ShoppingAgent`, `AgentToolExecutor`, `ManualCheckoutGateway`, `PaymentService`.
    - *Actions:* Single owned client/executor lifecycle, await termination with timeout, prune pending confirmations, session binding check in `PaymentService.confirm`, shutdown/cleanup tests.

12. **Improve observability/diagnostics and session snapshot API (supports M3-AUDIT-001/007/008).**
    - *Why:* Makes failures diagnosable without leaking raw provider/error data, and simplifies WebServer/UI reads.
    - *Components:* New small diagnostics/snapshot components or methods in `ShoppingAgent`/`AgentSession`.
    - *Actions:* Structured sanitized error categories, redacted operator logs/metrics if needed, immutable `SessionView`; avoid framework introduction.

### P3 — Optional architectural improvements

13. **Extract smaller session/tool components if `ShoppingAgent` continues growing (M3-AUDIT maintenance).**
    - *Why:* Improves maintainability/extensibility for M3.5+ enrichment/more tools; not required now if P0/P1 boundaries are clean.
    - *Components:* `ShoppingAgent` decomposition (loop coordinator, detail budget tracker, projection/view mapper), possibly `SessionOperations`.
    - *Actions:* Move detail tracking into a focused class, keep `ShoppingAgent` as orchestrator; do not introduce Spring/DI/framework abstractions.

14. **Unicode-aware search cache normalization and richer cache metrics (M3-AUDIT-011 optional).**
    - *Why:* Reduces duplicate Persian queries/API calls; only after confirming desired query semantics and preserving provider behavior.
    - *Components:* `SessionReadCache.SearchKey` / `prepareSearch`.
    - *Actions:* Define normalization contract and tests; optional package-private cache stats for tests/diagnostics (no secrets).

---

## 10. Final Verdict

**Audit result:** Completed successfully; audit report and log entry only; no code/config/test/git-history modifications beyond those two documentation files.

**Current baseline:** Branch `main`, HEAD `4729af83474258db88c7be9c350af73772dccdbb` (`feat: harden agent loop deadlines and response handling`), M3.4 commit present, working tree clean at baseline before report/log additions. Offline validation: `mvn clean test` → **182 tests, 0 failures, 0 errors, 2 skipped**, BUILD SUCCESS; `git diff --check` has no whitespace errors (only LF/CRLF line-ending warning on `reports/log.md`). After this audit, `git status --short` shows only ` M reports/log.md` and `?? reports/M3_ARCHITECTURE_AUDIT.md`; no commit was created.

**Findings:** 0 Critical, 3 High, 7 Medium, 4 Low. Highest-priority risks: coarse session monitor across I/O (M3-AUDIT-001), detached tool cancellation/deadline continuing background HTTP work (M3-AUDIT-002), and incomplete history/cleanup on partial batch failure/interruption (M3-AUDIT-003).

**Readiness for next development phase:** **Conditionally ready after P0 remediation.** The M3.4 happy path and policy behavior are well-tested and the security boundaries for tools/credentials/HTML are sound. The P0 concurrency/cancellation/history/async-lifecycle issues should be fixed before adding richer product features; P1 items should follow soon to keep sanitization, resource bounds, and protocol limits trustworthy. Do not start remediation within this audit milestone.

**Report location:** `reports/M3_ARCHITECTURE_AUDIT.md`.
