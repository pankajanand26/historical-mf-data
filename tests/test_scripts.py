"""Tests for the pipeline scripts and the test-release workflow contract."""

import importlib.util
import json
import os
import shlex
import shutil
import stat
import subprocess
import sys
import threading
import unittest
from datetime import date
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch

REPO_ROOT = Path(__file__).resolve().parents[1]
FIXTURES = Path(__file__).resolve().parent / "fixtures"
WORKFLOW = REPO_ROOT / ".github" / "workflows" / "amfi-pipeline-test-release.yml"
PRODUCTION_WORKFLOW = REPO_ROOT / ".github" / "workflows" / "amfi-data-update.yml"


def load_script(name):
    spec = importlib.util.spec_from_file_location(
        name, REPO_ROOT / "scripts" / f"{name}.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def run_script(args, env_extra=None, cwd=None):
    env = dict(os.environ, PYTHONPATH=str(REPO_ROOT / "src"))
    if env_extra:
        env.update(env_extra)
    return subprocess.run(
        [sys.executable, str(REPO_ROOT / "scripts" / f"{args[0]}.py")] + args[1:],
        capture_output=True, text=True, env=env, cwd=cwd or str(REPO_ROOT))


def build_db(path, schemes=(), navs=()):
    from amfi.db_util import create_connection, create_indexes, create_schema
    conn = create_connection(path)
    create_schema(conn)
    conn.executemany("INSERT INTO scheme_data VALUES (?,?)", list(schemes))
    conn.executemany("INSERT INTO nav_data VALUES (?,?,?)", list(navs))
    create_indexes(conn)
    conn.commit()
    conn.close()


class TestPublicationCanaryScript(unittest.TestCase):
    def test_default_constants(self):
        result = run_script(["publication_canary", "--help"])
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("148921,122639", result.stdout)
        self.assertIn("1000", result.stdout)

    def test_weekend_target_skips_before_touching_db(self):
        # nonexistent database, Saturday target: exit 0, no DB access
        result = run_script(["publication_canary", "--db", "/nonexistent/x.db",
                             "--target-date", "2026-12-26"])
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("skip", result.stdout.lower())

    def test_weekday_shortfall_warns_but_exits_zero(self):
        with TemporaryDirectory() as tmp:
            db = Path(tmp) / "funds.db"
            build_db(db, schemes=[(148921, "A")],
                     navs=[(148921, "2026-12-21", 23.42)])  # 1 row < 1000, 122639 missing
            result = run_script(["publication_canary", "--db", str(db),
                                 "--target-date", "2026-12-21"])
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn("::warning title=Publication canary::", result.stdout)

    def test_weekday_healthy_exits_zero_without_warning(self):
        with TemporaryDirectory() as tmp:
            db = Path(tmp) / "funds.db"
            build_db(db,
                     schemes=[(148921, "A"), (122639, "B")],
                     navs=[(148921, "2026-12-21", 23.42),
                           (122639, "2026-12-21", 5.0)])
            result = run_script(["publication_canary", "--db", str(db),
                                 "--target-date", "2026-12-21",
                                 "--min-latest-rows", "2"])
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertNotIn("::warning", result.stdout)

    def test_missing_db_weekday_exits_nonzero(self):
        result = run_script(["publication_canary", "--db", "/nonexistent/x.db",
                             "--target-date", "2026-12-21"])
        self.assertEqual(result.returncode, 1)

    def test_corrupt_db_weekday_exits_nonzero(self):
        with TemporaryDirectory() as tmp:
            db = Path(tmp) / "funds.db"
            db.write_bytes(b"garbage" * 100)
            result = run_script(["publication_canary", "--db", str(db),
                                 "--target-date", "2026-12-21"])
            self.assertEqual(result.returncode, 1)

    def test_runs_without_pythonpath_from_any_cwd(self):
        # direct invocation must not require PYTHONPATH=src (repo-root src
        # bootstrap), from the repo root and from an unrelated cwd
        env = {k: v for k, v in os.environ.items() if k != "PYTHONPATH"}
        env["PATH"] = os.environ.get("PATH", "/usr/bin")
        for cwd in (str(REPO_ROOT), os.path.expanduser("~")):
            with self.subTest(cwd=cwd):
                result = subprocess.run(
                    [sys.executable,
                     str(REPO_ROOT / "scripts" / "publication_canary.py"),
                     "--help"],
                    capture_output=True, text=True, env=env, cwd=cwd)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertIn("148921,122639", result.stdout)

    def test_invalid_args_exit_two(self):
        result = run_script(["publication_canary", "--min-latest-rows", "abc"])
        self.assertEqual(result.returncode, 2)
        result = run_script(["publication_canary", "--target-date", "nope"])
        self.assertEqual(result.returncode, 2)

    def test_default_target_ties_fetch_default_end_date(self):
        # both default to the shared yesterday-IST helper
        from amfi.dates import default_publication_date
        module = load_script("publication_canary")
        self.assertEqual(module.default_target_date(), default_publication_date())


class TestCheckReleaseAssetSize(unittest.TestCase):
    def setUp(self):
        self.tmp = TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.path = Path(self.tmp.name) / "asset.tar.gz"

    def make(self, size):
        self.path.write_bytes(b"x" * size)
        return self.path

    def run_check(self, *extra):
        return run_script(["check_release_asset_size", str(self.path)] + list(extra))

    def test_below_limits_passes(self):
        self.make(50)
        result = self.run_check("--safety-limit-bytes", "100",
                                "--hard-limit-bytes", "200")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("50", result.stdout)

    def test_exact_safety_passes(self):
        self.make(100)
        result = self.run_check("--safety-limit-bytes", "100",
                                "--hard-limit-bytes", "200")
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_safety_plus_one_fails(self):
        self.make(101)
        result = self.run_check("--safety-limit-bytes", "100",
                                "--hard-limit-bytes", "200")
        self.assertEqual(result.returncode, 1)

    def test_exact_hard_fails(self):
        self.make(200)
        result = self.run_check("--safety-limit-bytes", "100",
                                "--hard-limit-bytes", "200")
        self.assertEqual(result.returncode, 1)

    def test_hard_limit_enforced_even_when_safety_raised(self):
        self.make(250)
        result = self.run_check("--safety-limit-bytes", "500",
                                "--hard-limit-bytes", "200")
        self.assertEqual(result.returncode, 1)
        self.assertIn("hard", result.stdout.lower())

    def test_missing_path_exits_two(self):
        result = run_script(["check_release_asset_size",
                             str(Path(self.tmp.name) / "nope.tar.gz")])
        self.assertEqual(result.returncode, 2)

    def test_non_regular_path_exits_two(self):
        result = run_script(["check_release_asset_size", self.tmp.name])
        self.assertEqual(result.returncode, 2)

    def test_non_integer_limit_exits_two(self):
        self.make(10)
        result = self.run_check("--safety-limit-bytes", "abc")
        self.assertEqual(result.returncode, 2)

    def test_negative_limit_exits_two(self):
        self.make(10)
        result = self.run_check("--safety-limit-bytes", "-5",
                                "--hard-limit-bytes", "100")
        self.assertEqual(result.returncode, 2)
        result = self.run_check("--safety-limit-bytes", "10",
                                "--hard-limit-bytes", "-100")
        self.assertEqual(result.returncode, 2)

    def test_default_limits_documented(self):
        result = run_script(["check_release_asset_size", "--help"])
        self.assertEqual(result.returncode, 0)
        self.assertIn("2147483648", result.stdout)
        self.assertIn("1900000000", result.stdout)


class TestFetchDispatchScript(unittest.TestCase):
    def setUp(self):
        self.tmp = TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.fake_bin = Path(self.tmp.name) / "bin"
        self.fake_bin.mkdir()
        self.out = Path(self.tmp.name) / "github_output.txt"
        # fake python: records argv, exits with FAKE_RC
        (self.fake_bin / "python").write_text(
            "#!/bin/sh\n"
            "printf '%s\\n' \"$@\" >> \"" + str(self.tmp.name) + "/argv.txt\"\n"
            "exit ${FAKE_RC:-0}\n")
        (self.fake_bin / "python").chmod(0o755)

    def run_dispatch(self, start="", end="", refresh="", fake_rc=0):
        env = {
            "PATH": f"{self.fake_bin}:{os.environ.get('PATH', '')}",
            "FAKE_RC": str(fake_rc),
            "GITHUB_OUTPUT": str(self.out),
            "START_DATE": start, "END_DATE": end, "REFRESH_EXISTING": refresh,
        }
        argv_file = Path(self.tmp.name) / "argv.txt"
        if argv_file.exists():
            argv_file.unlink()
        if self.out.exists():
            self.out.unlink()
        result = subprocess.run(
            ["bash", str(REPO_ROOT / "scripts" / "fetch_dispatch.sh")],
            capture_output=True, text=True, env=env, cwd=str(REPO_ROOT))
        argv = " ".join(argv_file.read_text().split()) if argv_file.exists() else ""
        gh_out = self.out.read_text() if self.out.exists() else ""
        return result, argv, gh_out

    def test_invalid_start_date_rejected(self):
        result, argv, gh_out = self.run_dispatch(start="21-Dec-2026")
        self.assertEqual(result.returncode, 1)
        self.assertNotIn("fetch_rc", gh_out)
        self.assertEqual(argv, "")  # python never invoked

    def test_invalid_end_date_rejected(self):
        result, argv, gh_out = self.run_dispatch(end="21-Dec-2026")
        self.assertEqual(result.returncode, 1)
        self.assertNotIn("fetch_rc", gh_out)

    def test_invalid_refresh_existing_rejected(self):
        result, argv, gh_out = self.run_dispatch(refresh="yes")
        self.assertEqual(result.returncode, 1)
        self.assertNotIn("fetch_rc", gh_out)

    def test_valid_run_rc0_writes_fetch_rc_and_exits_zero(self):
        result, argv, gh_out = self.run_dispatch(start="2026-12-20",
                                                 end="2026-12-21")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("fetch_rc=0", gh_out)
        self.assertIn("--start-date 2026-12-20", argv)
        self.assertIn("--end-date 2026-12-21", argv)
        self.assertIn("--data-dir data", argv)
        self.assertNotIn("--refresh-existing", argv)

    def test_valid_run_rc7_writes_fetch_rc_and_exits_zero(self):
        result, argv, gh_out = self.run_dispatch(fake_rc=7)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("fetch_rc=7", gh_out)

    def test_refresh_existing_true_passes_flag(self):
        result, argv, gh_out = self.run_dispatch(refresh="true")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("--refresh-existing", argv)

    def test_empty_dates_run_defaults(self):
        result, argv, gh_out = self.run_dispatch()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("fetch_rc=0", gh_out)
        self.assertNotIn("--start-date", argv)
        self.assertNotIn("--end-date", argv)

    def test_missing_github_output_still_exits_zero(self):
        env = {
            "PATH": f"{self.fake_bin}:{os.environ.get('PATH', '')}",
            "START_DATE": "", "END_DATE": "", "REFRESH_EXISTING": "",
        }
        result = subprocess.run(
            ["bash", str(REPO_ROOT / "scripts" / "fetch_dispatch.sh")],
            capture_output=True, text=True, env=env, cwd=str(REPO_ROOT))
        self.assertEqual(result.returncode, 0, result.stderr)


class TestVerifyDisplayNamesScript(unittest.TestCase):
    def setUp(self):
        self.tmp = TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)

    def copy(self, fixture, rel):
        dest = Path(self.tmp.name) / rel
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy(FIXTURES / fixture, dest)

    def test_plan_option_files_pass(self):
        self.copy("plan_scheme_name.csv", "2026/08/19.csv")
        self.copy("plan_nav_name.csv", "2026/08/20.csv")
        result = run_script(["verify_display_names", "--data-dir", self.tmp.name,
                             "--expected-plan-option-files", "2"])
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("2", result.stdout)

    def test_expected_count_mismatch_fails(self):
        self.copy("plan_scheme_name.csv", "2026/08/19.csv")
        result = run_script(["verify_display_names", "--data-dir", self.tmp.name,
                             "--expected-plan-option-files", "5"])
        self.assertEqual(result.returncode, 1)

    def test_unresolvable_conflict_fails(self):
        bad = Path(self.tmp.name) / "2026" / "12" / "21.csv"
        bad.parent.mkdir(parents=True)
        bad.write_text(
            "Scheme Code;Scheme Name;Plan;Option;ISIN Div Payout/ISIN Growth;"
            "ISIN Div Reinvestment;Net Asset Value;Date\n"
            "148921;Direct Tax Savings Fund - Growth Option;Regular Plan;Growth;"
            "INF1;;10.0;21-Dec-2026\n")
        result = run_script(["verify_display_names", "--data-dir", self.tmp.name])
        self.assertEqual(result.returncode, 1, result.stderr)
        self.assertIn("unresolvable_plan_conflict", result.stdout + result.stderr)

    def test_legacy_files_ignored_for_plan_option_count(self):
        self.copy("legacy.csv", "2026/08/18.csv")
        result = run_script(["verify_display_names", "--data-dir", self.tmp.name,
                             "--expected-plan-option-files", "0"])
        self.assertEqual(result.returncode, 0, result.stderr)


