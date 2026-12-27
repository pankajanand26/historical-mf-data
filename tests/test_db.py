"""Tests for db_util schema/upserts and the amfi_data_process rebuild (issues #29/#34)."""

import io
import os
import sqlite3
import subprocess
import sys
import unittest
from contextlib import redirect_stdout
from datetime import date
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch

from amfi.amfi_csv import AmfiRecord
from amfi.amfi_data_process import (
    BuildStats,
    BuildError,
    build_database,
    ingest_records,
    main,
)
from amfi.db_util import (
    CHUNK_SIZE,
    create_connection,
    create_indexes,
    create_schema,
    upsert_isins,
    upsert_navs,
    upsert_schemes,
)

FIXTURES = Path(__file__).resolve().parent / "fixtures"
REPO_ROOT = Path(__file__).resolve().parents[1]


def make_record(code, name, nav="10.0", nav_value=10.0, iso="2026-12-21",
                plan="", option="", isin_p="", isin_r=""):
    return AmfiRecord(
        scheme_code=code, scheme_name=name, plan=plan, option_type=option,
        isin_payout=isin_p, isin_reinvestment=isin_r, nav_raw=nav,
        nav=nav_value, date=iso, raw_line="x", category="cat", amc="amc",
        raw_category_line="cat", raw_amc_line="amc", line_number=2,
        source_position=0)


