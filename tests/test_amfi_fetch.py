"""Tests for the fail-closed fetcher (issue #39) and rolling refresh (issue #29).

All HTTP tests run against a localhost threaded stub server; no internet.
"""

import os
import threading
import unittest
from datetime import date, timedelta
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch

import requests

import amfi.amfi_fetch as fetch_mod
from amfi.amfi_fetch import FetchReport, build_session, fetch_range, main

PLAN_HDR = ("Scheme Code;Scheme Name;Plan;Option;ISIN Div Payout/ISIN Growth;"
            "ISIN Div Reinvestment;Net Asset Value;Date")
CAT = "Open Ended Schemes ( Equity Scheme - Multi Cap Fund )"
AMC = "Test Mutual Fund"


def nav_body(day_token, nav="10.0", code=148921, name="Test Fund"):
    text = (PLAN_HDR + "\n\n" + CAT + "\n\n\n" + AMC + "\n"
            f"{code};{name};Direct Plan;Growth;INF1;;{nav};{day_token}\n")
    return text.encode()


def url_path(day_token):
    return "/DownloadNAVHistoryReport_Po.aspx?frmdt=" + day_token


def token(day: date) -> str:
    months = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep",
              "Oct", "Nov", "Dec"]
    return f"{day.day:02d}-{months[day.month - 1]}-{day.year:04d}"


class StubAmfiServer:
    """Threaded localhost stand-in for portal.amfiindia.com."""

    def __init__(self, routes):
        # routes: {path: (status, body) | [(status, body, headers), ...]}
        outer = self

        class Handler(BaseHTTPRequestHandler):
            def do_GET(self):
                with outer.lock:
                    outer.requests.append(self.path)
                    route = outer.routes.get(self.path)
                    if isinstance(route, list):
                        item = route.pop(0) if route else None
                    else:
                        item = route
                if item is None:
                    status, body, headers = 404, b"not found", {}
                elif len(item) == 3:
                    status, body, headers = item
                else:
                    status, body, headers = item[0], item[1], {}
                self.send_response(status)
                for key, value in headers.items():
                    self.send_header(key, value)
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

            def log_message(self, *args):
                pass

        self.lock = threading.Lock()
        self.requests = []
        self.routes = dict(routes)
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()

    @property
    def url(self):
        return "http://127.0.0.1:%d" % self.server.server_address[1]

    @property
    def base(self):
        """Drop-in BASE_URL override including the AMFI path."""
        return self.url + "/DownloadNAVHistoryReport_Po.aspx"

    def request_count(self, path):
        with self.lock:
            return self.requests.count(path)

    def close(self):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(timeout=5)


def no_sleep(seconds):
    pass


class FetchTestBase(unittest.TestCase):
    def setUp(self):
        self.tmp = TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.data = Path(self.tmp.name) / "data"

    def put(self, day: date, body: bytes):
        path = self.data / f"{day.year:04d}" / f"{day.month:02d}" / f"{day.day:02d}.csv"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(body)
        return path


