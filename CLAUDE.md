# CLAUDE.md

Guidance for AI coding assistants working in this repository. Read PLAN.md for the product, architecture and roadmap.

## What this is

PulseAgent: multi-tenant AI incident investigator. Spring Boot 3.5 / Java 21 backend with an LLM tool-calling agent, React 19 + Vite frontend bundled into the backend jar, a Spring Boot starter SDK, and a demo payment service with a planted bug.

## Layout

| Path | Contents |
|---|---|
| `backend/src/main/java/com/pulseagent/` | `api/` controllers · `investigation/` queue, AgentRunner, OfflineInvestigator, schedules · `llm/` Gemini, Anthropic, OpenAI-compatible providers · `tools/` ToolCatalog · `code/` GitHub + local git, blame · `rag/` KnowledgeBase · `integrations/` Prometheus, Loki, Tempo, Grafana · `security/` AuthFilter, sessions, rate limit, CORS, Redactor · `tenant/` workspaces, users, keys, encrypted settings · `config/` datasource, static caching |
| `backend/src/main/resources/db/migration/` | Flyway migrations (`V1__init.sql`). Never edit an applied migration; add `V2__…` |
| `frontend/src/` | `pages/app/*` app screens · `marketing/` landing, demo video · `components/` · `styles/` (tokens, base, components, app, landing, motion) |
| `sdk/` | Spring Boot starter. Published copy: github.com/shreyas-mante/pulseagent-java-sdk. Keep both in sync |
| `sdk-node/`, `sdk-python/` | One-file, dependency-free SDKs with tests (`node --test test.js`, `python3 -m unittest discover -s tests`). After editing, run `scripts/sync-sdks.sh`: it copies them to `frontend/public/sdk/`, served as text by `SdkController` at `/sdk/linecause.{py,js,d.ts}` |
| `demo-app/` | payment-service; `PaymentService.java` line 20 is the planted bug (commit `5aef153`) |
| `scripts/` | `dev.sh` (local stack), `stop.sh`, `chaos.sh on|off`, `gen-keys.sh`, `gen-prod-keys.sh` |

## Commands

```bash
# Full local stack: Prometheus, backend on :8080, demo app on :8081 (SKIP_BUILD=1 to reuse jars)
scripts/dev.sh
# Break / fix the demo app
scripts/chaos.sh on
scripts/chaos.sh off
# Backend build + all tests
mvn -q -B verify
# Frontend: type-check + build into backend/src/main/resources/static
cd frontend && npm run build
# Frontend dev server with /api proxied to :8080
cd frontend && npm run dev
```

After `mvn package/verify`, restart the running local backend: the jar was replaced underneath it.

## Rules

- **Secrets:** never read, print or commit `.env.local` / `.env.production` or any token. Check key names or lengths only. Load secrets from the env file inside a subshell and pass them to commands without echoing.
- **Security model is load-bearing:** every query is scoped by `workspace_id`; API keys are stored as SHA-256 hashes with scopes `admin|ingest|widget`; workspace secrets are AES-256-GCM encrypted; outbound URLs go through the SSRF guard (`OutboundGuard`); agent tools are read-only and actions need human approval. Do not weaken these. Add an integration test for any auth or tenancy change (`ApiSecurityIntegrationTest`).
- **Public demo:** `ws_demo` is rebuilt at startup by `demo/DemoService` from `resources/demo/investigation.json`. `POST /api/auth/demo` issues a `kind=demo` session; `AuthFilter` rejects every non-GET request from it. Keep it read-only and never give it platform-admin, AI or outbound access (`APP_DEMO=false` turns it off).
- **Any language:** error events are language-neutral (`ErrorEventRequest`): JVM frames use `className`+`fileName`, every other language sends a file path in `fileName`. `CodeIntel.resolve` maps a path to a repo file by its trailing segments and never guesses between files with the same name; `ErrorStore.appFrames` skips dependency folders and applies Java prefixes only to Java frames and `folder/` prefixes only to path frames. `MetricConventions` picks golden-signal queries per metrics library (Micrometer, OpenTelemetry, prom-client, Flask, FastAPI, Django, Go ...). Add a unit test when you add a convention.
- **Deploy Guard:** CI posts `/api/v1/deploys` (ingest key); `deploy/DeployService` checks each deploy at +4, +9 and +15 minutes (poller sleeps until the next check is due). `DeployGuard` compares the median 5xx rate and latency of the 20 minutes before with the time since, using `MetricConventions` queries, and counts new repeating SDK errors. Thresholds are deliberately conservative (`errorRateWorse`, `latencyWorse`); change them only with a test. A bad deploy starts a `deploy` investigation and alerts Slack.
- **Fix pull requests:** `fixpr/FixPrService` turns `report.suggestedFix.diff` into a GitHub pull request only when an owner clicks (`POST /api/investigations/{id}/fix-pr`, owner-only in `SecurityConfig`). `DiffApplier` locates hunks by content (AI diffs have wrong line numbers) and refuses ambiguous or non-matching hunks, new/deleted files, `.github/`, `.git/`, `.env*`/key files, odd path characters, more than 5 files or 400 lines. It applies the diff before creating the branch, deletes the branch if committing fails, never merges, and never names the commit author in the PR text. `DemoFixAppliesTest` keeps the demo's diff applicable to the real demo-app code.
- **Database:** JdbcTemplate, no JPA. Postgres in production, H2 (PostgreSQL mode) locally and in tests; write SQL that runs on both. Avoid reserved words such as `value` as column names.
- **Keep the app DB-quiet when idle:** no per-second polling. The job poller only queries when work is pending; the scheduler sleeps until the next due schedule. Neon's free compute hours depend on this.
- **Virtual threads:** enabled. Do not run long CPU-bound work in bulk on request threads; bcrypt is capped at 2 concurrent hashes. The container sets `jdk.virtualThreadScheduler.parallelism=4` because the production instance has 0.1 CPU.
- **LLM calls:** go through `Llm.Provider`. Handle provider outages: `LlmException` falls back to the offline investigator. Never put API keys in URLs or logs.
- **Frontend:** strict CSP (`default-src 'self'`), so no inline scripts, external fonts or CDNs. Icons are local SVGs. Keep layouts responsive (check 375px), use `minmax(0, 1fr)` in grids, respect `prefers-reduced-motion`.
- **Static caching:** `/assets/**` is immutable for a year (hashed names); `/media/**` for a day; everything else is `no-store`.

## Deploy

Push to `main` → Render auto-deploys from `render.yaml` + `Dockerfile` (~3 min). Verify with `curl https://pulseagent-a2ch.onrender.com/api/health`. Large binaries: `git config http.postBuffer 157286400` is set for this repo.

## Workflow expectations

- Run `mvn -q -B verify` and `npm run build` before pushing; all tests must pass.
- Verify behaviour end to end (break the demo app, check the investigation) rather than trusting unit tests alone.
- Commit messages: imperative summary line, a short body explaining why.
