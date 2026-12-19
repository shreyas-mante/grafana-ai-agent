"""Linecause error reporting for Python 3.8+. One file, no dependencies.

    import linecause
    linecause.init(service="payment-service")          # reads LINECAUSE_ENDPOINT and LINECAUSE_INGEST_KEY

    linecause.capture_exception(exc, method="POST", path="/api/pay")   # anywhere you catch an error

Uncaught exceptions are reported automatically. For web frameworks:

    app.add_middleware(linecause.ASGIMiddleware)            # FastAPI, Starlette, Quart ...
    app.wsgi_app = linecause.WSGIMiddleware(app.wsgi_app)   # any WSGI app
    linecause.init_flask(app)                               # Flask (its handlers swallow exceptions)
    MIDDLEWARE += ["linecause.DjangoMiddleware"]            # Django

Reporting never blocks or raises into your application: reports go through a small bounded queue to a
background thread, are rate limited, and are dropped under pressure.
"""
from __future__ import annotations

import atexit
import functools
import json
import logging
import os
import queue
import re
import sys
import threading
import time
import traceback
import urllib.request
from typing import Any, Callable, Dict, List, Optional

__version__ = "0.1.0"
__all__ = ["init", "capture_exception", "capture", "flush", "install_excepthook",
           "ASGIMiddleware", "WSGIMiddleware", "DjangoMiddleware", "init_flask"]

log = logging.getLogger("linecause")

_MAX_PER_SECOND = 20
_MAX_FRAMES = 60
_COMMIT_VARS = ("LINECAUSE_COMMIT_SHA", "GIT_COMMIT", "GIT_COMMIT_SHA", "SOURCE_VERSION", "RENDER_GIT_COMMIT",
                "VERCEL_GIT_COMMIT_SHA", "HEROKU_SLUG_COMMIT", "GITHUB_SHA", "CI_COMMIT_SHA", "COMMIT_SHA")

_cfg: Optional[Dict[str, Any]] = None
_queue: "queue.Queue[bytes]" = queue.Queue(maxsize=200)
_worker: Optional[threading.Thread] = None
_lock = threading.Lock()
_recent: Dict[str, int] = {}
_window = [0, 0]  # [second, count]
_prev_excepthook = None
_prev_thread_hook = None


def init(endpoint: Optional[str] = None, ingest_key: Optional[str] = None, service: Optional[str] = None,
         environment: Optional[str] = None, commit_sha: Optional[str] = None, app_root: Optional[str] = None,
         capture_uncaught: bool = True, timeout: float = 5.0) -> None:
    """Configure Linecause. Raises ValueError on a missing or unsafe setting, so mistakes show up at startup."""
    global _cfg
    endpoint = (endpoint or os.environ.get("LINECAUSE_ENDPOINT") or "").strip().rstrip("/")
    ingest_key = ingest_key or os.environ.get("LINECAUSE_INGEST_KEY") or ""
    service = service or os.environ.get("LINECAUSE_SERVICE") or ""
    if not endpoint:
        raise ValueError("Linecause: set endpoint= or LINECAUSE_ENDPOINT, e.g. https://your-linecause-host")
    if not ingest_key:
        raise ValueError("Linecause: set ingest_key= or LINECAUSE_INGEST_KEY (create an ingest key in Linecause under Settings > API keys)")
    local = re.match(r"^http://(localhost|127\.0\.0\.1|\[::1\])(:\d+)?$", endpoint)
    if not endpoint.startswith("https://") and not local:
        raise ValueError("Linecause: the endpoint must use https (http is allowed only for localhost)")
    service = re.sub(r"[^A-Za-z0-9._-]", "-", service).strip("-")[:100]
    if not service:
        raise ValueError("Linecause: set service= or LINECAUSE_SERVICE, e.g. payment-service")
    sha = commit_sha or next((os.environ[v] for v in _COMMIT_VARS if os.environ.get(v)), "")
    sha = sha.lower() if re.fullmatch(r"[0-9a-fA-F]{7,40}", sha or "") else ""
    env = environment or os.environ.get("LINECAUSE_ENVIRONMENT") or os.environ.get("APP_ENV") or os.environ.get("ENV") or ""
    env = re.sub(r"[^A-Za-z0-9._-]", "-", env)[:50]
    _cfg = {"url": endpoint + "/api/v1/errors", "key": ingest_key, "service": service, "environment": env, "sha": sha,
            "root": os.path.abspath(app_root or os.getcwd()), "timeout": timeout}
    _start_worker()
    if capture_uncaught:
        install_excepthook()


