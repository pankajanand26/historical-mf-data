"""Tests for the pipeline scripts and the test-release workflow contract."""

import importlib.util
import os
import shutil
import stat
import subprocess
import sys
import unittest
from datetime import date
from pathlib import Path
from tempfile import TemporaryDirectory

REPO_ROOT = Path(__file__).resolve().parents[1]
FIXTURES = Path(__file__).resolve().parent / "fixtures"
WORKFLOW = REPO_ROOT / ".github" / "workflows" / "amfi-pipeline-test-release.yml"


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


class TestTestReleaseWorkflowContract(unittest.TestCase):
    """Stdlib-only text contract checks for the new branch-only workflow."""

    def setUp(self):
        self.assertTrue(WORKFLOW.is_file(), "test-release workflow must exist")
        self.text = WORKFLOW.read_text()

    def test_push_trigger_only_for_feature_branch_plus_dispatch(self):
        import re
        self.assertIn("workflow_dispatch", self.text)
        # manual dispatch inputs retained for later use once the workflow
        # is on the default branch
        self.assertIn("start_date", self.text)
        self.assertIn("end_date", self.text)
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

    def test_push_event_defaults_start_date(self):
        # push events carry no dispatch inputs: the validation step must
        # default the start date so the full backfill still runs
        self.assertIn("${INPUT_START_DATE:-2006-04-01}", self.text)

    def test_job_env_pythonpath_and_safety_bytes(self):
        self.assertIn("PYTHONPATH: ${{ github.workspace }}/src", self.text)
        self.assertIn('RELEASE_SIZE_SAFETY_BYTES: "1900000000"', self.text)

    def test_unit_tests_run_before_full_refresh(self):
        tests_idx = self.text.index("python -m unittest discover -s tests")
        refresh_idx = self.text.index("--refresh-existing")
        self.assertLess(tests_idx, refresh_idx)

    def test_full_refresh_uses_start_date_and_refresh_existing(self):
        self.assertIn("--start-date", self.text)
        self.assertIn("--refresh-existing", self.text)

    def test_rolling_refresh_step_has_no_start_date(self):
        rolling = [line for line in self.text.splitlines()
                   if "amfi_fetch --data-dir data" in line
                   and "--start-date" not in line]
        self.assertTrue(rolling, "rolling refresh step must not pass --start-date")

    def test_build_and_validate_steps(self):
        self.assertIn("python -m amfi.amfi_data_process --data-dir data --output funds.db",
                      self.text)
        self.assertIn("python -m amfi.validate_db --db funds.db\n", self.text
                      or "python -m amfi.validate_db --db funds.db", self.text)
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

    def test_no_direct_inputs_interpolation_in_run_blocks(self):
        # workflow inputs must never be interpolated directly inside run
        # script text (shell injection); they are passed through step env:
        import re
        for line in self.text.splitlines():
            if "${{ inputs." in line:
                # only allowed as a step-level env variable mapping
                self.assertRegex(
                    line, r"^\s+[A-Z_]+: \$\{\{ inputs\.[a-z_]+ \}\}\s*$",
                    f"raw inputs interpolation outside env mapping: {line!r}")
        self.assertIn("INPUT_START_DATE: ${{ inputs.start_date }}", self.text)
        self.assertIn("INPUT_END_DATE: ${{ inputs.end_date }}", self.text)
        # env indirection with a push-event default for the start date
        self.assertIn('"${INPUT_START_DATE:-2006-04-01}"', self.text)
        self.assertIn('"$INPUT_END_DATE"', self.text)

    def test_checkout_and_python_setup(self):
        self.assertIn("actions/checkout@v4", self.text)
        self.assertIn("fetch-depth: 0", self.text)
        self.assertIn("actions/setup-python@v5", self.text)
        self.assertIn('"3.13"', self.text)

    def test_commits_data_changes(self):
        self.assertEqual(self.text.count("stefanzweifel/git-auto-commit-action@v5"), 2)
        self.assertIn('file_pattern: "data/*"', self.text)

    def test_timeout_and_permissions(self):
        self.assertIn("timeout-minutes: 360", self.text)
        self.assertIn("contents: write", self.text)


class TestDependencyContract(unittest.TestCase):
    def test_requirements_is_requests_only(self):
        requirements = (REPO_ROOT / "requirements.txt").read_text().split()
        self.assertEqual(requirements, ["requests"])

    def test_no_yaml_or_third_party_imports_in_scripts(self):
        for script in (REPO_ROOT / "scripts").glob("*.py"):
            text = script.read_text()
            self.assertNotIn("yaml", text, script.name)
            for line in text.splitlines():
                stripped = line.strip()
                if stripped.startswith("import ") or \
                        (stripped.startswith("from ") and " import " in stripped):
                    root = stripped.split()[1].split(".")[0]
                    allowed = {"amfi", "argparse", "datetime", "os", "pathlib",
                               "sqlite3", "sys", "urllib", "dataclasses",
                               "typing", "tempfile", "unittest", "__future__"}
                    self.assertIn(root, allowed, f"{script.name}: {stripped}")


if __name__ == "__main__":
    unittest.main()
