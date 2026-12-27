"""Validation of the funds.db database (operational vs shortfall errors).

Operational errors mean the database itself is broken or was built wrong
(missing file, wrong schema, non-positive NAVs, integrity check failures).
Shortfall errors mean the database is structurally fine but does not satisfy
an expectation about freshness or coverage (no rows for the target date,
too few rows, a required scheme missing).  The publication canary treats
shortfalls as warnings and operational errors as hard failures.

The database is opened read-only; validation never writes.
"""

from __future__ import annotations

import argparse
import sqlite3
import sys
import urllib.parse
from dataclasses import dataclass, field
from datetime import date
from pathlib import Path
from typing import Iterable

if not __package__:
    # direct-script execution: make the amfi package importable
    sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from amfi.dates import default_publication_date

__all__ = [
    "ValidationReport",
    "publication_canary_applicable",
    "validate_database",
    "main",
]

# NAV rows dated on/after the Plan/Option layout switch must be positive
# numeric values; older rows are only format-checked in full mode.
NAV_QUICK_CHECK_CUTOFF = "2026-08-19"

_EXPECTED_COLUMNS = {
    "scheme_data": ["scheme_code", "scheme_name"],
    "nav_data": ["scheme_code", "date", "nav"],
    "isin_data": ["scheme_code", "isin_payout", "isin_reinvestment"],
}
_EXPECTED_PK = {
    "scheme_data": ["scheme_code"],
    "nav_data": ["scheme_code", "date"],
    "isin_data": ["scheme_code"],
}
# NOT NULL is asserted only where the approved DDL declares it. INTEGER
# PRIMARY KEY columns are rowid aliases for which PRAGMA table_info reports
# notnull=0 even though they are implicitly unique/non-null, so their
# nullability flag is deliberately not asserted.
_EXPECTED_NOT_NULL = {
    "scheme_data": ["scheme_name"],
    "nav_data": ["scheme_code", "date", "nav"],
    "isin_data": ["isin_payout", "isin_reinvestment"],
}
_EXPECTED_TYPES = {
    "scheme_data": {"scheme_code": "INTEGER", "scheme_name": "TEXT"},
    "nav_data": {"scheme_code": "INTEGER", "date": "TEXT", "nav": "REAL"},
    "isin_data": {"scheme_code": "INTEGER", "isin_payout": "TEXT",
                  "isin_reinvestment": "TEXT"},
}
# PRAGMA table_info reports dflt_value as the literal SQL text of the
# DEFAULT clause; the approved DDL has no defaults except the ISIN columns'
# DEFAULT '' (reported as the two-character string "''").
_EXPECTED_DEFAULTS = {
    "scheme_data": {"scheme_code": None, "scheme_name": None},
    "nav_data": {"scheme_code": None, "date": None, "nav": None},
    "isin_data": {"scheme_code": None, "isin_payout": "''",
                  "isin_reinvestment": "''"},
}
# Every child table has exactly one FK: scheme_code -> scheme_data(scheme_code).
_EXPECTED_FK = ("scheme_data", "scheme_code", "scheme_code")
_EXPECTED_USER_INDEXES = {
    "isin_index1": ("isin_data", ("isin_payout",)),
    "isin_index2": ("isin_data", ("isin_reinvestment",)),
}
_LEGACY_REDUNDANT_INDEXES = ("scheme_code_index", "date_index", "isin_index3")

_ISO_DATE_GLOB = "[0-9][0-9][0-9][0-9]-[0-9][0-9]-[0-9][0-9]"


@dataclass
class ValidationReport:
    ok: bool
    errors: list[str] = field(default_factory=list)          # ALL errors
    shortfall_errors: list[str] = field(default_factory=list)  # subset of errors
    warnings: list[str] = field(default_factory=list)
    latest_date: str | None = None
    latest_row_count: int = 0


def publication_canary_applicable(target_date: date) -> bool:
    """AMFI publishes on Indian business days: Mon-Fri only."""
    return target_date.weekday() < 5


def _open_read_only(path) -> sqlite3.Connection:
    uri = "file:" + urllib.parse.quote(str(path), safe="/") + "?mode=ro"
    return sqlite3.connect(uri, uri=True)


