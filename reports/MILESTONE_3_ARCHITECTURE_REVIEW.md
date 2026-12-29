# Milestone 3 — Architecture Review and Implementation Plan

| | |
|---|---|
| **Date** | 2026-12-29 |
| **Status** | **Architecture investigation and planning only.** Only this report and a short entry in `reports/log.md` were added. No Java source, test, configuration, dependency, fixture, or existing plan document was changed. No live API, LLM, cart, order, or payment call was made. No commit was created. |
| **Code baseline inspected** | `ce016e8 feat: expand Basalam product and variant data model` (Milestone 1 and Milestone 2 committed). |
| **Relevant baseline** | Last recorded test run before this docs-only task: 121 tests, 0 failures, 0 errors, 2 skipped (`BasalamLiveAuthTest`, `FreeModelLiveConnectivityTest`). Tests were not rerun for this investigation. |
| **Evidence convention** | **[VERIFIED]** = directly observed in source, tests, fixtures, or configuration. **[INFERRED]** = consequence of reading the code. **[PROPOSED]** = design recommendation for Milestone 3. **[UNVERIFIED]** = provider/API behavior not established by local evidence and requiring future validation. |

---

## 1. Executive summary

1. **[VERIFIED] A tool-calling discovery loop already exists.** `ShoppingAgent` sends the six tool definitions to `LlmClient`, accepts tool calls, validates arguments in Java, executes allow-listed read/control tools, appends tool results to the conversation history, and loops until the model stops, calls `recommend`, asks the user, reaches a limit, or fails. Milestone 3 is therefore **not a greenfield implementation**; it should harden and complete the existing loop rather than duplicate it.
2. **[VERIFIED] The active provider is FreeModel with model `glm-5.3-flash`.** `AppConfig` defines `LLM_PROVIDER=freemodel`, `FREEMODEL_BASE_URL=https://freemodel.in/v1`, and `FREEMODEL_MODEL=glm-5.3-flash` as defaults. `FreeModelLlmClient` extends `OpenAiCompatibleLlmClient` and uses `POST /v1/chat/completions` with `Authorization: Bearer <FREEMODEL_API_KEY>`.
3. **[VERIFIED] Tool-calling wire format is implemented and tested against local HTTP servers.** Tests verify `tools`, `tool_choice`, assistant `tool_calls`, `tool_call_id` matching, multiple calls in one response, full history, and parsing of string/object arguments. They do **not** verify live FreeModel behavior; the live connectivity test is skipped unless `RUN_FREEMODEL_LIVE_TEST=true`, and the repository records that live connectivity was not confirmed because the key was absent.
4. **[VERIFIED] Java-side safety rails already exist:** explicit tool allowlisting, argument validation, 100 unique-product cap, 20 compact records, 5 detail fetches, 3 recommendations, 6 LLM rounds by default, soft/hard deadlines, no payment tool, and private vendor-field exclusion.
5. **[VERIFIED] Important gaps remain for a robust autonomous loop:**
   - `finish_reason` is not parsed or stored in `LlmResponse`; `length`/`content_filter`/other endings are indistinguishable from normal stop.
   - Tool-call IDs are synthesized locally when missing, duplicate IDs are not rejected, and malformed tool-call entries can be silently dropped.
   - The number of tool calls in one assistant response is unbounded, so a single LLM round can fan out into many API calls/threads.
   - Repeated identical searches are not detected or cached; they call Basalam again and usually return an empty/duplicate result.
   - Multiple parallel detail calls for the same product can duplicate the HTTP fetch; a failed detail fetch does not consume the `detailRequested` budget in a way that prevents repeated retries.
   - Soft/hard deadlines are checked only between calls; in-flight LLM/API calls and retries can exceed the configured deadline.
   - Tool schemas/descriptions hardcode default limits (`maxItems: 3`, “At most 5 detail fetches”) instead of reflecting `AppConfig`.
   - `recommend` is terminal and its tool result is never sent back to GLM; there is no guaranteed final natural-language assistant message after recommendation.
   - `compactRecord`/`detailRecord` do not yet expose the safe, documented Milestone 2 fields (`primaryPrice`, `description`, availability flags, variant details), limiting evaluation quality.
6. **[PROPOSED] Keep the existing architecture:** provider-independent `LlmClient`, `ShoppingAgent` as the sole orchestrator, existing `BasalamApi` contract, existing allowlist, Java 17/JDK `HttpClient`/Jackson, no Spring, no database, no new dependencies. Add small, testable components for dynamic tool definitions, protocol validation, session caches/budgets, and deadline-aware execution.
7. **[UNVERIFIED] Live GLM behavior must be validated explicitly before calling Milestone 3 complete:** real `glm-5.3-flash` support for `tool_choice: "auto"`, multi-tool responses, tool-call ID format, argument types, and finish reasons. No claim about live provider behavior is made in this report.

---

## 2. Current architecture — verified facts

### 2.1 Component map

| Area | Class / file | Responsibility |
|---|---|---|
| Provider-independent LLM interface | `src/main/java/com/basalam/llm/LlmClient.java` | Single method `LlmResponse chat(LlmRequest request)`. |
| OpenAI-compatible transport | `src/main/java/com/basalam/llm/OpenAiCompatibleLlmClient.java` | Builds `/chat/completions` requests, sends Bearer key, parses responses/tool calls/usage, maps HTTP and network errors. |
| FreeModel specialization | `src/main/java/com/basalam/llm/FreeModelLlmClient.java` | Extends the compatible client, adds FreeModel endpoint/model constants and URL resolution. |
| Provider factory | `src/main/java/com/basalam/llm/LlmProviders.java` | Supports `freemodel` and `openai-compatible`; rejects unknown providers without fallback. |
| Request/response DTOs | `LlmRequest.java`, `LlmResponse.java`, `LlmMessage.java`, `LlmTool.java`, `LlmToolCall.java`, `LlmUsage.java`, `LlmException.java` under `src/main/java/com/basalam/llm/` | Provider-independent messages, tool definitions/calls, usage, and errors. |
| Agent orchestration | `src/main/java/com/basalam/agent/ShoppingAgent.java` | Session entry points, search loop, system prompt, tool definitions/validation/execution, filtering, recommendations, checkout/payment methods, UI view. |
| Session state | `src/main/java/com/basalam/agent/AgentSession.java` | Full history, candidates, dedupe set, detail cache/budget, recommendations, usage, deadline, checkout state. |
| State machine | `src/main/java/com/basalam/agent/AgentState.java` | Allowed state transitions from `UNDERSTAND` through checkout/payment to `DONE`/`FAILED`. |
| Deadline | `src/main/java/com/basalam/agent/Deadline.java` | Tracks active search time excluding user wait via `resume()`/`pause()`. |
| Basalam API abstraction | `src/main/java/com/basalam/basalam/BasalamApi.java` | Product search/detail/categories/shipping plus account, basket, invoice, order, payment methods. |
| Basalam HTTP client | `src/main/java/com/basalam/basalam/HttpBasalamApi.java` | Allowlist enforcement, Bearer token, timeouts/retries, search fallback, defensive parsing. |
| Endpoint allowlist | `src/main/java/com/basalam/basalam/AllowList.java` | Only listed read endpoints plus guarded invoice payment path. |
| Configuration | `src/main/java/com/basalam/config/AppConfig.java` | Env/.env parsing, provider/model defaults, all limits/timeouts, secret redaction in `toString()`. |
| Web/session boundary | `src/main/java/com/basalam/web/WebServer.java` | Loopback-only HTTP API/UI, new session per `/api/request`, reply/select/confirm/verify handlers, JSON responses. |
| Startup | `src/main/java/com/basalam/Main.java` | Creates API, LLM client, gateway, payment service, agent, and web server. |
| Models | `Product.java`, `ProductVariant.java`, `Category.java`, `ShippingInfo.java`, etc. under `src/main/java/com/basalam/model/` | Trimmed domain data; `Product` is a record with documented Milestone 2 fields and private-vendor exclusion. |
| JSON utility | `src/main/java/com/basalam/util/Json.java` | Shared Jackson `ObjectMapper` and `write`/`parse`. |

### 2.2 LLM configuration and client behavior

**[VERIFIED] Configuration** (`src/main/java/com/basalam/config/AppConfig.java`):
- Defaults at lines 15–18: `LLM_PROVIDER=freemodel`, `FREEMODEL_BASE_URL=https://freemodel.in/v1`, `FREEMODEL_MODEL=glm-5.3-flash`.
- Provider-specific env resolution at lines 94–106: FreeModel uses `FREEMODEL_BASE_URL`, `FREEMODEL_API_KEY`, `FREEMODEL_MODEL`; generic `openai-compatible` uses `LLM_BASE_URL`, `LLM_API_KEY`, `LLM_MODEL`.
- Agent defaults at lines 132–142:
  - `MAX_LLM_ROUNDS=6`
  - `MAX_UNIQUE_PRODUCTS=100`
  - `COMPACT_RECORDS_LIMIT=20`
  - `MAX_DETAIL_FETCHES=5`
  - `MAX_RECOMMENDATIONS=3`
  - `SEARCH_SOFT_DEADLINE_MS=45000`
  - `SEARCH_HARD_DEADLINE_MS=90000`
  - `LLM_TIMEOUT_MS=60000`
  - `HTTP_CONNECT_TIMEOUT_MS=10000`
  - `HTTP_REQUEST_TIMEOUT_MS=20000`
  - `HTTP_MAX_RETRIES=2`