class TestFetchMissingDays(FetchTestBase):
    def test_missing_day_fetched_and_written_with_original_bytes(self):
        day = date(2026, 12, 21)
        body = nav_body("21-Dec-2026")
        server = StubAmfiServer({url_path("21-Dec-2026"): (200, body)})
        self.addCleanup(server.close)
        # seed an older CSV so rolling mode has a baseline
        older = date(2026, 12, 20)
        self.put(older, nav_body("20-Dec-2026"))
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(None, day, data_dir=self.data,
                                 refresh_days=1, sleep_fn=no_sleep)
        self.assertEqual(report.written, [day])
        self.assertEqual(report.failed, [])
        path = self.data / "2026" / "12" / "21.csv"
        self.assertEqual(path.read_bytes(), body)  # original validated payload

    def test_url_uses_zero_padded_english_month(self):
        day = date(2006, 4, 1)
        server = StubAmfiServer({url_path("01-Apr-2006"): (200, nav_body("01-Apr-2006"))})
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            fetch_range(day, day, data_dir=self.data, sleep_fn=no_sleep)
        self.assertEqual(server.requests, [url_path("01-Apr-2006")])

    def test_non_200_fails_and_never_writes(self):
        day = date(2026, 12, 21)
        server = StubAmfiServer({url_path(token(day)): (404, b"nope")})
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(day, day, data_dir=self.data, sleep_fn=no_sleep)
        self.assertEqual(report.failed, [day])
        self.assertFalse((self.data / "2026" / "12" / "21.csv").exists())

    def test_403_is_terminal_single_request(self):
        day = date(2026, 12, 21)
        server = StubAmfiServer({url_path(token(day)): (403, b"forbidden")})
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(day, day, data_dir=self.data, sleep_fn=no_sleep)
        self.assertEqual(report.failed, [day])
        self.assertEqual(server.request_count(url_path(token(day))), 1)

    def test_server_errors_retried_then_success(self):
        day = date(2026, 12, 21)
        path = url_path(token(day))
        server = StubAmfiServer({path: [(500, b"err", {}),
                                        (502, b"err", {}),
                                        (200, nav_body(token(day)), {})]})
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(day, day, data_dir=self.data, sleep_fn=no_sleep)
        self.assertEqual(report.written, [day])
        self.assertEqual(server.request_count(path), 3)

    def test_429_with_retry_after_zero_retries(self):
        day = date(2026, 12, 21)
        path = url_path(token(day))
        server = StubAmfiServer({path: [(429, b"slow", {"Retry-After": "0"}),
                                        (200, nav_body(token(day)), {})]})
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(day, day, data_dir=self.data, sleep_fn=no_sleep)
        self.assertEqual(report.written, [day])
        self.assertEqual(server.request_count(path), 2)

    def test_uppercase_html_rejected(self):
        day = date(2026, 12, 21)
        body = b"<HTML><HEAD><TITLE>Error</TITLE></HEAD><BODY>x</BODY></HTML>\n"
        server = StubAmfiServer({url_path(token(day)): (200, body)})
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(day, day, data_dir=self.data, sleep_fn=no_sleep)
        self.assertEqual(report.failed, [day])
        self.assertFalse((self.data / "2026" / "12" / "21.csv").exists())

    def test_lowercase_html_rejected(self):
        day = date(2026, 12, 21)
        body = b"<html><body>maintenance</body></html>\n"
        server = StubAmfiServer({url_path(token(day)): (200, body)})
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(day, day, data_dir=self.data, sleep_fn=no_sleep)
        self.assertEqual(report.failed, [day])

    def test_bad_header_rejected(self):
        day = date(2026, 12, 21)
        server = StubAmfiServer({url_path(token(day)): (200, b"garbage\n1;2;3\n")})
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(day, day, data_dir=self.data, sleep_fn=no_sleep)
        self.assertEqual(report.failed, [day])

    def test_wrong_date_response_rejected(self):
        day = date(2026, 12, 21)
        server = StubAmfiServer({url_path(token(day)): (200, nav_body("20-Dec-2026"))})
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(day, day, data_dir=self.data, sleep_fn=no_sleep)
        self.assertEqual(report.failed, [day])
        self.assertFalse((self.data / "2026" / "12" / "21.csv").exists())

    def test_all_invalid_nav_response_rejected(self):
        day = date(2026, 12, 21)
        body = nav_body(token(day), nav="N.A.")
        server = StubAmfiServer({url_path(token(day)): (200, body)})
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(day, day, data_dir=self.data, sleep_fn=no_sleep)
        self.assertEqual(report.failed, [day])

    def test_empty_body_rejected(self):
        day = date(2026, 12, 21)
        server = StubAmfiServer({url_path(token(day)): (200, b"")})
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(day, day, data_dir=self.data, sleep_fn=no_sleep)
        self.assertEqual(report.failed, [day])

    def test_timeout_config_passed_and_timeout_fails_day(self):
        day = date(2026, 12, 21)
        recorded = {}

        class FakeSession:
            def get(self, url, timeout=None, **kwargs):
                recorded["timeout"] = timeout
                raise requests.exceptions.Timeout("timed out")

            def close(self):
                recorded["closed"] = True

        fake = FakeSession()
        report = fetch_range(day, day, data_dir=self.data, session=fake,
                             sleep_fn=no_sleep)
        self.assertEqual(report.failed, [day])
        self.assertEqual(recorded["timeout"], (10, 30))
        # injected sessions are not owned: never closed by the fetcher
        self.assertNotIn("closed", recorded)

    def test_owned_session_is_closed(self):
        day = date(2026, 12, 21)
        closed = {"v": False}
        real_build = fetch_mod.build_session

        def build():
            session = real_build()
            original_close = session.close

            def close():
                closed["v"] = True
                original_close()

            session.close = close
            return session

        body = nav_body(token(day))
        server = StubAmfiServer({url_path(token(day)): (200, body)})
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base), \
                patch.object(fetch_mod, "build_session", build):
            report = fetch_range(day, day, data_dir=self.data, sleep_fn=no_sleep)
        self.assertEqual(report.written, [day])
        self.assertTrue(closed["v"])

    def test_sleep_between_requests_but_not_skips(self):
        start = date(2026, 12, 20)
        end = date(2026, 12, 21)
        server = StubAmfiServer({
            url_path(token(start)): (200, nav_body(token(start))),
            url_path(token(end)): (200, nav_body(token(end))),
        })
        self.addCleanup(server.close)
        sleeps = []
        with patch.object(fetch_mod, "BASE_URL", server.base):
            fetch_range(start, end, data_dir=self.data,
                        sleep_fn=sleeps.append)
        self.assertEqual(len(sleeps), 1)  # 2 requests -> 1 sleep between

    def test_sleep_applied_even_after_failed_request(self):
        # a transport exception on day 1 must not remove the delay before
        # day 2's request: the delay applies between attempted requests
        start, end = date(2026, 12, 20), date(2026, 12, 21)
        events = []

        class TimeoutSession:
            def get(self, url, timeout=None, **kwargs):
                events.append("req")
                raise requests.exceptions.Timeout("boom")

            def close(self):
                pass

        report = fetch_range(start, end, data_dir=self.data,
                             session=TimeoutSession(),
                             sleep_fn=lambda s: events.append("sleep"))
        self.assertEqual(report.failed, [start, end])
        self.assertEqual(events, ["req", "sleep", "req"])

    def test_sleep_not_applied_for_skipped_dates_between_attempts(self):
        start, mid, end = (date(2026, 12, 20), date(2026, 12, 21),
                           date(2026, 12, 22))
        self.put(mid, nav_body(token(mid)))  # existing: skipped without sleep
        events = []

        class TimeoutSession:
            def get(self, url, timeout=None, **kwargs):
                events.append("req")
                raise requests.exceptions.Timeout("boom")

            def close(self):
                pass

        report = fetch_range(start, end, data_dir=self.data,
                             session=TimeoutSession(),
                             sleep_fn=lambda s: events.append("sleep"))
        self.assertEqual(report.failed, [start, end])
        self.assertEqual(report.skipped, [mid])
        self.assertEqual(events, ["req", "sleep", "req"])