def _validate_schema(conn: sqlite3.Connection, errors: list[str]) -> None:
    tables = {row[0] for row in conn.execute(
        "SELECT name FROM sqlite_master WHERE type='table'")}
    for table in _EXPECTED_COLUMNS:
        if table not in tables:
            errors.append(f"missing table {table}")
    for table in sorted(tables):
        if table.startswith("sqlite_"):
            continue
        if table not in _EXPECTED_COLUMNS:
            errors.append(f"unexpected table {table}")
    if errors:
        return

    for table, expected_cols in _EXPECTED_COLUMNS.items():
        info = conn.execute(f"PRAGMA table_info({table})").fetchall()
        cols = [row[1] for row in info]
        if cols != expected_cols:
            errors.append(
                f"table {table} has columns {cols}, expected {expected_cols}")
            continue
        by_name = {row[1]: row for row in info}
        pk_order = [row[1] for row in sorted(
            (r for r in info if r[5] > 0), key=lambda r: r[5])]
        if pk_order != _EXPECTED_PK[table]:
            errors.append(
                f"table {table} primary key is {pk_order}, "
                f"expected {_EXPECTED_PK[table]}")
        for col in _EXPECTED_NOT_NULL[table]:
            if by_name[col][3] != 1:
                errors.append(f"table {table} column {col} is not NOT NULL")
        for col, expected_type in _EXPECTED_TYPES[table].items():
            if by_name[col][2] != expected_type:
                errors.append(
                    f"table {table} column {col} has type {by_name[col][2]!r}, "
                    f"expected {expected_type!r}")
        for col, expected_default in _EXPECTED_DEFAULTS[table].items():
            if by_name[col][4] != expected_default:
                errors.append(
                    f"table {table} column {col} has DEFAULT {by_name[col][4]!r}, "
                    f"expected {expected_default!r}")
        if table == "nav_data":
            sql = conn.execute(
                "SELECT sql FROM sqlite_master WHERE type='table' AND name='nav_data'"
            ).fetchone()[0]
            if "nav > 0" not in " ".join(sql.split()).lower().replace("nav>0", "nav > 0"):
                errors.append("table nav_data is missing the CHECK (nav > 0) constraint")

    for table in ("nav_data", "isin_data"):
        fks = conn.execute(f"PRAGMA foreign_key_list({table})").fetchall()
        if len(fks) != 1:
            errors.append(
                f"table {table} must have exactly one foreign key "
                f"(got {len(fks)}: {[(fk[2], fk[3], fk[4]) for fk in fks]})")
        else:
            # row layout: (id, seq, table, from, to, on_update, on_delete, match)
            fk = fks[0]
            if (fk[2], fk[3], fk[4]) != _EXPECTED_FK:
                errors.append(
                    f"table {table} foreign key must be scheme_code -> "
                    f"scheme_data(scheme_code), got {fk[3]} -> {fk[2]}({fk[4]})")

    # user-created indexes must be exactly the two ISIN lookup indexes
    user_indexes: dict[str, tuple[str, ...]] = {}
    for table in _EXPECTED_COLUMNS:
        for row in conn.execute(f"PRAGMA index_list({table})"):
            # (seq, name, unique, origin, partial); origin 'c' == CREATE INDEX
            if row[3] == "c":
                cols = tuple(r[2] for r in conn.execute(
                    f"PRAGMA index_info({row[1]})"))
                user_indexes[row[1]] = (table, cols)
    for name in _LEGACY_REDUNDANT_INDEXES:
        if name in user_indexes:
            errors.append(f"legacy redundant index {name} must not exist")
    for name, expected in _EXPECTED_USER_INDEXES.items():
        if user_indexes.get(name) != expected:
            errors.append(
                f"missing or wrong index {name}: expected {expected}, "
                f"got {user_indexes.get(name)}")
    for name, (table, cols) in sorted(user_indexes.items()):
        if name not in _EXPECTED_USER_INDEXES:
            errors.append(f"unexpected user index {name} on {table}{cols}")