- `llmConfigured()` requires nonblank base URL, API key, and model (lines 155–157).

**[VERIFIED] Transport** (`OpenAiCompatibleLlmClient.java`):
- Constructor builds a JDK `HttpClient` with `httpConnectTimeoutMs` (lines 39–43).
- `resolveEndpoint()` normalizes base URLs to `/v1/chat/completions` (lines 45–55).
- `chat()` checks configuration, builds JSON body with `model`, `messages`, optional `tools` + `tool_choice`, optional `response_format`, sends POST with `Authorization: Bearer <key>` and timeouts, then parses response (lines 57–96).
- Errors: HTTP non-2xx parsed into `LlmException` with status/error code/type/detail, key redacted, detail capped at 500 chars (lines 98–138); connect timeout/request timeout/network/interrupted mapped at lines 86–95; no automatic LLM retry and no silent model switch.
- Request JSON serialization is in `serializeMessages` (lines 171–199) and `serializeTools` (lines 201–214).
- Response parsing is in `parseResponse` (lines 216–263) and `extractContent` (lines 265–280).

### 2.3 LLM DTOs and serialization

**[VERIFIED]**
- `LlmRequest` (`LlmRequest.java:10-23`): `messages`, `tools`, optional `responseFormat`, optional `toolChoice`. Convenience constructors default optional fields to `null`. Lists are defensively copied.
- `LlmMessage` (`LlmMessage.java:5-28`): `role`, `content`, `toolCallId`, `toolCalls`; factories `system`, `user`, `assistant`, `assistantToolCalls`, `tool`.
- `LlmTool` (`LlmTool.java:5`): `name`, `description`, `Map<String,Object> parameters`.
- `LlmToolCall` (`LlmToolCall.java:3`): `id`, `name`, `argumentsJson` (arguments stored as a JSON **string**).
- `LlmResponse` (`LlmResponse.java:3-7`): only `message` and `usage`; **no finish reason**.
- `LlmUsage` (`LlmUsage.java:3-25`): nullable token counters normalized to zero; `plus()` accumulates session usage.
- `LlmException` (`LlmException.java:3-31`): `statusCode`, `errorCode`, message/cause.

**Serialization details** (`OpenAiCompatibleLlmClient.java:171-199`):
- If `m.toolCalls()` is non-empty: emits `role`, `content` (explicit `null` if assistant content is null), and `tool_calls` array. Each call is:
  ```json
  {"id":"...","type":"function","function":{"name":"...","arguments":"..."}}
  ```
- If role is `"tool"`: emits `role`, `tool_call_id`, and `content` (empty string if null).
- Otherwise: emits `role` and `content` (empty string if null).
- `argumentsJson()` null becomes `"{}"` when echoed back.
- `tools` are emitted as:
  ```json
  {"type":"function","function":{"name":"...","description":"...","parameters":{...}}}
  ```
- If `tools` is empty, neither `tools` nor `tool_choice` is sent. If non-empty and request `toolChoice` is null, `"tool_choice":"auto"` is sent (lines 65–68).

### 2.4 Existing tool definitions and execution

**[VERIFIED] Tool catalog** (`ShoppingAgent.buildTools()`, lines 425–464; `objectSchema()`, lines 466–473):

| Tool | Schema arguments | Java preparation/execution | Notes |
|---|---|---|---|
| `search_products` | `q` required string; `rows` integer 1..50 default 12; `start` integer 0..1000 default 0; `additionalProperties:false` | `prepareSearch` lines 538–547: `requiredString(q,200)`, Persian-letter check, `optionalInt` bounds; async `api.searchProducts(q,rows,start)`; result filtered/truncated in `applySearchResult` lines 624–663. | Calls existing `BasalamApi.searchProducts` contract. No speculative filters. |
| `list_categories` | empty object | Async `api.listCategories()`; `categoriesJson` lines 858–865; `trimCategories` lines 867–882. | Trimmed to depth ≤ 1 and at most 150 nodes. |
| `get_product_details` | `product_id` required integer | `prepareDetails` lines 549–564: positive ID, must be in `session.candidates`; cached if in `detailedProducts`; budget check against `detailRequested`; async `api.getProductDetails`; merge in `applyDetailResult` lines 665–687. | Tool description hardcodes “At most 5 detail fetches per request.” |
| `get_shipping_info` | `product_id` required integer | `prepareShipping` lines 566–573: positive ID, must be in candidates; async `api.getShippingInfo`; output allowlisted map in `shippingJson` lines 884–908. | No session cache or fetch-count budget currently. |
| `ask_user` | `question` required string | `prepareTool` lines 518–524: non-empty, max 500, must contain Persian letter. `executeControl` lines 691–707: max one per request; sets `awaitingUser`, pauses deadline, state `UNDERSTAND`, returns `{"status":"waiting_for_user"}`. | Not a terminal LLM message; history preserves question/tool result. |
| `recommend` | `products` required array of objects (`product_id`, `reason`), minItems 1, **maxItems 3 hardcoded**; `additionalProperties:false` | `prepareTool` lines 525–530 checks array presence; `recommend` lines 713–760 validates count against `config.maxRecommendations`, positive unique IDs, candidate membership, detail-loaded membership, Persian reason ≤ 300 chars; clears/replaces recommendations; transitions to `PRESENT`. | Terminal in practice: loop exits immediately after tool execution. |

Tool names are dispatched by a Java `switch` in `prepareTool` (lines 505–536); unknown names return an error tool result and are never executed. The model has no raw HTTP/URL tool.

**Execution pipeline** (`executeToolCalls`, lines 482–503):
1. Creates a `newCachedThreadPool` per batch.
2. Prepares every call first (`prepareTool`); read tools schedule async futures immediately.
3. Iterates prepared calls in provider order: errors become JSON error results; read tools await future and apply results; control tools execute synchronously.
4. Appends one `LlmMessage.tool(call.id(), content)` per call to `session.history`.
5. Shuts down the pool in `finally` (does not await termination).
6. `runSearchLoop` then either returns to the model or breaks on `PRESENT`/`FAILED`/`awaitingUser`/deadline.

**Argument parsing** (`parseArgs` lines 910–917, validators lines 919–962):
- Arguments must parse as a JSON object; invalid JSON/array/scalar produces `"Invalid JSON arguments; expected an object."`.
- Unknown extra fields in otherwise valid tool arguments are **ignored** (validators read only known fields), despite schemas declaring `additionalProperties:false`.
- Error results are returned to the model as `{"error":"..."}` (`errorJson`, lines 964–968), allowing the model to correct itself.

### 2.5 Complete current request flow

```mermaid
flowchart TD
    U[User submits request in web UI] --> W[WebServer POST /api/request]
    W --> NS[agent.newSession creates AgentSession]
    NS --> RQ[executor submits agent.startNewRequest]
    RQ --> RS[session.resetForNewRequest clears history and all search state]
    RS --> B[BudgetParser parses Toman budget in Java]
    B --> H[history add user message; create Deadline; state SEARCH_LOOP]
    H --> LOOP{runSearchLoop loop guard}
    LOOP -->|round limit or soft/hard deadline| FB[finishWithBestFound deterministic fallback]
    LOOP -->|otherwise| MSG[buildMessages: system prompt + full session history]
    MSG --> LLM[LlmClient.chat with static TOOLS and tool_choice auto]
    LLM -->|HTTP error/timeout/invalid JSON| FAIL[fail -> FAILED]
    LLM --> RESP[LlmResponse: assistant message, usage]
    RESP --> HIST[append assistant message; accumulate usage; increment searchRounds]
    HIST --> TC{assistant has tool_calls?}
    TC -->|no| TEXT[if recommendations exist or text exists -> PRESENT; else fallback]
    TC -->|yes| EXEC[executeToolCalls: validate, execute allowlisted tools, append tool results]
    EXEC --> ASK{awaitingUser?}
    ASK -->|yes| WAIT[return; pause deadline; wait for /api/reply]
    ASK -->|no| TERM{PRESENT or FAILED?}
    TERM -->|yes| END[stop loop]
    TERM -->|no| DEAD{deadline expired?}
    DEAD -->|yes| FB
    DEAD -->|no| LOOP
    WAIT --> REPLY[POST /api/reply -> handleUserReply]
    REPLY --> ADD[append user reply; update budget if parsed; resume deadline]
    ADD --> LOOP
    FB --> PRESENT[state PRESENT; recommendations/message ready]
    TEXT --> PRESENT
    END --> PRESENT
    PRESENT --> VIEW[UI polls /api/state -> agent.view]
```