class TestExistingDayRefresh(FetchTestBase):
    def test_wrong_date_existing_file_fails_without_network(self):
        day = date(2026, 12, 21)
        original = nav_body("20-Dec-2026")  # content for the wrong date
        path = self.put(day, original)
        server = StubAmfiServer({url_path(token(day)): (200, nav_body(token(day)))})
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(day, day, data_dir=self.data,
                                 refresh_existing=True, sleep_fn=no_sleep)
        self.assertEqual(report.failed, [day])
        self.assertEqual(path.read_bytes(), original)  # untouched
        self.assertEqual(server.requests, [])          # no network request

    def test_malformed_existing_file_fails_without_network(self):
        day = date(2026, 12, 21)
        original = b"junk;junk;junk\n"
        path = self.put(day, original)
        server = StubAmfiServer({url_path(token(day)): (200, nav_body(token(day)))})
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(day, day, data_dir=self.data,
                                 refresh_existing=True, sleep_fn=no_sleep)
        self.assertEqual(report.failed, [day])
        self.assertEqual(path.read_bytes(), original)
        self.assertEqual(server.requests, [])

    def test_refresh_merge_replacement_writes_merged_file(self):
        day = date(2026, 12, 21)
        original = nav_body(token(day), nav="10.0")
        path = self.put(day, original)
        server = StubAmfiServer({url_path(token(day)): (200, nav_body(token(day), nav="11.0"))})
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(day, day, data_dir=self.data,
                                 refresh_existing=True, sleep_fn=no_sleep)
        self.assertEqual(report.updated, [day])
        self.assertIn(b";11.0;21-Dec-2026", path.read_bytes())
        self.assertIn(b";10.0;21-Dec-2026", path.read_bytes())  # prefix preserved

    def test_refresh_unchanged_writes_nothing(self):
        day = date(2026, 12, 21)
        original = nav_body(token(day), nav="10.0")
        path = self.put(day, original)
        before = path.read_bytes()
        mtime = path.stat().st_mtime_ns
        server = StubAmfiServer({url_path(token(day)): (200, original)})
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(day, day, data_dir=self.data,
                                 refresh_existing=True, sleep_fn=no_sleep)
        self.assertEqual(report.unchanged, [day])
        self.assertEqual(path.read_bytes(), before)
        self.assertEqual(path.stat().st_mtime_ns, mtime)

    def test_atomic_failure_preserves_file_and_cleans_temp(self):
        day = date(2026, 12, 21)
        original = nav_body(token(day), nav="10.0")
        path = self.put(day, original)
        server = StubAmfiServer({url_path(token(day)): (200, nav_body(token(day), nav="11.0"))})
        self.addCleanup(server.close)
        real_replace = os.replace

        def failing_replace(src, dst, *args, **kwargs):
            raise OSError("replace blocked")

        with patch.object(fetch_mod, "BASE_URL", server.base), \
                patch.object(fetch_mod.os, "replace", failing_replace):
            report = fetch_range(day, day, data_dir=self.data,
                                 refresh_existing=True, sleep_fn=no_sleep)
        self.assertEqual(report.failed, [day])
        self.assertEqual(path.read_bytes(), original)
        self.assertEqual(list(self.data.rglob("*.tmp-*")), [])


