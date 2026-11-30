# PulseAgent: project plan

AI incident investigator for teams running Prometheus and Grafana. When an API fails, PulseAgent finds the exact line of code, the author and commit that changed it, the metric evidence and similar past incidents, and proposes a fix.

- Live: https://pulseagent-a2ch.onrender.com (demo video at `/#demo`)
- SDK: https://github.com/shreyas-mante/pulseagent-java-sdk (JitPack `com.github.shreyas-mante:pulseagent-java-sdk:v0.1.1`)
- Owner: Shreyas Mante, Founder & Lead Developer

## 1. Goals

| Goal | How it is met |
|---|---|
| Find the root cause of a failing API automatically | SDK reports exceptions; a new error group starts an AI investigation by itself |
| Point at the exact code | Stack frames + deployed commit → GitHub file at that commit → git blame per line |
| Explain with evidence | Agent queries Prometheus, Loki, Tempo, Grafana, recent commits and the knowledge base |
| Learn from history | RAG over runbooks and past incidents; every finished investigation becomes an incident doc |
| Other teams can integrate | Spring Boot SDK, REST API, embeddable chat widget, Grafana alert webhook |
| Zero cost | Render (app) + Neon (Postgres) + Grafana Cloud (metrics) + Gemini free tier + UptimeRobot |
| Secure by default | Read-only tools, encrypted secrets, hashed keys, tenant isolation, SSRF guard, human-approved actions |

## 2. Architecture

```
App + PulseAgent SDK ──POST /api/v1/errors──▶ PulseAgent (Spring Boot, one jar, serves the React UI)
                                                 │ error grouping → investigation row (QUEUED) in Postgres
                                                 ▼
                                      Job poller → AgentRunner (LLM tool-calling loop)
             ┌───────────────┬───────────────┬────┴──────────┬──────────────┬─────────────┐
       Prometheus       GitHub REST +     Knowledge base   Loki / Tempo    Grafana      Recent commits
       query_range      GraphQL blame     (RAG, cosine)    logs / traces   dashboards
                                                 ▼
                       Report (title, cause, confidence, file:line, author, commit, next steps)
                       → UI, REST API, Slack, follow-up chat, approval-gated actions
```

Modules: `backend/` (API + agent), `frontend/` (React, bundled into the jar), `sdk/` (Spring Boot starter), `demo-app/` (payment service with a planted bug), `knowledge/` (seed runbooks and incidents), `prometheus/` (local config).

## 3. API flow (one failing request, end to end)

1. **SDK → PulseAgent:** `POST /api/v1/errors` with `X-API-Key: <ingest key>`, body = service, commitSha, exceptionClass, message, http method/path, stack frames. Response `202` with `errorId` and, for a new group, `investigationId`.
2. **Investigation queued:** row with status `QUEUED`; the poller claims it atomically (`UPDATE … WHERE status='QUEUED'`) and runs it on a virtual thread.
3. **LLM loop:** `POST …/models/{model}:generateContent` with system prompt, history and tool declarations. The model returns `functionCall`s; PulseAgent runs the tool and sends the result back, up to a step limit.
4. **Code tools:** GitHub REST `GET /repos/{o}/{n}/git/trees/{sha}?recursive=1` (resolve path), `GET …/contents/{path}?ref={sha}` (file at the deployed commit), GraphQL `blame(path)` (line ranges → commit, author, date). Window = frame line ± 12; newest commit in the window is surfaced.
5. **Metric tools:** Prometheus `GET /api/v1/query_range` and `/api/v1/label/__name__/values`; results summarized as baseline → recent before reaching the model.
6. **Report:** structured JSON saved on the investigation; read with `GET /api/v1/investigations/{id}`.

## 4. Delivered (phases)

| Phase | Scope | Status |
|---|---|---|
| 1. Core | Spring Boot API, error ingest + grouping, AI agent with tools, code blame, RAG | Done |
| 2. Product | Multi-tenant workspaces, users, invites, roles, scoped API keys, settings with encrypted secrets | Done |
| 3. Integrations | Prometheus, Loki, Tempo, Grafana, GitHub, Slack, Grafana webhook, scheduled checks, widget | Done |
| 4. UI | Landing page, app (overview, investigations, errors, knowledge, schedules, actions, integrate, settings), responsive, animations, Contact section | Done |
| 5. Production | Docker, Render blueprint, Neon, Grafana Cloud, CI (tests, npm audit, gitleaks), Dependabot | Done |
| 6. Reliability | AI-outage fallback, auto-investigation, DB-quiet idle, virtual-thread fix, 24/7 uptime pinger, static caching | Done |
| 7. Distribution | Public SDK on JitPack, install docs on Integrate page, demo video with voice-over | Done |

## 5. Case studies (what went wrong, how it was caught, the fix)

| Problem | How it was caught | Fix |
|---|---|---|
| Blame pointed at an old commit: the crash line (`pool.acquire()`, line 18) was unchanged; the real change moved a slow gateway call to line 20 | End-to-end run against a planted bug with a known answer (commit `5aef153`) | Blame the whole ±12-line window and surface the newest change |
| Errors recorded but never investigated | E2E test on production: 64 errors, 0 investigations | `ErrorController` starts an investigation per new group (deduplicated 30 min), regression test added |
| Instance restarted during logins (no error logs) | Render "health check failed" + reproduced locally with 1 CPU: health 4.8 s under 12 logins | Virtual-thread scheduler parallelism 4, max 2 concurrent bcrypt hashes → 0.004 s |
| Postgres never idle (poll every 1 s) would exhaust Neon free hours | Code review before enabling the 24/7 pinger | Poll only when work is queued (30-min safety net), scheduler sleeps until next due, no idle pooled connections |
| Gemini 404 (retired model) and 503 (overloaded) failed investigations | Test-connection error codes; E2E test | Offline-analysis fallback; model probe; clearer error messages |
| Gemini calls hung with no error | Pending request + silent logs + timing | Fixed-length HTTP/1.1 requests with a hard deadline |
| Demo video took 3.8 s to start | Measured click-to-play in the browser | Preload header near viewport, buffer on hover, cache headers → 0.015 s |

## 6. Roadmap

| Priority | Item | Why |
|---|---|---|
| High | Correlate deploy time with error onset in the cause ranking | Strengthens "newest change" beyond recency |
| High | Diff-aware analysis (e.g. network call moved inside a lock/pool) | Catches known anti-patterns directly |
| High | pgvector for the knowledge base | Scale RAG beyond in-memory per-workspace indexes |
| Medium | License for the public SDK (e.g. Apache-2.0) | Teams need explicit permission to use it |
| Medium | Offline mode should skip tools for integrations that are not connected | Avoids red "Unknown tool" steps |
| Medium | Separate frontend/backend repos, frontend on a CDN | Faster landing page worldwide |
| Medium | SDKs for Node.js and Python | Integrations beyond Java |
| Low | Maven Central release of the SDK | No extra repository line for users |
| Low | Paid Render instance or second region | Removes free-tier limits |

## 7. Operations

- Deploy: push to `main` → Render auto-deploys (~3 min). Check: `curl https://pulseagent-a2ch.onrender.com/api/health`.
- Uptime: UptimeRobot pings `/api/health` every 5 min (Google login, shreyas.mante@gmail.com).
- Metrics: Grafana Cloud stack `silvercricket3142` (ap-south-1); read token in app settings, write token only in local `.env.local`.
- Secrets: never committed; production secrets live in Render env vars and encrypted workspace settings.