**Sequence for a normal multi-round discovery** (verified by `AgentSearchTest` and `FreeModelToolCallingIntegrationTest` with mocked transports):

```mermaid
sequenceDiagram
    participant UI as WebServer/UI
    participant A as ShoppingAgent
    participant S as AgentSession
    participant L as LlmClient/FreeModel
    participant B as BasalamApi

    UI->>A: startNewRequest(session, text)
    A->>S: resetForNewRequest(); add user; Deadline.resume()
    A->>L: chat(system + user, TOOLS, tool_choice=auto)
    L-->>A: assistant message + tool_calls(search_products)
    A->>S: append assistant message
    A->>B: searchProducts(q, rows, start)
    B-->>A: List<Product>
    A->>S: filter/dedupe/cap, store candidates, append tool result JSON
    A->>L: chat(full history + tool result, TOOLS)
    L-->>A: assistant message + tool_calls(get_product_details)
    A->>B: getProductDetails(id)
    B-->>A: Product detail
    A->>S: mergeDetail, detail cache, append tool result
    A->>L: chat(full history + detail result, TOOLS)
    L-->>A: assistant message + tool_calls(recommend)
    A->>S: validate and store recommendations; state PRESENT; append tool result
    A->>S: pause Deadline
    UI->>A: view(session)
    A-->>UI: recommendations + assistantMessage/progress
```

### 2.6 Session, state, and new-request behavior

**[VERIFIED]**
- `WebServer.handleNewRequest` (lines 117–144) creates a **new** `AgentSession` for each `POST /api/request`, stores it in the in-memory `sessions` map, and submits `startNewRequest` asynchronously. The map is opportunistically pruned (lines 130–138).
- `AgentSession.resetForNewRequest()` (`AgentSession.java:58-89`) clears state, history, progress, candidates, seen IDs, detail cache/budget, recommendations, budget, flags, deadline, usage, and checkout/payment fields. It does **not** generate a new `session.id`; the same `AgentSession` object retains its UUID if `startNewRequest` is called directly again.
- `ShoppingAgent.startNewRequest` (lines 68–91) always resets first, parses budget in Java with `BudgetParser`, adds the user message, creates a `Deadline`, and starts `runSearchLoop`.
- `handleUserReply` (lines 93–121) resumes only when `session.awaitingUser` is true; if called directly when not awaiting, it calls `startNewRequest` and resets. It appends the reply as a user message, optionally updates budget, resumes the deadline, and re-enters the loop.
- `WebServer.handleReply` rejects replies when not awaiting or when busy with HTTP 409 (lines 146–178).
- Full history is retained for the request, including clarification exchanges and tool-call/tool-result messages. It is sent on every LLM round via `buildMessages` (lines 392–397).
- State transitions are guarded by `AgentState` (`AgentState.java:7-34`). Normal discovery states are `UNDERSTAND -> SEARCH_LOOP -> UNDERSTAND (ask_user) -> SEARCH_LOOP -> PRESENT`.

### 2.7 Existing limits and exact enforcement

| Limit | Config default | Where enforced | Verified behavior / caveat |
|---|---|---|---|
| LLM rounds | `MAX_LLM_ROUNDS=6` | `ShoppingAgent.runSearchLoop` lines 335–338; increments at line 350 | Counts each LLM response, including the terminal/tool-calling round. On limit, `finishWithBestFound` presents best candidates with deterministic fallback reasons. |
| Unique products | `MAX_UNIQUE_PRODUCTS=100` | `applySearchResult` lines 624–641 | `seenProductIds.add` happens **before** `exclusionReason`; excluded unique products consume the 100 cap; duplicate IDs do not. Once 100 reached, new IDs are skipped and a `cap` note is added. |
| Compact records returned per search | `COMPACT_RECORDS_LIMIT=20` | `applySearchResult` lines 642–660 | Caps products sent to the LLM in that tool result; candidate map may hold more. |
| Detail fetches | `MAX_DETAIL_FETCHES=5` | `prepareDetails` lines 549–564 | `detailRequested` set tracks IDs before async fetch; limit checked only when adding a new ID. Failed fetches leave the ID in `detailRequested` but not `detailedProducts`; a subsequent request for that same ID can fetch again without increasing the set size. Parallel duplicate calls for a new ID can both schedule fetches. |
| Recommendations | `MAX_RECOMMENDATIONS=3` | `recommend` lines 713–760; schema `buildTools` line 454 | Runtime validates count; **schema hardcodes `maxItems: 3`** even if config differs. Requires candidate membership and `detailedProducts` membership. |
| Clarifying questions | hardcoded 1 | `executeControl` lines 691–707 | `askUserCount` checked; tool schema/description says at most one. |
| Soft deadline | `45000 ms` | `Deadline.softExpired`; checked `runSearchLoop` lines 339–342 and 365–368 | Calls `finishWithBestFound` on expiry; excludes user wait via pause/resume. Not enforced inside in-flight LLM/API calls. |
| Hard deadline | `90000 ms` | `Deadline.hardExpired`; same checks | Same caveat; current code treats `hardExpired || softExpired` identically in the loop. |
| LLM call timeout | `LLM_TIMEOUT_MS=60000` | `OpenAiCompatibleLlmClient.chat` request `.timeout` line 73; connect timeout line 40 | Single attempt; no retry. Can exceed search deadline because independent of `Deadline`. |
| Basalam request timeout | `HTTP_REQUEST_TIMEOUT_MS=20000` | `HttpBasalamApi.send` line 255 | Per attempt, independent of search deadline. |
| Basalam safe-read retries | `HTTP_MAX_RETRIES=2` | `HttpBasalamApi.send` lines 250–298 | Up to 3 attempts for safe reads on 429/5xx/timeouts/network; backoff `150ms * 2^attempt` (cap exponent 4); no retry for 401/403/other 4xx; writes never retry. Search POST is treated as a safe read. |
| Product filters | budget/stock/saleability/price | `exclusionReason` lines 816–822 | Excludes out-of-stock, `isUnsaleable` (saleable false or canAddToCart false), missing/non-positive price, over-budget via `PriceUnit`. |
| No payment tool | structural | `buildTools` lines 425–464 | Only six discovery/control tools are exposed. Payment is invoked only by `ShoppingAgent.confirmPayment` after UI confirmation and guards. |

### 2.8 Error handling, timeout, JSON parsing, retry

**[VERIFIED]**
- **LLM transport errors:** `OpenAiCompatibleLlmClient` maps HTTP status to `LlmException` with friendly category and error code (`401 authentication`, `402 free-plan quota`, `403 permission`, `404 model/resource`, `429 rate limit`, `5xx provider error`). API key is sanitized/redacted from error text. No automatic retry, no model switch. `ShoppingAgent.runSearchLoop` catches any `RuntimeException` from `llm.chat`, calls `fail()`, sets state `FAILED` and a Persian user-facing error, and stops.
- **LLM malformed response:** `parseResponse` throws `LlmException` if root/choices missing or JSON invalid. It does not validate `finish_reason`, response `role`, tool-call `type`, or duplicate IDs. Blank function names are skipped; missing/null arguments become `"{}"`; non-textual arguments are reserialized to JSON; blank call IDs are replaced with `"call_" + index`.
- **Tool argument errors:** Invalid JSON/non-object → error result; invalid values/bounds/Persian requirement/unknown tool/limit reached → `{"error":"..."}` tool result, loop continues if rounds/time remain. No API call is made for invalid arguments.
- **Tool execution errors:** `awaitAndApply` catches `CompletionException`/`RuntimeException`, returns `errorJson(readableToolError(cause))`. `readableToolError` maps `BasalamException` kinds to fixed messages, `LlmException` to `"LLM error: " + message`, and unknown exceptions to raw `e.getMessage()` or `"tool execution failed"`. `applyReadResult` wraps apply-time exceptions similarly.
- **Basalam JSON parsing:** `HttpBasalamApi.parse` / `parseStrict` / `parseOrNull` (lines 322–364) avoid attaching Jackson exceptions that might include response snippets. Search POST uses strict parsing, recognized-empty fallback to `GET /v2/products`; malformed/unknown shapes fail closed (`BasalamException.Kind.PARSE`). HTTP/auth failures do not trigger fallback.
- **Search fallback:** `searchProducts` lines 51–77 validates query/rows/start, sends POST with `{q,rows,start}`, parses products; only valid recognized empty responses fall back to `GET /v2/products?product_title=...&per_page=...&sort=id:desc`; fallback ignores `start` and `next_cursor`.
- **Tool result size/privacy:** compact/detail/category/shipping maps are built by allowlist in `ShoppingAgent` (lines 828–908), not raw API JSON. No Basalam token or refresh token is placed in messages/tools. `Product` retains only vendor `id`/`title`; private vendor fields are excluded in parser and covered by `HttpBasalamApiTest.privateVendorFieldsNeverEnterProductRepresentation`.