class TestSnapshotHistoryScript(unittest.TestCase):
    """Checkpointed concurrent full-load script (patched fetch_day, no network)."""

    def setUp(self):
        self.tmp = TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.data = Path(self.tmp.name) / "data"
        self.state = Path(self.tmp.name) / "state.json"
        self.module = load_script("snapshot_history")
        from amfi.amfi_fetch import FetchOutcome, csv_path
        self.FetchOutcome = FetchOutcome
        self.csv_path = csv_path

    def install_fake(self, fail_dates=(), write_bytes=b"snapshot bytes\n"):
        """Patch module.fetch_day with a recorder that writes files."""
        module = self.module
        calls = []
        seen = set()
        lock = threading.Lock()

        def fake_fetch_day(day, *, data_dir, snapshot_existing=False,
                           refresh_existing=False, session=None, pacer=None,
                           action=None):
            with lock:
                calls.append(day)
                first = day not in seen
                seen.add(day)
            self.assertTrue(snapshot_existing)
            if day.isoformat() in fail_dates:
                return self.FetchOutcome("failed", error=f"HTTP 404")
            path = self.csv_path(Path(data_dir), day)
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(write_bytes)
            exists_now = True  # we just wrote it
            status = "updated" if path.exists() else "written"
            return self.FetchOutcome(status)

        patcher = patch.object(module, "fetch_day", fake_fetch_day)
        patcher.start()
        self.addCleanup(patcher.stop)
        return calls

    def run_main(self, *extra):
        argv = ["--data-dir", str(self.data), "--state-file", str(self.state),
                "--workers", "2", "--delay", "0",
                "--start-date", "2026-12-01", "--end-date", "2026-12-10"] \
            + list(extra)
        return self.module.main(argv)

    def test_full_run_completes_writes_files_and_state(self):
        calls = self.install_fake()
        rc = self.run_main()
        self.assertEqual(rc, 0)
        self.assertEqual(len(calls), 10)  # 2026-12-01..10 inclusive
        state = json.loads(self.state.read_text())
        self.assertEqual(state["start_date"], "2026-12-01")
        self.assertEqual(state["end_date"], "2026-12-10")
        self.assertEqual(len(state["completed"]), 10)
        self.assertEqual(state["failed"], {})
        for day in range(1, 11):
            self.assertTrue(
                (self.data / "2026" / "12" / f"{day:02d}.csv").exists())

    def test_resume_skips_completed_dates(self):
        # pre-seed a checkpoint: 4 dates already done
        self.state.write_text(json.dumps({
            "start_date": "2026-12-01", "end_date": "2026-12-10",
            "completed": ["2026-12-01", "2026-12-02", "2026-12-03", "2026-12-04"],
            "failed": {},
        }))
        calls = self.install_fake()
        rc = self.run_main()
        self.assertEqual(rc, 0)
        called = {d.isoformat() for d in calls}
        self.assertEqual(len(calls), 6)  # only the 6 pending dates
        for day in range(1, 5):
            self.assertNotIn(f"2026-12-{day:02d}", called)
        state = json.loads(self.state.read_text())
        self.assertEqual(len(state["completed"]), 10)

    def test_failures_recorded_exit_one_then_retried(self):
        calls = self.install_fake(fail_dates={"2026-12-06", "2026-12-07"})
        rc = self.run_main()
        self.assertEqual(rc, 1)
        state = json.loads(self.state.read_text())
        self.assertEqual(sorted(state["failed"]),
                         ["2026-12-06", "2026-12-07"])
        self.assertEqual(len(state["completed"]), 8)
        # rerun with the same state file: only the failed dates are retried
        calls2 = self.install_fake()
        rc2 = self.run_main()
        self.assertEqual(rc2, 0)
        self.assertEqual({d.isoformat() for d in calls2},
                         {"2026-12-06", "2026-12-07"})
        state2 = json.loads(self.state.read_text())
        self.assertEqual(state2["failed"], {})
        self.assertEqual(len(state2["completed"]), 10)

    def test_concurrent_workers_process_every_date_exactly_once(self):
        calls = self.install_fake()
        rc = self.run_main("--workers", "4")
        self.assertEqual(rc, 0)
        self.assertEqual(len(calls), 10)
        self.assertEqual(len({d.isoformat() for d in calls}), 10)

    def test_state_written_atomically_no_temp_leftovers(self):
        self.install_fake()
        self.run_main()
        leftovers = list(self.state.parent.glob("state.json.tmp-*"))
        self.assertEqual(leftovers, [])
        # valid JSON with the documented shape
        state = json.loads(self.state.read_text())
        self.assertIn("completed", state)
        self.assertIn("failed", state)

    def test_limit_processes_only_first_n_dates(self):
        calls = self.install_fake()
        rc = self.run_main("--limit", "3")
        self.assertEqual(rc, 0)
        self.assertEqual([d.isoformat() for d in sorted(calls)],
                         ["2026-12-01", "2026-12-02", "2026-12-03"])

    def test_single_day_range_inclusive(self):
        calls = self.install_fake()
        rc = self.module.main(["--data-dir", str(self.data),
                               "--state-file", str(self.state),
                               "--start-date", "2026-12-21",
                               "--end-date", "2026-12-21",
                               "--workers", "1", "--delay", "0"])
        self.assertEqual(rc, 0)
        self.assertEqual([d.isoformat() for d in calls], ["2026-12-21"])

    def test_interrupt_exits_one_state_saved_and_resumable(self):
        module = self.module
        calls = []
        lock = threading.Lock()

        def interrupting_fetch_day(day, *, data_dir, snapshot_existing=False,
                                   refresh_existing=False, session=None,
                                   pacer=None, action=None):
            with lock:
                calls.append(day)
            if day.isoformat() == "2026-12-06":
                raise KeyboardInterrupt("simulated interrupt")
            path = self.csv_path(Path(data_dir), day)
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(b"snapshot bytes\n")
            return self.FetchOutcome("updated")

        patcher = patch.object(module, "fetch_day", interrupting_fetch_day)
        patcher.start()
        self.addCleanup(patcher.stop)
        # workers=1 -> batch size 5: batch 1 (12-01..05) completes and is
        # checkpointed; the interrupt fires inside batch 2
        rc = self.run_main("--workers", "1")
        self.assertEqual(rc, 1)  # interrupted, even with zero failed dates
        state = json.loads(self.state.read_text())
        self.assertEqual(state["completed"],
                         ["2026-12-01", "2026-12-02", "2026-12-03",
                          "2026-12-04", "2026-12-05"])
        self.assertEqual(state["failed"], {})
        # resume with a succeeding fake: only the remaining dates run
        calls2 = self.install_fake()
        rc2 = self.run_main("--workers", "1")
        self.assertEqual(rc2, 0)
        self.assertEqual({d.isoformat() for d in calls2},
                         {"2026-12-06", "2026-12-07", "2026-12-08",
                          "2026-12-09", "2026-12-10"})
        state2 = json.loads(self.state.read_text())
        self.assertEqual(len(state2["completed"]), 10)
        self.assertEqual(state2["failed"], {})

    def test_cli_validation_exits_two(self):
        cases = [
            ["--start-date", "21-Dec-2026"],
            ["--end-date", "not-a-date"],
            ["--start-date", "2026-12-10", "--end-date", "2026-12-01"],
            ["--workers", "0"],
            ["--workers", "-3"],
            ["--delay", "-0.5"],
            ["--limit", "0"],
        ]
        for extra in cases:
            with self.subTest(extra=extra):
                with self.assertRaises(SystemExit) as ctx:
                    self.run_main(*extra)
                self.assertEqual(ctx.exception.code, 2)

    def test_help_without_pythonpath_from_any_cwd(self):
        env = {k: v for k, v in os.environ.items() if k != "PYTHONPATH"}
        env["PATH"] = os.environ.get("PATH", "/usr/bin")
        for cwd in (str(REPO_ROOT), os.path.expanduser("~")):
            with self.subTest(cwd=cwd):
                result = subprocess.run(
                    [sys.executable,
                     str(REPO_ROOT / "scripts" / "snapshot_history.py"),
                     "--help"],
                    capture_output=True, text=True, env=env, cwd=cwd)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertIn("--state-file", result.stdout)

    def test_default_dates_documented_in_help(self):
        result = run_script(["snapshot_history", "--help"])
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("2006-04-01", result.stdout)
        self.assertIn("4", result.stdout)
        self.assertIn("0.25", result.stdout)


