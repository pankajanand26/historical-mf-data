"""Fail-closed fetcher for AMFI NAV-history daily CSVs (issues #29/#39).

Every day is fetched from
``https://portal.amfiindia.com/DownloadNAVHistoryReport_Po.aspx?frmdt=<dd-Mmm-yyyy>``
with timeouts, bounded retries, and strict response validation: only a 200
response whose body parses as a valid AMFI CSV for the requested date, with
at least one valid NAV, is ever written.  Existing files are re-validated
before any network request and merged with the incoming snapshot under the
prefer-incoming policy; a day that cannot be validated or fetched is
recorded as failed and never corrupts stored data.

Default daily behavior is a 10-day rolling refresh: every date in
``[end - refresh_days + 1, end]`` plus every missing date after the newest
stored CSV is fetched (late-publishing funds are picked up this way, issue
#29).  An explicit ``--start-date`` switches to full-range backfill mode.
"""

from __future__ import annotations

import argparse
import os
import sys
import time
import uuid
from dataclasses import dataclass, field
from datetime import date, timedelta
from pathlib import Path

import requests
from requests.adapters import HTTPAdapter
from urllib3.util.retry import Retry

if not __package__:
    # direct-script execution: make the amfi package importable
    sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from amfi.amfi_csv import AmfiFormatError, merge_amfi_documents, parse_amfi_bytes
from amfi.dates import default_publication_date

__all__ = [
    "FetchReport",
    "DEFAULT_REFRESH_DAYS",
    "FETCH_TIMEOUT",
    "build_session",
    "amfi_date_url",
    "fetch_range",
    "main",
]

BASE_URL = "https://portal.amfiindia.com/DownloadNAVHistoryReport_Po.aspx"
DEFAULT_REFRESH_DAYS = 10
FETCH_TIMEOUT = (10, 30)  # (connect, read) seconds
REQUEST_SLEEP_SECONDS = 0.2

_MONTH_ABBR = {1: "Jan", 2: "Feb", 3: "Mar", 4: "Apr", 5: "May", 6: "Jun",
               7: "Jul", 8: "Aug", 9: "Sep", 10: "Oct", 11: "Nov", 12: "Dec"}


@dataclass
class FetchReport:
    """Per-day outcome lists (``datetime.date`` objects)."""
    written: list = field(default_factory=list)    # newly fetched days
    updated: list = field(default_factory=list)    # merge-refreshed, changed
    unchanged: list = field(default_factory=list)  # merge-refreshed, no change
    skipped: list = field(default_factory=list)    # existing days left alone
    failed: list = field(default_factory=list)     # days that could not be fetched


def build_session() -> requests.Session:
    """Session with bounded retries on connect/read/429/5xx; no POST."""
    retry = Retry(
        total=3, connect=3, read=3, status=3,
        backoff_factor=1.0,
        status_forcelist=(429, 500, 502, 503, 504),
        allowed_methods=frozenset({"GET"}),
        respect_retry_after_header=True,
        raise_on_status=False,
    )
    adapter = HTTPAdapter(max_retries=retry)
    session = requests.Session()
    session.mount("http://", adapter)
    session.mount("https://", adapter)
    return session


def amfi_date_url(day: date) -> str:
    """AMFI history URL with a locale-independent ``dd-Mmm-yyyy`` date."""
    return (f"{BASE_URL}?frmdt={day.day:02d}-"
            f"{_MONTH_ABBR[day.month]}-{day.year:04d}")


def csv_path(data_dir: Path, day: date) -> Path:
    return data_dir / f"{day.year:04d}" / f"{day.month:02d}" / f"{day.day:02d}.csv"