### 2.9 Existing test coverage relevant to Milestone 3

**[VERIFIED] Test classes present**
- `src/test/java/com/basalam/llm/LlmClientTest.java`: OpenAI-compatible request construction, tool schema serialization, `tool_choice:auto`, tool-call response parsing, tool-result/assistant-tool-call history serialization, endpoint resolution, missing config, HTTP error key redaction, plain text response.
- `src/test/java/com/basalam/llm/FreeModelLlmClientTest.java`: FreeModel defaults/config/env, provider factory, FreeModel request with tools/tool_choice/response_format, structured JSON content, multiple tool calls with exact IDs/arguments (including object arguments), provider status mapping/no retry/key redaction, timeout no retry, missing key, URL variants.
- `src/test/java/com/basalam/llm/FreeModelToolCallingIntegrationTest.java`: mocked HTTP server, 4 consecutive LLM rounds, two parallel tool calls in round 1, tool_call_id matching, complete history preservation, exact request body/path/auth, final JSON answer.
- `src/test/java/com/basalam/AgentSearchTest.java`: filtering/exclusion, duplicate suppression, 100 cap, 20 compact records, parallel detail fetch barrier for 5 and limit error for 6th, recommend requires details/candidates, max rounds fallback, soft deadline with fake clock, new request clears history, invalid tool args/unknown tool/Persian validation without API calls, one clarification limit + reply history, no padded results.
- `src/test/java/com/basalam/DeadlineAndStateTest.java`: deadline pause/resume/expiry, state transition rules.
- `src/test/java/com/basalam/WebServerTest.java`: loopback binding, RTL mock banner, full mock HTTP flow through recommendation/selection/confirmation/payment, invalid request/session handling.
- `src/test/java/com/basalam/HttpBasalamApiTest.java`, `ProductModelTest.java`: Milestone 1/2 search/list/detail parsing, privacy, merge rules.
- `src/test/java/com/basalam/llm/FreeModelLiveConnectivityTest.java`: gated by `RUN_FREEMODEL_LIVE_TEST=true`; calls `FreeModelConnectivityCheck`; skipped by default.
- `src/test/java/com/basalam/basalam/BasalamLiveAuthTest.java`: gated live Basalam auth test; skipped by default.

**Not currently covered (gap list for Milestone 3 tests):** finish reasons (`length`, `content_filter`, unknown), malformed/duplicate/missing tool-call IDs, malformed `tool_calls` entries, non-object arguments beyond existing cases, max tool calls per round, repeated identical search behavior, parallel duplicate details, failed detail retry budget, control/read tool mixing, final response after `recommend`, in-flight deadline clamping/cancellation, configurable tool schema limits, `list_categories`/`get_shipping_info` end-to-end agent loop behavior, sanitized tool error shape, direct privacy assertions on all tool JSON, live GLM tool-calling behavior.

---

## 3. Verified tool-calling protocol vs unverified assumptions

### 3.1 Verified by source and local tests

| Aspect | Verified implementation | Evidence |
|---|---|---|
| `tools` request format | Array of `{type:"function", function:{name, description, parameters}}`; omitted when no tools. | `OpenAiCompatibleLlmClient.serializeTools` lines 201–214; `LlmClientTest` lines 96–102; `FreeModelToolCallingIntegrationTest` lines 168–171. |
| `tool_choice` behavior | Sent only when tools non-empty. If request `toolChoice` is null, sends `"auto"`. Caller can pass another value (`"required"` used in `FreeModelConnectivityCheck.checkToolCalling` line 157). Object/map tool_choice is accepted by DTO as `Object` but not tested. | `OpenAiCompatibleLlmClient.chat` lines 65–68; tests assert `auto`; connectivity check uses `required` against local? (connectivity check itself is live-only). |
| Response `tool_calls` format | Parses `choices[0].message.tool_calls` array; each entry reads `id`, `function.name`, `function.arguments`; ignores `type`; supports arguments as JSON string, object/array (reserialized), or missing/null/blank → `"{}"`. | `OpenAiCompatibleLlmClient.parseResponse` lines 216–251. |
| Tool-call IDs | Uses provider ID if nonblank; otherwise synthesizes `"call_" + index` within that response. Agent echoes the stored ID in tool result messages. No uniqueness check across calls/rounds. | `parseResponse` lines 232–249; `serializeMessages` lines 176–189; `executeToolCalls` line 498. |
| Assistant message with tool calls | Serialized with `role:"assistant"`, `content` (null preserved if null), `tool_calls` array with `id`, `type:"function"`, `function.name`, `function.arguments` string. | `serializeMessages` lines 175–189; `FreeModelToolCallingIntegrationTest` lines 181–193. |
| Tool result messages | Serialized with `role:"tool"`, `tool_call_id`, `content` (JSON string; empty string if null). | `serializeMessages` lines 190–192; `LlmClientTest` lines 138–141; integration test lines 190–193. |
| Multiple calls in one assistant response | Parsed in order into `List<LlmToolCall>`; agent prepares all and appends one tool result per call. Tested with 2 searches and 6 detail calls (6th rejected by budget). | `parseResponse`; `executeToolCalls`; `AgentSearchTest` lines 126–167. |
| Finish reason representation | Provider JSON fixtures contain `finish_reason` (`"tool_calls"`, `"stop"`), but `LlmResponse` does not retain it; code does not inspect it. | Fixtures `llm_tool_call_response.json:22`, `FreeModelToolCallingIntegrationTest` lines 77/85/92/99; `LlmResponse.java:3`. |
| Malformed arguments | Agent parses arguments string as JSON object; malformed/non-object returns error tool result, no execution. | `ShoppingAgent.parseArgs` lines 910–917; `AgentSearchTest.invalidToolArgumentsAreRejectedWithoutCallingApi`. |
| Malformed tool calls | Blank function names are silently omitted; missing IDs are synthesized; missing arguments become `{}`; non-object `function` yields blank name and is omitted. No explicit protocol error/telemetry. | `OpenAiCompatibleLlmClient.parseResponse` lines 229–250. |

### 3.2 Unverified assumptions (must not be treated as provider guarantees)

- **[UNVERIFIED]** Live FreeModel `glm-5.3-flash` actually accepts `tools`/`tool_choice` exactly as constructed and returns OpenAI-compatible `tool_calls` reliably. All multi-round tests use a local fake HTTP server, not the real provider. Repository docs explicitly state live FreeModel connectivity was not confirmed because the key was missing.
- **[UNVERIFIED]** Whether the provider supports parallel tool calls in one assistant message in production; only mocked tests exist.
- **[UNVERIFIED]** Whether provider-issued tool-call IDs are always present/unique and what ID format is required; local tests use synthetic IDs (`call_search_1`, etc.).
- **[UNVERIFIED]** Whether `tool_choice: "required"` or object-form tool choice is accepted by FreeModel; only `"auto"` is verified in local request tests. `FreeModelConnectivityCheck` has a `required` probe, but it is only run by explicit live command/gated test.
- **[UNVERIFIED]** Exact `finish_reason` values and behavior for truncated/refused/content-filtered GLM responses. Fixtures show `stop`/`tool_calls` only.
- **[UNVERIFIED]** Whether GLM emits reasoning/extra fields (e.g., reasoning content), multiple content parts, or non-string argument representations beyond the mocked cases. Parser currently ignores unknown fields and supports string/object/array/missing arguments; no live evidence.
- **[UNVERIFIED]** Rate-limit/error envelope details of live FreeModel beyond the mocked status mappings; no live calls allowed in this investigation.

---

## 4. Gaps between current implementation and target architecture

