#!/usr/bin/env bash
# Fails if the TypeScript client does not match api/openapi.yaml. Leaves the new client in place.
set -euo pipefail

cd "$(dirname "$0")/.."
client=mobile/src/api/generated
before="$(mktemp -d)"
trap 'rm -rf "$before"' EXIT
[[ -d "$client" ]] && cp -R "$client/." "$before"

cd api
npm ci --ignore-scripts --no-fund --no-audit
npm run generate
npm run typecheck
cd ..

if ! diff -r "$before" "$client"; then
  echo "The client was out of date. Commit the regenerated files in $client." >&2
  exit 1
fi
echo "The client matches the contract."