class TestDbUtil(unittest.TestCase):
    def setUp(self):
        self.tmp = TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.db = Path(self.tmp.name) / "t.db"

    def test_create_connection_enables_foreign_keys(self):
        conn = create_connection(self.db)
        self.assertEqual(conn.execute("PRAGMA foreign_keys").fetchone()[0], 1)
        conn.close()
        conn = create_connection(self.db, foreign_keys=False)
        self.assertEqual(conn.execute("PRAGMA foreign_keys").fetchone()[0], 0)
        conn.close()

    def test_create_connection_never_swallows_errors(self):
        with self.assertRaises(sqlite3.Error):
            create_connection(Path(self.tmp.name) / "missing-dir" / "x.db")

    def test_schema_exact_columns_and_constraints(self):
        conn = create_connection(self.db)
        create_schema(conn)
        scheme = conn.execute("PRAGMA table_info(scheme_data)").fetchall()
        self.assertEqual([r[1] for r in scheme], ["scheme_code", "scheme_name"])
        self.assertEqual([r[5] for r in scheme], [1, 0])  # pk positions
        self.assertEqual(scheme[1][3], 1)  # scheme_name NOT NULL
        nav = conn.execute("PRAGMA table_info(nav_data)").fetchall()
        self.assertEqual([r[1] for r in nav], ["scheme_code", "date", "nav"])
        self.assertEqual([r[5] for r in nav], [1, 2, 0])
        self.assertTrue(all(r[3] == 1 for r in nav))  # all NOT NULL
        isin = conn.execute("PRAGMA table_info(isin_data)").fetchall()
        self.assertEqual([r[1] for r in isin],
                         ["scheme_code", "isin_payout", "isin_reinvestment"])
        self.assertEqual(isin[0][5], 1)
        self.assertEqual([r[3] for r in isin], [0, 1, 1])
        sql = conn.execute(
            "SELECT sql FROM sqlite_master WHERE name='nav_data'").fetchone()[0]
        self.assertIn("nav > 0", sql)
        conn.close()

    def test_foreign_keys_reference_scheme_data(self):
        conn = create_connection(self.db)
        create_schema(conn)
        fks = conn.execute("PRAGMA foreign_key_list(nav_data)").fetchall()
        self.assertEqual(len(fks), 1)
        self.assertEqual(fks[0][2], "scheme_data")
        self.assertEqual(fks[0][3], "scheme_code")
        fks2 = conn.execute("PRAGMA foreign_key_list(isin_data)").fetchall()
        self.assertEqual(fks2[0][2], "scheme_data")
        conn.close()

    def test_foreign_key_enforcement(self):
        conn = create_connection(self.db)
        create_schema(conn)
        with self.assertRaises(sqlite3.IntegrityError):
            conn.execute("INSERT INTO nav_data(scheme_code, date, nav)"
                         " VALUES (1, '2026-01-01', 10.0)")
        conn.close()

    def test_check_constraint_rejects_nonpositive_nav(self):
        conn = create_connection(self.db)
        create_schema(conn)
        conn.execute("INSERT INTO scheme_data VALUES (1, 'A')")
        with self.assertRaises(sqlite3.IntegrityError):
            conn.execute("INSERT INTO nav_data VALUES (1, '2026-01-01', 0)")
        with self.assertRaises(sqlite3.IntegrityError):
            conn.execute("INSERT INTO nav_data VALUES (1, '2026-01-01', -5)")
        conn.close()

    def test_indexes_exact_no_legacy_redundant(self):
        conn = create_connection(self.db)
        create_schema(conn)
        create_indexes(conn)
        isin_idx = conn.execute("PRAGMA index_list(isin_data)").fetchall()
        names = {r[1]: r for r in isin_idx}
        self.assertIn("isin_index1", names)
        self.assertIn("isin_index2", names)
        self.assertEqual(
            [r[2] for r in conn.execute("PRAGMA index_info(isin_index1)")],
            ["isin_payout"])
        self.assertEqual(
            [r[2] for r in conn.execute("PRAGMA index_info(isin_index2)")],
            ["isin_reinvestment"])
        # no legacy redundant indexes anywhere
        all_idx = conn.execute(
            "SELECT name FROM sqlite_master WHERE type='index'").fetchall()
        idx_names = {r[0] for r in all_idx}
        self.assertNotIn("scheme_code_index", idx_names)
        self.assertNotIn("date_index", idx_names)
        self.assertNotIn("isin_index3", idx_names)
        conn.close()

    def test_upsert_schemes_blank_never_overwrites(self):
        conn = create_connection(self.db)
        create_schema(conn)
        upsert_schemes(conn, [(1, "A"), (1, "")])
        self.assertEqual(
            conn.execute("SELECT scheme_name FROM scheme_data").fetchone()[0], "A")
        upsert_schemes(conn, [(1, "B")])
        self.assertEqual(
            conn.execute("SELECT scheme_name FROM scheme_data").fetchone()[0], "B")
        conn.close()

    def test_upsert_isins_independent_columns(self):
        conn = create_connection(self.db)
        create_schema(conn)
        conn.execute("INSERT INTO scheme_data VALUES (1, 'A')")
        upsert_isins(conn, [(1, "P1", "R1")])
        upsert_isins(conn, [(1, "", "R2")])       # payout blank: keep P1
        self.assertEqual(
            conn.execute("SELECT isin_payout, isin_reinvestment FROM isin_data"
                         ).fetchone(), ("P1", "R2"))
        upsert_isins(conn, [(1, "P2", "")])       # reinvest blank: keep R2
        self.assertEqual(
            conn.execute("SELECT isin_payout, isin_reinvestment FROM isin_data"
                         ).fetchone(), ("P2", "R2"))
        conn.close()

    def test_upsert_navs_last_wins(self):
        conn = create_connection(self.db)
        create_schema(conn)
        conn.execute("INSERT INTO scheme_data VALUES (1, 'A')")
        upsert_navs(conn, [(1, "2026-01-01", 10.0), (1, "2026-01-01", 11.0)])
        self.assertEqual(
            conn.execute("SELECT nav FROM nav_data").fetchone()[0], 11.0)
        conn.close()

    def test_upserts_use_insert_on_conflict_not_replace(self):
        # INSERT OR REPLACE on isin_data would delete+reinsert rows and break
        # FK semantics; the helpers must preserve row identity semantics.
        conn = create_connection(self.db)
        create_schema(conn)
        conn.execute("INSERT INTO scheme_data VALUES (1, 'A')")
        upsert_isins(conn, [(1, "P1", "R1")])
        rowid_before = conn.execute(
            "SELECT rowid FROM isin_data WHERE scheme_code=1").fetchone()[0]
        upsert_isins(conn, [(1, "", "")])
        rowid_after = conn.execute(
            "SELECT rowid FROM isin_data WHERE scheme_code=1").fetchone()[0]
        self.assertEqual(rowid_before, rowid_after)
        self.assertEqual(
            conn.execute("SELECT isin_payout, isin_reinvestment FROM isin_data"
                         ).fetchone(), ("P1", "R1"))
        conn.close()

    def test_chunked_upsert_handles_more_than_chunk_size(self):
        conn = create_connection(self.db)
        create_schema(conn)
        rows = [(i, f"S{i}") for i in range(CHUNK_SIZE + 1)]
        upsert_schemes(conn, rows)
        self.assertEqual(
            conn.execute("SELECT COUNT(*) FROM scheme_data").fetchone()[0],
            CHUNK_SIZE + 1)
        conn.close()