| # | Gap | Classification | Impact | Proposed direction |
|---|---|---|---|---|
| G1 | Loop exists but live GLM behavior not verified. | [VERIFIED]/[UNVERIFIED] | “Genuine GLM-powered” claim cannot be made from mocks alone. | Add explicit gated live smoke test (never default) and document results; no live calls in this task. |
| G2 | `finish_reason` discarded; truncated/tool-call/stop/filter endings treated alike. | [VERIFIED] | Truncated content may be shown as final; unexpected endings not controlled. | Parse/store finish reason with backward-compatible `LlmResponse` construction; define handling for `stop`, `tool_calls`, `length`, `content_filter`, missing/unknown. |
| G3 | Missing/duplicate tool-call IDs synthesized/not validated; malformed entries silently dropped. | [VERIFIED] | History/result ID mismatch risk; malformed protocol not surfaced. | Validate response structure and IDs; generate session-unique IDs only if needed; return controlled protocol error/retry/fallback. |
| G4 | Tool calls per assistant response unbounded; unbounded cached thread pool per batch. | [VERIFIED] | One round can spawn many API calls/threads, bypassing intended round-level resource feel. | Add configurable per-round tool-call cap (e.g., default 8) and bounded executor; reject excess with tool error/round failure. |
| G5 | Repeated identical searches not controlled; no search cache. | [VERIFIED] | Wastes API calls and rounds; duplicate tool result often says “no matching” even though duplicates were seen. | Normalize key `(q, rows, start)` per session; return cached result with `cached:true` or controlled duplicate error without HTTP; keep different queries allowed. |
| G6 | Duplicate parallel detail requests and failed-detail retry accounting. | [VERIFIED] | Duplicate HTTP calls; failed detail can retry repeatedly without consuming budget growth. | Track pending/in-flight IDs; cache failures/attempts; enforce `MAX_DETAIL_FETCHES` across attempts or explicitly bound retries. |
| G7 | Soft/hard deadlines checked only between operations; retries/timeouts independent. | [VERIFIED] | In-flight LLM call (60 s) + retries/tool calls can exceed 90 s hard deadline. | Clamp LLM/API call timeouts to remaining budget where possible; reject/cancel tool work after deadline; use bounded futures; document best-effort cancellation limits. |
| G8 | Tool schemas/descriptions hardcode default limits. | [VERIFIED] | If `MAX_RECOMMENDATIONS` or `MAX_DETAIL_FETCHES` changes, schema misleads model or rejects valid calls (`maxItems:3`). | Build `LlmTool` catalog from `AppConfig` per agent instance; keep validation in Java. |
| G9 | `recommend` is terminal; tool result never sent to GLM; no guaranteed final assistant text. | [VERIFIED] | Target loop says result returned and loop terminates with final response; current UI may show null `assistantMessage` after recommendation. | Decide semantics (see Q3): either treat recommend as explicit terminal presentation with deterministic/final message, or round-trip its result and allow one final text turn within round budget. |
| G10 | Text-only assistant response transitions to `PRESENT` even with candidates but no `recommend`. | [VERIFIED] | Model can skip cards or end prematurely; UI may show text only. | Define final-response contract: text-only is final “no recommendations” or require recommend for cards; validate/fallback consistently. |
| G11 | Mixed control and read tool calls in one assistant message. | [VERIFIED] | `ask_user`/`recommend` can coexist with reads; all prepared/scheduled, effects order-dependent; reads may run after terminal control. | Reject or deterministically handle mixed control/read batches (e.g., only one control tool, or execute reads then control). |
| G12 | No cache/budget for `list_categories`/`get_shipping_info`; tool results repeated. | [VERIFIED] | Repeated calls waste API/context; shipping info can be called repeatedly per product. | Cache per session by category/list/shipping key; count attempts; return cached marker; keep read-only allowlist. |
| G13 | `compactRecord`/`detailRecord` omit safe M2 fields. | [VERIFIED] | LLM cannot use description, primary price, availability/variation signals; recommendation quality lower. | Add bounded, allowlisted safe fields to tool output (description truncated, primaryPrice, documented flags, normalized variant summary) without raw `Product` JSON or discount blob unless approved. |
| G14 | Unknown runtime tool errors may expose raw `e.getMessage()` to LLM; unknown argument fields ignored. | [VERIFIED] | Error sanitization not fully centralized; schema says `additionalProperties:false` but extra fields accepted. | Centralize sanitized error DTO/codes; strict schema validation or explicit allowed-field checks; never include raw exception/body/secret. |
| G15 | Excluded unique products count toward 100 cap; duplicate search result note misleading. | [VERIFIED]/[INFERRED] | Resource semantics subtle; LLM feedback can be confusing. | Preserve documented 100 cap unless product decision changes; improve notes (`already seen`, `cached`, `cap reached`, `all results excluded`) and tests. |
| G16 | Future cleanup/cancellation incomplete; `shutdownNow` without await. | [INFERRED] | Background API calls may outlive session/terminal transition. | Bounded executor per session/loop, await termination with deadline, cancel outstanding futures on terminal/deadline. |

---

## 5. Proposed target architecture

### 5.1 Design principles

- **[PROPOSED]** Preserve provider independence: `ShoppingAgent` depends only on `LlmClient`, `BasalamApi`, `CheckoutGateway`, `PaymentService`, `AppConfig`.
- **[PROPOSED]** Keep `BasalamApi` contract and `HttpBasalamApi` endpoint behavior unchanged for Milestone 3. The model chooses `q`, `rows`, `start` only; no undocumented Basalam filters or arbitrary URLs.
- **[PROPOSED]** Keep Java as the policy engine: model selects among typed tools; Java validates names/arguments, enforces allowlist, executes, sanitizes results, tracks budgets/caches, and owns termination.
- **[PROPOSED]** Keep all current limits as defaults and do not weaken them; add only bounded controls needed to close gaps (per-round tool-call cap, duplicate search cache, detail attempt/pending tracking, deadline-aware waits).
- **[PROPOSED]** Do not add Spring, database, framework, or dependency; use JDK `HttpClient`/collections/Jackson already present.

### 5.2 Proposed class-level design

| Class | Status | Proposed responsibility |
|---|---|---|
| `com.basalam.llm.LlmResponse` | Modify | Add nullable `finishReason` (or equivalent) while preserving source-compatible constructors/factories. Existing `new LlmResponse(message, usage)` continues to work with `finishReason=null`. |
| `com.basalam.llm.OpenAiCompatibleLlmClient` | Modify | Parse `choices[0].finish_reason`; validate response message/tool-call structure; reject/deduplicate malformed IDs; record protocol anomalies as `LlmException` or structured metadata; preserve unknown provider fields safely. |
| `com.basalam.llm.LlmToolCall` / `LlmMessage` / `LlmRequest` | Usually unchanged; modify only if needed | Keep current wire records. Add validation helper if not placed in client. |
| `com.basalam.agent.AgentToolCatalog` (new, package-private/public as needed) | New | Build `List<LlmTool>` from `AppConfig` (dynamic limits/descriptions), expose allowlisted names/control-vs-read classification, and own schema/allowlist constants. Replaces static `ShoppingAgent.TOOLS`. |
| `com.basalam.agent.AgentToolArguments` (new) | New | Parse JSON object and validate per-tool fields strictly: required/optional, types, bounds, Persian rules, no unexpected keys (or explicit decision to ignore), produce typed argument records/errors. Could be integrated into `ShoppingAgent` if smaller, but separate improves testability. |
| `com.basalam.agent.SessionDiscoveryState` (new) or fields in `AgentSession` | New/modify | Per-session discovery ledgers: normalized search cache `Map<SearchKey, CachedSearchResult>`, in-flight detail IDs, detail attempt counts/failures, category/shipping caches, per-round tool-call counters if not loop-local. Must be cleared by `resetForNewRequest()`. |
| `com.basalam.agent.ShoppingAgent` | Modify | Use dynamic tool catalog; enforce per-round tool-call cap and control/read batch rules; consult caches before API calls; clamp/wait with deadlines; handle finish reasons; sanitize errors; define finalization semantics; enrich safe compact/detail output. |
| `com.basalam.agent.AgentSession` | Modify | Add cache/ledger state and clear it in `resetForNewRequest()`; possibly track finalization/recommendation-ack state. Keep existing fields/API compatible. |
| `com.basalam.agent.Deadline` | Modify (small) | Add remaining-time helper (`remainingSoftMs`/`remainingHardMs` or `remainingMs(limit)`) and maybe safe wait helper; preserve existing `resume`/`pause`/`elapsedMs`/`softExpired`/`hardExpired`. |
| `com.basalam.config.AppConfig` | Modify (small) | Add configurable per-round tool-call limit (e.g. `MAX_TOOL_CALLS_PER_ROUND`, default 8) if approved; optionally no other new limits. Update `.env.example`, `Main` help, `README` when implemented. |
| `com.basalam.web.WebServer` | Usually unchanged | Existing new-session-per-request behavior already satisfies independent request isolation. Only touch if final response/session lifecycle needs explicit handling. |
| `com.basalam.basalam.HttpBasalamApi` / `BasalamApi` / `AllowList` | Unchanged by default | Search contract already supports q/rows/start and is allowlisted. Only consider timeout/deadline hooks if in-flight cancellation cannot be bounded in agent; that would be a separate reviewed change. |
| `com.basalam.model.Product` / `ProductVariant` | Usually unchanged | Source data already parsed. Agent-side compact/detail record builders add safe fields; no need to change model unless new field needed. |
| `com.basalam.checkout.*` | Unchanged | No payment/cart/order capability is exposed to GLM; checkout remains UI/confirmation-driven. |

### 5.3 Proposed target loop

