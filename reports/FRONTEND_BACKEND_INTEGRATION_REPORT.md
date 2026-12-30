# Frontend–Backend Integration Report

**Date:** 2026-12-30  
**Scope:** Connect the existing React frontend to the existing Java 17 backend search/recommendation flow. Purchasing remains disabled and out of scope.

---

## 1. What Was Implemented

- Replaced the placeholder real-mode contract (`POST /shopping-requests {query}`) with the actual backend lifecycle:
  1. `POST /api/request` with `{ "text": "<query>" }`
  2. Poll `GET /api/state?sessionId=...` until a terminal search state.
- Made **real mode the default**. Mock mode is explicit development-only (`VITE_AGENT_MODE=mock` while running Vite in dev) and is excluded from the production build.
- Added no automatic fallback from real to mock. Backend/network failures produce a clear Persian error.
- Mapped real backend recommendations into the existing `RecommendedProduct` UI model.
- Mapped real backend `progress` strings into the existing timeline/activity UI as progress entries are received during polling.
- Added sequential polling with abort/timeout handling, bounded transient network retries, stale-request protection, and cleanup when a new request starts or the component unmounts.
- Updated `.env.example`, Vite proxy comment, and frontend README for the actual configuration.
- Kept the existing UI design, components, per-product purchase buttons, and placeholder purchase behavior intact.

No Java backend endpoint, model, LLM, Basalam, checkout, or payment code was changed.

---

## 2. Files Changed

### Backend files changed

| File | Change |
|---|---|
| **None** | Existing `WebServer` already provides UTF-8 JSON, request validation/limits, the required routes, and same-origin compatibility through the Vite proxy. No backend change was necessary. |

### Frontend files changed

| File | Change |
|---|---|
| `frontend/src/services/agentApi.ts` | Implemented real backend start/poll adapter, progress-to-event mapping, recommendation/price/URL mapping, error/timeout/abort handling, and explicit dev-only mock selection. |
| `frontend/src/hooks/useShoppingAgent.ts` | New requests now abort/supersede older in-flight requests; request-id guards prevent stale results from overwriting newer ones. |
| `frontend/.env.example` | Defaults changed to `VITE_AGENT_MODE=real` and `VITE_API_BASE_URL=/api`; documents proxy and production-origin guidance. |
| `frontend/vite.config.ts` | Updated proxy comment only; existing `/api` → `http://127.0.0.1:8080` proxy retained. |
| `frontend/README.md` | Updated setup, configuration, actual API lifecycle, product/price mapping, mock isolation, and purchase-disabled notes. |

### Report files

| File | Change |
|---|---|
| `reports/FRONTEND_BACKEND_INTEGRATION_REPORT.md` | Created (this report). |
| `reports/FRONTEND_BACKEND_INTEGRATION_MASTER_PLAN.md` | Added an implementation-status update at the top; historical audit retained. |

No dependency, `package.json`, Java, test, or unrelated report files were modified. No `.env` or secret was added to Git.

---

## 3. Final Request Lifecycle

```
User submits query in React
        │
        ▼
POST /api/request
{ "text": "<trimmed query>" }
        │
        ▼
{ "sessionId": "...", "state": "UNDERSTAND" }
        │
        ▼
Poll GET /api/state?sessionId=... every 600 ms (sequential, no overlap)
        │
        ├─ emit newly observed progress[] entries to onEvent → live timeline
        ├─ state PRESENT + busy=false → map recommendations → completed UI
        ├─ state FAILED or error present → throw sanitized Persian error
        ├─ awaitingUser=true → throw explicit Persian clarification error (Phase 1)
        └─ timeout after 120 s / abort / HTTP error / repeated network failure → error
```

- The start response is never treated as containing products.
- Polling stops on completion, failure, timeout, abort, or component unmount/new request.
- A new request aborts the previous controller and increments the request id, so an older response cannot overwrite newer UI state.

---

## 4. API Contract Used

### Start request

```http
POST /api/request
Content-Type: application/json
Accept: application/json

{ "text": "خرید هدیه‌ مادر با ۵۰۰ هزار تومان" }
```

Response:

```json
{ "sessionId": "uuid", "state": "UNDERSTAND" }
```

### Poll state

```http
GET /api/state?sessionId=<url-encoded sessionId>
Accept: application/json
Cache-Control: no-store
```

The response is the existing backend `ShoppingAgent.view(session)` JSON. The adapter validates and uses:

- `state`: `UNDERSTAND`, `SEARCH_LOOP`, `PRESENT`, `FAILED` (and treats unexpected non-search states as an explicit error)
- `busy`
- `progress`: `string[]`
- `awaitingUser`, `assistantMessage`
- `error`
- `recommendations`

### Error handling

- Start HTTP errors use backend `{error}`/`{message}` when present.
- A proxy/backend 5xx without a JSON message is shown as the Persian connection error.
- `GET /api/state` 404 is shown as session missing/expired.
- Polling retries transient network failures up to 3 consecutive times, then fails with a Persian connection error.
- Client-side timeout is 120 s (longer than the backend default 90 s hard search deadline).
- Aborting on unmount/new request rejects with `AbortError`; backend work is not cancelled server-side.

