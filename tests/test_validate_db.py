"""Tests for validate_db (schema/operational/shortfall validation, issue #34)."""

import os
import sqlite3
import unittest
from datetime import date
from pathlib import Path
from tempfile import TemporaryDirectory

from amfi.db_util import create_connection, create_schema, create_indexes
from amfi.validate_db import (
    ValidationReport,
    main,
    publication_canary_applicable,
    validate_database,
)

SCHEMA_DDL = """
CREATE TABLE scheme_data (
  scheme_code INTEGER PRIMARY KEY,
  scheme_name TEXT NOT NULL
);
CREATE TABLE nav_data (
  scheme_code INTEGER NOT NULL,
  date TEXT NOT NULL,
  nav REAL NOT NULL CHECK (nav > 0),
  PRIMARY KEY (scheme_code, date),
  FOREIGN KEY (scheme_code) REFERENCES scheme_data(scheme_code)
);
CREATE TABLE isin_data (
  scheme_code INTEGER PRIMARY KEY,
  isin_payout TEXT NOT NULL DEFAULT '',
  isin_reinvestment TEXT NOT NULL DEFAULT '',
  FOREIGN KEY (scheme_code) REFERENCES scheme_data(scheme_code)
);
"""


def build_db(path, schemes=(), navs=(), isins=(), indexes=True):
    conn = create_connection(path)
    create_schema(conn)
    conn.executemany("INSERT INTO scheme_data(scheme_code, scheme_name) VALUES (?,?)", schemes)
    conn.executemany("INSERT INTO nav_data(scheme_code, date, nav) VALUES (?,?,?)", navs)
    conn.executemany(
        "INSERT INTO isin_data(scheme_code, isin_payout, isin_reinvestment) VALUES (?,?,?)", isins)
    if indexes:
        create_indexes(conn)
    conn.commit()
    conn.close()


def build_db_from_ddl(path, ddl):
    """Build a database from arbitrary DDL plus the two ISIN indexes."""
    conn = sqlite3.connect(path)
    conn.executescript(ddl)
    conn.execute("CREATE INDEX isin_index1 ON isin_data(isin_payout)")
    conn.execute("CREATE INDEX isin_index2 ON isin_data(isin_reinvestment)")
    conn.commit()
    conn.close()