class TestPublishReleaseScript(unittest.TestCase):
    """Idempotent release publication script (issue #50), fake gh, no network.

    The release-existence probe is a `gh api --include` call whose HTTP
    status the fake drives via FAKE_PROBE_MODE: 200 (release exists), 404
    (confirmed missing), 500 (operational error), network (no output),
    200-fail (status says 200 but the CLI errored). Only a confirmed 404
    may create and only a clean 200 may update; anything else must fail
    closed without publishing.
    """

    TAG = "v0.20261227"
    SLUG = "acme/historical-mf-data"

    def setUp(self):
        self.tmp = TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.fake_bin = Path(self.tmp.name) / "bin"
        self.fake_bin.mkdir()
        self.log = Path(self.tmp.name) / "gh.log"
        self.notes_copy = Path(self.tmp.name) / "notes.md"
        self.mktemp_dir = Path(self.tmp.name) / "mktemp"
        self.mktemp_dir.mkdir()
        self.asset = Path(self.tmp.name) / "funds.db.tar.gz"
        self.asset.write_bytes(b"x" * 1234)
        # fake gh: records full argv per invocation, drives the api probe
        # via FAKE_PROBE_MODE, copies --notes-file payloads out for
        # inspection, and maps upload/edit/create exit codes to FAKE_* env
        fake_gh = r'''#!/bin/sh
printf '%s\n' "$*" >> __LOG__
[ -n "${GH_TOKEN:-}" ] || exit 99
prev=""
for a in "$@"; do
  if [ "$prev" = "--notes-file" ]; then
    cp "$a" __NOTES_COPY__
  fi
  prev="$a"
done
case "$1:$2" in
  api:--include)
    case "${FAKE_PROBE_MODE:-200}" in
      200) printf 'HTTP/2.0 200 OK\n{"id": 1}\n'; exit 0 ;;
      404) printf 'HTTP/2.0 404 Not Found\n'; exit 1 ;;
      500) printf 'HTTP/2.0 500 Internal Server Error\n'; exit 1 ;;
      network) exit 7 ;;
      200-fail) printf 'HTTP/2.0 200 OK\n'; exit 1 ;;
    esac
    exit 1 ;;
  repo:view)
    printf '%s\n' "${FAKE_REPO_SLUG:-fallback/repo}"
    exit 0 ;;
  release:upload) exit "${FAKE_UPLOAD_RC:-0}" ;;
  release:edit) exit "${FAKE_EDIT_RC:-0}" ;;
  release:create) exit "${FAKE_CREATE_RC:-0}" ;;
esac
exit 1
'''
        fake_gh = fake_gh.replace("__LOG__", shlex.quote(str(self.log)))
        fake_gh = fake_gh.replace("__NOTES_COPY__",
                                  shlex.quote(str(self.notes_copy)))
        (self.fake_bin / "gh").write_text(fake_gh)
        (self.fake_bin / "gh").chmod(0o755)
        self.sha = "0123456789abcdef0123456789abcdef01234567"

    def run_publish(self, args, env_extra=None):
        for path in (self.log, self.notes_copy):
            if path.exists():
                path.unlink()
        env = dict(os.environ)
        # keep the notes deterministic: strip ambient GITHUB_* if any
        for key in list(env):
            if key.startswith("GITHUB_"):
                del env[key]
        env.update({
            "PATH": f"{self.fake_bin}:{os.environ.get('PATH', '')}",
            "GH_TOKEN": "test-token",
            "TMPDIR": str(self.mktemp_dir),
            "GITHUB_REPOSITORY": self.SLUG,
        })
        env.update(env_extra or {})
        return subprocess.run(
            ["bash", str(REPO_ROOT / "scripts" / "publish_release.sh")]
            + list(args),
            capture_output=True, text=True, env=env, cwd=str(REPO_ROOT))

    def calls(self):
        if not self.log.exists():
            return []
        return [line for line in self.log.read_text().splitlines() if line]

    def probe_call(self):
        return f"api --include repos/{self.SLUG}/releases/tags/{self.TAG}"

    def test_probe_200_updates_existing_release_in_place(self):
        result = self.run_publish(
            [self.TAG, str(self.asset), self.sha],
            env_extra={"FAKE_PROBE_MODE": "200"})
        self.assertEqual(result.returncode, 0, result.stderr)
        calls = self.calls()
        self.assertEqual(len(calls), 3)  # probe + upload + edit
        self.assertIn(self.probe_call(), calls[0])
        self.assertIn(f"release upload {self.TAG} {self.asset} --clobber",
                      calls[1])
        edit = calls[2]
        self.assertIn(f"release edit {self.TAG}", edit)
        self.assertIn(f"--title {self.TAG}", edit)
        self.assertIn("--notes-file ", edit)
        for call in calls:
            self.assertNotIn("release create", call)

    def test_probe_404_creates_with_target_and_notes(self):
        result = self.run_publish(
            [self.TAG, str(self.asset), self.sha],
            env_extra={"FAKE_PROBE_MODE": "404",
                       "GITHUB_SERVER_URL": "https://github.example",
                       "GITHUB_RUN_ID": "424242",
                       "GITHUB_REF_NAME": "master"})
        self.assertEqual(result.returncode, 0, result.stderr)
        calls = self.calls()
        self.assertEqual(len(calls), 2)  # probe (404) + create
        self.assertIn(self.probe_call(), calls[0])
        create = calls[1]
        self.assertIn(f"release create {self.TAG} {self.asset}", create)
        self.assertIn(f"--title {self.TAG}", create)
        self.assertIn("--notes-file ", create)
        self.assertIn(f"--target {self.sha}", create)
        # deterministic notes content: build commit + tag-target statement
        notes = self.notes_copy.read_text()
        self.assertIn(self.TAG, notes)
        self.assertIn(f"Build commit: {self.sha}", notes)
        self.assertIn("funds.db.tar.gz", notes)
        self.assertIn("1234", notes)
        self.assertIn(
            "https://github.example/acme/historical-mf-data"
            "/actions/runs/424242", notes)
        self.assertIn("master", notes)
        self.assertIn("in place", notes)
        self.assertIn("tag's target is not moved", notes)

    def test_rerun_refreshes_notes_with_new_run_id_sha_and_size(self):
        self.asset.write_bytes(b"y" * 4321)
        new_sha = "fedcba9876543210fedcba9876543210fedcba98"
        result = self.run_publish(
            [self.TAG, str(self.asset), new_sha],
            env_extra={"FAKE_PROBE_MODE": "200",
                       "GITHUB_SERVER_URL": "https://github.example",
                       "GITHUB_RUN_ID": "999999"})
        self.assertEqual(result.returncode, 0, result.stderr)
        notes = self.notes_copy.read_text()
        self.assertIn(f"Build commit: {new_sha}", notes)
        self.assertIn("4321", notes)
        self.assertIn("actions/runs/999999", notes)
        self.assertNotIn(self.sha, notes)
        self.assertNotIn("1234", notes)

    def test_probe_500_fails_closed_without_publishing(self):
        # an operational probe error must not fall back to create, even
        # though create itself would succeed here
        result = self.run_publish(
            [self.TAG, str(self.asset), self.sha],
            env_extra={"FAKE_PROBE_MODE": "500", "FAKE_CREATE_RC": "0"})
        self.assertEqual(result.returncode, 1, result.stdout)
        calls = self.calls()
        self.assertEqual(calls, [self.probe_call()])
        self.assertIn("existence probe failed", result.stderr)
        self.assertIn("500", result.stderr)
        # no temp files left behind
        self.assertEqual(list(self.mktemp_dir.iterdir()), [])

    def test_probe_network_failure_fails_closed_without_publishing(self):
        # no output at all: neither 200 nor 404 is confirmed
        result = self.run_publish(
            [self.TAG, str(self.asset), self.sha],
            env_extra={"FAKE_PROBE_MODE": "network", "FAKE_CREATE_RC": "0"})
        self.assertEqual(result.returncode, 1, result.stdout)
        calls = self.calls()
        self.assertEqual(calls, [self.probe_call()])
        self.assertIn("existence probe failed", result.stderr)
        self.assertEqual(list(self.mktemp_dir.iterdir()), [])

    def test_probe_200_with_cli_error_fails_closed(self):
        # status line says 200 but gh exited nonzero: ambiguous, refuse
        result = self.run_publish(
            [self.TAG, str(self.asset), self.sha],
            env_extra={"FAKE_PROBE_MODE": "200-fail"})
        self.assertEqual(result.returncode, 1, result.stdout)
        calls = self.calls()
        self.assertEqual(calls, [self.probe_call()])
        self.assertIn("existence probe failed", result.stderr)

    def test_upload_failure_propagates_nonzero(self):
        result = self.run_publish(
            [self.TAG, str(self.asset), self.sha],
            env_extra={"FAKE_PROBE_MODE": "200", "FAKE_UPLOAD_RC": "3"})
        self.assertEqual(result.returncode, 3, result.stderr)
        calls = self.calls()
        self.assertEqual(len(calls), 2)  # probe + failed upload, no edit
        self.assertTrue(calls[1].startswith(
            f"release upload {self.TAG}"), calls)

    def test_edit_failure_propagates_nonzero(self):
        result = self.run_publish(
            [self.TAG, str(self.asset), self.sha],
            env_extra={"FAKE_PROBE_MODE": "200", "FAKE_EDIT_RC": "5"})
        self.assertEqual(result.returncode, 5, result.stderr)
        calls = self.calls()
        self.assertIn(f"release upload {self.TAG} {self.asset} --clobber",
                      calls[1])
        self.assertIn(f"release edit {self.TAG}", calls[2])

    def test_create_failure_propagates_nonzero(self):
        result = self.run_publish(
            [self.TAG, str(self.asset), self.sha],
            env_extra={"FAKE_PROBE_MODE": "404", "FAKE_CREATE_RC": "4"})
        self.assertEqual(result.returncode, 4, result.stderr)
        self.assertNotIn("release upload", "\n".join(self.calls()))

    def test_missing_args_exit_two_without_calling_gh(self):
        for args in ([], [self.TAG], [self.TAG, str(self.asset), "s", "x"]):
            with self.subTest(args=args):
                result = self.run_publish(args)
                self.assertEqual(result.returncode, 2)
                self.assertEqual(self.calls(), [])

    def test_empty_tag_or_asset_exit_two(self):
        for args in (["", str(self.asset)], [self.TAG, ""]):
            with self.subTest(args=args):
                result = self.run_publish(args)
                self.assertEqual(result.returncode, 2)
                self.assertEqual(self.calls(), [])

    def test_missing_asset_file_exit_two(self):
        missing = Path(self.tmp.name) / "nope.tar.gz"
        result = self.run_publish([self.TAG, str(missing), self.sha])
        self.assertEqual(result.returncode, 2)
        self.assertEqual(self.calls(), [])

    def test_missing_gh_token_exit_two_without_calling_gh(self):
        result = self.run_publish([self.TAG, str(self.asset), self.sha],
                                  env_extra={"GH_TOKEN": ""})
        self.assertEqual(result.returncode, 2)
        self.assertEqual(self.calls(), [])

    def test_help_exits_zero_without_calling_gh(self):
        result = self.run_publish(["--help"])
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("publish_release.sh", result.stdout)
        self.assertIn("TAG", result.stdout)
        self.assertEqual(self.calls(), [])

    def test_default_commit_sha_comes_from_git_head(self):
        head = subprocess.run(["git", "rev-parse", "HEAD"], cwd=str(REPO_ROOT),
                              capture_output=True, text=True)
        self.assertEqual(head.returncode, 0, head.stderr)
        result = self.run_publish([self.TAG, str(self.asset)],
                                  env_extra={"FAKE_PROBE_MODE": "404"})
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn(f"--target {head.stdout.strip()}", self.calls()[-1])

    def test_repo_slug_falls_back_to_gh_repo_view(self):
        result = self.run_publish(
            [self.TAG, str(self.asset), self.sha],
            env_extra={"GITHUB_REPOSITORY": "", "FAKE_PROBE_MODE": "404",
                       "FAKE_REPO_SLUG": "fallback/repo"})
        self.assertEqual(result.returncode, 0, result.stderr)
        calls = self.calls()
        self.assertEqual(len(calls), 3)  # repo view + probe + create
        self.assertIn("repo view --json nameWithOwner -q .nameWithOwner",
                      calls[0])
        self.assertIn("api --include repos/fallback/repo/releases/tags/"
                      f"{self.TAG}", calls[1])
        self.assertIn(f"release create {self.TAG}", calls[2])

    def test_temp_files_cleaned_up_after_success(self):
        result = self.run_publish([self.TAG, str(self.asset), self.sha],
                                  env_extra={"FAKE_PROBE_MODE": "404"})
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(list(self.mktemp_dir.iterdir()), [])


