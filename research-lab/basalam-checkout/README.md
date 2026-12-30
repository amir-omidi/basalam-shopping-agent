# Basalam Checkout Research Lab (Disposable)

This directory is an **isolated, disposable research lab** for investigating three Basalam marketplace stages:

1. Add a product to the basket via Basalam's internal website API (`/web/v1/order/*`).
2. Turn the basket into a real payable invoice.
3. Pay an invoice with the buyer's Basalam wallet and verify a finalized order.

It is **not production code** and is not imported by, wired into, or dependent on the production backend/frontend. Deleting this directory (`research-lab/basalam-checkout/`) removes every experimental file and dependency.

## What is and is not allowed

- Default mode is `mock`: all requests go only to a local `127.0.0.1` mock HTTP server.
- `RESEARCH_MODE=live-read-only` allows **only HTTP GET** requests to the explicit host allowlist in `config/endpoints.json` (`services.basalam.com`, `order-stage-1.basalam.com`, `openapi.basalam.com`).
- **Hard safety guard:** in `live-read-only`, every live `POST`, `PUT`, `PATCH`, and `DELETE` is rejected before any network call. There is no flag or environment variable that disables this guard. No live-write mode exists.
- No automatic retries are implemented at all; state-changing methods are never retried. Redirects are never followed automatically (`redirect: "manual"` and 3xx responses throw `REDIRECT_BLOCKED`).
- Credentials are read from environment variables only. `Authorization`, `Cookie`, `Set-Cookie`, CSRF, token, secret, password, and API-key fields are redacted in logs and result records. The lab never prints or persists provided credentials.
- No auth/CAPTCHA/rate-limit/anti-bot bypass is implemented. No browser cookies are copied into production or into this repository.
- No real payment, wallet debit, Spend Credit, basket/address/shipping/factor/invoice mutation was performed against Basalam. All state-changing tests ran against the local mock server.

## Requirements

- Node.js 22 or newer (uses built-in `fetch`, `node:test`, `node:http`; zero external dependencies).
- No `npm install` is needed.

## Run the mock lab

From this directory:

```powershell
cd research-lab/basalam-checkout
npm test
npm run research:mock
```

`npm test` runs the `node:test` suite against an ephemeral local mock server.
`npm run research:mock` runs a deterministic end-to-end mock scenario and writes:

- `results/mock-research-results.json` — sanitized request/response records and summary outcomes.

If you invoke the runner with no `RESEARCH_MODE`, it defaults to `mock`.

## Optional: authorized live read-only checks

Live checks were **not** executed for this report because no credentials were available and credentials must not be extracted or copied from a browser. Only use this mode with a token/session you are explicitly authorized to use and only for read-only GET endpoints.

Set environment variables in your shell (do not commit a `.env` file; `.env.example` is a template and is never loaded automatically):

```powershell
$env:RESEARCH_MODE = "live-read-only"
$env:BASALAM_BEARER_TOKEN = "<your authorized token>"
# Optional, only if your authorized session requires it:
# $env:BASALAM_COOKIE = "<authorized cookie header>"
# $env:BASALAM_CSRF_TOKEN = "<only if required>"
node src/run-research.js
```

- Without credentials, the runner makes **zero** network requests and writes a skipped marker to `results/live-read-only-results.json`.
- The runner attempts only GET operations. It never calls `POST /v1/users/{id}/balance` even though that endpoint is semantically read-only, because the hard guard blocks every live POST.
- `results/live-*.json` is ignored by `.gitignore`.

## Layout

```text
research-lab/basalam-checkout/
├── README.md
├── package.json
├── .env.example
├── .gitignore
├── config/endpoints.json                 # allowlist + endpoint metadata + source references
├── src/common/http-client.js             # allowlist, timeout, hard guard, redirect/retry policy, redaction
├── src/common/auth.js                    # env-only credential readers; never logs values
├── src/common/logger.js                  # recursive redaction + result writer
├── src/common/official-api.js            # official GET helpers + order verification field inspector
├── src/basket/basket-research.js         # Track A wrappers and comparisons
├── src/invoice/invoice-research.js       # Track B factor/invoice wrappers and distinctions
├── src/payment/payment-research.js       # Track C drivers, payload builder, wallet/Spend Credit contracts
├── src/mock/mock-server.js               # local synthetic HTTP mock server (only loopback)
├── src/run-research.js                   # mock runner + live-read-only runner
├── fixtures/                             # synthetic JSON fixtures (no real account data)
├── tests/lab.test.js                     # node:test suite
├── results/mock-research-results.json    # generated sanitized mock evidence
└── reports/CHECKOUT_EXPERIMENT_REPORT.md # full research report
```

## Delete the lab

From the repository root:

```powershell
Remove-Item -Recurse -Force research-lab/basalam-checkout
```

No production source, configuration, tests, dependencies, or allowlists need to be changed to remove it. No production code imports anything from this directory.

## Evidence labels used in the report

- `VERIFIED FACT` — supported by an official document/schema or deterministic local test artifact.
- `SOURCE OBSERVATION` — read directly from downloaded public frontend bundles or official SDK code; not proof of live server behavior.
- `MOCK TEST RESULT` — observed against the local synthetic mock server in this lab.
- `LIVE READ-ONLY RESULT` — would require an authenticated GET run; none was executed here.
- `INFERENCE` — reasoned conclusion that is not directly proven.
- `UNVERIFIED` — not tested or not documented; includes all live state-changing behavior and all live payment behavior.
