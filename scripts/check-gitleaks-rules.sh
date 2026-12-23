#!/usr/bin/env bash
# Fails if gitleaks stops detecting the private signing key. Needs gitleaks and Node.
set -euo pipefail

cd "$(dirname "$0")/.."
gitleaks="${GITLEAKS:-gitleaks}"
dir="$(mktemp -d)"
trap 'rm -rf "$dir"' EXIT
scan() { "$gitleaks" stdin --config .gitleaks.toml --no-banner --redact --log-level fatal <"$1"; }

node scripts/new-signing-key.mjs >"$dir/private"
node -e 'console.log(JSON.stringify(require("fs").readFileSync(0, "utf8")))' <"$dir/private" >"$dir/escaped"
node scripts/new-signing-key.mjs --rotate <"$dir/private" |
  node -e 'const { keys } = JSON.parse(require("fs").readFileSync(0)); console.log(JSON.stringify(keys[1]))' >"$dir/public"

for file in private escaped; do
  if scan "$dir/$file"; then echo "gitleaks did not detect the $file key" >&2; exit 1; fi
done
scan "$dir/public" || { echo "gitleaks rejects a public key" >&2; exit 1; }
echo "gitleaks detects private keys and accepts public ones."
