# Milestone 4 — Agent Reliability Report

| | |
|---|---|
| **Date** | 2026-12-29 |
| **Milestone** | M4 — Agent Reliability (remediation of `M3-AUDIT-001` through `M3-AUDIT-004`) |
| **Status** | **Complete for the M4 scope; M4.1 review hardening patch applied.** All four P0 audit findings are fixed; the seven independent-review findings F1–F7 are addressed in the uncommitted M4.1 patch. |
| **Repository** | `C:\Users\Amirhossein\IdeaProjects\basalam-shopping-agent` |
| **Baseline** | `main`, commit `4729af83474258db88c7be9c350af73772dccdbb`; M4 commit `4a954e8` (`feat: complete milestone 4 agent reliability`) is current HEAD; M3 audit in `reports/M3_ARCHITECTURE_AUDIT.md` (committed in `4a954e8`) |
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

**Regression coverage added:** 30 new JUnit 5 tests across 5 new test classes, plus one strengthened assertion in the existing `AgentLoopReliabilityTest`. M4.1 adds 13 further focused offline tests (7 in `AgentClaimHardeningTest`, 1 in `WebServerReplyResponseTest`, 2 in `HttpBasalamApiInterruptTest`, 2 in `CancellationTokenTest`, 1 in `LlmTimeoutContractTest`), for **225 tests total**. All tests are offline (fakes, latches, local JDK `HttpServer`); tests use bounded waits/latches and are not a proof of race freedom under arbitrary scheduling — see §8.

**Full suite result (after M4.1):** `mvn clean test` → **225 tests, 0 failures, 0 errors, 2 skipped** (the two pre-existing gated live tests: `BasalamLiveAuthTest`, `FreeModelLiveConnectivityTest`) — **BUILD SUCCESS**.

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
- `WebServer` no longer wraps blocking LLM/tool/checkout work in the session monitor; async catch blocks write failures through synchronized claim-aware recorders (`recordRequestAsyncFailure`, `recordCheckoutAsyncFailure`, `recordPaymentAsyncFailure`). M4.1 moved the `/api/reply` conflict response write outside the monitor as well.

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

### 2.6 Milestone 4.1 independent-review remediation (F1–F7)

An independent M4 review returned **APPROVED WITH MINOR ISSUES** with findings F1–F7; this uncommitted patch resolves them without changing search behavior, selection strategy, prompts, endpoints, config, dependencies or UI functionality:

| Finding | Status | Change |
|---|---|---|
| **F1** — public claim-taking checkout/payment paths trusted caller claims and could apply stale/late I/O results | **Fixed** | `ShoppingAgent` validates active claim ownership (`claim.session == session && session.activeOperation == claim`) under the session lock at entry to `selectProductInternal`, `refreshCheckoutInternal`, `confirmPaymentInternal` and `verifyPaymentInternal`; stale/foreign/released claims are rejected with `IllegalStateException` before any gateway/payment I/O and never release another session's/claim's ownership. `runGeneration` is captured under the lock and rechecked together with active claim/state/product/invoice before mutating state after gateway or payment I/O; late results and failure handling are discarded silently when stale. `PaymentService.confirm`'s pre-pay callback also rechecks claim/generation/state under the lock. Added claim-aware async failure recorders (`recordRequestAsyncFailure`, `recordCheckoutAsyncFailure`, `recordPaymentAsyncFailure` overloads taking `OperationClaim`); `WebServer` catch blocks use them so a stale/released claim cannot mutate state; existing public recorder methods remain. |
| **F2** — `WebServer.handleReply()` wrote 409 responses while holding the session monitor | **Fixed** | `handleReply()` now computes conflict status/message and claims under `synchronized (session)`, releases the monitor, then calls `sendJson`; exact status/message semantics preserved. Deterministic regression test uses a blocking fake `HttpExchange` and proves `/api/state` acquires the session monitor and returns 200 while the 409 response write is blocked. |
| **F3** — interrupted `IOException` from `HttpBasalamApi.send()` was classified as `NETWORK` and retried | **Fixed** | `HttpBasalamApi.send()` maps an `IOException` observed while the thread is interrupted to `cancelledRequest()` (`TIMEOUT`) without retry and preserves the interrupt flag; the final fallback check also treats an interrupted thread as `TIMEOUT`. Added a minimal protected `dispatch(HttpRequest, BodyHandler)` seam (production delegates to JDK `HttpClient.send`) so tests deterministically inject interrupted `IOException` on first/final and retry attempts and assert single/expected attempt counts and interrupt preservation. |
| **F4** — `CancellationToken.none()` shared singleton could be poisoned by `cancel()` | **Fixed** | `CancellationToken` remains final; `none()` returns a shared immutable no-op token whose `cancel()` is a no-op, so one caller cannot cancel the unbounded token for all callers. Public constructor tokens remain cancellable with unchanged explicit/deadline behavior; tests cover singleton safety, no-op cancel, real-token cancel and expiry. |
| **F5** — timeout compatibility contract | **Resolved (Option B, intentional breaking contract)** | Kept `LlmClient.chat(LlmRequest, long timeoutMs)` as a required abstract method (no default method that silently ignores `timeoutMs`). Rationale: a compatibility default delegating to unbounded `chat(request)` would silently violate the hard-timeout guarantee; every provider must implement and enforce the budget or fail explicitly. All in-repo implementations (`OpenAiCompatibleLlmClient`, test fakes/anonymous client) already implement it. Added a reflection test asserting the method is abstract and not default. |
| **F6** — report inaccuracies | **Fixed** | Corrected commit facts, test counts, determinism wording, lock-removal wording and complete M3 audit status list (see §7–§9). |
| **F7** — committed trailing whitespace | **Fixed in working tree** | Removed trailing whitespace in `src/test/java/com/basalam/agent/ToolHistoryIntegrityTest.java:197`. `git diff --check` on the working tree passes; historical `git diff 4729af8..HEAD --check` still flags the committed `4a954e8` line until a commit is made (no commit was made in M4.1). |