No new backend endpoint, SSE, WebSocket, or polling library was introduced.

---

## 5. Product Mapping

| Frontend `RecommendedProduct` field | Backend `recommendations[]` source | Rule |
|---|---|---|
| `id` | `id` | Converted to string. |
| `name` | `title` | Required non-empty title; invalid entries skipped. |
| `description` | `summary` | Mapped when non-empty; backend may return `null`. |
| `priceLabel` | `priceDisplay` | Preferred when present and not `"نامشخص"`. |
| `priceLabel` fallback | `priceRaw` | Only if no usable `priceDisplay`: explicit Rial→Toman conversion (`priceRaw / 10`) with Persian digits and ` تومان`. |
| `price` | — | Intentionally not mapped from raw Rial; avoids displaying Rial as Toman. |
| `imageUrl` | `imageUrl` | Mapped when non-empty. |
| `productUrl` | `productUrl` | Kept only if `isBasalamProductUrl` accepts it; otherwise `''`. Never constructed or repaired. |
| `sellerName` | `vendor` | Mapped when non-empty. |

Price behavior was explicitly tested:

- `priceDisplay: "5,000,000 ریال"` → displayed as `5,000,000 ریال` (no second conversion).
- `priceDisplay: "نامشخص"` + `priceRaw: 500000` → `۵۰٬۰۰۰ تومان`.
- Invalid/non-Basalam URLs become empty; the card shows “لینک محصول در دسترس نیست”.

---

## 6. Progress and Event Mapping

The backend exposes only Persian `progress: string[]` (max 100, oldest evicted), with no event IDs, timestamps, statuses, or tool events.

Implementation:

- Each poll compares the previous `progress` snapshot with the current one.
- Newly appended messages are emitted immediately through `onEvent` with stable IDs `${sessionId}-progress-${n}`.
- The diff handles the backend's 100-entry oldest-first eviction by matching overlapping suffix/prefix content, avoiding duplicate emissions.
- Each event uses:
  - `type: "progress"`
  - `message`: exact backend progress string
  - `status: "completed"` (the backend has already logged the progress entry)
  - `timestamp`: actual client observation time when the entry was first received, explicitly marked in `metadata.timestampSource = "client-observation"`
  - `metadata`: `{ source: "backend-progress", sessionId, progressIndex, backendIndex, timestampSource }`
- No fake search/tool calls, chain-of-thought, or fabricated progress messages are generated.
- On terminal failure, the hook appends the existing failed timeline event; the backend error is displayed in the alert.
- No SSE/WebSocket was added.

### Clarification limitation

If the backend sets `awaitingUser=true`, the adapter emits progress received so far and stops with a clear Persian error containing the backend question. Reply UI using `POST /api/reply` was not implemented in this milestone.

---

## 7. Configuration Instructions

`frontend/.env.example` now documents:

```dotenv
VITE_AGENT_MODE=real
VITE_API_BASE_URL=/api
```

| Variable | Behavior |
|---|---|
| `VITE_AGENT_MODE` | Default `real`. Mock is honored only in Vite dev when explicitly set to `mock`; production builds always use the real adapter and exclude the mock chunk. |
| `VITE_API_BASE_URL` | Default `/api`, forwarded by the Vite dev proxy to `http://127.0.0.1:8080`. |

- Do not use an absolute cross-origin URL such as `http://localhost:8080/api` from the browser: the backend has no CORS/OPTIONS support and binds to loopback.
- Production/preview must serve the built frontend and backend behind the same origin/reverse proxy, or separately introduce an approved deployment change.
- Only `VITE_` variables reach the browser. Keep `FREEMODEL_API_KEY`, `BASALAM_ACCESS_TOKEN`, and all other secrets in backend `.env`/environment only.

---

## 8. How to Run Backend and Frontend Locally

1. Configure root `.env` (copy from `.env.example`) with valid `FREEMODEL_API_KEY` and `BASALAM_ACCESS_TOKEN` (or approved LLM provider settings).
2. Start the backend from the project root:

```bash
mvn -q compile exec:java
```

3. Start the frontend:

```bash
cd frontend
npm install
npm run dev
```

4. Open `http://localhost:5173`.
5. Vite forwards same-origin `/api/*` requests to `http://127.0.0.1:8080`.

For explicit mock UI testing only, run Vite dev with `VITE_AGENT_MODE=mock` in the environment/`.env`.

---

## 9. Tests Executed and Results

### Automated/offline checks