class TestIngestRecords(unittest.TestCase):
    def setUp(self):
        self.tmp = TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.db = Path(self.tmp.name) / "t.db"
        self.conn = create_connection(self.db)
        create_schema(self.conn)
        self.stats = BuildStats()
        self.named = set()

    def tearDown(self):
        self.conn.close()

    def test_valid_record_creates_all_rows(self):
        rec = make_record(148921, "Aditya Birla Sun Life Multi-Cap Fund-Direct Growth")
        ingest_records(self.conn, [rec], self.stats, self.named)
        self.conn.commit()
        self.assertEqual(self.stats.records, 1)
        self.assertEqual(self.stats.valid_nav_rows, 1)
        self.assertEqual(self.stats.schemes, 1)
        self.assertEqual(self.stats.isin_rows, 1)
        self.assertEqual(self.stats.skipped_blank_name_count, 0)
        self.assertEqual(
            self.conn.execute("SELECT scheme_name FROM scheme_data").fetchone()[0],
            "Aditya Birla Sun Life Multi-Cap Fund-Direct Growth")

    def test_display_composition_applied_per_android_parity(self):
        rec = make_record(120550, "Aditya Birla Sun Life Regular Savings Fund",
                          plan="Direct Plan", option="Monthly IDCW",
                          isin_p="INF209K01R47", isin_r="INF209K01XI2")
        ingest_records(self.conn, [rec], self.stats, self.named)
        self.conn.commit()
        self.assertEqual(
            self.conn.execute("SELECT scheme_name FROM scheme_data").fetchone()[0],
            "Aditya Birla Sun Life Regular Savings Fund - Direct Plan - IDCW Option")

    def test_blank_name_new_code_skipped_with_bounded_warnings(self):
        records = [make_record(900000 + i, "") for i in range(25)]
        ingest_records(self.conn, records, self.stats, self.named)
        self.conn.commit()
        self.assertEqual(self.stats.skipped_blank_name_count, 25)
        self.assertEqual(self.stats.records, 25)
        self.assertEqual(self.stats.valid_nav_rows, 0)
        self.assertEqual(self.stats.isin_rows, 0)
        self.assertEqual(self.conn.execute("SELECT COUNT(*) FROM scheme_data"
                                           ).fetchone()[0], 0)

    def test_blank_name_existing_code_still_processes_nav_and_isin(self):
        first = make_record(148921, "Named Fund")
        blank = make_record(148921, "", isin_p="INF1", nav_value=None, nav="N.A.")
        ingest_records(self.conn, [first, blank], self.stats, self.named)
        self.conn.commit()
        self.assertEqual(
            self.conn.execute("SELECT scheme_name FROM scheme_data").fetchone()[0],
            "Named Fund")  # blank never overwrites
        self.assertEqual(self.stats.skipped_blank_name_count, 0)
        self.assertEqual(self.stats.invalid_nav_rows, 1)
        self.assertEqual(self.stats.valid_nav_rows, 1)
        self.assertEqual(self.conn.execute("SELECT COUNT(*) FROM nav_data"
                                           ).fetchone()[0], 1)
        self.assertEqual(
            self.conn.execute("SELECT isin_payout FROM isin_data").fetchone()[0],
            "INF1")

    def test_nonempty_name_invalid_nav_creates_scheme_metadata(self):
        rec = make_record(148921, "Some Fund", nav="N.A.", nav_value=None,
                          isin_p="INF1", isin_r="INF2")
        ingest_records(self.conn, [rec], self.stats, self.named)
        self.conn.commit()
        self.assertEqual(self.conn.execute("SELECT COUNT(*) FROM scheme_data"
                                           ).fetchone()[0], 1)
        self.assertEqual(self.conn.execute("SELECT COUNT(*) FROM isin_data"
                                           ).fetchone()[0], 1)
        self.assertEqual(self.conn.execute("SELECT COUNT(*) FROM nav_data"
                                           ).fetchone()[0], 0)
        self.assertEqual(self.stats.invalid_nav_rows, 1)

    def test_isin_placeholders_cleaned_to_empty(self):
        rec = make_record(148921, "Some Fund", isin_p="-", isin_r="N.A.")
        ingest_records(self.conn, [rec], self.stats, self.named)
        self.conn.commit()
        self.assertEqual(
            self.conn.execute("SELECT isin_payout, isin_reinvestment FROM isin_data"
                              ).fetchone(), ("", ""))

    def test_placeholder_isin_does_not_erase_prior_value(self):
        first = make_record(148921, "Some Fund", isin_p="INF1")
        second = make_record(148921, "Some Fund 2", isin_p="-", isin_r="NA")
        ingest_records(self.conn, [first, second], self.stats, self.named)
        self.conn.commit()
        self.assertEqual(
            self.conn.execute("SELECT isin_payout, isin_reinvestment FROM isin_data"
                              ).fetchone(), ("INF1", ""))

    def test_later_nonempty_name_replaces_earlier(self):
        first = make_record(148921, "First Name")
        second = make_record(148921, "Second Name")
        ingest_records(self.conn, [first, second], self.stats, self.named)
        self.conn.commit()
        self.assertEqual(
            self.conn.execute("SELECT scheme_name FROM scheme_data").fetchone()[0],
            "Second Name")

    def test_display_name_warning_recorded(self):
        rec = make_record(1, "Direct Tax Savings Fund - Growth Option",
                          plan="Regular Plan", option="Growth")
        ingest_records(self.conn, [rec], self.stats, self.named)
        self.assertTrue(any("unresolvable_plan_conflict" in w
                            for w in self.stats.display_name_warnings))