**M4.1 regression tests (13 new tests):**

- `src/test/java/com/basalam/agent/AgentClaimHardeningTest.java` (7): active claim accepted; stale/foreign/replacement claims rejected before I/O without clearing another claim; released claim during checkout refresh discards I/O result; released claim during confirm/verify discards outcome; `resetForNewRequest()` during checkout refresh/confirm/verify prevents stale mutation.
- `src/test/java/com/basalam/WebServerReplyResponseTest.java` (1): blocked `/api/reply` conflict response write does not block `/api/state`.
- `src/test/java/com/basalam/basalam/HttpBasalamApiInterruptTest.java` (2): interrupted `IOException` on final attempt maps to `TIMEOUT` with preserved interrupt flag and no retry; interrupted retry stops without extra retry.
- `src/test/java/com/basalam/util/CancellationTokenTest.java` (2): `none()` immutable/no-op and singleton-safe; real tokens remain cancellable with unchanged deadline behavior.
- `src/test/java/com/basalam/llm/LlmTimeoutContractTest.java` (+1): timeout overload is required abstract contract without timeout-ignoring fallback.

### 2.7 Additional failure-atomicity fixes (supporting M3-AUDIT-008 paths)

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
| Tests | 5 new test classes + `AgentLoopReliabilityTest.java` | 30 new offline regression tests + strengthened interruption assertion. |
| M4.1 hardening | `ShoppingAgent.java`, `WebServer.java`, `HttpBasalamApi.java`, `CancellationToken.java`, `LlmClient.java` | Claim/generation guards for checkout/payment I/O and async failures (F1); reply conflict response sent outside session lock (F2); interrupted `IOException` → `TIMEOUT` with no retry and dispatch seam (F3); immutable `none()` token (F4); required abstract timeout contract documented (F5). |
| M4.1 tests | `AgentClaimHardeningTest.java`, `WebServerReplyResponseTest.java`, `HttpBasalamApiInterruptTest.java`, `CancellationTokenTest.java`, `LlmTimeoutContractTest.java`, `ToolHistoryIntegrityTest.java` | 13 new focused offline tests (F1–F5) + trailing-whitespace fix (F7). |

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
| `src/test/java/com/basalam/agent/AgentClaimHardeningTest.java` (M4.1) | 7 | F1: claim ownership validation before I/O; stale/foreign/replacement rejection without side effects; late checkout/payment results discarded after claim release or `resetForNewRequest()`. |
| `src/test/java/com/basalam/WebServerReplyResponseTest.java` (M4.1) | 1 | F2: blocked 409 response write does not hold session monitor or block `/api/state`. |
| `src/test/java/com/basalam/basalam/HttpBasalamApiInterruptTest.java` (M4.1) | 2 | F3: interrupted `IOException` maps to `TIMEOUT`, preserves interrupt flag and does not trigger extra retry. |
| `src/test/java/com/basalam/util/CancellationTokenTest.java` (M4.1) | 2 | F4: `none()` immutable/no-op singleton; real tokens cancellable with deadline behavior preserved. |
| `src/test/java/com/basalam/llm/LlmTimeoutContractTest.java` (M4 + M4.1) | 4 | Non-positive timeout and pre-interrupted thread fail fast without network; caller budget clamps slow HTTP request; interruption maps to `"interrupted"` and preserves interrupt status; timeout overload is required abstract contract. |
| **M4 tests total** | **43** | 30 from M4 + 13 from M4.1; all offline; no live Basalam/LLM network, no real checkout/payment. |

