#!/usr/bin/env bash
# Report drift before release preparation. Network failures must not break offline builds.
set -eu
here="$(cd "$(dirname "$0")" && pwd)"
rc=0
git_check_path="${HQ_UPSTREAM_DIR:-$here/../../hermes-hq-app}"
# A sibling checkout may be a fork. Use the public main ref if its origin is not official.
if [[ -d "$git_check_path" ]]; then
  case "$(git -C "$git_check_path" remote get-url origin 2>/dev/null || true)" in
    https://github.com/mrcharlesiv/hermes-hq-app|https://github.com/mrcharlesiv/hermes-hq-app.git|git@github.com:mrcharlesiv/hermes-hq-app.git) ;;
    *) git_check_path=--remote ;;
  esac
fi
GIT_TERMINAL_PROMPT=0 bash "$here/upstream-diff.sh" "$git_check_path" --check || rc=$?
case "$rc" in
  0) echo 'HQ upstream check found no new changes.' ;;
  3) echo 'HQ upstream changes need review. See UPSTREAM.md.' >&2 ;;
  *) echo 'HQ upstream check unavailable. Review the official repository before publishing.' >&2 ;;
esac