class TestProductionWorkflowContract(unittest.TestCase):
    """Stdlib-only text contract checks for the updated production workflow."""

    def setUp(self):
        self.assertTrue(PRODUCTION_WORKFLOW.is_file(),
                        "production workflow must exist")
        self.text = PRODUCTION_WORKFLOW.read_text()
        self.on_block = self.text.split("\non:\n", 1)[1].split(
            "\npermissions:", 1)[0]

    def test_name_and_triggers(self):
        self.assertIn("name: amfi-data-update", self.text)
        self.assertIn('  push:\n    branches: ["master"]\n', self.on_block)
        self.assertIn('  pull_request:\n    branches: ["master"]\n', self.on_block)
        # Tue-Sat 06:00 UTC == 11:30 IST (AMFI publishes IST evenings)
        self.assertIn('- cron: "0 6 * * 2-6"', self.on_block)
        self.assertIn("workflow_dispatch:", self.on_block)

    def test_dispatch_inputs(self):
        for name, typ in (("start_date", "string"), ("end_date", "string"),
                          ("refresh_existing", "boolean")):
            self.assertIn(f"      {name}:", self.on_block)
            self.assertIn(f"        type: {typ}", self.on_block)
            self.assertIn("description:", self.on_block)
        self.assertIn('default: ""', self.on_block)
        self.assertIn("default: false", self.on_block)

    def test_permissions_concurrency_timeout_and_env(self):
        self.assertIn("permissions:\n  contents: write", self.text)
        self.assertIn("concurrency:", self.text)
        self.assertIn("group: amfi-data-update", self.text)
        self.assertIn("cancel-in-progress: false", self.text)
        self.assertIn("timeout-minutes: 360", self.text)
        self.assertIn("PYTHONPATH: ${{ github.workspace }}/src", self.text)
        self.assertIn('RELEASE_SIZE_SAFETY_BYTES: "1900000000"', self.text)

    def test_checkout_and_setup_steps(self):
        self.assertIn("actions/checkout@v4", self.text)
        self.assertIn("actions/setup-python@v5", self.text)
        self.assertIn('"3.13"', self.text)
        self.assertIn("python -m pip install --upgrade pip", self.text)
        self.assertIn("pip install -r requirements.txt", self.text)
        self.assertIn("date=$(date -u +'%Y%m%d')", self.text)
        self.assertIn('>> "$GITHUB_ENV"', self.text)

    def test_tests_and_smoke_run_before_fetch_and_build(self):
        tests_idx = self.text.index("python -m unittest discover -s tests")
        smoke_idx = self.text.index("python -m amfi.amfi_fetch --help")
        fetch_idx = self.text.index("scripts/fetch_dispatch.sh")
        build_idx = self.text.index("python -m amfi.amfi_data_process")
        self.assertLess(tests_idx, fetch_idx)
        self.assertLess(smoke_idx, fetch_idx)
        self.assertLess(fetch_idx, build_idx)

    def test_dispatch_fetch_step_env_indirection(self):
        self.assertIn("id: fetch_dispatch", self.text)
        self.assertIn("run: bash scripts/fetch_dispatch.sh", self.text)
        self.assertIn("START_DATE: ${{ inputs.start_date }}", self.text)
        self.assertIn("END_DATE: ${{ inputs.end_date }}", self.text)
        self.assertIn("REFRESH_EXISTING: ${{ inputs.refresh_existing }}", self.text)
        # inputs are only ever interpolated into step env mappings, never
        # directly into run script text
        for line in self.text.splitlines():
            if "${{ inputs." in line:
                self.assertRegex(
                    line, r"^\s+[A-Z_]+: \$\{\{ inputs\.[a-z_]+ \}\}\s*$",
                    f"raw inputs interpolation outside env mapping: {line!r}")

    def test_push_schedule_fetch_fail_closed(self):
        # fetch, tar, size gate, and release all carry the push||schedule guard
        self.assertEqual(
            self.text.count("if: github.event_name == 'push' "
                            "|| github.event_name == 'schedule'"), 4)
        self.assertIn("set -euo pipefail", self.text)
        self.assertIn("python -m amfi.amfi_fetch --data-dir data", self.text)

    def test_build_validate_stage_commit_guarded_not_pr(self):
        # build, validate, stage, commit: skipped on pull requests
        self.assertEqual(
            self.text.count("if: github.event_name != 'pull_request'"), 4)
        self.assertIn(
            "python -m amfi.amfi_data_process --data-dir data --output funds.db",
            self.text)
        self.assertIn("python -m amfi.validate_db --db funds.db", self.text)
        self.assertIn("git add data/*", self.text)

    def test_commit_message_and_file_pattern(self):
        self.assertIn("stefanzweifel/git-auto-commit-action@v5", self.text)
        self.assertIn('commit_message: "chore: update AMFI data"', self.text)
        self.assertIn('file_pattern: "data/*"', self.text)

    def test_canary_scheduled_only_advisory(self):
        self.assertIn("if: github.event_name == 'schedule'", self.text)
        self.assertIn("publication_canary.py --db funds.db", self.text)
        self.assertIn("--min-latest-rows 1000", self.text)
        self.assertIn("--required-schemes 148921,122639", self.text)
        self.assertIn("continue-on-error: true", self.text)

    def test_tar_size_release_steps(self):
        self.assertIn("tar -czf funds.db.tar.gz funds.db", self.text)
        self.assertIn("check_release_asset_size.py funds.db.tar.gz", self.text)
        self.assertIn("--hard-limit-bytes 2147483648", self.text)
        self.assertIn('safety-limit-bytes "$RELEASE_SIZE_SAFETY_BYTES"', self.text)
        # idempotent publication (issue #50): same-day reruns update the
        # existing release in place; the deterministic v0.<date> tag and
        # the size gate before upload are unchanged
        self.assertIn('bash scripts/publish_release.sh "v0.${date}" '
                      'funds.db.tar.gz', self.text)
        self.assertIn("Create or update release", self.text)
        self.assertIn("GH_TOKEN: ${{ github.token }}", self.text)
        self.assertNotIn("--generate-notes", self.text)
        self.assertNotIn("gh release create", self.text)

    def test_size_gate_precedes_release_publication(self):
        tar_idx = self.text.index("tar -czf funds.db.tar.gz funds.db")
        gate_idx = self.text.index("check_release_asset_size.py funds.db.tar.gz")
        release_idx = self.text.index(
            'bash scripts/publish_release.sh "v0.${date}"')
        self.assertLess(tar_idx, gate_idx)
        self.assertLess(gate_idx, release_idx)
        # the publication step itself carries the push||schedule guard, so
        # dispatch runs never release
        step_start = self.text.rfind("\n      - name:", 0, release_idx)
        self.assertIn("if: github.event_name == 'push' "
                      "|| github.event_name == 'schedule'",
                      self.text[step_start:release_idx])

    def test_dispatch_final_gate(self):
        self.assertIn(
            "if: always() && github.event_name == 'workflow_dispatch'",
            self.text)
        self.assertIn("FETCH_RC: ${{ steps.fetch_dispatch.outputs.fetch_rc }}",
                      self.text)
        # requires a reported fetch_rc, then rc == 0
        self.assertIn('-z "${FETCH_RC:-}"', self.text)
        self.assertIn('"$FETCH_RC" != "0"', self.text)

    def test_pr_runs_tests_and_smoke_only(self):
        # every data/build/release action lives in a guarded step
        needles = ("scripts/fetch_dispatch.sh", "amfi.amfi_data_process",
                   "amfi.validate_db --db funds.db", "git add data/*",
                   "auto-commit-action", "tar -czf funds.db.tar.gz",
                   "check_release_asset_size.py", "publish_release.sh")
        for needle in needles:
            with self.subTest(step=needle):
                idx = self.text.index(needle)
                step_start = self.text.rfind("\n      - name:", 0, idx)
                self.assertGreaterEqual(step_start, 0)
                step_header = self.text[step_start:idx]
                self.assertIn("if:", step_header,
                              f"unguarded step containing {needle!r}")