Existing `src/test/java/com/basalam/agent/AgentLoopReliabilityTest.java` was updated in `toolWaitIsBoundedByDeadlineAndSharedExecutorRemainsUsable` to assert that the underlying blocked tool task is actually interrupted at the hard deadline (previously it only asserted caller return and late-result isolation).

---

## 5. Verification

- **Targeted M4 run:** `mvn clean test -Dtest=AgentReliabilityTest,CancellationPropagationTest,LlmTimeoutContractTest,WebServerLifecycleTest,ToolHistoryIntegrityTest` — all 30 new M4 tests pass.
- **Full suite after M4.1:** `mvn clean test` — **225 tests, 0 failures, 0 errors, 2 skipped**, **BUILD SUCCESS**.
  - Skipped (pre-existing, gated live tests, unchanged): `BasalamLiveAuthTest`, `FreeModelLiveConnectivityTest`.
- **M4.1 targeted run:** `AgentClaimHardeningTest`, `WebServerReplyResponseTest`, `HttpBasalamApiInterruptTest`, `CancellationTokenTest`, `LlmTimeoutContractTest`, `AgentReliabilityTest`, `WebServerLifecycleTest`, `CancellationPropagationTest` — all pass.
- **No live network calls or real payments** were made during implementation or testing; HTTP tests use local `HttpServer`/fakes only.
- Clean builds were used (`mvn clean ...`) to avoid stale incremental compilation artifacts.

---

## 6. Remaining Limitations (Honest Scope)

1. **JDK `HttpClient` cancellation is best-effort, not hard abort.** `HttpClient.send()` is not guaranteed to abort immediately when a worker is interrupted. M4 bounds the impact by clamping the per-attempt request timeout to the remaining hard deadline and checking cancellation/interruption before attempts, after send, before retries and during backoff. A late response is discarded and cannot mutate state or cache, but a daemon worker thread may remain occupied briefly until the clamped transport timeout fires. No `Thread.stop`/hard kill is used.
2. **LLM worker threads are daemon threads interrupted on deadline; interruption is cooperative.** The OpenAI-compatible client restores interrupt status and maps it to `"interrupted"`, and transport timeout is clamped to the caller budget, but immediate socket termination still depends on JDK `HttpClient` behavior.
3. **Cancellation checks occur at defined boundaries** (before/after LLM calls, before tool preparation, during waits, between HTTP attempts/backoff). Arbitrary user/provider code that ignores interruption can still run until its own timeout; the agent stops waiting and does not apply late results.
4. **No live-provider verification.** Real FreeModel/GLM tool-call behavior, finish reasons and Basalam response shapes remain live-gated/unverified as in M3; this milestone intentionally made no live calls.
5. **M3 audit items outside M4/M4.1 scope remain open:** M3-AUDIT-005 (pending-question wall-clock expiry/retention), 006 (unbounded WebServer/LLM/checkout thread resources and session retention policy), 007 (broader allowlist sanitization/provider detail in CLI diagnostics), 008 (remaining public mutable session fields; M4/M4.1 fixed specific selection/checkout/detail/async-write paths but did not encapsulate all fields), 009 (global executor fairness/isolation across sessions), 010 (LLM response/tool-call size caps and cross-round tool ID uniqueness), 011 (cache/detail edge cases and shallow snapshot immutability), 012 (deadline/timeout config validation), 013 (shutdown await/central ownership and active-request shutdown tests), 014 (payment confirmation map retention and missing session binding check). M4 fixed 001–004; it did not redesign these broader Medium/Low areas.
6. **No new concurrency/queue fairness policy** was added; the existing bounded global executor is retained, with cancellation now freeing work and controlled rejection errors.
7. **Lock scope is minimized, not eliminated.** Blocking LLM/tool/checkout I/O and HTTP response writes run outside `synchronized (session)`; short synchronized sections still guard state reads/transitions, claims, snapshots and async failure recording. M4.1 specifically fixed the remaining `/api/reply` conflict response write that was inside the monitor.
8. **Test determinism limits:** tests are offline and use fakes, latches, bounded `await`/`join`/`get` timeouts (1–5 s) and a local JDK `HttpServer`; they verify specific interleavings deterministically via latches where possible, but timing-based bounds can still be affected by extreme scheduler/CI stalls. They are regression evidence, not formal race-freedom proofs.

