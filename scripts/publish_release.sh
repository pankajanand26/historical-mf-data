#!/usr/bin/env bash
# Idempotent production release publication (issue #50).
#
# Creates the GitHub release for TAG with the ASSET_PATH artifact, or —
# when the release already exists (a same-day rerun) — updates it in
# place: the asset is re-uploaded with --clobber and the deterministic
# release notes are refreshed. An existing release is never deleted or
# recreated.
#
# Fail-closed existence probe: whether the release exists is determined
# via `gh api --include repos/<slug>/releases/tags/<TAG>` and its HTTP
# status line. Only a clean 200 takes the update path and only a
# confirmed 404 takes the create path; any other outcome (401/403/500,
# network error, empty or ambiguous output) aborts with a nonzero exit
# before any create/upload/edit, so an operational failure can never be
# mistaken for "release missing".
#
# Fail-closed throughout: set -euo pipefail; any gh failure propagates
# nonzero. The asset size gate runs in the workflow before this script.

set -euo pipefail

usage() {
  cat <<'EOF'
Usage: bash scripts/publish_release.sh TAG ASSET_PATH [COMMIT_SHA]

Creates the GitHub release TAG with ASSET_PATH, or, when that release
already exists (same-day rerun), re-uploads the asset with --clobber
and refreshes the deterministic release notes in place. Existing
releases are never deleted or recreated, and their tag target is never
moved.

COMMIT_SHA defaults to `git rev-parse HEAD` (used as the create target;
it is recorded in the notes as the build commit).

Environment:
  GH_TOKEN     required (GitHub CLI authentication)
  GITHUB_REPOSITORY
               optional; used as the repo slug for the release
               existence probe — falls back to `gh repo view` when unset
  GITHUB_SERVER_URL, GITHUB_REPOSITORY, GITHUB_RUN_ID
               optional; when all three are set the notes include a link
               to this workflow run
  GITHUB_REF_NAME
               optional; recorded in the notes when set
EOF
}

if [ "${1:-}" = "--help" ]; then
  usage
  exit 0
fi

die_usage() {
  echo "publish_release.sh: $1" >&2
  usage >&2
  exit 2
}

if [ "$#" -lt 2 ] || [ "$#" -gt 3 ]; then
  die_usage "expected 2 or 3 arguments (TAG ASSET_PATH [COMMIT_SHA]), got $#"
fi

TAG="$1"
ASSET_PATH="$2"
COMMIT_SHA="${3:-}"

[ -n "$TAG" ] || die_usage "TAG must not be empty"
[ -n "$ASSET_PATH" ] || die_usage "ASSET_PATH must not be empty"
[ -f "$ASSET_PATH" ] || die_usage "asset file not found: $ASSET_PATH"
[ -n "${GH_TOKEN:-}" ] || die_usage "GH_TOKEN must be set for the gh CLI"
if [ -z "$COMMIT_SHA" ]; then
  COMMIT_SHA="$(git rev-parse HEAD)"
fi

# repo slug for the API probe: the workflow provides GITHUB_REPOSITORY;
# local runs fall back to asking the gh CLI
REPO_SLUG="${GITHUB_REPOSITORY:-}"
if [ -z "$REPO_SLUG" ]; then
  REPO_SLUG="$(gh repo view --json nameWithOwner -q .nameWithOwner)"
fi

ASSET_NAME="$(basename "$ASSET_PATH")"
ASSET_BYTES="$(wc -c < "$ASSET_PATH" | tr -d '[:space:]')"

NOTES_FILE="$(mktemp)"
PROBE_FILE="$(mktemp)"
PROBE_ERR_FILE="$(mktemp)"
trap 'rm -f "$NOTES_FILE" "$PROBE_FILE" "$PROBE_ERR_FILE"' EXIT

# deterministic notes: same inputs produce the same body, and a same-day
# rerun refreshes it with the new build commit/run/asset-size values
{
  echo "AMFI funds database snapshot."
  echo
  echo "- Tag: $TAG"
  echo "- Build commit: $COMMIT_SHA"
  if [ -n "${GITHUB_REF_NAME:-}" ]; then
    echo "- Ref: $GITHUB_REF_NAME"
  fi
  if [ -n "${GITHUB_SERVER_URL:-}" ] && \
     [ -n "${GITHUB_REPOSITORY:-}" ] && [ -n "${GITHUB_RUN_ID:-}" ]; then
    echo "- Workflow run: ${GITHUB_SERVER_URL}/${GITHUB_REPOSITORY}/actions/runs/${GITHUB_RUN_ID}"
  fi
  echo "- Asset: $ASSET_NAME ($ASSET_BYTES bytes)"
  echo
  echo "Same-day reruns update this asset and these notes in place; the"
  echo "release tag's target is not moved (the build commit records what"
  echo "the asset was rebuilt from, not a tag move)."
} > "$NOTES_FILE"

# fail-closed existence probe: gh api --include puts the HTTP status
# line first on stdout; a clean 200 means the release exists, a
# confirmed 404 means it does not, anything else is an operational error
set +e
gh api --include "repos/$REPO_SLUG/releases/tags/$TAG" \
  > "$PROBE_FILE" 2> "$PROBE_ERR_FILE"
probe_rc=$?
set -e

if [ "$probe_rc" -eq 0 ] && grep -qE '^HTTP/[^ ]+ 200' "$PROBE_FILE"; then
  echo "Release $TAG exists; updating asset and notes in place."
  gh release upload "$TAG" "$ASSET_PATH" --clobber
  gh release edit "$TAG" --title "$TAG" --notes-file "$NOTES_FILE"
elif [ "$probe_rc" -ne 0 ] && grep -qE '^HTTP/[^ ]+ 404' "$PROBE_FILE"; then
  echo "Release $TAG does not exist (404); creating it."
  gh release create "$TAG" "$ASSET_PATH" \
    --title "$TAG" --notes-file "$NOTES_FILE" --target "$COMMIT_SHA"
else
  echo "publish_release.sh: release existence probe failed" \
    "(rc=$probe_rc, status: $(head -n 1 "$PROBE_FILE"))" \
    "; refusing to publish" >&2
  if [ -s "$PROBE_ERR_FILE" ]; then
    cat "$PROBE_ERR_FILE" >&2
  fi
  exit 1
fi