def capture_exception(exc: Optional[BaseException] = None, method: Optional[str] = None, path: Optional[str] = None) -> None:
    """Report an exception (default: the one being handled). Never raises."""
    try:
        if _cfg is None:
            return
        exc = exc if exc is not None else sys.exc_info()[1]
        if exc is None or not _allow(exc):
            return
        body = json.dumps(_build(exc, method, path)).encode("utf-8")
        _queue.put_nowait(body)
    except Exception:  # queue full, bad input, anything: the host application must not be affected
        pass


def capture(fn: Callable) -> Callable:
    """Decorator for jobs and scripts: report any exception, then re-raise it."""
    @functools.wraps(fn)
    def wrapper(*args, **kwargs):
        try:
            return fn(*args, **kwargs)
        except Exception as e:
            capture_exception(e)
            raise
    return wrapper


def flush(timeout: float = 2.0) -> None:
    """Wait (briefly) for queued reports to be sent, e.g. before a short-lived process exits."""
    deadline = time.time() + timeout
    while _queue.unfinished_tasks and time.time() < deadline:
        time.sleep(0.02)


def install_excepthook() -> None:
    """Report uncaught exceptions (main thread and other threads), then run the previous hook."""
    global _prev_excepthook, _prev_thread_hook
    if _prev_excepthook is not None:
        return
    _prev_excepthook = sys.excepthook

    def hook(etype, value, tb):
        capture_exception(value)
        _prev_excepthook(etype, value, tb)

    sys.excepthook = hook
    if hasattr(threading, "excepthook"):
        _prev_thread_hook = threading.excepthook

        def thread_hook(args):
            if args.exc_value is not None:
                capture_exception(args.exc_value)
            _prev_thread_hook(args)

        threading.excepthook = thread_hook
    atexit.register(flush)


# ---------------------------------------------------------------- building the event

_FILE_OK = re.compile(r"[^\w ./\\@+~$:()\[\]-]")
_FN_OK = re.compile(r"[^\w$<>.@*:+/()#,\[\]& -]")
_CLASS_OK = re.compile(r"[^\w.$:*<>/@+-]")


def _rel(filename: str) -> str:
    p = os.path.abspath(filename) if os.path.isabs(filename) or os.path.exists(filename) else filename
    root = _cfg["root"] if _cfg else ""
    if root and p.startswith(root + os.sep):
        p = p[len(root) + 1:]
    return _FILE_OK.sub("_", p.replace("\\", "/"))[:300]


def _type_name(exc: BaseException) -> str:
    t = type(exc)
    name = t.__qualname__ if t.__module__ in ("builtins", "__main__") else t.__module__ + "." + t.__qualname__
    return _CLASS_OK.sub("_", name)[:300] or "Exception"


def _build(exc: BaseException, method: Optional[str], path: Optional[str]) -> Dict[str, Any]:
    frames: List[Dict[str, Any]] = []
    for fs in reversed(traceback.extract_tb(exc.__traceback__)):  # innermost first, like Java stack traces
        if fs.filename.startswith("<"):  # <frozen ...>, <string>, <stdin>
            continue
        frames.append({"methodName": _FN_OK.sub("_", fs.name)[:300], "fileName": _rel(fs.filename), "lineNumber": fs.lineno or 0})
        if len(frames) >= _MAX_FRAMES:
            break
    causes, seen, nxt = [], {id(exc)}, exc.__cause__ or (None if exc.__suppress_context__ else exc.__context__)
    while nxt is not None and id(nxt) not in seen and len(causes) < 5:
        seen.add(id(nxt))
        causes.append({"exceptionClass": _type_name(nxt), "message": str(nxt)[:1000]})
        nxt = nxt.__cause__ or (None if nxt.__suppress_context__ else nxt.__context__)
    body: Dict[str, Any] = {"service": _cfg["service"], "language": "python", "exceptionClass": _type_name(exc),
                            "message": str(exc)[:2000], "frames": frames, "causes": causes}
    if _cfg["environment"]:
        body["environment"] = _cfg["environment"]
    if _cfg["sha"]:
        body["commitSha"] = _cfg["sha"]
    if method and re.fullmatch(r"[A-Z]{1,10}", method):
        body["httpMethod"] = method
    if path:
        body["path"] = path.split("?")[0][:300]
    return body