```mermaid
flowchart TD
    A[User request / reply] --> B[Reset or resume session; validate input]
    B --> C{Loop guard: rounds, deadline, state}
    C -->|stop/limit| F[Deterministic final response/recommendations]
    C -->|continue| D[Build system prompt + full history + dynamic allowlisted tools]
    D --> E[LLM chat with remaining-time clamp]
    E -->|transport/protocol failure| G[Controlled sanitized failure / no unsafe retry]
    E --> H{finish reason / response shape}
    H -->|length or malformed| G
    H -->|text final| I{Valid final response?}
    H -->|tool calls| J[Validate count/IDs/names/args strictly]
    J -->|invalid| K[Append controlled tool error(s); continue if budget]
    J -->|valid| L{Allowlisted read vs control}
    L --> M[Cache/budget check; execute only safe reads; append tool result]
    L --> N[ask_user pause or recommend presentation; append result/ack]
    M --> O{Terminal/awaiting/limit?}
    N --> O
    O -->|no| C
    O -->|yes| F
    I -->|valid| F
    K --> C
    F --> P[PRESENT or FAILED]
```

### 5.4 Design decisions and rationale

- **Why keep `recommend` as a tool instead of parsing free-form recommendations?** Existing validation requires candidate IDs, fetched details, Persian reasons, and limits, and the UI consumes structured `Recommendation` records. Keeping structured control avoids inventing products/links and keeps code-side checks.
- **Why add finish reason instead of inferring from `tool_calls` presence?** Empty/truncated responses can have no calls; `length`/`content_filter` need distinct handling and observability.
- **Why validate tool IDs strictly?** Correct tool-call protocol depends on matching assistant `tool_calls[].id` with `tool` messages. Synthesizing IDs locally can mask malformed provider responses or collide across rounds.
- **Why cache searches in session rather than only global?** Session scope resets on each new independent request and preserves privacy/budget isolation. Cache key includes trimmed query, rows, and start; it prevents repeated identical calls without blocking synonym/refinement queries.
- **Why keep `is_saleable` etc. and existing filters?** Milestone 2 behavior is committed; Milestone 3 should not silently change filtering semantics or compatibility.
- **Why no `BasalamApi` change for search parameters?** The existing tool already exposes the documented `q`, `rows`, `start`; `HttpBasalamApi.searchProducts` validates them. Adding speculative filters would violate API constraints.

---

## 6. Safety and resource-limit enforcement plan

### 6.1 Credentials and network boundary

- **[VERIFIED current]** `OpenAiCompatibleLlmClient` sends `FREEMODEL_API_KEY` only in the Authorization header to the configured LLM endpoint. `HttpBasalamApi` sends `BASALAM_ACCESS_TOKEN` only in the Authorization header to allowlisted Basalam endpoints. Agent messages/tools do not include either token. `AppConfig.toString()` redacts both.
- **[PROPOSED]** Keep token-bearing code confined to HTTP clients. Never pass `AppConfig`, `HttpBasalamApi`, or raw request/response objects into tool results or model history. Never allow the model to specify URLs, HTTP methods, headers, or endpoint paths.
- **[PROPOSED]** Sanitize tool errors through a fixed error model (code + safe message) and never include raw exception messages from arbitrary runtime exceptions, provider response bodies, or tokens.
- **[VERIFIED current]** `AllowList` permits only documented buyer/read endpoints plus guarded payment path; `HttpBasalamApi.send` rejects non-allowlisted method/path before request. Agent only calls `BasalamApi` methods for search/details/categories/shipping.

### 6.2 Tool allowlisting and argument validation

- **[PROPOSED]** Maintain a single explicit allowlist of the six tool names in `AgentToolCatalog`; dispatch must reject anything else before any side effect. Validate tool calls in two layers: LLM response shape (name/id/args string) and per-tool Java argument schema.
- **[PROPOSED]** Enforce strict argument schemas matching advertised JSON schemas:
  - `search_products`: required nonblank Persian `q` ≤ 200 chars; optional integral `rows` 1..50 default 12; optional integral `start` 0..1000 default 0; reject unknown fields if `additionalProperties:false` is advertised (or change schema/behavior consistently).
  - `list_categories`: object with no fields.
  - `get_product_details` / `get_shipping_info`: positive integral `product_id`, must exist in current candidates.
  - `ask_user`: required nonblank Persian `question` ≤ 500 chars.
  - `recommend`: non-empty array 1..`config.maxRecommendations`; each item object with positive integral unique candidate `product_id`, `reason` nonblank Persian ≤ 300 chars; no unknown fields.
- **[PROPOSED]** Validate before scheduling any API future. Invalid arguments return controlled `{"error":...}` tool result and do not consume API budget (except possibly round/tool-call count).

### 6.3 Resource-limit table: current vs planned

| Control | Current | Planned Milestone 3 |
|---|---|---|
| Tool names | Six-tool switch allowlist in `ShoppingAgent.prepareTool`. | Central catalog allowlist; explicit read/control classification; same six names only. |
| Max LLM rounds | `MAX_LLM_ROUNDS=6`; checked before each LLM call. | Preserve; count every LLM request/response, including finalization if added. |
| Max tool calls per round | **None.** | Add `MAX_TOOL_CALLS_PER_ROUND` (proposed default 8) checked before preparation/scheduling; excess calls rejected or round failed with controlled message. |
| Unique products | `MAX_UNIQUE_PRODUCTS=100` in `applySearchResult`. | Preserve exactly; clarify whether excluded products count (existing behavior: yes) or seek approval before changing. Never exceed 100 API-accepted unique product IDs. |
| Compact records | `COMPACT_RECORDS_LIMIT=20` per search. | Preserve; cap total output size/truncate descriptions safely if adding fields. |
| Detail fetches | `MAX_DETAIL_FETCHES=5` unique requested IDs, with retry/parallel duplicate edge. | Preserve cap; count all attempted fetches or explicitly bound retries; prevent duplicate parallel fetch; cache successes/failures. |
| Recommendations | `MAX_RECOMMENDATIONS=3` runtime; schema hardcoded 3. | Preserve runtime validation; generate schema `maxItems` from config; require detail-fetched candidate IDs. |
| Categories | 150-node depth-1 trim; unlimited calls within rounds. | Cache result per session; return cached result on repeat; no new Basalam endpoint. |
| Shipping info | Unlimited calls within rounds, candidate-only. | Cache per product ID; candidate-only; return cached result with marker. |
| Clarifying questions | One per request (`askUserCount`). | Preserve; do not reset until new request. |
| Soft deadline | 45 s active time; checked between LLM/tool operations. | Preserve semantics; check before each LLM and each tool preparation; finish with best found when expired. |
| Hard deadline | 90 s active time; checked same points. | Preserve; clamp LLM/tool waits to remaining hard budget; cancel/ignore late results; best-effort bounded cancellation. |
| Search repeats | None; every call reaches API. | Per-session normalized search cache `(q, rows, start)`; duplicate returns cached result/controlled duplicate error without HTTP; optionally cap total search invocations. |
| Retry | LLM none; Basalam safe reads up to 3 attempts on 429/5xx/timeout/network. | Preserve no LLM retry/no payment retry; ensure Basalam retry attempts obey deadline; never retry writes/401/403/422. |
| New request isolation | WebServer creates new `AgentSession`; `startNewRequest` resets history/state. | Preserve; add all new caches/ledgers to `resetForNewRequest()` and test no cross-request leakage. |
| Commerce capability | No cart/checkout/order/payment tools; only UI-driven guarded methods. | Preserve exactly; no new write tools, no model access to `CheckoutGateway`/`PaymentService`. |

### 6.4 Privacy and product data sent to LLM

- **[VERIFIED current]** `compactRecord` (lines 828–844) sends: id, title, price_raw, price_display, rating, review_count, inventory, vendor name, category, url, image_url, preparation_days, free_shipping. `detailRecord` (lines 846–856) adds detail_loaded, saleable, can_add_to_cart, variants_stock, shipping_illegal flags, summary. `shippingJson` sends product_id, vendor_id, zone titles/IDs, free-shipping thresholds, fixed shipping-cost unknown string. `categoriesJson` sends trimmed IDs/titles. No private vendor fields (`mobile`, `address`, `sheba_*`, card, email, postal code, phone, legal data) are read into `Product` or emitted.
- **[PROPOSED]** If enriching records with M2 data:
  - Include `primaryPrice` (raw number), availability flags (`showable`, `available`, `published`, `hasVariation`, `hasSelectableVariation`) only as booleans/nullable, `description` truncated (e.g., ≤ 500–1000 chars) and labeled seller data, and a compact variant summary (id, stock, price, primaryPrice, SKU, property title/value pairs). Never send raw API JSON or raw private vendor object.
  - Keep `discount` opaque out of LLM output unless a documented/safe normalized projection is approved; do not invent discount semantics.
  - Cap total tool result bytes and strings to control context size/token use.
  - Continue treating product title/description/summary as untrusted data in system prompt (existing rule).

### 6.5 Controlled error format proposal

```json
{"error":{"code":"INVALID_ARGUMENT","message":"rows must be an integer between 1 and 50"}}
```

