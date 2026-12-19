# Linecause for Node.js

One file, no dependencies, Node.js 18+. Includes TypeScript types. Reports errors to Linecause so the AI
investigator can show the exact file, line, author and commit behind an incident.

## Install

Download the files into your project (or copy them from this folder):

```bash
curl -O https://YOUR-LINECAUSE-HOST/sdk/linecause.js
curl -O https://YOUR-LINECAUSE-HOST/sdk/linecause.d.ts    # optional, for TypeScript
```

## Use

```js
const linecause = require('./linecause');
linecause.init({ service: 'payment-service' });   // LINECAUSE_ENDPOINT and LINECAUSE_INGEST_KEY come from the environment
```

Uncaught exceptions are reported automatically (Node still exits as usual). Everything else is one line:

| Where | Add |
|---|---|
| Express | `app.use(linecause.expressErrorHandler())` after your routes |
| Fastify | `app.addHook('onError', linecause.fastifyHook())` |
| Koa | `app.use(linecause.koaMiddleware())` before your routes |
| Next.js (15+) | `export const onRequestError = linecause.nextOnRequestError` in `instrumentation.js` |
| AWS Lambda, cron jobs, queue workers | `exports.handler = linecause.wrap(handler)` |
| Anywhere you catch an error | `linecause.captureException(err, { method: 'POST', path: '/api/pay' })` |

Settings (all can be environment variables): `LINECAUSE_ENDPOINT`, `LINECAUSE_INGEST_KEY`, `LINECAUSE_SERVICE`,
`LINECAUSE_ENVIRONMENT`. The deployed commit is read from `GIT_COMMIT`, `RENDER_GIT_COMMIT`,
`VERCEL_GIT_COMMIT_SHA`, `GITHUB_SHA`, `HEROKU_SLUG_COMMIT` and similar.

**TypeScript or bundled code:** run Node with `--enable-source-maps` so stack traces point at your `.ts` files
with exact line numbers. Without it Linecause still maps `dist/foo.js` to `src/foo.ts`, but the line can be approximate.

## Behaviour you can rely on

- Never blocks or throws into your app: reports are sent in the background and dropped under pressure.
- Rate limited (20 per second) and de-duplicated.
- File paths are sent relative to your project root; query strings are removed from URLs; Express/Fastify report the route pattern (`/orders/:id`), not the customer's id.
- `https` is required (plain `http` only for localhost). Missing settings throw at startup.

## Tests

```bash
node --test test.js
```
