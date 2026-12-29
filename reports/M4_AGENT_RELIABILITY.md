# Milestone 4 — Agent Reliability Report

| | |
|---|---|
| **Date** | 2026-12-29 |
| **Milestone** | M4 — Agent Reliability (remediation of `M3-AUDIT-001` through `M3-AUDIT-004`) |
| **Status** | **Complete for the M4 scope.** All four P0 audit findings are fixed with deterministic offline regression tests. |
| **Repository** | `C:\Users\Amirhossein\IdeaProjects\basalam-shopping-agent` |
| **Baseline** | `main`, HEAD `4729af83474258db88c7be9c350af73772dccdbb`; M3 audit in `reports/M3_ARCHITECTURE_AUDIT.md` |
| **Constraints preserved** | Java 17, Maven, JDK `HttpClient`, Jackson; no new dependencies/frameworks/DB; no search-strategy, prompt, endpoint, checkout/payment architecture or UI rewrites; no live Basalam/LLM calls; no real checkout/payment; no commit. |

---

## 1. Executive Summary

Milestone 4 closes the four P0 reliability defects identified by the M3 architecture audit:

| Audit finding | Severity | Status | Primary fix |
|---|---|---|---|
| **M3-AUDIT-001** — session monitor held across the entire LLM/tool loop, blocking `/api/state` polling | High | **Fixed** | Per-session `OperationClaim` ownership; all LLM, tool and checkout I/O moved outside `synchronized (session)`; consistent lock-protected snapshots; volatile session fields. |
| **M3-AUDIT-002** — deadline/cancellation did not stop running tool work, queued tasks, cache loads or HTTP retry loops | High | **Fixed** | Cooperative `CancellationToken` propagated through `ShoppingAgent`, `AgentToolExecutor`, `SessionReadCache`, `BasalamApi`/`HttpBasalamApi` and `LlmClient`/`OpenAiCompatibleLlmClient`; worker interruption, timeout clamping, cancellable backoff, cache/in-flight cleanup. |
| **M3-AUDIT-003** — partial batch failure/interruption left orphan assistant `tool_calls` without matching `tool` results and leaked scheduled work | High | **Fixed** | Transactional `executeToolCalls()` with per-call preparation isolation, control-exception handling, full future cleanup and exactly one ordered `LlmMessage.tool(id, content)` per assistant call in every path. |
| **M3-AUDIT-004** — `busy` lifecycle inconsistent: reset cleared `busy` mid-request, unrelated operations could clear it, and submission rejection could stick it | Medium | **Fixed** | `tryClaimOperation`/`releaseOperation` ownership; `resetForNewRequest()` no longer clears `busy`/claim; release in `finally` on success/failure/rejection; rejected `/api/request` rolls back claim and session registration; sanitized async failure recorders. |

**Regression coverage added:** 30 new JUnit 5 tests across 5 new test classes, plus one strengthened assertion in the existing `AgentLoopReliabilityTest`. All tests are deterministic and offline (fakes, latches, a local JDK `HttpServer`), with no live API calls and no real payment.

**Full suite result:** `mvn clean test` → **212 tests, 0 failures, 0 errors, 2 skipped** (the two pre-existing gated live tests: `BasalamLiveAuthTest`, `FreeModelLiveConnectivityTest`) — **BUILD SUCCESS**.

---

## 2. How Each Audit Problem Was Fixed

### 2.1 M3-AUDIT-001 — State polling blocked during slow LLM/tool/checkout work

**Root cause:** `startNewRequest()` and `handleUserReply()` wrapped `runSearchLoop()` in `synchronized (session)`, while `view()` and `/api/state` used the same monitor. Every slow LLM call, tool HTTP request or checkout operation therefore blocked status polling and all other session access.

**Fix:**