class TestRollingWindow(FetchTestBase):
    def test_window_missing_older_than_newest_fetched_and_existing_refreshed(self):
        end = date(2026, 12, 22)
        d20, d21, d22 = date(2026, 12, 20), date(2026, 12, 21), date(2026, 12, 22)
        # newest existing is the 21st; the 20th is missing but inside the
        # 3-day rolling window [20th..22nd] -> must be fetched (issue #29)
        self.put(d21, nav_body(token(d21), nav="10.0"))
        self.put(date(2026, 12, 10), nav_body(token(date(2026, 12, 10))))  # outside window
        routes = {
            url_path(token(d20)): (200, nav_body(token(d20))),
            url_path(token(d21)): (200, nav_body(token(d21), nav="11.0")),
            url_path(token(d22)): (200, nav_body(token(d22))),
        }
        server = StubAmfiServer(routes)
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(None, end, data_dir=self.data,
                                 refresh_days=3, sleep_fn=no_sleep)
        self.assertEqual(report.written, [d20, d22])
        self.assertEqual(report.updated, [d21])
        self.assertEqual(report.failed, [])
        self.assertEqual(report.skipped, [])
        # the 10th (outside the window) was never requested
        self.assertEqual(server.request_count(url_path(token(date(2026, 12, 10)))), 0)

    def test_refresh_days_zero_only_catches_up_after_newest(self):
        end = date(2026, 12, 22)
        d20, d21, d22 = date(2026, 12, 20), date(2026, 12, 21), date(2026, 12, 22)
        self.put(d20, nav_body(token(d20), nav="10.0"))
        routes = {
            url_path(token(d21)): (200, nav_body(token(d21))),
            url_path(token(d22)): (200, nav_body(token(d22))),
        }
        server = StubAmfiServer(routes)
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(None, end, data_dir=self.data,
                                 refresh_days=0, sleep_fn=no_sleep)
        self.assertEqual(report.written, [d21, d22])
        self.assertEqual(report.updated, [])
        self.assertEqual(report.unchanged, [])
        # no refresh request for the existing 20th
        self.assertEqual(server.request_count(url_path(token(d20))), 0)

    def test_no_existing_csvs_without_start_raises(self):
        with self.assertRaises(ValueError):
            fetch_range(None, date(2026, 12, 22), data_dir=self.data,
                        sleep_fn=no_sleep)

    def test_stray_files_only_requires_start(self):
        (self.data / "junk").mkdir(parents=True)
        (self.data / "junk" / "notes.txt").write_text("not a csv")
        (self.data / "2026" / "13").mkdir(parents=True)  # invalid month
        (self.data / "2026" / "13" / "45.csv").write_text("stray")
        with self.assertRaises(ValueError):
            fetch_range(None, date(2026, 12, 22), data_dir=self.data,
                        sleep_fn=no_sleep)

    def test_default_end_date_is_yesterday_ist(self):
        d20 = date(2026, 12, 20)
        self.put(d20, nav_body(token(d20)))
        fixed_end = date(2026, 12, 21)
        routes = {url_path(token(fixed_end)): (200, nav_body(token(fixed_end)))}
        server = StubAmfiServer(routes)
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base), \
                patch.object(fetch_mod, "default_publication_date",
                             lambda: fixed_end):
            report = fetch_range(None, None, data_dir=self.data,
                                 refresh_days=1, sleep_fn=no_sleep)
        self.assertEqual(report.written, [fixed_end])