class TestSchemaExactness(unittest.TestCase):
    """The validator must enforce the exact approved DDL, not a loose subset."""

    def setUp(self):
        self.tmp = TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.db = Path(self.tmp.name) / "funds.db"

    def test_approved_ddl_passes_quick_mode(self):
        build_db_from_ddl(self.db, SCHEMA_DDL)
        conn = sqlite3.connect(self.db)
        conn.execute("INSERT INTO scheme_data VALUES (1, 'A')")
        conn.execute("INSERT INTO nav_data VALUES (1, '2026-12-21', 3.0)")
        conn.execute("INSERT INTO isin_data VALUES (1, 'INF1', '')")
        conn.commit()
        conn.close()
        report = validate_database(self.db)  # quick mode, full schema checks
        self.assertEqual(report.errors, [])
        self.assertTrue(report.ok)

    def test_wrong_column_type_fails_quick_mode(self):
        build_db_from_ddl(self.db, SCHEMA_DDL.replace(
            "nav REAL NOT NULL", "nav TEXT NOT NULL"))
        report = validate_database(self.db)  # quick mode must catch types too
        self.assertFalse(report.ok)
        self.assertIn("nav", "\n".join(report.errors))
        self.assertIn("REAL", "\n".join(report.errors))

    def test_wrong_scheme_name_type_fails(self):
        build_db_from_ddl(self.db, SCHEMA_DDL.replace(
            "scheme_name TEXT NOT NULL", "scheme_name INTEGER NOT NULL"))
        report = validate_database(self.db)
        self.assertFalse(report.ok)
        self.assertIn("scheme_name", "\n".join(report.errors))

    def test_missing_isin_default_fails(self):
        build_db_from_ddl(self.db, SCHEMA_DDL.replace(
            "isin_payout TEXT NOT NULL DEFAULT ''", "isin_payout TEXT NOT NULL"))
        report = validate_database(self.db)
        self.assertFalse(report.ok)
        self.assertIn("isin_payout", "\n".join(report.errors))
        self.assertIn("default", "\n".join(report.errors).lower())

    def test_wrong_isin_default_fails(self):
        build_db_from_ddl(self.db, SCHEMA_DDL.replace(
            "DEFAULT ''", "DEFAULT 'X'"))
        report = validate_database(self.db)
        self.assertFalse(report.ok)
        joined = "\n".join(report.errors)
        self.assertIn("isin_payout", joined)
        self.assertIn("isin_reinvestment", joined)

    def test_unexpected_default_on_scheme_columns_fails(self):
        build_db_from_ddl(self.db, SCHEMA_DDL.replace(
            "scheme_name TEXT NOT NULL", "scheme_name TEXT NOT NULL DEFAULT 'x'"))
        report = validate_database(self.db)
        self.assertFalse(report.ok)
        self.assertIn("default", "\n".join(report.errors).lower())

    def test_fk_wrong_target_column_fails(self):
        # FK on scheme_code pointing at scheme_data(scheme_name) instead of
        # scheme_data(scheme_code)
        ddl = SCHEMA_DDL.replace(
            "  isin_reinvestment TEXT NOT NULL DEFAULT '',\n"
            "  FOREIGN KEY (scheme_code) REFERENCES scheme_data(scheme_code)\n",
            "  isin_reinvestment TEXT NOT NULL DEFAULT '',\n"
            "  FOREIGN KEY (scheme_code) REFERENCES scheme_data(scheme_name)\n")
        build_db_from_ddl(self.db, ddl)
        report = validate_database(self.db)
        self.assertFalse(report.ok)
        joined = "\n".join(report.errors)
        self.assertIn("foreign key", joined.lower())
        self.assertIn("scheme_name", joined)

    def test_fk_wrong_target_table_fails(self):
        ddl = SCHEMA_DDL.replace(
            "  PRIMARY KEY (scheme_code, date),\n"
            "  FOREIGN KEY (scheme_code) REFERENCES scheme_data(scheme_code)\n",
            "  PRIMARY KEY (scheme_code, date),\n"
            "  FOREIGN KEY (scheme_code) REFERENCES schemes(scheme_code)\n")
        build_db_from_ddl(self.db, ddl)
        report = validate_database(self.db)
        self.assertFalse(report.ok)
        joined = "\n".join(report.errors)
        self.assertIn("foreign key", joined.lower())
        self.assertIn("schemes", joined)

    def test_extra_foreign_key_fails(self):
        ddl = SCHEMA_DDL.replace(
            "  isin_reinvestment TEXT NOT NULL DEFAULT '',\n"
            "  FOREIGN KEY (scheme_code) REFERENCES scheme_data(scheme_code)\n",
            "  isin_reinvestment TEXT NOT NULL DEFAULT '',\n"
            "  FOREIGN KEY (scheme_code) REFERENCES scheme_data(scheme_code),\n"
            "  FOREIGN KEY (isin_payout) REFERENCES scheme_data(scheme_code)\n")
        build_db_from_ddl(self.db, ddl)
        report = validate_database(self.db)
        self.assertFalse(report.ok)
        self.assertIn("exactly one foreign key", "\n".join(report.errors))

    def test_integer_primary_key_notnull_zero_is_accepted(self):
        # INTEGER PRIMARY KEY (rowid alias) reports notnull=0 in table_info;
        # the approved DDL is exactly that, so it must pass (regression guard
        # against over-strict notnull assertions on PK columns)
        report = validate_database(self.db)
        build_db(self.db,
                 schemes=[(1, "A")],
                 navs=[(1, "2026-12-21", 3.0)],
                 isins=[(1, "INF1", "")])
        report = validate_database(self.db)
        self.assertEqual(report.errors, [])
        self.assertTrue(report.ok)