- Added `ShoppingAgent.OperationClaim` and atomic `tryClaimOperation(session)` / `releaseOperation(claim)` ownership. A claim is created under the short session monitor and released only by the matching claim (`activeOperation == claim`), so a stale or unrelated release cannot clear a newer operation.
- Removed the outer `synchronized (session)` around `runSearchLoop()` and all blocking I/O. Session state is read/updated in short synchronized blocks; LLM calls, tool execution, shipping/invoice/wallet calls and cache loads run outside the monitor.
- `AgentSession` mutable lifecycle fields (`state`, `busy`, `activeOperation`, question metadata, deadline, etc.) are `volatile`; `resetForNewRequest()` and `transitionTo()`/progress updates are synchronized; `resetForNewRequest()` increments `runGeneration` and no longer clears `busy` or the active claim.
- `view()` builds a consistent snapshot from copied values/collections under the session monitor, so `/api/state` returns promptly and never exposes a half-updated view.
- Checkout/payment read-modify-write transitions (`refreshCheckout`, `confirmPayment`, failure handling) use short synchronized state transitions around I/O instead of holding the lock during gateway calls.
- `WebServer` no longer wraps I/O in the session monitor; async catch blocks write failures through synchronized `recordRequestAsyncFailure`, `recordCheckoutAsyncFailure`, `recordPaymentAsyncFailure`.

**Verified by:** `AgentReliabilityTest.statePollingIsNotBlockedBySlowLlmCall`, `statePollingIsNotBlockedBySlowToolExecution`, `statePollingIsNotBlockedBySlowCheckoutIo`, `independentSessionsRunConcurrently`, `viewReturnsConsistentSnapshotsUnderConcurrentProgressUpdates`, `conflictingOperationsAreRejectedWithoutResettingActiveSession`.

### 2.2 M3-AUDIT-002 — Cancellation/deadline did not reach running work

**Root cause:** cancelling result futures did not interrupt tool workers; `SessionReadCache` retained cancelled in-flight entries and allowed late completion; HTTP retries/backoff ignored the deadline; the LLM timeout contract was not enforced by every client path.

**Fix:**

- Added `com.basalam.util.CancellationToken`: cooperative cancellation with an explicit cancel flag plus a remaining-budget supplier. In `ShoppingAgent.runSearchLoop()` the token uses the **hard deadline** remaining time, so soft expiry stops new work while hard expiry cancels running work. The token is cancelled in `finally`.
- `AgentToolExecutor` submissions now support cancellation: cancelling a queued future prevents the supplier from ever running; cancelling a running future interrupts its worker thread; the executor remains usable and does not leak interrupt status. Queue/executor rejection is mapped to controlled `RejectedException` (`CAPACITY_ERROR`/`SHUTDOWN_ERROR`).
- `SessionReadCache` cancellation removes the in-flight entry atomically, propagates cancellation/interruption to the executor future, and refuses to complete or cache a result after cancellation, interruption or token expiry. Loader failures are not cached and can be retried.
- `BasalamApi` gained default cancellation-aware overloads delegating to existing methods for backward compatibility. `HttpBasalamApi` overrides them: it checks cancellation/interruption before each attempt, clamps the per-attempt `HttpRequest` timeout to the remaining budget, checks again after send and before retries, polls cancellation/interruption during retry backoff, sends no retries after cancellation/deadline, and maps cancellation to a `TIMEOUT` `BasalamException`.
- `LlmClient.chat(request, timeoutMs)` now has a required, documented hard-timeout/interruption contract. `OpenAiCompatibleLlmClient` rejects `timeoutMs <= 0` with `LlmException(0, "timeout", ...)`, rejects pre-interrupted threads with `LlmException(0, "interrupted", ...)`, clamps the transport timeout to the caller budget, and maps `InterruptedException` to `"interrupted"` while restoring the interrupt flag.
- `ShoppingAgent.callLlmWithDeadline` passes the remaining budget to the client, runs the call on a daemon worker, and interrupts/cancels it on deadline or interruption. `executeToolCalls` skips preparation once the deadline is expired; `prepareDetails`/`awaitAndApply` guard cancellation and hard deadlines and roll back detail reservations; cancelled futures cannot mutate session state.

**Verified by:** `CancellationPropagationTest` (7 tests: executor queued/running cancellation, pre-cancelled and cancelled cache loads, hard deadline interrupts LLM worker with no extra round, HTTP backoff deadline/explicit-cancel/interrupt cases), `LlmTimeoutContractTest` (3 tests: non-positive/pre-interrupted, transport timeout clamping, interruption mapping/status), `AgentReliabilityTest` slow-I/O tests, and the strengthened interruption assertion in `AgentLoopReliabilityTest`.

