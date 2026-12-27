#!/usr/bin/env bash
# Compare official Android, shared HQ 2 and native reference changes without checking out upstream.
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
upstream="${1:-$here/../hermes-hq-app}"
mode="${2:---full}"
case "$mode" in
  --full) label='Last synced upstream commit' ;;
  --check) label='Last upstream review' ;;
  *) echo 'Usage: upstream-diff.sh [checkout] [--full|--check]' >&2; exit 2 ;;
esac
base="$(awk -F'`' -v label="$label" 'index($0, "| " label " |") == 1 {print $2; exit}' "$here/UPSTREAM.md")"
[[ "$base" =~ ^[0-9a-f]{40}$ ]] || { echo "Missing $label in UPSTREAM.md" >&2; exit 1; }
# Signing hosts may have only the Android checkout. Still check the official head there.
if [[ "$mode" == --check && ( "$upstream" == --remote || ! -d "$upstream" ) ]]; then
  remote="https://github.com/mrcharlesiv/hermes-hq-app"
  head="$(git ls-remote --exit-code "$remote.git" refs/heads/main | cut -f1)" || exit 1
  [[ "$head" =~ ^[0-9a-f]{40}$ ]] || exit 1
  echo "Upstream $base..$head"
  if [[ "$head" != "$base" ]]; then
    echo "No local upstream checkout. Review $remote/compare/$base...$head"
    exit 3
  fi
  exit 0
fi
git -C "$upstream" fetch --quiet --no-tags --no-write-fetch-head origin main:refs/remotes/origin/main
head="$(git -C "$upstream" rev-parse refs/remotes/origin/main)"
git -C "$upstream" merge-base --is-ancestor "$base" "$head" || {
  echo "Review base unavailable or history diverged. Check the official checkout and fetch full history." >&2
  exit 1
}
echo "Upstream $base..$head"
changed=0
report() {
  local title="$1" log
  shift
  log="$(git -C "$upstream" log --no-decorate --oneline "$base..$head" -- "$@")"
  printf '\n%s\n' "$title"
  if [[ -z "$log" ]]; then echo 'No changes'; return; fi
  changed=1
  printf '%s\n' "$log"
  # Partial clones can report paths without downloading source blobs or binary assets.
  git -C "$upstream" diff --no-renames --name-status "$base" "$head" -- "$@"
}
report 'Official Android' v2/android
report 'Shared HQ 2 web, tests and gateway adapters' v2/src v2/tests v2/docs v2/electron v2/native v2/package.json v2/scripts
report 'Original native app and gateway specs' docs/spec HermesKit Tests
if [[ "$mode" == --check && "$changed" == 1 ]]; then exit 3; fi