| Check | Result |
|---|---|
| `mvn test` | **PASS** — 328 tests run, 0 failures, 0 errors, 2 skipped (gated live tests `BasalamLiveAuthTest`, `FreeModelLiveConnectivityTest`). |
| `cd frontend && npm run typecheck` | **PASS**. |
| `cd frontend && npm run build` | **PASS** — production assets: `index-*.js` ~248 kB, `index-*.css` ~24 kB, `index.html`; **no mock chunk emitted**. |
| Adapter assertions (temporary Node scripts over bundled `agentApi.ts`) | **PASS** — progress append/eviction/duplicate handling, Rial→Toman fallback, `priceDisplay` preference, product field mapping, invalid URL rejection, default real mode, completed polling with incremental progress, `FAILED` error propagation, `awaitingUser` explicit error, 404/500 handling, and transient poll-network recovery. |
| Backend HTTP smoke tests | **PASS** — `GET /` 200 UTF-8 HTML; unknown session 404 JSON; empty/invalid request 400 JSON; unknown route 404 JSON. |

### Live acceptance tests

Live tests were executed against the local backend with the configured real FreeModel and Basalam credentials, not mock data. Recommendations vary between LLM runs.

| Acceptance query | Direct backend probe | Browser through Vite proxy |
|---|---|---|
| `خرید هدیه‌ مادر با ۵۰۰ هزار تومان` | **PASS** — 3 real recommendations, ~32.8 s, real progress messages. | **PASS** — 3 cards rendered, ~41.0 s, 68 state polls, prices labeled in `ریال` (e.g. `5,000,000 ریال`, `623,200 ریال`, `3,490,000 ریال`), valid Basalam links, real progress timeline, no mock badge. |
| `هدیه‌ای برای پدرِ اهل کوه، تا یک میلیون تومان` | **PASS** — 3 real recommendations, ~41.9 s, real progress messages. | **PASS** — 3 cards rendered, ~29.9 s, 50 state polls, prices labeled in `ریال` (e.g. `7,900,000 ریال`, `7,800,000 ریال`, `4,490,000 ریال`), valid Basalam links, real progress timeline, no mock badge. |

Browser network checks for both queries confirmed:

- `POST /api/request` sent with JSON body `{"text": "..."}`.
- Repeated `GET /api/state?sessionId=...` polling.
- No `/shopping-requests` call.
- No mock module loaded.
- No calls to `/api/select`, `/api/refresh-checkout`, `/api/confirm`, or `/api/verify`.
- Clicking a product's “خرید این محصول” showed the placeholder notice “امکان خرید این محصول به‌زودی فعال می‌شود…” and made no purchase request.

### Additional behavior checks

| Check | Result |
|---|---|
| Second sequential request | **PASS** — previous cards cleared immediately and replaced with the second query's real results; no stale products shown. |
| Concurrent supersede (explicit dev mock mode) | **PASS** — second request aborted the first, only second query's products rendered, no API calls. |
| Backend unavailable | **PASS** — clear Persian connection error displayed, failed timeline event shown, no products shown, no mock fallback, no mock module loaded. |
| Explicit dev mock mode | **PASS** — mock badge displayed, mock products rendered, no `/api/*` requests, mock chunk loaded only in that mode. |
| Responsive sanity | **PASS** — no horizontal overflow at 390 px mobile and 1280 px desktop widths. |
| Existing frontend design | Preserved: RTL Persian layout, Basalam logo, colors/typography, cards, activity timeline, history, and per-product purchase buttons unchanged. |

---

## 10. Known Limitations

1. **Clarification reply UI is not implemented.** Requests that trigger backend `ask_user`/`awaitingUser` end with an explicit Persian error containing the question; they cannot be continued from this UI yet.
2. **Progress events are derived from backend strings.** Timestamps are real client observation times (not server event times); there are no structured tool-level event types/statuses because the backend does not expose them.
3. **Client abort does not cancel backend execution.** Stopping polling/unmounting stops browser requests, but the Java agent continues until completion/deadline.
4. **Sessions are in-memory.** Backend restart or opportunistic cleanup can lose a session; the adapter surfaces the 404 error.
5. **Deployment topology is local/same-origin.** Backend serves only the legacy UI and has no CORS; the React production build needs same-origin serving/reverse proxy.
6. **Descriptions depend on backend `summary`.** In live runs the backend returned `summary: null` for recommendations, so cards displayed no description even though the final assistant message contained more text.
7. **Real recommendations display Rial labels.** Mock products used Toman-style labels; real data intentionally preserves backend `priceDisplay` in `ریال`.
8. **`BASALAM_PRICE_UNIT` configuration vs hardcoded RIAL in `view()`** remains as discovered in the audit; not changed in this milestone.

---

## 11. Purchase Boundary Confirmation

Purchasing remains disabled:

- `frontend/src/services/purchaseApi.ts` is unchanged: `PURCHASE_AVAILABLE = false`, `purchaseProduct()` returns the unavailable placeholder message.
- Per-product “خرید این محصول” buttons remain; no global purchase button was added.
- No frontend code calls `/api/select`, `/api/refresh-checkout`, `/api/confirm`, or `/api/verify`.
- No order was created, no payment was initiated, no purchase was simulated.
- Real payment settings were not enabled or exposed to the browser.

---

## 12. Git Discipline

- No commit was made.
- No `.env` or secret file was added to Git.
- Changed tracked files are limited to the five frontend files listed in Section 2.
- Report files created/updated are listed in Section 2; unrelated reports were not modified.
