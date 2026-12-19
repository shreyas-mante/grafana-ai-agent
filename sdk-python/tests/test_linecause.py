import asyncio
import json
import os
import sys
import threading
import unittest
from http.server import BaseHTTPRequestHandler, HTTPServer

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import linecause  # noqa: E402


class Collector(BaseHTTPRequestHandler):
    events = []
    keys = []

    def do_POST(self):
        body = self.rfile.read(int(self.headers["Content-Length"]))
        Collector.events.append(json.loads(body))
        Collector.keys.append(self.headers.get("X-API-Key"))
        self.send_response(202)
        self.end_headers()
        self.wfile.write(b"{}")

    def log_message(self, *a):
        pass


def boom():
    raise ValueError("connection to server timed out")


def middle():
    try:
        boom()
    except ValueError as e:
        raise RuntimeError("could not create order") from e


class LinecauseTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server = HTTPServer(("127.0.0.1", 0), Collector)
        threading.Thread(target=cls.server.serve_forever, daemon=True).start()
        cls.url = "http://127.0.0.1:%d" % cls.server.server_port

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()

    def setUp(self):
        Collector.events.clear()
        Collector.keys.clear()
        linecause._recent.clear()
        linecause._window[:] = [0, 0]
        linecause.init(endpoint=self.url, ingest_key="pa_ingest_test", service="shop api", environment="production",
                       commit_sha="489BB416076EDAE4C3FF3BFE3CADB76BBF5FC2DC", app_root=os.path.dirname(__file__), capture_uncaught=False)

    def sent(self):
        linecause.flush(3)
        return Collector.events

    def test_event_matches_the_linecause_format(self):
        try:
            middle()
        except RuntimeError as e:
            linecause.capture_exception(e, "POST", "/api/orders?token=secret")
        (ev,) = self.sent()
        self.assertEqual(ev["service"], "shop-api")
        self.assertEqual(ev["language"], "python")
        self.assertEqual(ev["exceptionClass"], "RuntimeError")
        self.assertEqual(ev["httpMethod"], "POST")
        self.assertEqual(ev["path"], "/api/orders")          # query strings never leave the app
        self.assertEqual(ev["commitSha"], "489bb416076edae4c3ff3bfe3cadb76bbf5fc2dc")
        self.assertEqual(ev["causes"], [{"exceptionClass": "ValueError", "message": "connection to server timed out"}])
        self.assertEqual(Collector.keys, ["pa_ingest_test"])

    def test_frames_are_innermost_first_with_project_relative_paths(self):
        try:
            middle()
        except RuntimeError as e:
            linecause.capture_exception(e)
        (ev,) = self.sent()
        top = ev["frames"][0]
        self.assertEqual(top["methodName"], "middle")
        self.assertEqual(top["fileName"], "test_linecause.py")   # relative to app_root
        self.assertGreater(top["lineNumber"], 0)

    def test_no_active_exception_and_not_initialised_are_harmless(self):
        linecause.capture_exception()                             # nothing is being handled
        self.assertEqual(self.sent(), [])
        saved, linecause._cfg = linecause._cfg, None
        try:
            linecause.capture_exception(ValueError("x"))
        finally:
            linecause._cfg = saved
        self.assertEqual(self.sent(), [])

    def test_duplicates_in_the_same_second_are_dropped_and_rate_is_limited(self):
        errs = []
        for _ in range(3):
            try:
                boom()
            except ValueError as e:
                errs.append(e)
        for e in errs:
            linecause.capture_exception(e)
        self.assertEqual(len(self.sent()), 1)
        Collector.events.clear()
        linecause._window[:] = [0, 0]
        for i in range(60):
            linecause.capture_exception(type("E%d" % i, (Exception,), {})("x"))
        self.assertLessEqual(len(self.sent()), linecause._MAX_PER_SECOND)

    def test_unsafe_or_missing_settings_fail_loudly_at_startup(self):
        with self.assertRaises(ValueError):
            linecause.init(endpoint="http://example.com", ingest_key="k", service="s")   # plain http to a remote host
        with self.assertRaises(ValueError):
            linecause.init(endpoint="https://x.example.com", ingest_key="", service="s")
        with self.assertRaises(ValueError):
            linecause.init(endpoint="https://x.example.com", ingest_key="k", service="")

    def test_asgi_middleware_reports_and_reraises(self):
        async def app(scope, receive, send):
            raise KeyError("missing")

        async def run():
            mw = linecause.ASGIMiddleware(app)
            with self.assertRaises(KeyError):
                await mw({"type": "http", "method": "GET", "path": "/cart/42"}, None, None)

        asyncio.run(run())
        (ev,) = self.sent()
        self.assertEqual((ev["exceptionClass"], ev["httpMethod"], ev["path"]), ("KeyError", "GET", "/cart/42"))

    def test_wsgi_middleware_reports_and_reraises(self):
        def app(environ, start_response):
            raise ZeroDivisionError("division by zero")

        with self.assertRaises(ZeroDivisionError):
            linecause.WSGIMiddleware(app)({"REQUEST_METHOD": "POST", "PATH_INFO": "/pay"}, None)
        (ev,) = self.sent()
        self.assertEqual((ev["exceptionClass"], ev["httpMethod"], ev["path"]), ("ZeroDivisionError", "POST", "/pay"))

    def test_capture_decorator_reports_and_reraises(self):
        @linecause.capture
        def job():
            boom()

        with self.assertRaises(ValueError):
            job()
        self.assertEqual(len(self.sent()), 1)

    def test_reporting_survives_an_unreachable_server(self):
        linecause.init(endpoint="http://127.0.0.1:9", ingest_key="k", service="s", capture_uncaught=False, timeout=0.5)
        try:
            boom()
        except ValueError as e:
            linecause.capture_exception(e)       # must not raise or hang
        linecause.flush(2)


if __name__ == "__main__":
    unittest.main()