def discover_existing_dates(data_dir: Path) -> set:
    """All dates with a stored ``data_dir/YYYY/MM/DD.csv`` (strays ignored)."""
    dates = set()
    if not data_dir.is_dir():
        return dates
    for path in data_dir.glob("[0-9][0-9][0-9][0-9]/[0-9][0-9]/[0-9][0-9].csv"):
        try:
            year, month, day = (int(path.parts[-3]), int(path.parts[-2]),
                                int(path.stem))
            dates.add(date(year, month, day))
        except ValueError:
            continue
    return dates


def _iter_dates(start: date, end: date):
    day = start
    while day <= end:
        yield day
        day += timedelta(days=1)


def _looks_like_html(content: bytes) -> bool:
    return b"<html" in content.lower()


def _atomic_write_bytes(path: Path, data: bytes) -> None:
    """Write bytes to ``path`` via a temp file + fsync + atomic replace."""
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.parent / f"{path.name}.tmp-{os.getpid()}-{uuid.uuid4().hex}"
    try:
        with open(tmp, "wb") as handle:
            handle.write(data)
            handle.flush()
            os.fsync(handle.fileno())
        os.replace(tmp, path)
    except BaseException:
        try:
            tmp.unlink()
        except OSError:
            pass
        raise


def _validate_day_response(content: bytes, day: date):
    """Parse and validate a fetched payload for ``day``; raises on any problem."""
    if _looks_like_html(content):
        raise AmfiFormatError("response body is an HTML page, not a NAV CSV")
    return parse_amfi_bytes(content, expected_date=day.isoformat(),
                            require_any_valid_nav=True)


