# Frontend F1 + F2 Report

## Implemented features

- Single-page Persian RTL shopping experience in `frontend/` using the provided logo (`frontend/Baasalaam.png`, served from `frontend/public/Baasalaam.png` at `/Baasalaam.png`).
- Minimal homepage (logo + search only), with Persian placeholder `چی برات پیدا کنم؟`, focus ring in `#ff5c35`, search icon, RTL submit button, Enter-to-submit, and empty-input validation.
- Loading state with live observable Agent activity timeline (running/completed/failed styling, subtle animations, loading indicator), plus a light recommendation skeleton.
- Final responsive product cards (3 columns on desktop for 3+ items, 2 on tablet, 1 on mobile) with lazy images, neutral image fallback, name, price, description, seller, and direct Basalam product link opening in a new tab.
- Individual `خرید این محصول` button inside every product card; each button invokes the isolated purchase handler with its own `RecommendedProduct` (product ID and product data) and shows a clear Persian "available soon" message in that card. No global purchase button, payment call, or cart call exists.
- Collapsible execution history below recommendations (closed by default, smooth expand/collapse, chronological events with timestamps, same events shown live).
- Explicit mock-mode label (`حالت نمایشی — نتایج نمونه هستند`); mock and real adapters are isolated and never mixed.
- New requests reset products, events, purchase message, and history state; duplicate submissions are prevented while a request is running.
- Responsive and keyboard-accessible layout verified at 1440px, 768px, and 375px with no horizontal overflow.

## Technology stack

- React 19 + TypeScript 7 + Vite 8
- Tailwind CSS 4 (`@tailwindcss/vite`)
- Lucide React icons
- Native Fetch API; no extra state-management or UI framework dependencies

## How to run

```bash
cd frontend
npm install
npm run dev
```

Open `http://localhost:5173`. Other scripts: `npm run typecheck`, `npm run build`, `npm run preview`.

## Mock / real API switching

Copy `frontend/.env.example` to `frontend/.env`:

```dotenv
VITE_AGENT_MODE=mock
VITE_API_BASE_URL=http://localhost:8080/api
```

- `VITE_AGENT_MODE=mock` (default when unset): isolated mock adapter (`src/services/mockAgent.ts`).
- `VITE_AGENT_MODE=real`: real Fetch adapter (`src/services/agentApi.ts`) calling `POST {VITE_API_BASE_URL}/shopping-requests` with `{ "query": string }` and expecting `{ "products": RecommendedProduct[], "events": AgentEvent[] }`.
- Only `VITE_` variables are exposed to the browser; no secrets belong in frontend env files.

## Build and verification results

- `npm run typecheck`: passed.
- `npm run build`: passed (`dist/` built successfully; ~248 KB JS / ~78 KB gzip).
- `npm run dev` verified in headless Chromium (Playwright) at desktop 1440px, tablet 768px, and mobile 375px:
  - logo loaded from `/Baasalaam.png`, `lang="fa"` and `dir="rtl"` confirmed;
  - search submission, loading state, live activity timeline, 3 mock product cards, product links (`target="_blank"`, `rel="noopener noreferrer"`), per-card purchase buttons (3 cards → 3 independent buttons identifying their own product), history expand/collapse, new-request reset, and duplicate-submit prevention all passed;
  - no console errors, page errors, failed requests, or horizontal overflow.
- Real adapter tested against a temporary local stub server: success rendering and failed-request error/history state both verified; invalid product URLs are not rendered as links.

## Known limitations / future Java HTTP integration notes

- No Java HTTP server or purchase endpoint was added or modified in this milestone.
- The future Java server should implement the agreed `POST /shopping-requests` contract (or the frontend adapter can be adjusted once finalized). If frontend and backend run on different origins, either use the Vite `/api` proxy or enable CORS for the frontend origin.
- Product `productUrl` values must be authoritative Basalam URLs (`basalam.com` / `www.basalam.com`); the frontend rejects other URLs rather than constructing them.
- Product prices should ideally be supplied as `priceLabel` (or numeric `price` in Toman) to avoid currency ambiguity.
- Events should contain only observable execution progress (no prompts, tool schemas, or private chain-of-thought). The current real adapter consumes a batch response; streaming/SSE can be added inside `agentApi.ts` later while keeping the existing hook interface.
- Purchase remains intentionally unavailable until a Java purchase endpoint exists; connect it in `src/services/purchaseApi.ts`.