def validate_database(path, *, full: bool = False, latest_date: str | None = None,
                      min_latest_rows: int | None = None,
                      required_schemes: Iterable[int] = ()) -> ValidationReport:
    """Validate the database at ``path`` (opened read-only).

    ``errors`` carries every problem; ``shortfall_errors`` is the subset that
    describes missing/stale data rather than a broken database.  ``ok`` is
    True iff ``errors`` is empty.
    """
    errors: list[str] = []
    shortfalls: list[str] = []
    warnings: list[str] = []
    db_latest: str | None = None
    latest_row_count = 0

    path = Path(path)
    if not path.is_file():
        errors.append(f"database file not found: {path}")
        return ValidationReport(False, errors, shortfalls, warnings, None, 0)
    try:
        conn = _open_read_only(path)
    except sqlite3.Error as exc:
        errors.append(f"cannot open database {path}: {exc}")
        return ValidationReport(False, errors, shortfalls, warnings, None, 0)

    try:
        try:
            _validate_schema(conn, errors)
        except sqlite3.Error as exc:
            errors.append(f"schema validation failed: {exc}")
            return ValidationReport(False, errors, shortfalls, warnings, None, 0)

        try:
            scheme_count = conn.execute(
                "SELECT COUNT(*) FROM scheme_data").fetchone()[0]
            nav_count = conn.execute(
                "SELECT COUNT(*) FROM nav_data").fetchone()[0]
            if scheme_count == 0:
                errors.append("scheme_data is empty")
            if nav_count == 0:
                errors.append("nav_data is empty")
        except sqlite3.Error as exc:
            errors.append(f"structural check failed: {exc}")
            return ValidationReport(False, errors, shortfalls, warnings, None, 0)

        try:
            bad_nav = conn.execute(
                "SELECT COUNT(*) FROM nav_data WHERE date >= ? AND "
                "(nav IS NULL OR typeof(nav) NOT IN ('integer','real') OR nav <= 0)",
                (NAV_QUICK_CHECK_CUTOFF,)).fetchone()[0]
            if bad_nav:
                errors.append(
                    f"{bad_nav} NAV rows dated on/after {NAV_QUICK_CHECK_CUTOFF} "
                    f"are NULL, non-numeric, or not positive")
            bad_date = conn.execute(
                "SELECT COUNT(*) FROM nav_data WHERE date >= ? AND "
                f"date NOT GLOB '{_ISO_DATE_GLOB}'",
                (NAV_QUICK_CHECK_CUTOFF,)).fetchone()[0]
            if bad_date:
                errors.append(
                    f"{bad_date} NAV rows dated on/after {NAV_QUICK_CHECK_CUTOFF} "
                    f"do not use ISO YYYY-MM-DD dates")
        except sqlite3.Error as exc:
            errors.append(f"NAV row check failed: {exc}")

        try:
            row = conn.execute("SELECT MAX(date), COUNT(*) FROM nav_data "
                               "WHERE date = (SELECT MAX(date) FROM nav_data)"
                               ).fetchone()
            db_latest = row[0]
            latest_row_count = row[1] or 0
        except sqlite3.Error as exc:
            errors.append(f"latest-date lookup failed: {exc}")

        if full:
            try:
                integrity = conn.execute(
                    "PRAGMA integrity_check").fetchone()[0]
                if integrity != "ok":
                    errors.append(f"integrity_check: {integrity}")
                fk_violations = conn.execute(
                    "PRAGMA foreign_key_check").fetchall()
                if fk_violations:
                    errors.append(
                        f"foreign_key_check reported {len(fk_violations)} "
                        f"violations")
                bad_nav_all = conn.execute(
                    "SELECT COUNT(*) FROM nav_data WHERE "
                    "nav IS NULL OR typeof(nav) NOT IN ('integer','real') "
                    "OR nav <= 0").fetchone()[0]
                if bad_nav_all:
                    errors.append(
                        f"{bad_nav_all} NAV rows are NULL, non-numeric, "
                        f"or not positive")
                bad_date_all = conn.execute(
                    "SELECT COUNT(*) FROM nav_data WHERE "
                    f"date NOT GLOB '{_ISO_DATE_GLOB}'").fetchone()[0]
                if bad_date_all:
                    errors.append(
                        f"{bad_date_all} NAV rows do not use ISO YYYY-MM-DD dates")
            except sqlite3.Error as exc:
                errors.append(f"full validation failed: {exc}")

        if latest_date is not None:
            try:
                target_rows = conn.execute(
                    "SELECT COUNT(*) FROM nav_data WHERE date = ?",
                    (latest_date,)).fetchone()[0]
                if target_rows == 0:
                    shortfalls.append(
                        f"no NAV rows for target date {latest_date}")
                if db_latest is not None and db_latest < latest_date:
                    shortfalls.append(
                        f"latest data older than expected: database max date "
                        f"is {db_latest}, expected {latest_date}")
            except sqlite3.Error as exc:
                errors.append(f"target-date check failed: {exc}")

        if min_latest_rows is not None:
            try:
                target = latest_date if latest_date is not None else db_latest
                if target is not None:
                    count = conn.execute(
                        "SELECT COUNT(*) FROM nav_data WHERE date = ?",
                        (target,)).fetchone()[0]
                    if count < min_latest_rows:
                        shortfalls.append(
                            f"only {count} NAV rows on {target}, "
                            f"expected at least {min_latest_rows}")
            except sqlite3.Error as exc:
                errors.append(f"min-rows check failed: {exc}")

        for code in required_schemes:
            try:
                present = conn.execute(
                    "SELECT 1 FROM scheme_data WHERE scheme_code = ?",
                    (code,)).fetchone()
                if present is None:
                    shortfalls.append(f"required scheme {code} missing from scheme_data")
                    continue
                if latest_date is not None:
                    has_nav = conn.execute(
                        "SELECT 1 FROM nav_data WHERE scheme_code = ? AND date = ?",
                        (code, latest_date)).fetchone()
                else:
                    has_nav = conn.execute(
                        "SELECT 1 FROM nav_data WHERE scheme_code = ?",
                        (code,)).fetchone()
                if has_nav is None:
                    where = f" on {latest_date}" if latest_date is not None else ""
                    shortfalls.append(
                        f"required scheme {code} has no NAV row{where}")
            except sqlite3.Error as exc:
                errors.append(f"required-scheme check failed for {code}: {exc}")
    finally:
        conn.close()

    errors.extend(shortfalls)
    return ValidationReport(
        ok=not errors,
        errors=errors,
        shortfall_errors=shortfalls,
        warnings=warnings,
        latest_date=db_latest,
        latest_row_count=latest_row_count,
    )