def fetch_range(start_date: date | None, end_date: date | None, *,
                data_dir, refresh_existing: bool = False,
                refresh_days: int = DEFAULT_REFRESH_DAYS,
                session: requests.Session | None = None,
                sleep_fn=time.sleep) -> FetchReport:
    """Fetch/refresh AMFI CSVs under ``data_dir``.

    Rolling mode (``start_date`` is None): requires existing date CSVs; the
    candidate set is the rolling window ``[end - refresh_days + 1, end]``
    (when ``refresh_days > 0``) plus every missing date after the newest
    stored date through ``end``.  Existing days inside the window are
    merge-refreshed; older existing days are left alone.

    Explicit mode (``start_date`` given): every missing date in
    ``[start_date, end_date]`` is fetched; existing dates are skipped unless
    ``refresh_existing`` merges them.
    """
    data_dir = Path(data_dir)
    owned_session = session is None
    if session is None:
        session = build_session()
    report = FetchReport()
    try:
        existing = discover_existing_dates(data_dir)
        if start_date is None:
            if not existing:
                raise ValueError(
                    f"no existing date CSVs found under {data_dir}; "
                    f"pass --start-date for a full backfill")
            end = end_date or default_publication_date()
            newest = max(existing)
            candidates: set = set()
            if refresh_days > 0:
                cutoff = end - timedelta(days=refresh_days - 1)
                candidates.update(_iter_dates(cutoff, end))
            if newest < end:
                candidates.update(_iter_dates(newest + timedelta(days=1), end))
            plan = []
            for day in sorted(candidates):
                plan.append((day, "refresh" if day in existing else "fetch"))
        else:
            end = end_date or default_publication_date()
            if start_date > end:
                raise ValueError(
                    f"start date {start_date} is after end date {end}")
            plan = []
            for day in _iter_dates(start_date, end):
                if day in existing:
                    plan.append((day, "refresh" if refresh_existing else "skip"))
                else:
                    plan.append((day, "fetch"))

        made_request = False
        for day, action in plan:
            if action == "skip":
                report.skipped.append(day)
                print(f"{day}: skipped (existing, no --refresh-existing)")
                continue

            existing_doc = None
            if action == "refresh":
                path = csv_path(data_dir, day)
                try:
                    existing_bytes = path.read_bytes()
                    existing_doc = parse_amfi_bytes(
                        existing_bytes, expected_date=day.isoformat())
                except (AmfiFormatError, OSError) as exc:
                    # stored file is broken or wrong-dated: fail the day,
                    # leave the file untouched, and do not hit the network
                    report.failed.append(day)
                    print(f"{day}: FAILED (existing file invalid: {exc})",
                          file=sys.stderr)
                    continue

            if made_request:
                sleep_fn(REQUEST_SLEEP_SECONDS)
            # mark the attempt before the call so a transport exception on
            # this date still leaves the delay in place for the next one
            made_request = True
            try:
                response = session.get(amfi_date_url(day), timeout=FETCH_TIMEOUT)
            except requests.RequestException as exc:
                report.failed.append(day)
                print(f"{day}: FAILED (request error: {exc})", file=sys.stderr)
                continue

            if response.status_code != 200:
                report.failed.append(day)
                print(f"{day}: FAILED (HTTP {response.status_code})",
                      file=sys.stderr)
                continue
            try:
                incoming = _validate_day_response(response.content, day)
            except (AmfiFormatError, ValueError) as exc:
                report.failed.append(day)
                print(f"{day}: FAILED (invalid response: {exc})", file=sys.stderr)
                continue

            path = csv_path(data_dir, day)
            try:
                if action == "fetch":
                    # write the original validated payload bytes
                    _atomic_write_bytes(path, response.content)
                    report.written.append(day)
                    print(f"{day}: written")
                else:
                    result = merge_amfi_documents(existing_doc, incoming)
                    if result is None:
                        report.unchanged.append(day)
                        print(f"{day}: unchanged")
                    else:
                        _atomic_write_bytes(path, result.updated_text.encode("utf-8"))
                        report.updated.append(day)
                        print(f"{day}: updated "
                              f"(+{result.added_count} added, "
                              f"{result.replaced_count} replaced, "
                              f"{result.upgraded_count} upgraded)")
            except OSError as exc:
                report.failed.append(day)
                print(f"{day}: FAILED (write error: {exc})", file=sys.stderr)
    finally:
        if owned_session:
            session.close()
    return report


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(
        prog="amfi.amfi_fetch",
        description="Fetch AMFI NAV-history CSVs (10-day rolling refresh by "
                    "default; --start-date switches to full backfill).")
    parser.add_argument("--data-dir", default="data",
                        help="directory for YYYY/MM/DD.csv files (default: data)")
    parser.add_argument("--start-date", default=None,
                        help="ISO start date for an explicit full range")
    parser.add_argument("--end-date", default=None,
                        help="ISO end date (default: yesterday IST)")
    parser.add_argument("--refresh-days", type=int, default=DEFAULT_REFRESH_DAYS,
                        help="rolling refresh window in days (default: 10; "
                             "0 disables refresh of existing days)")
    parser.add_argument("--refresh-existing", action="store_true",
                        help="with --start-date: merge-refresh existing days "
                             "in the range too")
    args = parser.parse_args(argv)

    if args.refresh_days < 0:
        parser.error("--refresh-days must be >= 0")
    try:
        start_date = date.fromisoformat(args.start_date) if args.start_date else None
    except ValueError:
        parser.error(f"--start-date must be an ISO date: {args.start_date!r}")
        raise  # unreachable; parser.error exits
    try:
        end_date = date.fromisoformat(args.end_date) if args.end_date else None
    except ValueError:
        parser.error(f"--end-date must be an ISO date: {args.end_date!r}")
        raise  # unreachable; parser.error exits

    try:
        report = fetch_range(
            start_date, end_date, data_dir=args.data_dir,
            refresh_existing=args.refresh_existing,
            refresh_days=args.refresh_days)
    except ValueError as exc:
        parser.error(str(exc))
        raise  # unreachable; parser.error exits

    print(f"summary: written={len(report.written)} updated={len(report.updated)} "
          f"unchanged={len(report.unchanged)} skipped={len(report.skipped)} "
          f"failed={len(report.failed)}")
    if report.failed:
        print("failed days: " + ", ".join(d.isoformat() for d in report.failed),
              file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