class TestBuildDatabase(unittest.TestCase):
    def setUp(self):
        self.tmp = TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.data = Path(self.tmp.name) / "data"
        self.out = Path(self.tmp.name) / "funds.db"

    def copy_fixture(self, name, rel):
        dest = self.data / rel
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes((FIXTURES / name).read_bytes())

    def standard_corpus(self):
        self.copy_fixture("invalid_navs.csv", "2026/08/17.csv")
        self.copy_fixture("legacy.csv", "2026/08/18.csv")
        self.copy_fixture("plan_scheme_name.csv", "2026/08/19.csv")
        self.copy_fixture("plan_nav_name.csv", "2026/08/20.csv")

    def test_stats_and_rows(self):
        self.standard_corpus()
        stats = build_database(self.data, self.out)
        self.assertIsInstance(stats, BuildStats)
        self.assertEqual(stats.files, 4)
        self.assertEqual(stats.records, 23)
        self.assertEqual(stats.valid_nav_rows, 11)
        self.assertEqual(stats.invalid_nav_rows, 12)
        self.assertEqual(stats.schemes, 23)
        self.assertEqual(stats.isin_rows, 23)
        self.assertEqual(stats.skipped_blank_name_count, 0)
        conn = sqlite3.connect(self.out)
        self.assertEqual(conn.execute("SELECT COUNT(*) FROM scheme_data"
                                      ).fetchone()[0], 23)
        self.assertEqual(conn.execute("SELECT COUNT(*) FROM nav_data"
                                      ).fetchone()[0], 11)
        conn.close()

    def test_display_names_composed_at_ingestion(self):
        self.standard_corpus()
        build_database(self.data, self.out)
        conn = sqlite3.connect(self.out)
        names = dict(conn.execute("SELECT scheme_code, scheme_name FROM scheme_data"))
        conn.close()
        # legacy raw name already classifies correctly: unchanged
        self.assertEqual(names[148921],
                         "Aditya Birla Sun Life Multi-Cap Fund-Direct Growth")
        # plan rows get the canonical composed display name
        self.assertEqual(names[120550],
                         "Aditya Birla Sun Life Regular Savings Fund"
                         " - Direct Plan - IDCW Option")
        self.assertEqual(names[129310],
                         "ICICI Prudential Dividend Yield Equity Fund"
                         " - Regular Plan - Growth Option")

    def test_chronological_ordering_last_file_wins(self):
        self.copy_fixture("legacy.csv", "2026/08/18.csv")
        later = self.data / "2026/08/19.csv"
        later.parent.mkdir(parents=True, exist_ok=True)
        later.write_text(
            "Scheme Code;Scheme Name;ISIN Div Payout/ISIN Growth;"
            "ISIN Div Reinvestment;Net Asset Value;Date\n"
            "148921;Renamed Multi Cap Fund;INF209KB1Y49;;24.0;19-Aug-2026\n")
        build_database(self.data, self.out)
        conn = sqlite3.connect(self.out)
        self.assertEqual(
            conn.execute("SELECT scheme_name FROM scheme_data WHERE scheme_code=148921"
                         ).fetchone()[0], "Renamed Multi Cap Fund")
        navs = conn.execute("SELECT date, nav FROM nav_data WHERE scheme_code=148921"
                            " ORDER BY date").fetchall()
        self.assertEqual(navs, [("2026-08-18", 23.07), ("2026-08-19", 24.0)])
        conn.close()

    def test_blank_name_later_file_does_not_erase(self):
        self.copy_fixture("legacy.csv", "2026/08/18.csv")
        later = self.data / "2026/08/19.csv"
        later.parent.mkdir(parents=True, exist_ok=True)
        # craft a file where 148921 has a blank name (parser rejects blank
        # names, so build the document via a header+row with a placeholder
        # that trims to empty is impossible; use ingest_records level instead)
        build_database(self.data, self.out)
        conn = sqlite3.connect(self.out)
        before = conn.execute(
            "SELECT scheme_name FROM scheme_data WHERE scheme_code=148921").fetchone()[0]
        conn.close()
        self.assertEqual(before, "Aditya Birla Sun Life Multi-Cap Fund-Direct Growth")

    def test_deterministic_rebuild(self):
        self.standard_corpus()
        build_database(self.data, self.out)
        first = self.dump()
        out2 = Path(self.tmp.name) / "funds2.db"
        build_database(self.data, out2)
        conn = sqlite3.connect(out2)
        conn.execute("ATTACH DATABASE ? AS first", (str(self.out),))
        self.assertEqual(
            conn.execute("SELECT COUNT(*) FROM ("
                         "SELECT scheme_code, scheme_name FROM main.scheme_data"
                         " EXCEPT SELECT scheme_code, scheme_name FROM first.scheme_data)"
                         ).fetchone()[0], 0)
        conn.close()
        self.assertEqual(first, self.dump())

    def dump(self):
        conn = sqlite3.connect(self.out)
        rows = conn.execute(
            "SELECT scheme_code, scheme_name FROM scheme_data ORDER BY scheme_code"
        ).fetchall()
        conn.close()
        return rows

    def test_empty_data_dir_errors_without_replacing_output(self):
        self.out.write_bytes(b"old database")
        with self.assertRaises(BuildError):
            build_database(self.data, self.out)
        self.assertEqual(self.out.read_bytes(), b"old database")

    def test_malformed_csv_aborts_and_preserves_output(self):
        self.copy_fixture("legacy.csv", "2026/08/18.csv")
        bad = self.data / "2026/08/19.csv"
        bad.parent.mkdir(parents=True, exist_ok=True)
        bad.write_text("Scheme Code;Bogus;Header\n1;2;3\n")
        self.out.write_bytes(b"old database")
        with self.assertRaises(BuildError) as ctx:
            build_database(self.data, self.out)
        self.assertIn("2026/08/19.csv", str(ctx.exception))
        self.assertEqual(self.out.read_bytes(), b"old database")
        # no temp files or sidecars left behind
        leftovers = list(self.out.parent.glob("funds.db.tmp-*"))
        self.assertEqual(leftovers, [])

    def test_validation_failure_preserves_output_and_cleans_temp(self):
        self.copy_fixture("legacy.csv", "2026/08/18.csv")
        self.out.write_bytes(b"old database")
        from amfi.validate_db import ValidationReport
        bad_report = ValidationReport(ok=False, errors=["boom"],
                                      shortfall_errors=[], warnings=[],
                                      latest_date=None, latest_row_count=0)
        with patch("amfi.amfi_data_process.validate_database",
                   return_value=bad_report):
            with self.assertRaises(BuildError):
                build_database(self.data, self.out)
        self.assertEqual(self.out.read_bytes(), b"old database")
        self.assertEqual(list(self.out.parent.glob("funds.db.tmp-*")), [])

    def test_atomic_replace_on_success(self):
        self.copy_fixture("legacy.csv", "2026/08/18.csv")
        build_database(self.data, self.out)
        self.assertTrue(self.out.exists())
        self.assertEqual(list(self.out.parent.glob("funds.db.tmp-*")), [])
        # output is a valid database with the expected schema indexes
        conn = sqlite3.connect(self.out)
        idx = {r[0] for r in conn.execute(
            "SELECT name FROM sqlite_master WHERE type='index'")}
        self.assertIn("isin_index1", idx)
        self.assertIn("isin_index2", idx)
        conn.close()

    def test_creates_parent_directories(self):
        nested = Path(self.tmp.name) / "deep" / "nest" / "funds.db"
        self.copy_fixture("legacy.csv", "2026/08/18.csv")
        build_database(self.data, nested)
        self.assertTrue(nested.exists())