class TestExplicitRange(FetchTestBase):
    def test_existing_days_skipped_by_default(self):
        start, mid, end = (date(2026, 12, 20), date(2026, 12, 21),
                           date(2026, 12, 22))
        self.put(mid, nav_body(token(mid)))
        routes = {
            url_path(token(start)): (200, nav_body(token(start))),
            url_path(token(end)): (200, nav_body(token(end))),
        }
        server = StubAmfiServer(routes)
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(start, end, data_dir=self.data, sleep_fn=no_sleep)
        self.assertEqual(report.written, [start, end])
        self.assertEqual(report.skipped, [mid])
        self.assertEqual(server.request_count(url_path(token(mid))), 0)

    def test_refresh_existing_refreshes_every_day_in_range(self):
        start, mid, end = (date(2026, 12, 20), date(2026, 12, 21),
                           date(2026, 12, 22))
        self.put(mid, nav_body(token(mid), nav="10.0"))
        routes = {
            url_path(token(start)): (200, nav_body(token(start))),
            url_path(token(mid)): (200, nav_body(token(mid), nav="10.0")),
            url_path(token(end)): (200, nav_body(token(end))),
        }
        server = StubAmfiServer(routes)
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(start, end, data_dir=self.data,
                                 refresh_existing=True, sleep_fn=no_sleep)
        self.assertEqual(report.written, [start, end])
        self.assertEqual(report.unchanged, [mid])
        self.assertEqual(report.skipped, [])

    def test_start_after_end_raises(self):
        with self.assertRaises(ValueError):
            fetch_range(date(2026, 12, 22), date(2026, 12, 20),
                        data_dir=self.data, sleep_fn=no_sleep)


class TestCli(FetchTestBase):
    def run_main(self, argv, url=None):
        if url is not None:
            patcher = patch.object(fetch_mod, "BASE_URL", url)
            patcher.start()
            self.addCleanup(patcher.stop)
        return main(argv)

    def test_success_exit_zero(self):
        day = date(2026, 12, 21)
        server = StubAmfiServer({url_path(token(day)): (200, nav_body(token(day)))})
        self.addCleanup(server.close)
        rc = self.run_main(["--data-dir", str(self.data), "--start-date",
                            day.isoformat(), "--end-date", day.isoformat()],
                           server.base)
        self.assertEqual(rc, 0)

    def test_failure_exit_one(self):
        day = date(2026, 12, 21)
        server = StubAmfiServer({url_path(token(day)): (404, b"nope")})
        self.addCleanup(server.close)
        rc = self.run_main(["--data-dir", str(self.data), "--start-date",
                            day.isoformat(), "--end-date", day.isoformat()],
                           server.base)
        self.assertEqual(rc, 1)

    def test_no_existing_csvs_exit_two(self):
        with self.assertRaises(SystemExit) as ctx:
            self.run_main(["--data-dir", str(self.data)])
        self.assertEqual(ctx.exception.code, 2)

    def test_negative_refresh_days_exit_two(self):
        with self.assertRaises(SystemExit) as ctx:
            self.run_main(["--data-dir", str(self.data), "--refresh-days", "-1"])
        self.assertEqual(ctx.exception.code, 2)

    def test_start_after_end_exit_two(self):
        with self.assertRaises(SystemExit) as ctx:
            self.run_main(["--data-dir", str(self.data), "--start-date",
                           "2026-12-22", "--end-date", "2026-12-20"])
        self.assertEqual(ctx.exception.code, 2)

    def test_bad_date_format_exit_two(self):
        with self.assertRaises(SystemExit) as ctx:
            self.run_main(["--data-dir", str(self.data), "--start-date",
                           "21-Dec-2026"])
        self.assertEqual(ctx.exception.code, 2)

    def test_no_date_flag_exists(self):
        with self.assertRaises(SystemExit) as ctx:
            self.run_main(["--data-dir", str(self.data), "--date", "2026-12-21"])
        self.assertEqual(ctx.exception.code, 2)

    def test_defaults_from_cwd(self):
        # default --data-dir data, --refresh-days 10, default end yesterday IST
        cwd = os.getcwd()
        os.chdir(self.tmp.name)
        try:
            d20 = date(2026, 12, 20)
            # seed the whole rolling window except the final day so the
            # default 10-day refresh only needs to fetch the 21st
            for offset in range(1, 10):
                seed_day = d20 - timedelta(days=offset)
                (Path("data") / "2026" / "12").mkdir(parents=True, exist_ok=True)
                (Path("data") / "2026" / "12" / f"{seed_day.day:02d}.csv").write_bytes(
                    nav_body(token(seed_day)))
            (Path("data") / "2026" / "12" / "20.csv").write_bytes(
                nav_body(token(d20)))
            fixed_end = date(2026, 12, 21)
            # the rolling window refreshes every existing day too, so the
            # stub must serve each window day (identical content -> unchanged)
            routes = {}
            for window_day in [fixed_end - timedelta(days=offset)
                               for offset in range(10)]:
                routes[url_path(token(window_day))] = (200, nav_body(token(window_day)))
            server = StubAmfiServer(routes)
            self.addCleanup(server.close)
            with patch.object(fetch_mod, "BASE_URL", server.base), \
                    patch.object(fetch_mod, "default_publication_date",
                                 lambda: fixed_end):
                rc = main([])
            self.assertEqual(rc, 0)
            self.assertTrue((Path("data") / "2026" / "12" / "21.csv").exists())
        finally:
            os.chdir(cwd)