### 2.3 M3-AUDIT-003 — Orphan assistant `tool_calls` / leaked work on partial failure

**Root cause:** `executeToolCalls()` appended the assistant `tool_calls` message before execution, but preparation exceptions, control exceptions or interruption could skip the final tool-result append loop and future cleanup.

**Fix:**

- Rewrote `executeToolCalls()` as a transactional batch: each call's preparation (argument validation, cache lookup, tool scheduling) is isolated so an unexpected exception becomes a controlled `{"error":"..."}` result for that call; control tools execute through guarded paths; accepted reads are scheduled in order; all submitted futures are awaited with deadline/cancellation checks.
- An outer `try/finally` guarantees cleanup of all futures and `detailPending` reservations and appends exactly one `LlmMessage.tool(callId, content)` for every assistant `tool_call`, in original order, for success, tool error, partial failure, preparation exception, executor rejection, deadline expiry, interruption and cancellation during a concurrent batch. Interruption is rethrown after history is repaired.
- Future cancellation and late completions are prevented from mutating state; `PreparedTool`/`prepareTool` were made package-private to allow deterministic test subclassing.

**Verified by:** `ToolHistoryIntegrityTest` (6 tests covering success, tool errors/partial failures, preparation exception, executor rejection, deadline expiry, interruption during a concurrent batch; each test parses stored history and verifies actual assistant `tool_call` IDs are paired one-to-one with `role=tool` `tool_call_id`s).

### 2.4 M3-AUDIT-004 — Busy/claim lifecycle and async error handling

**Root cause:** `startNewRequest()` set `busy = true` then called `resetForNewRequest()`, which reset `busy = false`; async failure handlers wrote raw fields without synchronization; and `executor.submit()` rejection after setting `busy` left the session stuck and `/api/request` registered.

**Fix:**

- `WebServer` claims the session operation with `agent.tryClaimOperation(session)` **before** submitting async work, so `/api/state` reports `busy=true` immediately and while the LLM/tool/checkout is blocked. The claim is released in `finally` on success, runtime failure or rejection.
- Conflicting operations (`/api/select`, `/api/reply`, `/api/refresh-checkout`, `/api/confirm`, `/api/verify`) fail the claim with the appropriate `409` response and never reset or mutate the active session.
- `resetForNewRequest()` and unrelated operations do not clear `busy` or another operation's claim; stale releases are ignored by identity check.
- On `RejectedExecutionException`, `/api/request` releases the claim, removes the newly registered session and returns `503`; `/api/reply`, `/api/refresh-checkout` and `/api/confirm` release the claim and return `503` without partial state mutation.
- Async catch blocks record sanitized messages via the synchronized recorders (`unexpectedRequestFailure()`, `unexpectedReplyFailure()`, `unexpectedCheckoutFailure()`, `unexpectedPaymentFailure()`), and release the claim; no raw exception text, path, token or secret is exposed.

**Verified by:** `WebServerLifecycleTest` (4 HTTP tests: busy before async work + all conflicting operations 409 + reuse after release; sanitized `/api/request` async failure; sanitized checkout/payment async failures with claim release and retry; injected `RejectedExecutionException` rollback on `/api/request` and `/api/confirm`), plus `AgentReliabilityTest` claim/reset/stale-release and busy-release tests.

### 2.5 Additional failure-atomicity fixes (supporting M3-AUDIT-008 paths)

- `selectProduct()` now performs `gateway.beginCheckout()` **before** committing `selectedProduct`/state under the session lock; an exception leaves the session in `PRESENT` with no partial selection, and retry works.
- `handleCheckoutFailure()` clears stale `currentInvoice` and `walletBalance` along with confirmation state so a failed checkout refresh/confirm leaves no inconsistent invoice/balance.
- `prepareDetails()` rolls back its `detailPending` reservation on exception, reused entry or unscheduled executor rejection.
- `prepareShipping()` validates candidates under the session lock.

---

## 3. Key Architectural Changes

