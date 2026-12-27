"""SQLite schema and batch upsert helpers for the AMFI funds database.

The schema is the corrected post-overhaul version (issue #34): the nav_data
foreign key points at the real ``scheme_data`` table, NAVs are constrained
positive, and only the two ISIN lookup indexes are created (the legacy
``scheme_code_index`` / ``date_index`` / ``isin_index3`` indexes duplicated
primary keys and were dropped).

All upserts use explicit column lists and ``INSERT ... ON CONFLICT ... DO
UPDATE`` (never ``INSERT OR REPLACE``, which deletes and re-inserts rows and
would break foreign-key semantics).  Within one batch the last row wins.
"""

from __future__ import annotations

import sqlite3
from pathlib import Path
from typing import Iterable, Sequence

__all__ = [
    "CHUNK_SIZE",
    "create_connection",
    "create_schema",
    "create_indexes",
    "upsert_schemes",
    "upsert_isins",
    "upsert_navs",
]

CHUNK_SIZE = 5000

_SCHEMA_DDL = (
    """
    CREATE TABLE scheme_data (
      scheme_code INTEGER PRIMARY KEY,
      scheme_name TEXT NOT NULL
    )
    """,
    """
    CREATE TABLE nav_data (
      scheme_code INTEGER NOT NULL,
      date TEXT NOT NULL,
      nav REAL NOT NULL CHECK (nav > 0),
      PRIMARY KEY (scheme_code, date),
      FOREIGN KEY (scheme_code) REFERENCES scheme_data(scheme_code)
    )
    """,
    """
    CREATE TABLE isin_data (
      scheme_code INTEGER PRIMARY KEY,
      isin_payout TEXT NOT NULL DEFAULT '',
      isin_reinvestment TEXT NOT NULL DEFAULT '',
      FOREIGN KEY (scheme_code) REFERENCES scheme_data(scheme_code)
    )
    """,
)


def create_connection(db_path, *, foreign_keys: bool = True) -> sqlite3.Connection:
    """Open a connection; enable ``PRAGMA foreign_keys`` unless disabled.

    Errors (bad path, unreadable file) propagate — they are never swallowed.
    """
    conn = sqlite3.connect(str(db_path))
    if foreign_keys:
        conn.execute("PRAGMA foreign_keys=ON")
    return conn


def create_schema(conn: sqlite3.Connection) -> None:
    """Create the exact post-overhaul tables (see module docstring)."""
    conn.execute(_SCHEMA_DDL[0])
    conn.execute(_SCHEMA_DDL[1])
    conn.execute(_SCHEMA_DDL[2])


def create_indexes(conn: sqlite3.Connection) -> None:
    """Create the two ISIN lookup indexes (and nothing else)."""
    conn.execute("CREATE INDEX IF NOT EXISTS isin_index1 ON isin_data(isin_payout)")
    conn.execute("CREATE INDEX IF NOT EXISTS isin_index2 ON isin_data(isin_reinvestment)")


def _chunked(rows: Sequence) -> Iterable[Sequence]:
    for start in range(0, len(rows), CHUNK_SIZE):
        yield rows[start:start + CHUNK_SIZE]


def upsert_schemes(conn: sqlite3.Connection,
                   rows: Sequence[tuple[int, str]]) -> int:
    """Upsert scheme names; a blank incoming name never overwrites a stored one."""
    statement = (
        "INSERT INTO scheme_data(scheme_code, scheme_name) VALUES (?, ?) "
        "ON CONFLICT(scheme_code) DO UPDATE SET scheme_name = "
        "CASE WHEN excluded.scheme_name <> '' "
        "THEN excluded.scheme_name ELSE scheme_data.scheme_name END"
    )
    for chunk in _chunked(list(rows)):
        conn.executemany(statement, chunk)
    return len(rows)


def upsert_isins(conn: sqlite3.Connection,
                 rows: Sequence[tuple[int, str, str]]) -> int:
    """Upsert ISINs; each column updates independently and only when non-empty."""
    statement = (
        "INSERT INTO isin_data(scheme_code, isin_payout, isin_reinvestment) "
        "VALUES (?, ?, ?) "
        "ON CONFLICT(scheme_code) DO UPDATE SET "
        "isin_payout = CASE WHEN excluded.isin_payout <> '' "
        "THEN excluded.isin_payout ELSE isin_data.isin_payout END, "
        "isin_reinvestment = CASE WHEN excluded.isin_reinvestment <> '' "
        "THEN excluded.isin_reinvestment ELSE isin_data.isin_reinvestment END"
    )
    for chunk in _chunked(list(rows)):
        conn.executemany(statement, chunk)
    return len(rows)


def upsert_navs(conn: sqlite3.Connection,
                rows: Sequence[tuple[int, str, float]]) -> int:
    """Upsert NAVs; the last row for a (scheme_code, date) key wins."""
    statement = (
        "INSERT INTO nav_data(scheme_code, date, nav) VALUES (?, ?, ?) "
        "ON CONFLICT(scheme_code, date) DO UPDATE SET nav = excluded.nav"
    )
    for chunk in _chunked(list(rows)):
        conn.executemany(statement, chunk)
    return len(rows)
