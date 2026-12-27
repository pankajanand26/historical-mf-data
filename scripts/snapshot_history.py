#!/usr/bin/env python3
"""One-time full AMFI history snapshot load (checkpointed, concurrent).

For every date in the requested range this script fetches the AMFI
historical response and writes the *validated raw response bytes* as the
entire ``data/YYYY/MM/DD.csv`` file — no merge, no schema conversion, no
reading of the existing file (beyond a byte-equality check that avoids
rewrites).  This is the approved approach for the one-time initial load:
a merge/rewrite-based full refresh ran 1.5 hours in CI and only reached
half the range, while the corpus is simply AMFI's own responses.

Properties:

* concurrent (``--workers`` thread-local sessions, per-worker pacing
  ``--delay`` seconds after each fetched date);
* checkpointed: progress is saved to ``--state-file`` (atomic temp +
  rename) after every batch and on interrupt/completion; rerunning with
  the same state file skips completed dates and retries failed ones;
* fail-closed: a date whose response fails validation (non-200, HTML,
  wrong date, no valid NAV) or whose fetch errors is recorded as failed,
  its existing file is left untouched, and the exit code is 1.  An
  interrupted run (Ctrl-C) saves the checkpoint and also exits 1, since
  the load is incomplete.

Run from the repository root:
``python scripts/snapshot_history.py --data-dir data --state-file snapshot_state.json``
(~7.5k requests for 2006-04-01 through yesterday IST).  Afterwards,
rebuild and validate the database with ``amfi.amfi_data_process`` and
``amfi.validate_db``.
"""

from __future__ import annotations

import argparse
import json
import os
import sys
import threading
import time
import uuid
from concurrent.futures import ThreadPoolExecutor
from datetime import date, timedelta
from pathlib import Path

# allow direct invocation (python scripts/snapshot_history.py) without
# PYTHONPATH=src, from any working directory
_SRC = Path(__file__).resolve().parent.parent / "src"
if str(_SRC) not in sys.path:
    sys.path.insert(0, str(_SRC))

from amfi.amfi_fetch import FetchOutcome, build_session, fetch_day
from amfi.dates import default_publication_date

DEFAULT_START_DATE = "2006-04-01"
DEFAULT_WORKERS = 4
DEFAULT_DELAY = 0.25
DEFAULT_STATE_FILE = "snapshot_state.json"


def load_state(path: Path) -> dict:
    """Load a checkpoint file; missing/corrupt state starts fresh."""
    try:
        raw = json.loads(path.read_text())
    except (OSError, ValueError):
        return {"completed": [], "failed": {}}
    completed = raw.get("completed") or []
    failed = raw.get("failed") or {}
    if not isinstance(completed, list) or not isinstance(failed, dict):
        return {"completed": [], "failed": {}}
    return {"completed": [str(d) for d in completed],
            "failed": {str(k): str(v) for k, v in failed.items()}}


def save_state(path: Path, start: date, end: date,
               completed: set, failed: dict) -> None:
    """Atomically write the checkpoint (temp file + fsync + rename)."""
    path.parent.mkdir(parents=True, exist_ok=True)
    payload = {
        "start_date": start.isoformat(),
        "end_date": end.isoformat(),
        "completed": sorted(completed),
        "failed": {k: failed[k] for k in sorted(failed)},
    }
    tmp = path.parent / f"{path.name}.tmp-{os.getpid()}-{uuid.uuid4().hex}"
    try:
        with open(tmp, "w", encoding="utf-8") as handle:
            json.dump(payload, handle, indent=1)
            handle.flush()
            os.fsync(handle.fileno())
        os.replace(tmp, path)
    except BaseException:
        try:
            tmp.unlink()
        except OSError:
            pass
        raise