---

## 7. Complete M3 Audit Status (001–014)

| Finding | Status after M4/M4.1 | Notes |
|---|---|---|
| M3-AUDIT-001 | **Fixed** | Monitor no longer held across LLM/tool/checkout I/O; M4.1 fixed remaining reply conflict response write under monitor. |
| M3-AUDIT-002 | **Fixed (within best-effort JDK HttpClient limits)** | Cancellation/token propagation, deadline clamping, interruption→TIMEOUT mapping, no retries after cancel/interrupt. |
| M3-AUDIT-003 | **Fixed** | Transactional tool batch; assistant tool_calls paired with tool results on all paths. |
| M3-AUDIT-004 | **Fixed** | Claim ownership lifecycle, rollback on submission rejection, sanitized claim-aware async recorders. |
| M3-AUDIT-005 | **Open** | Pending-question wall-clock expiry/retention not redesigned. |
| M3-AUDIT-006 | **Open** | Unbounded WebServer/LLM/checkout thread resources and session retention policy not redesigned. |
| M3-AUDIT-007 | **Open (partially hardened)** | Central sanitizer exists; broader allowlist/CLI provider-detail hardening not done. |
| M3-AUDIT-008 | **Open (partially hardened)** | Specific selection/checkout/detail atomicity and async write paths fixed; remaining public mutable fields not encapsulated. |
| M3-AUDIT-009 | **Open** | Global executor fairness/isolation across sessions unchanged. |
| M3-AUDIT-010 | **Open** | LLM response/tool-call size caps and cross-round tool ID uniqueness not added. |
| M3-AUDIT-011 | **Open (partially hardened)** | Cancelled-future cache cleanup fixed; detail edge cases and shallow snapshot immutability remain. |
| M3-AUDIT-012 | **Open** | Deadline/timeout config validation not added. |
| M3-AUDIT-013 | **Open** | Shutdown await/central ownership and active-request shutdown tests not added. |
| M3-AUDIT-014 | **Open** | Payment confirmation map retention and session binding check not changed. |

---

## 8. Report Path and Final Git State

- **This report:** `reports/M4_AGENT_RELIABILITY.md`
- **Progress log:** `reports/log.md` (M4 and M4.1 entries appended; pre-existing entries preserved)
- **Commit facts:** M4 was committed as `4a954e8 feat: complete milestone 4 agent reliability` on `main`, parent `4729af8`. `reports/M3_ARCHITECTURE_AUDIT.md`, `reports/M4_AGENT_RELIABILITY.md` and `reports/log.md` M4 updates are tracked in `4a954e8`. M4.1 changes are **uncommitted** working-tree changes on top of `4a954e8`; no commit was created for M4.1.
- **M4.1 working tree:**
  - Modified: `src/main/java/com/basalam/agent/ShoppingAgent.java`, `src/main/java/com/basalam/basalam/HttpBasalamApi.java`, `src/main/java/com/basalam/llm/LlmClient.java`, `src/main/java/com/basalam/util/CancellationToken.java`, `src/main/java/com/basalam/web/WebServer.java`, `src/test/java/com/basalam/agent/ToolHistoryIntegrityTest.java`, `src/test/java/com/basalam/llm/LlmTimeoutContractTest.java`, `reports/M4_AGENT_RELIABILITY.md`, `reports/log.md`.
  - New/untracked: `src/test/java/com/basalam/agent/AgentClaimHardeningTest.java`, `src/test/java/com/basalam/WebServerReplyResponseTest.java`, `src/test/java/com/basalam/basalam/HttpBasalamApiInterruptTest.java`, `src/test/java/com/basalam/util/CancellationTokenTest.java`.
- **Whitespace checks:** `git diff --check` on the working tree passes (no whitespace errors; LF/CRLF warnings only). Historical `git diff 4729af8..HEAD --check` still reports the committed trailing whitespace at `ToolHistoryIntegrityTest.java:197` in `4a954e8`, because M4.1 is intentionally not committed; the working-tree fix removes it.
