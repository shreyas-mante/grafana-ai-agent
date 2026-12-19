# Linecause for Python

One file, no dependencies, Python 3.8+. Reports exceptions to Linecause so the AI investigator can show the
exact file, line, author and commit behind an incident.

## Install

Download the file into your project (or copy it from this folder):

```bash
curl -O https://YOUR-LINECAUSE-HOST/sdk/linecause.py
```

## Use

```python
import linecause
linecause.init(service="payment-service")   # LINECAUSE_ENDPOINT and LINECAUSE_INGEST_KEY come from the environment
```

Uncaught exceptions are reported automatically. Everything else is one line:

| Where | Add |
|---|---|
| FastAPI / Starlette | `app.add_middleware(linecause.ASGIMiddleware)` |
| Flask | `linecause.init_flask(app)` |
| Django | `MIDDLEWARE += ["linecause.DjangoMiddleware"]` (call `linecause.init(...)` in settings.py) |
| Any WSGI app | `app.wsgi_app = linecause.WSGIMiddleware(app.wsgi_app)` |
| Jobs, Celery tasks, scripts | `@linecause.capture` on the function |
| Anywhere you catch an error | `linecause.capture_exception(exc, method="POST", path="/api/pay")` |

Settings (all can be environment variables): `LINECAUSE_ENDPOINT`, `LINECAUSE_INGEST_KEY`, `LINECAUSE_SERVICE`,
`LINECAUSE_ENVIRONMENT`. The deployed commit is read from `GIT_COMMIT`, `RENDER_GIT_COMMIT`, `GITHUB_SHA`,
`HEROKU_SLUG_COMMIT`, `SOURCE_VERSION` and similar, so Linecause can show the code that was actually running.

## Behaviour you can rely on

- Never blocks or raises into your app: reports go through a bounded queue to a background thread.
- Rate limited (20 per second) and de-duplicated; dropped under pressure.
- File paths are sent relative to your project root; query strings are removed from URLs.
- `https` is required (plain `http` only for localhost). Missing settings raise `ValueError` at startup.

## Tests

```bash
python3 -m unittest discover -s tests
```