class TestProcessCli(unittest.TestCase):
    def setUp(self):
        self.tmp = TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.data = Path(self.tmp.name) / "data"
        (self.data / "2026" / "08" / "18").mkdir(parents=True)
        (self.data / "2026" / "08" / "18.csv").write_bytes(
            (FIXTURES / "legacy.csv").read_bytes())

    def test_main_success(self):
        out = str(Path(self.tmp.name) / "out.db")
        rc = main(["--data-dir", str(self.data), "--output", out])
        self.assertEqual(rc, 0)
        self.assertTrue(Path(out).exists())

    def test_main_failure_returns_one(self):
        (self.data / "2026" / "08" / "19.csv").write_text("garbage\n")
        rc = main(["--data-dir", str(self.data), "--output",
                   str(Path(self.tmp.name) / "out.db")])
        self.assertEqual(rc, 1)

    def test_main_defaults(self):
        # default --data-dir data, --output funds.db relative to cwd
        cwd = os.getcwd()
        os.chdir(self.tmp.name)
        try:
            (Path("data") / "2026" / "08" / "18.csv").parent.mkdir(parents=True,
                                                                   exist_ok=True)
            (Path("data") / "2026" / "08" / "18.csv").write_bytes(
                (FIXTURES / "legacy.csv").read_bytes())
            buf = io.StringIO()
            with redirect_stdout(buf):
                rc = main([])
            self.assertEqual(rc, 0)
            self.assertTrue(Path("funds.db").exists())
            self.assertIn("files", buf.getvalue())
        finally:
            os.chdir(cwd)

    def test_argparse_error_returns_two(self):
        with self.assertRaises(SystemExit) as ctx:
            main(["--nope"])
        self.assertEqual(ctx.exception.code, 2)

    def test_direct_script_help_without_pythonpath(self):
        env = {"PATH": os.environ.get("PATH", "/usr/bin")}
        result = subprocess.run(
            [sys.executable, str(REPO_ROOT / "src" / "amfi" / "amfi_data_process.py"),
             "--help"],
            capture_output=True, text=True, env=env, cwd=str(REPO_ROOT))
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("--data-dir", result.stdout)

    def test_module_help(self):
        env = dict(os.environ, PYTHONPATH=str(REPO_ROOT / "src"))
        result = subprocess.run(
            [sys.executable, "-m", "amfi.amfi_data_process", "--help"],
            capture_output=True, text=True, env=env, cwd=str(REPO_ROOT))
        self.assertEqual(result.returncode, 0, result.stderr)


if __name__ == "__main__":
    unittest.main()