**[PROPOSED]** Existing `{"error":"..."}` format can be preserved for compatibility if tests depend on it; if changing, update tests and document. Either way, error messages must be generated by Java allowlisted templates and never echo raw API response bodies, HTTP headers, tokens, or arbitrary exception messages. Tool execution errors should let the model correct/continue within remaining rounds; protocol/transport failures should terminate with a sanitized user-facing failure and state `FAILED`.

---

## 7. Implementation milestones (recommended order)

### M3.0 — Protocol contract and live-gate plan (investigation/validation)

- **Files likely to change:** `reports/MILESTONE_3_ARCHITECTURE_REVIEW.md` (update status only if needed), `reports/log.md`, optionally a new gated test if approved (`src/test/java/com/basalam/llm/FreeModelLiveToolLoopTest.java`) and fixture files under `src/test/resources/fixtures/`.
- **Responsibilities:** Confirm live GLM behavior only with explicit user permission/key via existing `FreeModelConnectivityCheck`/new gated probe; capture sanitized request/response examples and finish reasons; decide unresolved questions Q1–Q5 below.
- **Expected behavior:** No default network calls; live tests skip unless explicit env gate; no Basalam live calls in this milestone.
- **Tests required:** Gated live smoke covering text response, single tool call, multi-tool response, tool result continuation, final response; skip by default; local unit tests remain offline.
- **Risks/unresolved:** Provider may reject/alter tool calls, require different IDs or finish semantics; cannot run live here. If live unavailable, implement behind configurable strictness and document as unverified.

### M3.1 — LLM response protocol hardening (`finish_reason`, IDs, malformed calls)

- **Files likely to change:** `src/main/java/com/basalam/llm/LlmResponse.java`, `OpenAiCompatibleLlmClient.java`, `LlmException.java` (if new error codes), `src/test/java/com/basalam/llm/LlmClientTest.java`, `FreeModelLlmClientTest.java`, `FreeModelToolCallingIntegrationTest.java`, fixtures.
- **Responsibilities:** Parse `finish_reason`; add backward-compatible `LlmResponse` constructor(s); validate `tool_calls` structure; preserve provider IDs; handle missing/duplicate IDs deterministically (e.g., session-unique synthesized IDs with explicit validation policy); reject/drop malformed calls with observable error; ensure `length`/`content_filter`/unknown endings are distinguishable; keep existing request serialization unchanged.
- **Expected behavior:** Existing 2-arg `LlmResponse` construction still compiles; `stop` text and `tool_calls` continue to work; truncated/malformed responses produce controlled errors rather than silent fallback; no secrets in errors.
- **Tests required:** finish reasons (`stop`, `tool_calls`, `length`, `content_filter`, missing, unknown); missing/blank/duplicate IDs; missing/blank name; non-object tool_calls entries; arguments string/object/array/missing/malformed; existing integration test remains green.
- **Risks:** Changing record canonical constructor binary compatibility; mitigate with overloads and keep fields nullable. Strict rejection may conflict with provider quirks; use configurable/graceful policy after live validation.

### M3.2 — Dynamic tool catalog and strict argument validation

- **Files likely to change:** new `src/main/java/com/basalam/agent/AgentToolCatalog.java` (or package-private equivalent), new `AgentToolArguments.java` if extracted, `ShoppingAgent.java`, `AppConfig.java` (only if adding `MAX_TOOL_CALLS_PER_ROUND` or other approved limit), `src/test/java/com/basalam/AgentSearchTest.java` or new `AgentToolCatalogTest.java`, `TestData.java`, `.env.example`, `Main.java`, `README.md` when implementation happens.
- **Responsibilities:** Replace static `TOOLS` with catalog built from `AppConfig`; keep six allowlisted names/classification; generate schema descriptions and `maxItems` from config; centralize strict per-tool argument validation; reject unknown fields consistently; ensure invalid calls never invoke API.
- **Expected behavior:** Tool JSON schemas accurately reflect configured limits; valid existing calls unchanged; invalid/extra/out-of-range args produce controlled errors; no new tools/endpoints.
- **Tests required:** configured `MAX_RECOMMENDATIONS`/`MAX_DETAIL_FETCHES` reflected in schemas and validation; unknown fields rejected/accepted per decided policy; every tool’s validation boundaries; no API call on invalid args; allowlist rejects unknown tool names.
- **Risks:** Existing tests may rely on ignored extra fields or exact schema shape; preserve compatibility intentionally and document. Config changes require docs/env updates.

### M3.3 — Session caches, repeated-search control, detail/call budgets

- **Files likely to change:** `AgentSession.java` (or new `SessionDiscoveryState.java`), `ShoppingAgent.java`, `src/test/java/com/basalam/AgentSearchTest.java`, `DeadlineAndStateTest.java` if reset behavior tested, `TestData.java`.
- **Responsibilities:** Add per-session normalized search cache and cached result envelope; suppress/return cached identical `(q,rows,start)` without HTTP; add per-round tool-call cap and bounded executor; track in-flight/pending detail IDs and attempt counts; cache failed detail attempts; cache categories/shipping; clear all in `resetForNewRequest`; improve duplicate/cap notes.
- **Expected behavior:** First search calls API and returns compact products; identical repeat returns cached result/marker without API call; different query/params calls API; max 100 unique products still enforced; max detail fetches cannot be bypassed by retries/parallel duplicates; new request has empty caches/history/budgets.
- **Tests required:** repeated identical search no API call; whitespace normalization and distinct query/params allowed; cached result flag; cap reached behavior; duplicate parallel detail only one API call; failed detail bounded retries; categories/shipping cached; reset clears caches; per-round tool-call limit rejects excess before scheduling; future cleanup on terminal/deadline.
- **Risks:** Cache memory bounded by rounds/tool-call cap; decide whether cached duplicate should return full compact result or error; ensure `FakeBasalamApi` records calls accurately; avoid changing existing candidate/seen semantics without approval.

### M3.4 — Loop termination, final response, deadlines, and sanitized errors

- **Files likely to change:** `ShoppingAgent.java`, `Deadline.java`, `AgentSession.java` (if finalization state), `src/test/java/com/basalam/AgentSearchTest.java`, `DeadlineAndStateTest.java`, `WebServerTest.java`, possibly `FakeLlmClient.java`/`TestData.java`.
- **Responsibilities:** Handle finish reasons in loop; clamp LLM/API waits to remaining deadlines; stop scheduling/executing tools after expiry; bound/cancel futures; handle mixed control/read batches; define and enforce final response semantics (recommend ack vs terminal; text-only final); centralize sanitized tool errors; preserve best-found fallback and no-padding behavior.
- **Expected behavior:** Truncated/empty/malformed model responses end in controlled failure or safe fallback per decision; deadline expiry prevents new work and yields best-found results; `recommend` produces usable final state/message; `ask_user` pauses and resumes correctly; errors contain no secrets/raw bodies.
- **Tests required:** finish_reason handling; hard deadline during slow LLM/tool/retry; no new tool call after deadline; `recommend` finalization/message behavior; text-only response behavior; mixed read+control ordering/rejection; sanitized errors for Basalam/Llm/unknown exceptions; no token/private vendor in any tool result/history; existing max-rounds/soft-deadline/no-padding tests preserved.
- **Risks:** Changing `recommend` semantics may add one LLM round or alter existing tests; choose behavior with product owner. Exact hard cancellation with synchronous JDK `HttpClient` is best-effort; document.

### M3.5 — Safe enriched product information for evaluation

- **Files likely to change:** `ShoppingAgent.java` (`compactRecord`/`detailRecord`/maybe new `variantSummary`), possibly `Product.java` helper methods only if needed (avoid model change), `src/test/java/com/basalam/AgentSearchTest.java`, `ProductModelTest.java`, fixtures.
- **Responsibilities:** Add bounded safe M2 fields to LLM tool output (e.g., primaryPrice, documented availability flags, truncated description, compact variant summary) without raw JSON/private vendor/discount blob; cap result size/truncation; update system prompt to describe fields accurately.
- **Expected behavior:** Model receives more useful product evidence while payload remains compact; existing fields preserved; seller text treated as data; no private vendor fields/tokens; no speculative discount semantics.
- **Tests required:** serialized tool JSON includes approved fields/truncation; no private vendor secrets; no raw discount unless explicitly approved; large descriptions/variants bounded; existing UI/API behavior unchanged.
- **Risks:** Context/token growth, field semantics for discount/primary price, model over-trusting seller description. Keep truncation/allowlist.

### M3.6 — Live-gated verification, documentation, and final regression

- **Files likely to change:** `reports/log.md`, `README.md` (status/results), `reports/MILESTONE_3_ARCHITECTURE_REVIEW.md` (implementation status if updated), gated test/fixture if added in M3.0; no source changes expected unless live findings require fixes.
- **Responsibilities:** Run `mvn clean test` offline; run gated live FreeModel tool-loop only with explicit permission/key; record actual provider behavior and limitations; verify no live Basalam calls/commerce operations; update docs honestly.
- **Expected behavior:** All offline tests green; live test outcome recorded without secrets; no default network side effects; no claims beyond evidence.
- **Tests required:** full suite; gated live test (skip by default); `git diff --check`.
- **Risks:** Live provider quota/rate limits/key absence; live behavior may require protocol adjustments; do not silently fall back to another model/provider.

