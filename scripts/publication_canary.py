#!/usr/bin/env python3
"""Publication canary: is the freshest expected AMFI data in funds.db?

AMFI publishes NAVs on Indian business days during the IST evening.  The
canary checks the database for the *target* date (default: yesterday IST,
the same shared helper the fetcher uses for its default end date):

* weekend target -> skip, exit 0 (before touching the database at all);
* weekday, healthy -> exit 0;
* weekday with only *shortfall* errors (no rows / too few rows / required
  schemes missing) -> print a GitHub ``::warning`` annotation and exit 0:
  a late publication is expected behaviour, not a pipeline failure;
* any *operational* error (missing/corrupt/wrong-schema database) -> exit 1.

Usage: ``PYTHONPATH=src python scripts/publication_canary.py [--db funds.db]``
"""

from __future__ import annotations

import argparse
import sys
from datetime import date
from pathlib import Path

# allow direct invocation (python scripts/publication_canary.py) without
# PYTHONPATH=src, from any working directory
_SRC = Path(__file__).resolve().parent.parent / "src"
if str(_SRC) not in sys.path:
    sys.path.insert(0, str(_SRC))

from amfi.dates import default_publication_date
from amfi.validate_db import publication_canary_applicable, validate_database

DEFAULT_MIN_LATEST_ROWS = 1000
DEFAULT_REQUIRED_SCHEMES = "148921,122639"


def default_target_date():
    """Yesterday IST — the same default the fetcher uses for its end date."""
    return default_publication_date()


def parse_required_schemes(raw: str) -> tuple[int, ...]:
    schemes = []
    for token in raw.split(","):
        token = token.strip()
        if not token:
            continue
        schemes.append(int(token))
    return tuple(schemes)


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(
        prog="publication_canary",
        description="Check that the latest expected AMFI publication is in funds.db.")
    parser.add_argument("--db", default="funds.db")
    parser.add_argument("--target-date", default=None,
                        help="ISO target date (default: yesterday IST)")
    parser.add_argument("--min-latest-rows", type=int,
                        default=DEFAULT_MIN_LATEST_ROWS,
                        help=f"minimum NAV rows on the target date "
                             f"(default: {DEFAULT_MIN_LATEST_ROWS})")
    parser.add_argument("--required-schemes", default=DEFAULT_REQUIRED_SCHEMES,
                        help=f"comma-separated required scheme codes "
                             f"(default: {DEFAULT_REQUIRED_SCHEMES})")
    args = parser.parse_args(argv)

    try:
        target = (default_target_date() if args.target_date is None
                  else date.fromisoformat(args.target_date))
    except ValueError:
        parser.error(f"--target-date must be an ISO date: {args.target_date!r}")
        raise  # unreachable; parser.error exits

    if not publication_canary_applicable(target):
        print(f"publication canary: {target.isoformat()} is a weekend; "
              f"skipping (AMFI does not publish)")
        return 0

    required = parse_required_schemes(args.required_schemes)
    report = validate_database(
        args.db, latest_date=target.isoformat(),
        min_latest_rows=args.min_latest_rows, required_schemes=required)

    if report.ok:
        print(f"publication canary: OK for {target.isoformat()} "
              f"({report.latest_row_count} rows on latest date "
              f"{report.latest_date})")
        return 0

    shortfall_set = set(report.shortfall_errors)
    operational = [e for e in report.errors if e not in shortfall_set]
    if not operational:
        print("::warning title=Publication canary::"
              + "; ".join(report.shortfall_errors))
        return 0
    for message in report.errors:
        print(f"ERROR: {message}", file=sys.stderr)
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