def _print_report(report: ValidationReport) -> None:
    print(f"latest date: {report.latest_date} "
          f"({report.latest_row_count} rows)")
    for message in report.errors:
        print(f"ERROR: {message}", file=sys.stderr)
    for message in report.warnings:
        print(f"warning: {message}")
    if report.ok:
        print("database OK")


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(
        prog="amfi.validate_db",
        description="Validate a funds.db database built by the AMFI pipeline.")
    parser.add_argument("--db", default="funds.db",
                        help="path to the database (default: funds.db)")
    parser.add_argument("--full", action="store_true",
                        help="run integrity_check, foreign_key_check, and "
                             "validate every row")
    parser.add_argument("--latest-date", default=None,
                        help="ISO date the database must have data for")
    parser.add_argument("--min-latest-rows", type=int, default=None,
                        help="minimum NAV rows on the latest/target date")
    parser.add_argument("--required-scheme", action="append", type=int,
                        default=[], metavar="CODE",
                        help="scheme code that must exist (repeatable)")
    parser.add_argument("--publication-canary", action="store_true",
                        help="publication canary mode: weekend targets are "
                             "skipped; weekday shortfalls are reported but "
                             "only operational errors fail")
    parser.add_argument("--target-date", default=None,
                        help="ISO target date for --publication-canary "
                             "(default: yesterday IST)")
    args = parser.parse_args(argv)

    if args.publication_canary:
        if args.target_date:
            try:
                target = date.fromisoformat(args.target_date)
            except ValueError:
                parser.error(f"--target-date must be an ISO date: "
                             f"{args.target_date!r}")
                raise  # unreachable; parser.error exits
        else:
            target = default_publication_date()
        if not publication_canary_applicable(target):
            print(f"publication canary: {target.isoformat()} is a weekend; "
                  f"skipping (AMFI does not publish)")
            return 0
        report = validate_database(
            args.db, latest_date=target.isoformat(),
            min_latest_rows=args.min_latest_rows,
            required_schemes=tuple(args.required_scheme))
    else:
        report = validate_database(
            args.db, full=args.full, latest_date=args.latest_date,
            min_latest_rows=args.min_latest_rows,
            required_schemes=tuple(args.required_scheme))

    _print_report(report)
    return 0 if report.ok else 1


if __name__ == "__main__":
    raise SystemExit(main())