| Area | Files | Change |
|---|---|---|
| Cancellation primitive | `src/main/java/com/basalam/util/CancellationToken.java` (new) | Cooperative token with explicit cancel flag + remaining-budget supplier. |
| Session ownership/snapshot | `AgentSession.java`, `ShoppingAgent.java` | `OperationClaim` identity ownership, volatile mutable fields, synchronized transitions/reset, snapshot `view()`, I/O outside session monitor. |
| Agent orchestration | `ShoppingAgent.java` | Deadline-aware LLM/tool execution, transactional `executeToolCalls`, failure-atomic selection/checkout/detail preparation, synchronized async failure recorders. |
| Bounded tool execution | `AgentToolExecutor.java` | Cancellation-aware task handles (queued skip, running interrupt), controlled rejection kinds, idempotent close. |
| Session cache | `SessionReadCache.java` | Cancellation-aware in-flight cleanup, no late/failed caching, retryable failures. |
| Basalam HTTP | `BasalamApi.java`, `HttpBasalamApi.java` | Backward-compatible cancellation-aware overloads; budget-clamped attempt timeout; cancellable backoff; pre/post-send cancellation checks; TIMEOUT mapping. |
| LLM contract | `LlmClient.java`, `OpenAiCompatibleLlmClient.java` | Required `chat(request, timeoutMs)` contract; fail-fast non-positive/interrupted; clamped transport timeout; `"interrupted"` error code with restored interrupt status. |
| Web lifecycle | `WebServer.java` | Claim before async submit, rollback on rejection, lock-free I/O, synchronized sanitized failure recording. |
| Tests | 5 new test classes + `AgentLoopReliabilityTest.java` | 30 new deterministic regression tests + strengthened interruption assertion. |

No new runtime dependencies, no `pom.xml` changes, no new endpoints or config variables, and no changes to search filtering/ranking strategy, prompts, checkout/payment architecture or UI behavior.

---

## 4. Regression Test Coverage

| Test class | Tests | Focus |
|---|---:|---|
| `src/test/java/com/basalam/agent/AgentReliabilityTest.java` | 10 | Responsive state polling during slow LLM/tool/checkout; conflicting operations rejected without reset; claim/reset/stale-release semantics; busy release on success/failure; independent concurrent sessions (`CyclicBarrier`); consistent view snapshots; failure-atomic selection + retry; failure-atomic checkout init clearing invoice/balance + retry. |
| `src/test/java/com/basalam/agent/CancellationPropagationTest.java` | 7 | Executor queued skip/running interrupt/reuse; pre-cancelled cache load and failure retry; cancelled cache load interrupts loader and blocks late caching; hard deadline interrupts LLM worker and prevents another round; HTTP backoff stops at deadline with no post-deadline retries; explicit cancellation/pre-cancelled token sends zero requests; interrupt preserves status and stops retries. |
| `src/test/java/com/basalam/agent/ToolHistoryIntegrityTest.java` | 6 | Actual assistant `tool_call`/`tool_result` ID pairing for success, tool errors/partial failures, preparation exception, executor rejection, deadline expiry, interruption during concurrent batch. |
| `src/test/java/com/basalam/llm/LlmTimeoutContractTest.java` | 3 | Non-positive timeout and pre-interrupted thread fail fast without network; caller budget clamps slow HTTP request; interruption maps to `"interrupted"` and preserves interrupt status. |
| `src/test/java/com/basalam/WebServerLifecycleTest.java` | 4 | HTTP busy claim visible during blocked LLM + conflicting ops return 409; sanitized async request failure; sanitized checkout/payment async failures and claim release; rejected async submission rolls back claim/session (503) and retries cleanly. |
| **New tests total** | **30** | All deterministic/offline; no live Basalam/LLM network, no real checkout/payment. |

Existing `src/test/java/com/basalam/agent/AgentLoopReliabilityTest.java` was updated in `toolWaitIsBoundedByDeadlineAndSharedExecutorRemainsUsable` to assert that the underlying blocked tool task is actually interrupted at the hard deadline (previously it only asserted caller return and late-result isolation).

---

## 5. Verification