class TestTestReleaseWorkflowContract(unittest.TestCase):
    """Stdlib-only text contract checks for the new branch-only workflow."""

    def setUp(self):
        self.assertTrue(WORKFLOW.is_file(), "test-release workflow must exist")
        self.text = WORKFLOW.read_text()

    def test_push_trigger_only_for_feature_branch_plus_dispatch(self):
        import re
        self.assertIn("workflow_dispatch", self.text)
        self.assertNotIn("pull_request", self.text)
        self.assertNotIn("schedule:", self.text)
        # push trigger exists and is restricted to this branch only
        self.assertRegex(
            self.text,
            r"\n  push:\n    branches:\n      - fix/amfi-data-pipeline\n")
        on_block = self.text.split("\non:\n", 1)[1].split("\npermissions:", 1)[0]
        push_block = on_block.split("push:", 1)[1].split("workflow_dispatch:", 1)[0]
        branches = re.findall(r"-\s*(\S+)", push_block)
        self.assertEqual(branches, ["fix/amfi-data-pipeline"])

    def test_job_guard_requires_test_release_marker_or_dispatch(self):
        # push runs are gated on the [test-release] commit marker so that
        # ordinary code/data pushes (including the locally-run full
        # snapshot load) do not re-run the pipeline; manual dispatch
        # always runs
        self.assertIn(
            "if: github.event_name == 'workflow_dispatch' "
            "|| contains(github.event.head_commit.message, '[test-release]')",
            self.text)

    def test_no_dispatch_inputs_or_interpolation(self):
        # the workflow takes no dispatch inputs (the full snapshot load is
        # run locally and pushed), so no inputs and no raw interpolation
        self.assertNotIn("${{ inputs.", self.text)
        on_block = self.text.split("\non:\n", 1)[1].split("\npermissions:", 1)[0]
        self.assertNotIn("inputs:", on_block)

    def test_job_env_pythonpath_and_safety_bytes(self):
        self.assertIn("PYTHONPATH: ${{ github.workspace }}/src", self.text)
        self.assertIn('RELEASE_SIZE_SAFETY_BYTES: "1900000000"', self.text)

    def test_unit_tests_run_before_rolling_refresh(self):
        tests_idx = self.text.index("python -m unittest discover -s tests")
        refresh_idx = self.text.index("python -m amfi.amfi_fetch --data-dir data")
        self.assertLess(tests_idx, refresh_idx)

    def test_no_full_refresh_flags_in_workflow(self):
        # the full historical load is performed locally via
        # scripts/snapshot_history.py and pushed; CI must not re-run it
        for flag in ("--start-date", "--refresh-existing", "--snapshot-existing"):
            self.assertNotIn(flag, self.text, flag)

    def test_rolling_refresh_step_has_no_start_date(self):
        rolling = [line for line in self.text.splitlines()
                   if "amfi_fetch --data-dir data" in line]
        self.assertEqual(len(rolling), 1)
        self.assertNotIn("--start-date", rolling[0])

    def test_build_and_validate_steps(self):
        self.assertIn(
            "python -m amfi.amfi_data_process --data-dir data --output funds.db",
            self.text)
        self.assertIn("python -m amfi.validate_db --db funds.db", self.text)
        self.assertIn("--full", self.text)

    def test_canary_step_is_advisory_with_flags(self):
        self.assertIn("publication_canary.py --db funds.db", self.text)
        self.assertIn("--min-latest-rows 1000", self.text)
        self.assertIn("--required-schemes 148921,122639", self.text)
        self.assertIn("continue-on-error: true", self.text)

    def test_tarball_and_size_gate(self):
        self.assertIn("tar -czf funds.db.tar.gz funds.db", self.text)
        self.assertIn("check_release_asset_size.py funds.db.tar.gz", self.text)
        self.assertIn("--hard-limit-bytes 2147483648", self.text)
        self.assertIn('safety-limit-bytes "$RELEASE_SIZE_SAFETY_BYTES"', self.text)

    def test_release_is_prerelease_test_tag_only(self):
        self.assertIn("--prerelease", self.text)
        self.assertIn("pipeline-test-", self.text)
        self.assertNotIn("gh release create v0.", self.text)
        # release notes describe the full snapshot data + rolling refresh
        self.assertIn("full snapshot", self.text)

    def test_checkout_and_python_setup(self):
        self.assertIn("actions/checkout@v4", self.text)
        self.assertIn("fetch-depth: 0", self.text)
        self.assertIn("actions/setup-python@v5", self.text)
        self.assertIn('"3.13"', self.text)

    def test_commits_data_changes(self):
        # only the rolling refresh commits (the full-load data is pushed
        # together with the [test-release] trigger commit)
        self.assertEqual(
            self.text.count("stefanzweifel/git-auto-commit-action@v5"), 1)
        self.assertIn('file_pattern: "data/*"', self.text)

    def test_timeout_and_permissions(self):
        self.assertIn("timeout-minutes: 360", self.text)
        self.assertIn("contents: write", self.text)


