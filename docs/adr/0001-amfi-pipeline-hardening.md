# ADR 0001: AMFI data pipeline hardening

* Status: accepted (branch `fix/amfi-data-pipeline`)
* Date: 2026-12-27
* Issues: #29 (late-publishing funds missed), #34 (positional parser and
  schema bugs), #39 (fail-closed fetching)

## Context

The original pipeline was a pair of scripts with no tests and several
long-standing failure modes:

* `amfi_fetch.py` had no timeouts, no retries, no response validation
  beyond a lowercase `"<html>"` substring check, wrote non-atomically, and
  skipped any date whose CSV already existed — so funds that publish NAVs
  days late (a regular AMFI occurrence) were **permanently missing** from
  those dates (#29, #39).
* `amfi_data_process.py` parsed CSVs **positionally**. When AMFI
  introduced the `Plan`/`Option` columns (2026-08-19) the parser silently
  misread every subsequent file (#34).
* `db_util.py` created a `nav_data` foreign key referencing a nonexistent
  `schemes` table, used `INSERT OR REPLACE` (which breaks FK semantics),
  and created redundant indexes.
* The Android app independently classifies plan/option from scheme names;
  nothing kept the database's fund names consistent with that classifier.

## Decisions

1. **One shared, name-based parser** (`amfi.amfi_csv`). Headers are mapped
   by column name (case-insensitive) for the three observed layouts
   (legacy 8-column; `Scheme Name;Plan;Option`; `NAV Name;Plan;Option`),
   never by position. Rows are strictly validated: numeric scheme codes,
   non-empty names, locale-independent `dd-Mmm-yyyy` dates via a fixed
   English month table, and NAV tokens that are finite and positive
   (comma-thousands rescued only for unambiguous grouping). Invalid NAVs
   are retained as rows with `nav=None` so late corrections can upgrade
   them. Unknown/missing/duplicate/ambiguous headers are hard errors.

2. **Schema-aware merge with the prefer-incoming policy (user decision
   B).** Refreshing an existing day folds both documents by
   `(scheme_code, date)` and lets the incoming snapshot win field-wise —
   including name, plan, option, and ISINs — because the latest valid AMFI
   publication is authoritative. Category/AMC are deliberately excluded
   from the change decision: they are raw heading *context* around a row,
   never stored in `funds.db`, and the incompatible rewrite preserves the
   existing heading lines — comparing them would make a second identical
   merge report phantom "category-only" replacements and break the
   idempotency contract. Heading context is still used for emission (raw
   heading lines for appended runs/additions). An incoming invalid NAV
   never overwrites a valid stored value; keys absent from the incoming
   document are retained; blank incoming fields fall back to the existing
   values; ISIN placeholders are cleaned independently per column and
   never cross-copied. Semantic equality ignores formatting-only
   differences, so a second merge of identical data returns `None` and
   writes nothing (idempotent).

3. **Field-wise synthesized winners.** Changed keys are serialized from
   the merged field values under the target layout — never by passing
   through the incoming raw line. When the existing file is legacy and the
   incoming file carries `Plan`/`Option` (or vice versa), the whole file
   is rewritten under the richer layout, with the legacy side's raw name
   preserved verbatim and blank plan/option filled from a canonical
   classification of that name. Retained legacy rows keep their raw names
   (display composition is ingestion-only) and blank plan/option.
   Both-legacy merges keep the existing layout authoritative, including
   the presence of the `Repurchase Price`/`Sale Price` pair.

4. **Display composition at ingestion, with Android classifier parity.**
   `compose_scheme_display_name` mirrors the Android `AmfiCsvParser`
   plan/option classification exactly (verified in the unit tests against
   real rows), so `scheme_data.scheme_name` matches what the app derives.
   Raw CSVs are never composed. Unresolvable plan conflicts (a Regular
   target for a name that still says Direct) never delete fund-name text.

5. **Clean, constrained, atomic DB rebuild.** The rebuild parses every CSV
   (any parse error — including a blank scheme name, which the parser
   fails closed on — aborts and preserves the previous `funds.db`),
   upserts with `INSERT … ON CONFLICT DO UPDATE` (never `INSERT OR
   REPLACE`) in parent-first order with chunked `executemany`, builds into
   a temp file beside the output, validates it with `amfi.validate_db`,
   and only then `os.replace`s it into place. The corrected schema points
   `nav_data`'s foreign key at `scheme_data`, constrains `nav > 0`, and
   creates only the two ISIN lookup indexes. Because the parser already
   fails closed on blank names, the ingestion layer's blank-name guard
   (skipping blank-name records for not-yet-named codes, with bounded
   warnings and a total count) is a defensive backstop for
   programmatically-constructed records, not a path real CSVs can reach.

6. **Fail-closed fetching.** Timeouts `(10, 30)`, bounded retries on
   connect/read/429/5xx with backoff and `Retry-After`, strict
   status/date/NAV validation, and atomic writes. An existing file that
   no longer parses (or holds the wrong date) fails the day *before* any
   network request.

7. **Rolling refresh daily; one-time full load by snapshot replace.** The
   default daily run refreshes a 10-day window and catches up every
   missing date after the newest stored CSV, merging under the
   prefer-incoming policy, which recovers late publishers (issue #29);
   `--refresh-days 0` is pure catch-up. For the one-time *initial* load,
   the maintainer approved a **full snapshot replace** instead of a
   merge/rewrite backfill: `scripts/snapshot_history.py` takes each AMFI
   historical response as-is and writes the validated raw bytes over
   `data/YYYY/MM/DD.csv` (concurrently, with a resumable JSON checkpoint).
   Rationale: the merge-based full refresh ran 1.5 hours in CI and only
   reached half the range, while the corpus is simply AMFI's own
   responses — merging them against themselves adds cost without value.
   Failures leave the existing file untouched and are retried on rerun.
   `amfi.amfi_fetch --snapshot-existing` exposes the same per-date
   semantics (mutually exclusive with `--refresh-existing`).

8. **Test-release workflow first, push-triggered and marker-gated.** The
   new `amfi-pipeline-test-release.yml` runs on push to
   `fix/amfi-data-pipeline` (a `workflow_dispatch`-only workflow cannot be
   dispatched until it exists on the default branch, and a test release is
   wanted *before* merge) — but only when the commit message contains
   `[test-release]` (job-level `if` guard), because the full snapshot
   load is run locally and pushed, and ordinary code/data pushes must not
   re-run an expensive pipeline. Manual `workflow_dispatch` always runs
   once the workflow lands on `master`. The workflow itself performs only
   the 10-day rolling refresh, DB build/validation, canary, size gate,
   and `pipeline-test-*` prerelease publication; pushes made by
   `GITHUB_TOKEN` (the auto-commit step) do not re-trigger workflow runs,
   so the pipeline cannot loop on its own commits. Release assets are
   gated below a 1.9 GB decimal safety threshold (hard limit 2 GiB).

   **Post-merge follow-up (completed):** the production
   `amfi-data-update.yml` was switched to the new pipeline after PR #47
   merged. It triggers on push/pull_request to `master`, a Tue–Sat
   06:00 UTC schedule (11:30 IST — the old 19:00 UTC daily cron ran
   before AMFI's IST-evening publication), and `workflow_dispatch`
   with `start_date`/`end_date`/`refresh_existing` inputs. Pull
   requests run tests + CLI smoke only. Push/schedule runs are
   fail-closed (a failed fetch stops the job before build/commit/
   release) and end in the idempotent `v0.<date>` release publication
   (`scripts/publish_release.sh`: same-day reruns re-upload the asset
   with `--clobber` and refresh the deterministic notes in place — an
   existing release is never deleted or recreated, and its tag target is
   never moved; the existence probe is fail-closed, only a confirmed
   404 creates and only a clean 200 updates, other API errors abort
   before publishing) behind the size gate,
   with the advisory publication canary on scheduled runs; dispatch
   runs go through `scripts/fetch_dispatch.sh`, commit recovered data,
   and a final `always()` gate fails the run on a missing or non-zero
   `fetch_rc` (dispatch never releases). Permissions are scoped to
   `contents: write` (replacing `write-all`), the auto-commit step
   stages only `data/*` (generated files such as `funds.db` and
   `__pycache__` are never committed; `__pycache__/`/`*.pyc` are
   gitignored), and the accidentally-committed tracked `.pyc` files
   were removed.

## Rejected alternatives

* **Positional parser with per-layout index tables** — the direct cause of
  issue #34; column names are stable across layouts, positions are not.
* **`INSERT OR REPLACE` upserts** — deletes and re-inserts rows, breaking
  foreign-key semantics and any future triggers; replaced by explicit
  `ON CONFLICT DO UPDATE` with per-column guards.
* **Valid→valid retain-existing merge (policy A)** — rejected by the
  maintainer's decision B: the latest valid AMFI snapshot must win, even
  over stored valid values, so corrections propagate.
* **Non-atomic in-place DB rebuild** — a crash mid-rebuild would destroy
  the only copy; replaced by the validated temp-file + `os.replace` flow.
* **Composing display names into the raw CSVs** — the corpus must stay a
  faithful mirror of what AMFI published; composition is a DB-ingestion
  concern only.
* **Merge/rewrite-based initial historical load** — tried first
  (`--start-date … --refresh-existing` over the whole range); a branch
  test-release run spent 1.5 hours and only reached half the range
  because every existing file had to be parsed, merged, and (for layout
  changes) fully rewritten, sequentially. Superseded by the maintainer's
  snapshot-replace decision for the one-time load; the merge policy
  remains in force for the daily rolling refresh, where the volumes are
  small and corrections must propagate.

## Follow-ups

* ~~Update the production `amfi-data-update.yml` to the new scripts~~ —
  completed post-merge (branch `ci/update-production-pipeline-workflow`):
  see the post-merge note in decision 8.
* Android assets/app changes are out of scope; the classifier parity is
  mirrored, not moved.
* The one-time full snapshot load was executed locally via
  `scripts/snapshot_history.py` and pushed with the branch data; it is not
  part of any CI workflow.
* ~~Same-day production release reruns (`v0.<date>` tag collision,
  tracked as issue #40)~~ — resolved (issue #50, branch
  `fix/50-idempotent-release`): the production release step now calls
  `scripts/publish_release.sh`, which is idempotent — a same-day rerun
  re-uploads the asset with `--clobber` and refreshes the deterministic
  notes (tag, build commit, workflow run link, asset name/size) on the
  existing release, never deleting or recreating it and never moving its
  tag target (the build commit records what the asset was rebuilt
  from). Release existence is probed fail-closed via the GitHub API
  with the HTTP status line: only a confirmed 404 takes the create path
  and only a clean 200 the update path; operational probe errors
  (auth/rate-limit/5xx/network) abort nonzero before any
  create/upload/edit. The deterministic `v0.<date>` tag pattern is
  unchanged, the size gate still runs before
  the upload, and failures propagate nonzero (fail-closed).