def _allow(exc: BaseException) -> bool:
    """Rate limit and de-duplicate: the same error from the same place at most once per second."""
    tb = exc.__traceback__
    last = traceback.extract_tb(tb)[-1] if tb else None
    key = _type_name(exc) + "@" + (f"{last.filename}:{last.lineno}" if last else "")
    sec = int(time.time())
    with _lock:
        if _recent.get(key) == sec:
            return False
        _recent[key] = sec
        if len(_recent) > 1000:
            _recent.clear()
        if _window[0] != sec:
            _window[0], _window[1] = sec, 0
        _window[1] += 1
        return _window[1] <= _MAX_PER_SECOND


# ---------------------------------------------------------------- sending

def _start_worker() -> None:
    global _worker
    if _worker is not None and _worker.is_alive():
        return
    _worker = threading.Thread(target=_run, name="linecause-reporter", daemon=True)
    _worker.start()


def _run() -> None:
    while True:
        body = _queue.get()
        try:
            cfg = _cfg
            if cfg is not None:
                req = urllib.request.Request(cfg["url"], data=body, method="POST",
                                             headers={"Content-Type": "application/json", "X-API-Key": cfg["key"],
                                                      "User-Agent": "linecause-python/" + __version__})
                with urllib.request.urlopen(req, timeout=cfg["timeout"]) as res:
                    res.read()
        except Exception as e:  # never let a reporting problem reach the application
            log.debug("Linecause report failed: %s", type(e).__name__)
        finally:
            _queue.task_done()


# ---------------------------------------------------------------- frameworks

class ASGIMiddleware:
    """FastAPI / Starlette / Quart: reports unhandled exceptions (HTTP 500s), then re-raises them."""

    def __init__(self, app):
        self.app = app

    async def __call__(self, scope, receive, send):
        if scope.get("type") != "http":
            return await self.app(scope, receive, send)
        try:
            return await self.app(scope, receive, send)
        except Exception as e:
            route = scope.get("route")
            capture_exception(e, scope.get("method"), getattr(route, "path", None) or scope.get("path"))
            raise


class WSGIMiddleware:
    """Any WSGI application (Flask without its error handlers, Bottle, Pyramid, Gunicorn apps ...)."""

    def __init__(self, app):
        self.app = app

    def __call__(self, environ, start_response):
        try:
            return self.app(environ, start_response)
        except Exception as e:
            capture_exception(e, environ.get("REQUEST_METHOD"), environ.get("PATH_INFO"))
            raise


class DjangoMiddleware:
    """Add 'linecause.DjangoMiddleware' to MIDDLEWARE (after calling linecause.init in settings.py)."""

    def __init__(self, get_response):
        self.get_response = get_response

    def __call__(self, request):
        return self.get_response(request)

    def process_exception(self, request, exception):
        match = getattr(request, "resolver_match", None)
        capture_exception(exception, request.method, getattr(match, "route", None) or request.path)
        return None


def init_flask(app) -> None:
    """Flask turns errors into 500 pages itself, so listen to its signal instead of wrapping the app."""
    from flask import got_request_exception, request

    def on_error(sender, exception, **extra):
        rule = getattr(request, "url_rule", None)
        capture_exception(exception, request.method, rule.rule if rule is not None else request.path)

    got_request_exception.connect(on_error, app)