class TestDependencyContract(unittest.TestCase):
    def test_requirements_is_requests_only(self):
        requirements = (REPO_ROOT / "requirements.txt").read_text().split()
        self.assertEqual(requirements, ["requests"])

    def test_no_tracked_pycache_or_pyc_files(self):
        # generated bytecode must never be tracked again (3858d8cb)
        result = subprocess.run(["git", "ls-files"], capture_output=True,
                                text=True, cwd=str(REPO_ROOT))
        self.assertEqual(result.returncode, 0, result.stderr)
        offenders = [f for f in result.stdout.splitlines()
                     if "__pycache__" in f or f.endswith(".pyc")]
        self.assertEqual(offenders, [])
        gitignore = (REPO_ROOT / ".gitignore").read_text()
        self.assertIn("__pycache__/", gitignore)
        self.assertIn("*.pyc", gitignore)

    def test_no_yaml_or_third_party_imports_in_scripts(self):
        for script in (REPO_ROOT / "scripts").glob("*.py"):
            text = script.read_text()
            self.assertNotIn("yaml", text, script.name)
            for line in text.splitlines():
                stripped = line.strip()
                if stripped.startswith("import ") or \
                        (stripped.startswith("from ") and " import " in stripped):
                    root = stripped.split()[1].split(".")[0]
                    allowed = {"amfi", "argparse", "concurrent", "datetime",
                               "dataclasses", "json", "os", "pathlib",
                               "sqlite3", "sys", "threading", "time",
                               "typing", "tempfile", "unittest", "urllib",
                               "uuid", "__future__"}
                    self.assertIn(root, allowed, f"{script.name}: {stripped}")


if __name__ == "__main__":
    unittest.main()