class TestValidateDatabase(unittest.TestCase):
    def setUp(self):
        self.tmp = TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.db = Path(self.tmp.name) / "funds.db"

    def test_healthy_db_passes(self):
        build_db(
            self.db,
            schemes=[(148921, "ABSL Multi-Cap Fund"), (122639, "Other Fund")],
            navs=[(148921, "2026-12-21", 23.42), (122639, "2026-12-21", 5.0),
                  (148921, "2026-12-18", 23.07)],
            isins=[(148921, "INF209KB1Y49", "")],
        )
        report = validate_database(self.db)
        self.assertTrue(report.ok, report.errors)
        self.assertEqual(report.errors, [])
        self.assertEqual(report.latest_date, "2026-12-21")
        self.assertEqual(report.latest_row_count, 2)

    def test_missing_db_is_operational_error(self):
        report = validate_database(Path(self.tmp.name) / "nope.db")
        self.assertFalse(report.ok)
        self.assertEqual(report.shortfall_errors, [])
        self.assertTrue(report.errors)

    def test_corrupt_db_is_operational_error(self):
        self.db.write_bytes(b"this is not a sqlite database at all" * 100)
        report = validate_database(self.db)
        self.assertFalse(report.ok)
        self.assertEqual(report.shortfall_errors, [])

    def test_old_schema_db_fails(self):
        # the legacy pre-overhaul schema: INT types, FK to nonexistent
        # 'schemes' table, no CHECK, redundant indexes
        conn = sqlite3.connect(self.db)
        conn.execute("CREATE TABLE scheme_data (scheme_code INT PRIMARY KEY, scheme_name TEXT)")
        conn.execute("CREATE TABLE nav_data (scheme_code INT, date DATE, nav FLOAT,"
                     " foreign key(scheme_code) references schemes(scheme_code))")
        conn.execute("CREATE TABLE isin_data (scheme_code INT, isin_payout TEXT,"
                     " isin_reinvestment TEXT,"
                     " foreign key(scheme_code) references scheme_data(scheme_code))")
        conn.execute("CREATE INDEX scheme_code_index ON scheme_data(scheme_code)")
        conn.execute("CREATE INDEX date_index ON nav_data(scheme_code, date)")
        conn.execute("CREATE INDEX isin_index1 ON isin_data(isin_payout)")
        conn.execute("CREATE INDEX isin_index3 ON isin_data(scheme_code)")
        conn.commit()
        conn.close()
        report = validate_database(self.db)
        self.assertFalse(report.ok)
        joined = "\n".join(report.errors)
        self.assertIn("nav > 0", joined)           # missing CHECK
        self.assertIn("schemes", joined)           # broken FK target
        self.assertIn("scheme_code_index", joined)  # legacy redundant index
        self.assertIn("date_index", joined)
        self.assertIn("isin_index3", joined)
        self.assertIn("isin_index2", joined)       # missing required index

    def test_missing_table_is_operational_error(self):
        conn = sqlite3.connect(self.db)
        conn.executescript(SCHEMA_DDL.replace(
            "CREATE TABLE isin_data", "CREATE TABLE ignored_isin_data"))
        conn.commit()
        conn.close()
        report = validate_database(self.db)
        self.assertFalse(report.ok)
        self.assertIn("isin_data", "\n".join(report.errors))

    def test_wrong_columns_are_operational_errors(self):
        conn = sqlite3.connect(self.db)
        conn.execute("CREATE TABLE scheme_data (scheme_code INTEGER PRIMARY KEY,"
                     " scheme_name TEXT NOT NULL, extra TEXT)")
        conn.execute("CREATE TABLE nav_data (scheme_code INTEGER NOT NULL,"
                     " date TEXT NOT NULL, nav REAL NOT NULL CHECK (nav > 0),"
                     " PRIMARY KEY (scheme_code, date),"
                     " FOREIGN KEY (scheme_code) REFERENCES scheme_data(scheme_code))")
        conn.execute("CREATE TABLE isin_data (scheme_code INTEGER PRIMARY KEY,"
                     " isin_payout TEXT NOT NULL DEFAULT '',"
                     " isin_reinvestment TEXT NOT NULL DEFAULT '',"
                     " FOREIGN KEY (scheme_code) REFERENCES scheme_data(scheme_code))")
        create_indexes(conn)
        conn.commit()
        conn.close()
        report = validate_database(self.db)
        self.assertFalse(report.ok)
        self.assertIn("extra", "\n".join(report.errors))

    def test_empty_tables_are_operational_errors(self):
        build_db(self.db)
        report = validate_database(self.db)
        self.assertFalse(report.ok)
        self.assertEqual(report.shortfall_errors, [])

    def test_bad_nav_values_post_cutoff_are_operational_errors(self):
        conn = create_connection(self.db)
        create_schema(conn)
        conn.execute("INSERT INTO scheme_data VALUES (1, 'A')")
        conn.execute("INSERT INTO scheme_data VALUES (2, 'B')")
        # bypass CHECK by inserting a text NAV (CHECK passes because 'NaN' > 0
        # in sqlite's mixed-type comparison? actually text compares greater)
        conn.execute("INSERT INTO nav_data VALUES (1, '2026-12-21', 'NaN')")
        conn.execute("INSERT INTO nav_data VALUES (2, '2026-12-21', 3.0)")
        conn.commit()
        conn.close()
        report = validate_database(self.db)
        self.assertFalse(report.ok)
        self.assertIn("nav", "\n".join(report.errors).lower())

    def test_bad_date_format_is_operational_error(self):
        conn = create_connection(self.db)
        create_schema(conn)
        conn.execute("INSERT INTO scheme_data VALUES (1, 'A')")
        conn.execute("INSERT INTO nav_data VALUES (1, '21-Dec-2026', 3.0)")
        conn.commit()
        conn.close()
        report = validate_database(self.db)
        self.assertFalse(report.ok)
        self.assertIn("date", "\n".join(report.errors).lower())

    def test_latest_date_target_missing_rows_is_shortfall(self):
        build_db(
            self.db,
            schemes=[(1, "A")],
            navs=[(1, "2026-12-18", 3.0)],
        )
        report = validate_database(self.db, latest_date="2026-12-21")
        self.assertFalse(report.ok)
        self.assertEqual(len(report.shortfall_errors), 2)  # no rows + stale max
        self.assertIn("2026-12-21", "\n".join(report.shortfall_errors))

    def test_latest_date_target_present_passes(self):
        build_db(
            self.db,
            schemes=[(1, "A")],
            navs=[(1, "2026-12-21", 3.0), (1, "2026-12-18", 2.0)],
        )
        report = validate_database(self.db, latest_date="2026-12-21")
        self.assertTrue(report.ok, report.errors)

    def test_min_latest_rows_shortfall(self):
        build_db(
            self.db,
            schemes=[(1, "A")],
            navs=[(1, "2026-12-21", 3.0)],
        )
        report = validate_database(self.db, min_latest_rows=1000)
        self.assertFalse(report.ok)
        self.assertEqual(report.shortfall_errors, report.errors)
        report2 = validate_database(self.db, min_latest_rows=1)
        self.assertTrue(report2.ok, report2.errors)

    def test_required_schemes_shortfall(self):
        build_db(
            self.db,
            schemes=[(1, "A"), (2, "B")],
            navs=[(1, "2026-12-21", 3.0)],  # scheme 2 has no NAV on target
        )
        report = validate_database(self.db, latest_date="2026-12-21",
                                   required_schemes=(1, 2, 999))
        self.assertFalse(report.ok)
        self.assertEqual(len(report.shortfall_errors), 2)  # 2 no-nav-on-date, 999 missing
        joined = "\n".join(report.shortfall_errors)
        self.assertIn("999", joined)
        self.assertIn("2", joined)

    def test_shortfalls_are_subset_of_errors(self):
        build_db(self.db, schemes=[(1, "A")], navs=[(1, "2026-12-21", 3.0)])
        report = validate_database(self.db, min_latest_rows=10, required_schemes=(7,))
        self.assertFalse(report.ok)
        for message in report.shortfall_errors:
            self.assertIn(message, report.errors)

    def test_full_mode_checks_integrity_and_foreign_keys(self):
        build_db(
            self.db,
            schemes=[(1, "A")],
            navs=[(1, "2026-12-21", 3.0)],
        )
        report = validate_database(self.db, full=True)
        self.assertTrue(report.ok, report.errors)

    def test_full_mode_catches_orphan_rows(self):
        build_db(
            self.db,
            schemes=[(1, "A")],
            navs=[(1, "2026-12-21", 3.0)],
        )
        # forge an orphan nav row with foreign_keys disabled
        conn = sqlite3.connect(self.db)
        conn.execute("PRAGMA foreign_keys=OFF")
        conn.execute("INSERT INTO nav_data VALUES (42, '2026-12-21', 9.0)")
        conn.commit()
        conn.close()
        report = validate_database(self.db, full=True)
        self.assertFalse(report.ok)
        self.assertEqual(report.shortfall_errors, [])

    def test_validation_is_read_only(self):
        build_db(
            self.db,
            schemes=[(1, "A")],
            navs=[(1, "2026-12-21", 3.0)],
        )
        before = self.db.read_bytes()
        validate_database(self.db, full=True)
        validate_database(self.db)
        self.assertEqual(self.db.read_bytes(), before)

    def test_publication_canary_applicable_weekdays_only(self):
        self.assertTrue(publication_canary_applicable(date(2026, 12, 21)))  # Monday
        self.assertTrue(publication_canary_applicable(date(2026, 12, 25)))  # Friday
        self.assertFalse(publication_canary_applicable(date(2026, 12, 26)))  # Saturday
        self.assertFalse(publication_canary_applicable(date(2026, 12, 27)))  # Sunday