class TestBuildSession(unittest.TestCase):
    def test_retry_configuration(self):
        session = build_session()
        try:
            adapter = session.get_adapter("https://portal.amfiindia.com/")
            retry = adapter.max_retries
            self.assertEqual(retry.total, 3)
            self.assertEqual(retry.connect, 3)
            self.assertEqual(retry.read, 3)
            self.assertEqual(retry.status, 3)
            self.assertEqual(retry.backoff_factor, 1.0)
            self.assertEqual(set(retry.status_forcelist),
                             {429, 500, 502, 503, 504})
            self.assertEqual(set(retry.allowed_methods), {"GET"})
            self.assertTrue(retry.respect_retry_after_header)
            self.assertFalse(retry.raise_on_status)
            # mounted for both schemes
            self.assertIs(session.get_adapter("http://example.com/"), adapter
                          or session.get_adapter("http://example.com/"))
        finally:
            session.close()


class TestSnapshotMode(FetchTestBase):
    """--snapshot-existing: validated AMFI response bytes replace the day file."""

    def test_snapshot_replaces_unparseable_existing_file(self):
        # merge mode would fail this day; snapshot mode never parses the
        # existing file and simply replaces it with the validated response
        day = date(2026, 12, 21)
        original = b"junk;junk;junk\n"
        path = self.put(day, original)
        body = nav_body(token(day))
        server = StubAmfiServer({url_path(token(day)): (200, body)})
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(day, day, data_dir=self.data,
                                 snapshot_existing=True, sleep_fn=no_sleep)
        self.assertEqual(report.updated, [day])
        self.assertEqual(report.failed, [])
        self.assertEqual(path.read_bytes(), body)

    def test_snapshot_replaces_wrong_date_existing_file(self):
        day = date(2026, 12, 21)
        original = nav_body("20-Dec-2026")  # wrong-date content
        path = self.put(day, original)
        body = nav_body(token(day))
        server = StubAmfiServer({url_path(token(day)): (200, body)})
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(day, day, data_dir=self.data,
                                 snapshot_existing=True, sleep_fn=no_sleep)
        self.assertEqual(report.updated, [day])
        self.assertEqual(path.read_bytes(), body)

    def test_snapshot_non_200_leaves_existing_untouched(self):
        day = date(2026, 12, 21)
        original = nav_body(token(day), nav="10.0")
        path = self.put(day, original)
        server = StubAmfiServer({url_path(token(day)): (404, b"nope")})
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(day, day, data_dir=self.data,
                                 snapshot_existing=True, sleep_fn=no_sleep)
        self.assertEqual(report.failed, [day])
        self.assertEqual(path.read_bytes(), original)

    def test_snapshot_invalid_response_leaves_existing_untouched(self):
        day = date(2026, 12, 21)
        original = nav_body(token(day), nav="10.0")
        path = self.put(day, original)
        body = nav_body("20-Dec-2026")  # wrong date inside the response
        server = StubAmfiServer({url_path(token(day)): (200, body)})
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(day, day, data_dir=self.data,
                                 snapshot_existing=True, sleep_fn=no_sleep)
        self.assertEqual(report.failed, [day])
        self.assertEqual(path.read_bytes(), original)

    def test_snapshot_byte_equal_no_write(self):
        day = date(2026, 12, 21)
        body = nav_body(token(day))
        path = self.put(day, body)
        mtime = path.stat().st_mtime_ns
        server = StubAmfiServer({url_path(token(day)): (200, body)})
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(day, day, data_dir=self.data,
                                 snapshot_existing=True, sleep_fn=no_sleep)
        self.assertEqual(report.unchanged, [day])
        self.assertEqual(path.read_bytes(), body)
        self.assertEqual(path.stat().st_mtime_ns, mtime)

    def test_snapshot_missing_day_written_with_exact_bytes(self):
        day = date(2026, 12, 21)
        body = nav_body(token(day))
        server = StubAmfiServer({url_path(token(day)): (200, body)})
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(day, day, data_dir=self.data,
                                 snapshot_existing=True, sleep_fn=no_sleep)
        self.assertEqual(report.written, [day])
        self.assertEqual((self.data / "2026" / "12" / "21.csv").read_bytes(), body)

    def test_snapshot_explicit_range_processes_existing_dates(self):
        start, mid, end = (date(2026, 12, 20), date(2026, 12, 21),
                           date(2026, 12, 22))
        self.put(mid, b"old garbage\n")
        routes = {url_path(token(d)): (200, nav_body(token(d)))
                  for d in (start, mid, end)}
        server = StubAmfiServer(routes)
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(start, end, data_dir=self.data,
                                 snapshot_existing=True, sleep_fn=no_sleep)
        self.assertEqual(report.written, [start, end])
        self.assertEqual(report.updated, [mid])
        self.assertEqual(report.skipped, [])
        self.assertEqual(report.failed, [])

    def test_snapshot_rolling_window_replaces_existing_in_window(self):
        end = date(2026, 12, 22)
        d20, d21, d22 = date(2026, 12, 20), date(2026, 12, 21), date(2026, 12, 22)
        self.put(d21, nav_body(token(d21), nav="10.0"))
        self.put(date(2026, 12, 10), nav_body(token(date(2026, 12, 10))))
        routes = {
            url_path(token(d20)): (200, nav_body(token(d20))),
            url_path(token(d21)): (200, nav_body(token(d21), nav="11.0")),
            url_path(token(d22)): (200, nav_body(token(d22))),
        }
        server = StubAmfiServer(routes)
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            report = fetch_range(None, end, data_dir=self.data,
                                 snapshot_existing=True, refresh_days=3,
                                 sleep_fn=no_sleep)
        self.assertEqual(report.written, [d20, d22])
        self.assertEqual(report.updated, [d21])  # replaced, not merged
        self.assertEqual(
            (self.data / "2026" / "12" / "21.csv").read_bytes(),
            nav_body(token(d21), nav="11.0"))
        # outside-window existing day untouched and never requested
        self.assertEqual(server.request_count(
            url_path(token(date(2026, 12, 10)))), 0)

    def test_snapshot_and_refresh_existing_mutually_exclusive_cli(self):
        with self.assertRaises(SystemExit) as ctx:
            main(["--data-dir", str(self.data), "--start-date", "2026-12-21",
                  "--snapshot-existing", "--refresh-existing"])
        self.assertEqual(ctx.exception.code, 2)

    def test_snapshot_and_refresh_existing_mutually_exclusive_fetch_range(self):
        day = date(2026, 12, 21)
        with self.assertRaises(ValueError):
            fetch_range(day, day, data_dir=self.data, snapshot_existing=True,
                        refresh_existing=True, sleep_fn=no_sleep)


