#!/usr/bin/env bash
# Checks that every non-merge commit in a range follows Conventional Commits.
set -euo pipefail

range="${1:?usage: check-commits.sh <base>..<head>}"
pattern='^(feat|fix|docs|style|refactor|perf|test|build|ci|chore|revert)(\([a-z0-9-]+\))?!?: .+'
commits="$(git log --no-merges --format='%h %s' "$range")"
failed=0

while read -r hash subject; do
  [[ -z "$hash" ]] && continue
  if [[ ! "$subject" =~ $pattern ]]; then
    echo "Not a conventional commit: $hash $subject" >&2
    failed=1
  fi
done <<< "$commits"

exit "$failed"