class TestValidateDbCli(unittest.TestCase):
    def setUp(self):
        self.tmp = TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.db = Path(self.tmp.name) / "funds.db"
        build_db(
            self.db,
            schemes=[(148921, "A"), (122639, "B")],
            navs=[(148921, "2026-12-21", 23.42), (122639, "2026-12-21", 5.0)],
        )

    def test_cli_healthy_exit_zero(self):
        self.assertEqual(main(["--db", str(self.db)]), 0)

    def test_cli_full_healthy_exit_zero(self):
        self.assertEqual(main(["--db", str(self.db), "--full"]), 0)

    def test_cli_missing_db_exit_one(self):
        self.assertEqual(main(["--db", str(Path(self.tmp.name) / "gone.db")]), 1)

    def test_cli_min_latest_rows_failure_exit_one(self):
        self.assertEqual(
            main(["--db", str(self.db), "--min-latest-rows", "1000"]), 1)

    def test_cli_required_scheme_repeatable(self):
        self.assertEqual(
            main(["--db", str(self.db), "--required-scheme", "148921",
                  "--required-scheme", "122639"]), 0)
        self.assertEqual(
            main(["--db", str(self.db), "--required-scheme", "148921",
                  "--required-scheme", "999999"]), 1)

    def test_cli_plural_required_schemes_rejected(self):
        with self.assertRaises(SystemExit) as ctx:
            main(["--db", str(self.db), "--required-schemes", "148921"])
        self.assertEqual(ctx.exception.code, 2)

    def test_cli_latest_date_stale_exit_one(self):
        self.assertEqual(
            main(["--db", str(self.db), "--latest-date", "2026-12-22"]), 1)

    def test_cli_publication_canary_weekend_skips_without_db(self):
        # Saturday target: exits 0 before touching the (nonexistent) database
        rc = main(["--db", str(Path(self.tmp.name) / "nope.db"),
                   "--publication-canary", "--target-date", "2026-12-26"])
        self.assertEqual(rc, 0)

    def test_cli_publication_canary_weekday_uses_target(self):
        self.assertEqual(
            main(["--db", str(self.db), "--publication-canary",
                  "--target-date", "2026-12-21"]), 0)
        self.assertEqual(
            main(["--db", str(self.db), "--publication-canary",
                  "--target-date", "2026-12-22"]), 1)

    def test_cli_bad_target_date_exits_two(self):
        with self.assertRaises(SystemExit) as ctx:
            main(["--db", str(self.db), "--publication-canary",
                  "--target-date", "not-a-date"])
        self.assertEqual(ctx.exception.code, 2)

    def test_cli_bad_min_rows_exits_two(self):
        with self.assertRaises(SystemExit) as ctx:
            main(["--db", str(self.db), "--min-latest-rows", "abc"])
        self.assertEqual(ctx.exception.code, 2)


if __name__ == "__main__":
    unittest.main()
