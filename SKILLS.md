# Skills demonstrated in PulseAgent

A map of the skills this project shows, with where to find each one in the code. Useful for interviews, résumés and code walkthroughs.

## Backend engineering (Java / Spring)

| Skill | Evidence |
|---|---|
| Java 21 (records, switch expressions, virtual threads, text blocks) | `backend/src/main/java/com/pulseagent/**` |
| Spring Boot 3.5, multi-module Maven build | root `pom.xml` (`backend`, `sdk`, `demo-app`) |
| REST API design, versioned public API (`/api/v1/...`), 202 + polling for long jobs | `api/InvestigationController.java`, `api/ErrorController.java` |
| SQL with JdbcTemplate, Flyway migrations, HikariCP tuning | `db/migration/V1__init.sql`, `config/DataSourceConfig.java` |
| Durable job queue on Postgres with atomic claiming and crash recovery | `investigation/InvestigationRepo.java`, `InvestigationService.java` |
| Concurrency: virtual threads, semaphores, scheduler tuning | `InvestigationService.poll()`, `tenant/UserService.java` (hash slots), `Dockerfile` |
| Writing a Spring Boot starter (auto-configuration) | `sdk/` (`PulseAgentAutoConfiguration`, `AutoConfiguration.imports`) |

## AI / LLM engineering

| Skill | Evidence |
|---|---|
| Agentic tool calling (function calling loop with step limits) | `investigation/AgentRunner.java`, `tools/ToolCatalog.java` |
| Provider-neutral LLM abstraction (Gemini REST, Anthropic Java SDK, OpenAI-compatible) | `llm/Llm.java`, `GeminiClient.java`, `AnthropicProvider.java`, `OpenAiCompatibleProvider.java` |
| RAG: chunking, embeddings, cosine similarity, feedback loop (incidents saved back) | `rag/KnowledgeBase.java`, `llm/EmbeddingService.java` |
| Structured outputs (JSON report schema) and graceful degradation | `AgentRunner.java`, offline fallback in `InvestigationService.run()` |
| Prompt-injection and data-leak hygiene (redaction before the model) | `security/Redactor.java` |

## Code intelligence

| Skill | Evidence |
|---|---|
| Stack trace → repository path resolution | `code/CodeIntel.java` (`resolvePath`) |
| GitHub REST + GraphQL (blame ranges, PRs, commits) at the deployed commit | `code/GitHubProvider.java` |
| Root-cause heuristic: newest change in a ±12-line window | `code/CodeIntel.java` |

## Observability

| Skill | Evidence |
|---|---|
| Prometheus HTTP API (PromQL, `query_range`), Loki, Tempo, Grafana APIs | `integrations/*` |
| Micrometer metrics, Grafana Cloud with `remote_write` | `demo-app/`, `scripts/dev.sh`, `prometheus/` |
| Alert-driven automation (Grafana webhook, scheduled checks, Slack) | `api/WebhookController.java`, `investigation/ScheduleService.java`, `notify/` |

## Security

| Skill | Evidence |
|---|---|
| Spring Security with a custom filter, HMAC-signed stateless sessions, CSRF defence | `security/AuthFilter.java`, `SessionTokenService.java`, `SecurityConfig.java` |
| Multi-tenant isolation, role-based access, scoped API keys (hashed) | `tenant/*`, `ApiSecurityIntegrationTest.java` |
| Encryption at rest (AES-256-GCM), bcrypt, SSRF protection | `tenant/Crypto.java`, `SettingsService.java`, `net/` |
| Secure headers (CSP, HSTS, COOP, CORP), rate limiting, audit log, secret scanning | `SecurityConfig.java`, `RateLimitFilter.java`, `.github/workflows/ci.yml` |

## Frontend

| Skill | Evidence |
|---|---|
| React 19 + TypeScript, lazy routes, error boundary, accessible components | `frontend/src/**` |
| Responsive design (phone to desktop), design tokens, light/dark themes | `frontend/src/styles/*` |
| Motion design respecting reduced motion; scroll reveal with IntersectionObserver | `styles/motion.css`, `lib/reveal.ts` |
| Embeddable widget in a closed Shadow DOM with origin-locked keys | `frontend/public/widget.js` |
| Media performance: lazy preload, caching strategy | `marketing/DemoVideo.tsx`, `config/StaticCacheConfig.java` |

## DevOps and cloud

| Skill | Evidence |
|---|---|
| Multi-stage Docker build, non-root runtime, JVM container tuning | `Dockerfile` |
| Infrastructure as config (Render blueprint), serverless Postgres (Neon) | `render.yaml`, `DEPLOY.md` |
| CI: tests, dependency audit, secret scanning; Dependabot | `.github/` |
| Running on free tiers 24/7: uptime pinging, DB-quiet idle, cache headers | PLAN.md § Operations |
| Package publishing (JitPack, Maven wrapper) | github.com/shreyas-mante/pulseagent-java-sdk |

## Testing and debugging

| Skill | Evidence |
|---|---|
| Integration tests for security and tenancy (MockMvc), unit tests | `backend/src/test/java/**` (19 tests) |
| End-to-end verification on production with a planted bug | PLAN.md § Case studies |
| Performance diagnosis by reproduction and measurement (4.8 s → 0.004 s; 3.8 s → 0.015 s) | PLAN.md § Case studies |

## Product and communication

| Skill | Evidence |
|---|---|
| Landing page copy, product tour video with voice-over | `frontend/src/marketing/*`, `/#demo` on the live site |
| Developer docs (SDK README, Integrate page, DEPLOY, SECURITY) | `README.md`, `DEPLOY.md`, `SECURITY.md`, SDK repo |
