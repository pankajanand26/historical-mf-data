<h1>Historical MF Data</h1>

Historical data is being taken from AMFI. The code used in this project was
originally from [captn3m0/historical-mf-data](https://github.com/captn3m0/historical-mf-data).

This repository fetches the AMFI NAV history reports (2006 onwards), stores
one CSV per publication date under `data/YYYY/MM/DD.csv`, and builds a
SQLite database (`funds.db`) of schemes, NAVs, and ISINs that is released as
a `funds.db.tar.gz` asset for the Android app.

## Pipeline

| Command | What it does |
| --- | --- |
| `PYTHONPATH=src python -m unittest discover -s tests -p "test_*.py"` | run the test suite (stdlib `unittest`; no network) |
| `python scripts/snapshot_history.py --data-dir data --state-file snapshot_state.json` | **one-time full history snapshot load** (checkpointed, concurrent; see below) |
| `python -m amfi.amfi_fetch --data-dir data` | daily incremental fetch: **10-day rolling refresh** + catch-up after the newest stored date (default; no arguments needed) |
| `python -m amfi.amfi_fetch --data-dir data --start-date 2006-04-01 --refresh-existing` | range backfill with the prefer-incoming merge (existing days refreshed too) |
| `python -m amfi.amfi_fetch --data-dir data --start-date 2006-04-01 --snapshot-existing` | range snapshot replace: each day file is overwritten with the validated AMFI response as-is (mutually exclusive with `--refresh-existing`) |
| `python -m amfi.amfi_data_process --data-dir data --output funds.db` | rebuild `funds.db` from all CSVs (atomic; validated before replace) |
| `python -m amfi.validate_db --db funds.db` | quick database validation (add `--full` for integrity/FK/every-row checks) |
| `python scripts/publication_canary.py --db funds.db` | advisory canary: is yesterday's (IST) publication in the DB? weekend targets skip; shortfalls warn, operational errors fail |
| `python scripts/verify_display_names.py --data-dir data/2026` | read-only check that display names compose to the Android classifier's `(plan, option)` |
| `python scripts/check_release_asset_size.py funds.db.tar.gz` | release asset size gate (see below) |

Scripts and modules also work when run directly, e.g.
`python src/amfi/amfi_fetch.py` and `python src/amfi/amfi_data_process.py`
(the unchanged production workflow runs them this way). The only runtime
dependency is `requests` (see `requirements.txt`).

### One-time full snapshot load

For the initial history load, each AMFI historical response is taken
**as-is**: `scripts/snapshot_history.py` fetches every date in
`2006-04-01 … yesterday-IST` (~7.5k requests), validates each response
exactly as the daily fetcher does, and atomically writes the validated raw
response bytes over `data/YYYY/MM/DD.csv` — no merge, no schema
conversion, no reading of the existing file (a byte-equality check avoids
pointless rewrites). A merge/rewrite-based full refresh was tried first
and abandoned: the branch test-release run took 1.5 hours and only
reached half the range, while the corpus is simply AMFI's own responses.

The script is **concurrent** (`--workers`, default 4, one session per
worker thread, `--delay` seconds pacing after each fetched date) and
**checkpointed**: progress is saved to `--state-file` (atomic temp +
rename) after every batch and on interrupt/completion. Rerunning with the
same state file skips completed dates and retries failed ones; a failed
date (non-200, HTML, wrong date, no valid NAV, network error) never
touches its existing file and makes the script exit 1 with the failed
list; an interrupted run (Ctrl-C) saves the checkpoint and also exits 1,
since the load is incomplete. Do not delete the data directory
beforehand. After the load
completes, rebuild and validate the database
(`amfi.amfi_data_process` + `amfi.validate_db`).

### Fetching (fail-closed)

Each date is fetched from
`https://portal.amfiindia.com/DownloadNAVHistoryReport_Po.aspx?frmdt=<dd-Mmm-yyyy>`
with a `(10s connect, 30s read)` timeout, bounded retries
(3x on connect/read/429/5xx with backoff and `Retry-After` respect), and
strict validation: only an HTTP 200 whose body parses as a valid AMFI CSV
for the requested date — with at least one valid NAV — is ever written.
Writes are atomic (temp file + fsync + rename). A day that fails is
reported and never corrupts stored data.

**Rolling refresh (issue #29):** by default every date in
`[yesterday-IST − 9 days … yesterday-IST]` plus every missing date after
the newest stored CSV is fetched; existing days inside the window are
re-fetched and *merged*. Late-publishing funds that appear days after
their original publication are picked up this way — the old
"skip if the file exists" behavior permanently missed them.
`--refresh-days 0` disables the window (pure catch-up). An explicit
`--start-date` switches to full backfill mode (existing days are skipped
unless `--refresh-existing`).

### Merge policy (prefer incoming)

When an existing day is refreshed, the incoming AMFI snapshot wins per
`(scheme_code, date)` key — the latest valid AMFI data is authoritative:

* valid incoming NAV, name, plan, option, and ISINs replace the
  stored values; blank incoming fields fall back to the stored values;
  ISIN placeholders (`-`, `NA`, `N.A.`) are cleaned and never erase real
  values (and are never cross-copied between payout/reinvestment);
  category/AMC headings are raw context only — differences in them never
  trigger a write;
* an incoming **invalid** NAV (`N.A.`, `-`, `0`, …) never overwrites a
  valid stored value, but upgrades a stored invalid token;
* schemes present only in the existing file are retained;
* formatting-only differences (trailing zeros, whitespace, placeholder
  spellings) produce no write, so re-running the merge is idempotent.

### Parsing and the database (issue #34)

CSVs are parsed **by column name** (never by position) across the three
observed AMFI layouts: the legacy 8-column header, and the post
2026-08-19 `Plan`/`Option` headers with `Scheme Name` or `NAV Name`.
Dates are parsed/emitted with a fixed English month table
(`dd-Mmm-yyyy`, locale-independent). NAV tokens are validated (finite,
positive; comma-thousands only when unambiguously grouped); invalid NAVs
are kept as rows so later corrections can upgrade them.

`funds.db` uses a corrected schema: `nav_data` foreign keys point at
`scheme_data` (the old schema referenced a nonexistent `schemes` table),
NAVs are `CHECK (nav > 0)`, and only the two ISIN lookup indexes exist.
The rebuild is performed into a temporary database that atomically
replaces `funds.db` only after passing `validate_db`.

Scheme names stored in the database are composed at ingestion into a
canonical display form (`… - Direct Plan - Growth Option`) that exactly
matches the Android app's classifier; **raw CSV files are never
rewritten** with composed names. A CSV row with a **blank scheme name is
rejected by the parser** (the rebuild fails closed and preserves the
previous `funds.db`); the ingestion layer additionally keeps a defensive
guard that skips programmatically-constructed blank-name records for
scheme codes not yet seen with a name (bounded warnings plus a total
count in the build stats), and a blank name never erases a stored one.
ISIN placeholders are normalized to empty.

### Release assets

GitHub release uploads fail above 2 GiB, so `funds.db.tar.gz` is kept
below a decimal safety threshold of **1.9 GB** (hard limit 2 GiB =
2,147,483,648 bytes), enforced by `scripts/check_release_asset_size.py`.

### Workflows

* `.github/workflows/amfi-pipeline-test-release.yml` — **branch-only test
  pipeline**. It triggers on **push to `fix/amfi-data-pipeline`** but only
  when the commit message contains `[test-release]` (a job-level `if`
  guard; GitHub only allows `workflow_dispatch` for workflows on the
  default branch, so a feature-branch workflow must be push-triggered to
  be runnable before merge). The **full history snapshot load is run
  locally** via `scripts/snapshot_history.py` and pushed with the
  `[test-release]` trigger commit — the workflow itself does not re-fetch
  history. Its steps: unit tests, a 10-day rolling refresh (prefer-incoming
  merge), build DB, quick + full validation, advisory canary, tarball,
  size gate, and a `pipeline-test-*` **prerelease**. Manual
  `workflow_dispatch` always runs once the workflow is on `master`/the
  default branch. Pushes made by `GITHUB_TOKEN` (the auto-commit step) do
  not re-trigger workflow runs, so the pipeline cannot loop on its own
  commits.
* `.github/workflows/amfi-data-update.yml` — the existing production
  workflow, unchanged on this branch; it will be updated to use the new
  scripts after the test pipeline is reviewed.