def iter_dates(start: date, end: date):
    day = start
    while day <= end:
        yield day
        day += timedelta(days=1)


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(
        prog="snapshot_history",
        description="One-time full AMFI history snapshot load: write each "
                    "validated AMFI response as-is over data/YYYY/MM/DD.csv, "
                    "concurrently, with a resumable checkpoint.")
    parser.add_argument("--data-dir", default="data",
                        help="directory for YYYY/MM/DD.csv files (default: data)")
    parser.add_argument("--start-date", default=DEFAULT_START_DATE,
                        help=f"first date to fetch (default: {DEFAULT_START_DATE})")
    parser.add_argument("--end-date", default=None,
                        help="last date to fetch (default: yesterday IST)")
    parser.add_argument("--workers", type=int, default=DEFAULT_WORKERS,
                        help=f"concurrent worker threads "
                             f"(default: {DEFAULT_WORKERS})")
    parser.add_argument("--delay", type=float, default=DEFAULT_DELAY,
                        help=f"per-worker sleep in seconds after each fetched "
                             f"date (default: {DEFAULT_DELAY})")
    parser.add_argument("--state-file", default=DEFAULT_STATE_FILE,
                        help=f"checkpoint file path "
                             f"(default: {DEFAULT_STATE_FILE})")
    parser.add_argument("--limit", type=int, default=None,
                        help="process only the first N dates of the range "
                             "(testing aid)")
    args = parser.parse_args(argv)

    if args.workers < 1:
        parser.error("--workers must be >= 1")
    if args.delay < 0:
        parser.error("--delay must be >= 0")
    if args.limit is not None and args.limit < 1:
        parser.error("--limit must be >= 1")
    try:
        start = date.fromisoformat(args.start_date)
    except ValueError:
        parser.error(f"--start-date must be an ISO date: {args.start_date!r}")
        raise  # unreachable; parser.error exits
    try:
        end = (date.fromisoformat(args.end_date) if args.end_date
               else default_publication_date())
    except ValueError:
        parser.error(f"--end-date must be an ISO date: {args.end_date!r}")
        raise  # unreachable; parser.error exits
    if start > end:
        parser.error(f"--start-date {start} is after --end-date {end}")

    days = list(iter_dates(start, end))
    if args.limit is not None:
        days = days[:args.limit]
    total = len(days)

    state = load_state(Path(args.state_file))
    completed = set(state["completed"])
    failed = dict(state["failed"])
    pending = [d for d in days if d.isoformat() not in completed]
    previously_failed = [d.isoformat() for d in pending if d.isoformat() in failed]
    print(f"snapshot range {start} .. {end} ({total} dates); "
          f"{total - len(pending)} already completed, "
          f"{len(previously_failed)} previously failed, "
          f"{len(pending)} to fetch "
          f"(workers={args.workers}, delay={args.delay}s)")

    started = time.monotonic()
    sessions: list = []
    sessions_lock = threading.Lock()
    thread_local = threading.local()

    def get_session():
        session = getattr(thread_local, "session", None)
        if session is None:
            session = build_session()
            thread_local.session = session
            with sessions_lock:
                sessions.append(session)
        return session

    def process(day: date):
        """Worker body: never lets an exception crash the run."""
        try:
            session = get_session()
            outcome = fetch_day(day, data_dir=args.data_dir,
                                snapshot_existing=True, session=session)
            if args.delay > 0:
                time.sleep(args.delay)
            return day, outcome
        except Exception as exc:  # noqa: BLE001 - recorded as a failed date
            return day, FetchOutcome("failed", error=f"worker error: {exc}")

    batch_size = max(args.workers * 5, 1)
    interrupted = False
    try:
        with ThreadPoolExecutor(max_workers=args.workers) as pool:
            for offset in range(0, len(pending), batch_size):
                batch = pending[offset:offset + batch_size]
                for day, outcome in pool.map(process, batch):
                    key = day.isoformat()
                    if outcome.status == "failed":
                        failed[key] = outcome.error or "unknown error"
                        print(f"{key}: FAILED ({failed[key]})", file=sys.stderr)
                    else:
                        completed.add(key)
                        failed.pop(key, None)
                save_state(Path(args.state_file), start, end, completed, failed)
                done = sum(1 for d in days if d.isoformat() in completed)
                elapsed = time.monotonic() - started
                print(f"progress: {done}/{total} completed, "
                      f"{sum(1 for d in days if d.isoformat() in failed)} failed, "
                      f"{elapsed:.1f}s elapsed")
    except KeyboardInterrupt:
        interrupted = True
        print("interrupted; checkpoint saved - rerun with the same "
              "--state-file to resume", file=sys.stderr)
    finally:
        try:
            save_state(Path(args.state_file), start, end, completed, failed)
        finally:
            for session in sessions:
                try:
                    session.close()
                except Exception:
                    pass

    failed_in_range = [d.isoformat() for d in days if d.isoformat() in failed]
    done_in_range = sum(1 for d in days if d.isoformat() in completed)
    print(f"summary: {done_in_range}/{total} dates completed, "
          f"{len(failed_in_range)} failed"
          + (" (interrupted)" if interrupted else ""))
    if failed_in_range:
        print("failed dates: " + ", ".join(failed_in_range), file=sys.stderr)
        return 1
    if interrupted:
        # an interrupted run is incomplete even when nothing failed
        print("interrupted before completion; rerun with the same "
              "--state-file to resume", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