---

## 8. Exact files likely to change

### Definitely relevant to implementation

- `src/main/java/com/basalam/agent/ShoppingAgent.java` — loop, tools, validation, caching, deadlines, finalization, tool output records.
- `src/main/java/com/basalam/agent/AgentSession.java` — new per-session ledgers/caches and reset coverage.
- `src/main/java/com/basalam/llm/OpenAiCompatibleLlmClient.java` — finish reason and tool-call response validation.
- `src/main/java/com/basalam/llm/LlmResponse.java` — carry finish reason compatibly.
- `src/main/java/com/basalam/agent/Deadline.java` — remaining-time helpers for clamping waits.
- New small classes under `src/main/java/com/basalam/agent/` (proposed `AgentToolCatalog.java`, possibly `AgentToolArguments.java` / `SessionDiscoveryState.java`).

### Conditional / small supporting changes

- `src/main/java/com/basalam/config/AppConfig.java` — only if adding `MAX_TOOL_CALLS_PER_ROUND` or approved new bounded config.
- `.env.example`, `src/main/java/com/basalam/Main.java`, `README.md` — only if config or documented behavior changes.
- `src/main/java/com/basalam/web/WebServer.java` — only if final response/session lifecycle needs adjustment; current new-session-per-request behavior already works.
- `src/main/java/com/basalam/llm/LlmException.java` — only if new protocol error codes needed.
- `src/main/java/com/basalam/model/Product.java` — likely no change; agent-side projection can use existing accessors. Avoid changing record shape unless a concrete need is approved.

### Explicitly not planned to change

- `BasalamApi.java`, `HttpBasalamApi.java`, `AllowList.java` — existing search contract/allowlist sufficient; do not add speculative filters/endpoints. Revisit only if deadline cancellation cannot be bounded in agent, as a separately reviewed change.
- `CheckoutGateway`, `ManualCheckoutGateway`, `MockCheckoutGateway`, `PaymentService`, `PaymentAttemptLog` — no Milestone 3 changes; no commerce capability to LLM.
- `pom.xml` — no new dependencies; Java 17 remains.
- Existing `reports/BASALAM_PRODUCT_SEARCH_IMPLEMENTATION_PLAN.md` and other prior plan/report files — do not rewrite.

### Tests/fixtures likely to change or be added

- `src/test/java/com/basalam/AgentSearchTest.java` and/or new `AgentToolLoopTest.java` / `AgentToolCatalogTest.java`.
- `src/test/java/com/basalam/llm/LlmClientTest.java`, `FreeModelLlmClientTest.java`, `FreeModelToolCallingIntegrationTest.java`.
- `src/test/java/com/basalam/DeadlineAndStateTest.java`, `WebServerTest.java`, `ProductModelTest.java` as needed.
- `src/test/java/com/basalam/support/FakeLlmClient.java`, `FakeBasalamApi.java`, `TestData.java`.
- Synthetic fixtures under `src/test/resources/fixtures/` if new response shapes are tested; all synthetic/offline.

---

## 9. Unresolved questions and assumptions to resolve before implementation

1. **Live FreeModel/GLM protocol validation:** Can the user provide a key/authorization to run `FreeModelConnectivityCheck` or a gated live test? What exact `finish_reason` values, tool-call IDs, parallel-call support, and `tool_choice` values does live `glm-5.3-flash` return? Until verified, treat all non-tested behavior as `[UNVERIFIED]`.
2. **Tool-call ID policy:** If provider omits/duplicates IDs, should Java synthesize session-unique IDs and continue, or fail the response as malformed? Existing behavior synthesizes per-response `call_N`; propose uniqueness validation plus deterministic synthesis only as fallback, but needs decision.
3. **`recommend` termination semantics:** Should `recommend` remain an immediate terminal presentation tool (with guaranteed deterministic/final message), or should Java send its tool result back to GLM and require/allow a final assistant text turn? This affects max rounds and existing tests.
4. **Text-only final response:** If GLM stops with text but no `recommend` while candidates exist, should the agent present text-only (current behavior), force fallback recommendations, or treat as no recommendation? Current code transitions to `PRESENT` with no cards; decide intended UX.
5. **Repeated identical search behavior:** Should a duplicate `(q,rows,start)` return cached tool output with `cached:true`, or an error telling the model to refine? Should search call count have its own cap in addition to LLM rounds/per-round cap? Proposed: cached result + optional cap.
6. **Excluded products and 100 cap:** Existing code counts excluded unique products toward 100. Preserve this exact behavior for compatibility, or change to count only candidates? Proposed: preserve unless explicitly approved.
7. **Per-round tool-call cap and new config:** Approve adding `MAX_TOOL_CALLS_PER_ROUND` (default proposed 8) and whether existing limits must remain unchanged in names/defaults. No existing limit should be weakened.
8. **Detail fetch accounting:** Should failed detail attempts consume the 5-fetch budget permanently, or allow one bounded retry? Proposed: count all attempts per product or explicitly cap retries; never allow unbounded retries via `detailRequested` loophole.
9. **Product enrichment scope:** Which M2 fields should be sent to the LLM? Proposed safe subset: `primaryPrice`, availability flags, truncated `description`, compact variant summary; exclude opaque `discount` unless normalized/approved. Confirm payload size/truncation limits.
10. **Deadline guarantee:** Is best-effort cancellation of in-flight JDK `HttpClient` calls acceptable, or must hard deadline forcibly interrupt/abort requests? Current synchronous client can exceed deadline during a single call/retry; exact guarantee may require API/timeout changes outside current plan.
11. **Malformed/truncated response handling:** For `finish_reason=length` or malformed tool calls, should the agent retry once, finish with best found, or fail? No automatic LLM retry currently exists; decide consistent policy.
12. **Live verification scope:** Confirm that any live validation for Milestone 3 may call FreeModel only, not Basalam, and must not perform cart/order/payment operations. No live call is allowed in this investigation task.

---

## 10. Current architecture facts checklist for future implementers

- **[VERIFIED]** `ShoppingAgent` is already the single orchestrator; do not add a parallel agent framework.
- **[VERIFIED]** Tool loop uses full `session.history` each round; `buildMessages` prepends a fresh system prompt and appends history (`ShoppingAgent.java:392-397`). System prompt includes current budget/limits/ask-user state (`399-423`).
- **[VERIFIED]** All six tools are advertised every round via `TOOLS` (`40`, `425-464`); `tool_choice` defaults to `"auto"` in client (`OpenAiCompatibleLlmClient.java:65-68`).
- **[VERIFIED]** `search_products` already lets GLM choose Persian query wording, `rows` 1..50, and `start` 0..1000; Java validates and calls existing `BasalamApi.searchProducts` (`ShoppingAgent.java:538-547`; `HttpBasalamApi.java:51-77`). No API contract change is needed for model-chosen searches.
- **[VERIFIED]** Read tools are scheduled async; control tools execute synchronously; one tool result is appended per call in provider order (`ShoppingAgent.java:482-503`).
- **[VERIFIED]** `recommend` is validated and transitions to `PRESENT` immediately; no further LLM round occurs (`ShoppingAgent.java:713-760`, loop `357-383`).
- **[VERIFIED]** `ask_user` pauses deadline and awaits reply; `handleUserReply` resumes with full history (`ShoppingAgent.java:93-121`, `691-707`).
- **[VERIFIED]** New request resets full history/candidates/caches/usage; WebServer creates a fresh session per `/api/request` (`AgentSession.java:58-89`; `WebServer.java:117-144`).
- **[VERIFIED]** No payment/cart/order tool exists; `buildTools` only has discovery/control tools. Payment requires UI selection/confirmation and guarded `PaymentService` path.
- **[VERIFIED]** Private vendor fields never enter `Product` (only vendor `id`/`title` parsed in `HttpBasalamApi.parseProduct`, lines 553–555); tool outputs use allowlisted maps.
- **[VERIFIED]** LLM transport has no automatic retry/model switch; Basalam safe reads retry up to `HTTP_MAX_RETRIES` with backoff, writes never retry.
- **[UNVERIFIED]** All claims about real FreeModel/GLM protocol behavior beyond local mocked tests; live validation remains a required future step.

---

## 11. Recommended immediate next step

After approval of this plan, start with **M3.1** (protocol hardening) and **M3.2** (dynamic tool catalog/strict validation), because they are independent, low-risk, and improve observability/safety without changing Basalam API behavior. In parallel or immediately after, implement **M3.3** (search cache/detail budgets/tool-call cap) and **M3.4** (deadline/final response/error sanitization). Run the existing offline test suite after each sub-milestone. Treat live GLM verification as an explicit gated step, not a default test or hidden network call.
