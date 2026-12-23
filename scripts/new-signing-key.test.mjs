import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createPrivateKey, createPublicKey, sign, verify } from 'node:crypto';
import { fileURLToPath } from 'node:url';
import { test } from 'node:test';

const script = fileURLToPath(new URL('new-signing-key.mjs', import.meta.url));

const run = (args = [], input = '') => spawnSync(process.execPath, [script, ...args], { input, encoding: 'utf8' });

const keys = (result) => {
  assert.equal(result.status, 0, result.stderr);
  return JSON.parse(result.stdout).keys;
};

test('creates one P-256 key that signs and verifies', () => {
  const [key, ...others] = keys(run());
  assert.equal(others.length, 0);
  assert.deepEqual(Object.keys(key), ['kty', 'crv', 'x', 'y', 'd', 'kid', 'use', 'alg']);
  const { d, ...publicKey } = key;
  const signature = sign('sha256', Buffer.from('probe'), createPrivateKey({ key, format: 'jwk' }));
  assert.ok(verify('sha256', Buffer.from('probe'), createPublicKey({ key: publicKey, format: 'jwk' }), signature));
  assert.notEqual(keys(run())[0].kid, key.kid);
});

test('rotates and finishes without keeping the previous private part', () => {
  const first = run().stdout;
  const [previous] = JSON.parse(first).keys;
  const rotated = run(['--rotate'], first);
  const [active, old, ...others] = keys(rotated);
  assert.equal(others.length, 0);
  assert.ok(active.d);
  assert.notEqual(active.kid, previous.kid);
  const { d, ...publicPart } = previous;
  assert.deepEqual(old, publicPart);
  assert.deepEqual(keys(run(['--finish'], rotated.stdout)), [active]);
});

test('refuses to show a private key on a terminal', { skip: process.platform !== 'linux' }, () => {
  // script(1) runs the command in a pseudo-terminal.
  const { error, status, stdout } = spawnSync('script', ['-qec', `"${process.execPath}" "${script}"`, '/dev/null'], {
    encoding: 'utf8',
  });
  assert.equal(error, undefined);
  assert.equal(status, 1);
  assert.match(stdout, /contains a private key/);
  assert.ok(!stdout.includes('"d"'));
});

test('rejects bad input without repeating it or writing a key', () => {
  for (const input of ['', 'invented text', '{}', '{"keys":[]}', '{"keys":[{"kid":"one"}]}']) {
    for (const mode of ['--rotate', '--finish']) {
      const result = run([mode], input);
      assert.equal(result.status, 1);
      assert.equal(result.stdout, '');
      assert.ok(!result.stderr.includes('invented text'));
    }
  }
  assert.equal(run(['--other']).status, 1);
});
