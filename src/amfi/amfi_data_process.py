"""Rebuild funds.db from the downloaded AMFI CSV corpus (issue #34).

The rebuild is clean and constrained: every CSV under the data directory is
parsed with the shared column-name parser, rows are validated, scheme names
are composed to their canonical display form (Android parity), and the whole
database is built into a temporary file that atomically replaces the output
only after it passes validation.  Any parse or validation failure preserves
the previous database untouched.
"""

from __future__ import annotations

import argparse
import os
import sys
import uuid
from dataclasses import dataclass, field
from pathlib import Path

if not __package__:
    # direct-script execution: make the amfi package importable
    sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from amfi.amfi_csv import (
    AmfiFormatError,
    AmfiRecord,
    compose_scheme_display_name,
    parse_amfi_bytes,
)
from amfi.db_util import (
    create_connection,
    create_indexes,
    create_schema,
    upsert_isins,
    upsert_navs,
    upsert_schemes,
)
from amfi.validate_db import ValidationReport, validate_database

__all__ = ["BuildStats", "BuildError", "ingest_records", "build_database", "main"]

# Blank-name records for not-yet-named scheme codes are skipped; only the
# first 20 are reported in detail to keep logs bounded.
BLANK_NAME_WARNING_SAMPLES = 20


class BuildError(Exception):
    """Raised when a rebuild cannot complete; the output stays untouched."""


@dataclass
class BuildStats:
    files: int = 0
    records: int = 0
    valid_nav_rows: int = 0
    invalid_nav_rows: int = 0
    schemes: int = 0            # scheme-name upserts performed
    isin_rows: int = 0
    display_name_warnings: list = field(default_factory=list)
    skipped_blank_name_count: int = 0


def _clean_isin(token: str) -> str:
    t = token.strip()
    return "" if t.lower() in ("", "-", "na", "n.a.") else t


def ingest_records(conn, records, stats: BuildStats,
                   named_codes: set) -> None:
    """Ingest one file's records into the open connection (no commit).

    ``named_codes`` tracks scheme codes that have been seen with a
    non-empty name; blank-name records for unknown codes are skipped
    entirely (no scheme, ISIN, or NAV rows) because they cannot be
    identified, while blank names for already-named codes keep the stored
    name and still contribute ISIN/NAV rows.
    """
    scheme_rows: list[tuple[int, str]] = []
    isin_rows: list[tuple[int, str, str]] = []
    nav_rows: list[tuple[int, str, float]] = []
    blank_samples = 0

    for record in records:
        stats.records += 1
        if record.scheme_name:
            warnings: list[str] = []
            display = compose_scheme_display_name(
                record.scheme_name, record.plan, record.option_type,
                warnings=warnings)
            for warning in warnings:
                stats.display_name_warnings.append(
                    f"scheme {record.scheme_code}: {warning}")
            scheme_rows.append((record.scheme_code, display))
            named_codes.add(record.scheme_code)
            stats.schemes += 1
        elif record.scheme_code not in named_codes:
            stats.skipped_blank_name_count += 1
            if blank_samples < BLANK_NAME_WARNING_SAMPLES:
                blank_samples += 1
                print(f"warning: skipped blank-name record "
                      f"scheme_code={record.scheme_code} "
                      f"line={record.line_number}", file=sys.stderr)
            continue
        isin_rows.append((record.scheme_code,
                          _clean_isin(record.isin_payout),
                          _clean_isin(record.isin_reinvestment)))
        stats.isin_rows += 1
        if record.nav is not None:
            nav_rows.append((record.scheme_code, record.date, record.nav))
            stats.valid_nav_rows += 1
        else:
            stats.invalid_nav_rows += 1

    if stats.skipped_blank_name_count > BLANK_NAME_WARNING_SAMPLES:
        print(f"warning: {stats.skipped_blank_name_count} blank-name records "
              f"skipped in total", file=sys.stderr)

    # parents first so foreign keys are satisfied, in deterministic order
    upsert_schemes(conn, scheme_rows)
    upsert_isins(conn, isin_rows)
    upsert_navs(conn, nav_rows)


def _cleanup_temp(temp_path: Path) -> None:
    for suffix in ("", "-journal", "-wal", "-shm"):
        candidate = Path(str(temp_path) + suffix)
        try:
            candidate.unlink()
        except FileNotFoundError:
            pass
        except OSError:
            pass


def _discover_csv_files(data_dir: Path) -> list[Path]:
    return sorted(
        (p for p in data_dir.rglob("*.csv") if p.is_file()),
        key=lambda p: p.relative_to(data_dir).as_posix(),
    )


def build_database(data_dir, output) -> BuildStats:
    """Rebuild the database at ``output`` from all CSVs under ``data_dir``.

    Raises :class:`BuildError` on any failure; in that case ``output`` is
    left exactly as it was and all temporary files are removed.
    """
    data_dir = Path(data_dir)
    output = Path(output)
    csv_files = _discover_csv_files(data_dir)
    if not csv_files:
        raise BuildError(f"no CSV files found under {data_dir}")

    output.parent.mkdir(parents=True, exist_ok=True)
    temp_path = output.parent / f"{output.name}.tmp-{os.getpid()}-{uuid.uuid4().hex}"
    stats = BuildStats()
    named_codes: set = set()

    conn = None
    try:
        conn = create_connection(temp_path, foreign_keys=True)
        conn.execute("PRAGMA journal_mode=OFF")
        conn.execute("PRAGMA synchronous=OFF")
        create_schema(conn)
        for csv_file in csv_files:
            relative = csv_file.relative_to(data_dir).as_posix()
            try:
                document = parse_amfi_bytes(csv_file.read_bytes())
            except (AmfiFormatError, OSError) as exc:
                raise BuildError(f"{relative}: {exc}") from exc
            stats.files += 1
            # stats.records is accumulated inside ingest_records
            ingest_records(conn, document.records, stats, named_codes)
            conn.commit()
        create_indexes(conn)
        conn.commit()
        conn.close()
        conn = None

        report: ValidationReport = validate_database(temp_path, full=False)
        if not report.ok:
            raise BuildError(
                "rebuilt database failed validation: " + "; ".join(report.errors))
        os.replace(temp_path, output)
        _cleanup_temp(temp_path)
        return stats
    except BaseException:
        if conn is not None:
            try:
                conn.close()
            except Exception:
                pass
        _cleanup_temp(temp_path)
        raise


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(
        prog="amfi.amfi_data_process",
        description="Rebuild funds.db from the AMFI CSV corpus under --data-dir.")
    parser.add_argument("--data-dir", default="data",
                        help="directory containing YYYY/MM/DD.csv files "
                             "(default: data)")
    parser.add_argument("--output", default="funds.db",
                        help="output database path (default: funds.db)")
    args = parser.parse_args(argv)

    try:
        stats = build_database(args.data_dir, args.output)
    except BuildError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 1
    print(
        f"built {args.output}: files={stats.files} records={stats.records} "
        f"valid_nav_rows={stats.valid_nav_rows} "
        f"invalid_nav_rows={stats.invalid_nav_rows} "
        f"schemes={stats.schemes} isin_rows={stats.isin_rows} "
        f"skipped_blank_name={stats.skipped_blank_name_count} "
        f"display_name_warnings={len(stats.display_name_warnings)}")
    for warning in stats.display_name_warnings:
        print(f"warning: {warning}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
