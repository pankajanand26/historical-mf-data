#!/usr/bin/env bash
# Dispatch wrapper for the AMFI fetch step.
#
# Validates the workflow-supplied inputs (START_DATE/END_DATE are empty or
# ISO dates; REFRESH_EXISTING is true/false/empty-as-false), builds the
# amfi.amfi_fetch argument list, runs it without -e so the rest of the job
# can proceed, and reports the fetch exit code as fetch_rc in $GITHUB_OUTPUT.
#
# Invalid inputs exit 1 immediately and never write fetch_rc.

set -uo pipefail

START_DATE="${START_DATE:-}"
END_DATE="${END_DATE:-}"
REFRESH_EXISTING="${REFRESH_EXISTING:-}"

date_re='^[0-9]{4}-[0-9]{2}-[0-9]{2}$'

if [ -n "$START_DATE" ] && ! [[ "$START_DATE" =~ $date_re ]]; then
  echo "fetch_dispatch: invalid START_DATE '$START_DATE' (expected YYYY-MM-DD or empty)" >&2
  exit 1
fi
if [ -n "$END_DATE" ] && ! [[ "$END_DATE" =~ $date_re ]]; then
  echo "fetch_dispatch: invalid END_DATE '$END_DATE' (expected YYYY-MM-DD or empty)" >&2
  exit 1
fi
case "$REFRESH_EXISTING" in
  true|false|"") ;;
  *)
    echo "fetch_dispatch: invalid REFRESH_EXISTING '$REFRESH_EXISTING' (expected true or false)" >&2
    exit 1
    ;;
esac

# the fetch module lives under src/ (workflow sets PYTHONPATH; keep local
# runs working from the repository root too)
if [ -d "$(dirname "$0")/../src/amfi" ]; then
  repo_src="$(cd "$(dirname "$0")/.." && pwd)/src"
  export PYTHONPATH="${PYTHONPATH:+$PYTHONPATH:}$repo_src"
fi

args=(--data-dir data)
if [ -n "$START_DATE" ]; then
  args+=(--start-date "$START_DATE")
fi
if [ -n "$END_DATE" ]; then
  args+=(--end-date "$END_DATE")
fi
if [ "$REFRESH_EXISTING" = "true" ]; then
  args+=(--refresh-existing)
fi

set +e
python -m amfi.amfi_fetch "${args[@]}"
fetch_rc=$?

echo "fetch_rc=$fetch_rc"
if [ -n "${GITHUB_OUTPUT:-}" ]; then
  {
    echo "fetch_rc=$fetch_rc"
  } >> "$GITHUB_OUTPUT"
fi

# always exit 0 after a valid dispatch so later steps (commit, build) still run
exit 0
