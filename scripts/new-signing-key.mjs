#!/usr/bin/env node
// Prepares the value of AUTH_SIGNING_KEYS. See "Signing keys" in CONTRIBUTING.md.
// It refuses to write to a terminal, so that the private key is not left on screen.
import { createHash, generateKeyPairSync } from 'node:crypto';
import { readFileSync } from 'node:fs';

const USAGE = `Usage, always with the output in a pipe:
  new-signing-key.mjs            a set with one new key, also for an emergency
  new-signing-key.mjs --rotate   reads the current set; adds a new key and leaves the others only to verify
  new-signing-key.mjs --finish   reads the current set; keeps only the active key`;

const [mode = '--new', ...rest] = process.argv.slice(2);
if (!['--new', '--rotate', '--finish'].includes(mode) || rest.length > 0) fail(USAGE);
if (process.stdout.isTTY) fail(`The output contains a private key.\n${USAGE}`);

const keys = {
  '--new': () => [newKey()],
  '--rotate': () => [newKey(), ...currentKeys().map(({ d, ...publicKey }) => publicKey)],
  '--finish': () => currentKeys().filter((key) => key.d),
}[mode]();
process.stdout.write(JSON.stringify({ keys }));

function newKey() {
  const { privateKey } = generateKeyPairSync('ec', { namedCurve: 'P-256' });
  const { kty, crv, x, y, d } = privateKey.export({ format: 'jwk' });
  // RFC 7638 thumbprint: the same key always has the same kid.
  const kid = createHash('sha256').update(JSON.stringify({ crv, kty, x, y })).digest('base64url');
  return { kty, crv, x, y, d, kid, use: 'sig', alg: 'ES256' };
}

function currentKeys() {
  let set;
  try {
    set = JSON.parse(readFileSync(0, 'utf8'));
  } catch {
    // The original error can quote the input.
  }
  if (!Array.isArray(set?.keys) || set.keys.filter((key) => key?.d).length !== 1) {
    fail('The input is not a key set with one active key. Nothing was written.');
  }
  return set.keys;
}

function fail(message) {
  console.error(message);
  process.exit(1);
}