class TestFetchDay(FetchTestBase):
    def test_fetch_day_skips_existing_without_refresh(self):
        day = date(2026, 12, 21)
        self.put(day, nav_body(token(day)))
        requested = []

        class FakeSession:
            def get(self, url, timeout=None, **kwargs):
                requested.append(url)
                raise AssertionError("no request expected")

            def close(self):
                pass

        from amfi.amfi_fetch import fetch_day
        outcome = fetch_day(day, data_dir=self.data, session=FakeSession())
        self.assertEqual(outcome.status, "skipped")
        self.assertEqual(requested, [])

    def test_fetch_day_snapshot_replaces_and_reports_updated(self):
        from amfi.amfi_fetch import fetch_day
        day = date(2026, 12, 21)
        path = self.put(day, b"old\n")
        body = nav_body(token(day))
        server = StubAmfiServer({url_path(token(day)): (200, body)})
        self.addCleanup(server.close)
        with patch.object(fetch_mod, "BASE_URL", server.base):
            outcome = fetch_day(day, data_dir=self.data, snapshot_existing=True,
                                session=build_session())
        self.assertEqual(outcome.status, "updated")
        self.assertIsNone(outcome.error)
        self.assertEqual(path.read_bytes(), body)

    def test_fetch_day_closes_owned_session_but_not_injected(self):
        from amfi.amfi_fetch import fetch_day
        day = date(2026, 12, 21)
        next_day = day + timedelta(days=1)
        body = nav_body(token(day))
        next_body = nav_body(token(next_day))
        server = StubAmfiServer({
            url_path(token(day)): (200, body),
            url_path(token(next_day)): (200, next_body),
        })
        self.addCleanup(server.close)
        real_build = fetch_mod.build_session
        closed = {"owned": 0, "injected": False}

        class TrackingSession(real_build().__class__):
            pass

        def build_tracked():
            session = real_build()
            original_close = session.close

            def close():
                closed["owned"] += 1
                original_close()

            session.close = close
            return session

        with patch.object(fetch_mod, "BASE_URL", server.base), \
                patch.object(fetch_mod, "build_session", build_tracked):
            outcome = fetch_day(day, data_dir=self.data, snapshot_existing=True)
        self.assertEqual(outcome.status, "written")
        self.assertEqual(closed["owned"], 1)  # created session is closed

        injected = real_build()
        injected_close = injected.close
        injected.close = lambda: closed.__setitem__("injected", True) or injected_close()
        with patch.object(fetch_mod, "BASE_URL", server.base):
            outcome = fetch_day(next_day, data_dir=self.data,
                                snapshot_existing=True, session=injected)
        self.assertEqual(outcome.status, "written")
        self.assertEqual((self.data / "2026" / "12" / "22.csv").read_bytes(),
                         next_body)
        self.assertFalse(closed["injected"])  # injected session not closed
        injected.close = injected_close
        injected.close()

    def test_fetch_day_pacer_called_only_when_request_attempted(self):
        from amfi.amfi_fetch import fetch_day
        day = date(2026, 12, 21)
        self.put(day, b"unparseable existing\n")  # refresh path, no request
        paced = []

        class FakeSession:
            def get(self, url, timeout=None, **kwargs):
                raise requests.exceptions.Timeout("boom")

            def close(self):
                pass

        outcome = fetch_day(day, data_dir=self.data, refresh_existing=True,
                            session=FakeSession(),
                            pacer=lambda: paced.append("paced"))
        # existing file is invalid -> failed before any request/pacer
        self.assertEqual(outcome.status, "failed")
        self.assertEqual(paced, [])
        outcome = fetch_day(day + timedelta(days=1), data_dir=self.data,
                            session=FakeSession(),
                            pacer=lambda: paced.append("paced"))
        self.assertEqual(outcome.status, "failed")
        self.assertEqual(paced, ["paced"])


class TestDirectExecution(unittest.TestCase):
    def test_direct_script_help(self):
        import subprocess
        import sys
        repo_root = Path(__file__).resolve().parents[1]
        env = {"PATH": os.environ.get("PATH", "/usr/bin")}
        result = subprocess.run(
            [sys.executable, str(repo_root / "src" / "amfi" / "amfi_fetch.py"),
             "--help"],
            capture_output=True, text=True, env=env, cwd=str(repo_root))
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("--refresh-days", result.stdout)

    def test_module_help(self):
        import subprocess
        import sys
        repo_root = Path(__file__).resolve().parents[1]
        env = dict(os.environ, PYTHONPATH=str(repo_root / "src"))
        result = subprocess.run(
            [sys.executable, "-m", "amfi.amfi_fetch", "--help"],
            capture_output=True, text=True, env=env, cwd=str(repo_root))
        self.assertEqual(result.returncode, 0, result.stderr)


if __name__ == "__main__":
    unittest.main()