- **Targeted M4 run:** `mvn clean test -Dtest=AgentReliabilityTest,CancellationPropagationTest,LlmTimeoutContractTest,WebServerLifecycleTest,ToolHistoryIntegrityTest` — all 30 new tests pass.
- **Full suite:** `mvn clean test` — **212 tests, 0 failures, 0 errors, 2 skipped**, **BUILD SUCCESS**.
  - Skipped (pre-existing, gated live tests, unchanged): `BasalamLiveAuthTest`, `FreeModelLiveConnectivityTest`.
- **No live network calls or real payments** were made during implementation or testing; HTTP tests use local `HttpServer`/fakes only.
- Clean builds were used (`mvn clean ...`) to avoid stale incremental compilation artifacts.

---

## 6. Remaining Limitations (Honest Scope)

1. **JDK `HttpClient` cancellation is best-effort, not hard abort.** `HttpClient.send()` is not guaranteed to abort immediately when a worker is interrupted. M4 bounds the impact by clamping the per-attempt request timeout to the remaining hard deadline and checking cancellation/interruption before attempts, after send, before retries and during backoff. A late response is discarded and cannot mutate state or cache, but a daemon worker thread may remain occupied briefly until the clamped transport timeout fires. No `Thread.stop`/hard kill is used.
2. **LLM worker threads are daemon threads interrupted on deadline; interruption is cooperative.** The OpenAI-compatible client restores interrupt status and maps it to `"interrupted"`, and transport timeout is clamped to the caller budget, but immediate socket termination still depends on JDK `HttpClient` behavior.
3. **Cancellation checks occur at defined boundaries** (before/after LLM calls, before tool preparation, during waits, between HTTP attempts/backoff). Arbitrary user/provider code that ignores interruption can still run until its own timeout; the agent stops waiting and does not apply late results.
4. **No live-provider verification.** Real FreeModel/GLM tool-call behavior, finish reasons and Basalam response shapes remain live-gated/unverified as in M3; this milestone intentionally made no live calls.
5. **M3 audit items outside M4 scope remain open:** M3-AUDIT-005 (pending-question wall-clock expiry/retention), M3-AUDIT-006 (unbounded WebServer/LLM/checkout thread resources and session retention policy), M3-AUDIT-007 (broader allowlist sanitization/provider detail in CLI diagnostics), M3-AUDIT-008 (remaining public mutable session fields), M3-AUDIT-009 (global executor fairness/isolation across sessions). M4 fixed the P0 defects and the specific selection/checkout/detail atomicity paths noted above; it did not redesign those broader Medium/Low areas.
6. **No new concurrency/queue fairness policy** was added; the existing bounded global executor is retained, with cancellation now freeing work and controlled rejection errors.

---

## 7. Report Path and Final Git State

- **This report:** `reports/M4_AGENT_RELIABILITY.md`
- **Progress log:** `reports/log.md` (M4 entry appended; pre-existing entries preserved)
- **Pre-existing work preserved:** modified `reports/log.md`; untracked `reports/M3_ARCHITECTURE_AUDIT.md` (not reset/cleaned/stashed/reverted).
- **No commit was created.**
- **Final working tree (expected):**
  - Modified: `reports/log.md` (pre-existing + M4 entry), `src/main/java/com/basalam/agent/AgentSession.java`, `AgentToolExecutor.java`, `SessionReadCache.java`, `ShoppingAgent.java`, `src/main/java/com/basalam/basalam/BasalamApi.java`, `HttpBasalamApi.java`, `src/main/java/com/basalam/llm/LlmClient.java`, `OpenAiCompatibleLlmClient.java`, `src/main/java/com/basalam/web/WebServer.java`, `src/test/java/com/basalam/agent/AgentLoopReliabilityTest.java`.
  - New/untracked: `src/main/java/com/basalam/util/CancellationToken.java`, `src/test/java/com/basalam/agent/AgentReliabilityTest.java`, `CancellationPropagationTest.java`, `ToolHistoryIntegrityTest.java`, `src/test/java/com/basalam/llm/LlmTimeoutContractTest.java`, `src/test/java/com/basalam/WebServerLifecycleTest.java`, `reports/M4_AGENT_RELIABILITY.md`, and pre-existing `reports/M3_ARCHITECTURE_AUDIT.md`.
