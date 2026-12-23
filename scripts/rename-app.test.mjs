import assert from 'node:assert/strict';
import { execFileSync, spawnSync } from 'node:child_process';
import { cpSync, existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { after, test } from 'node:test';

const root = join(import.meta.dirname, '..');
const NAMES = { name: 'Mis Recetas 2.0', package: 'mx.inventada.recetas', slug: 'mis-recetas', prefix: 'rec', owner: 'persona-inventada' };
const copies = [];
after(() => copies.forEach((path) => rmSync(path, { recursive: true, force: true })));

const git = (cwd, ...args) => execFileSync('git', args, { cwd, encoding: 'utf8' });

/** A repository with the tracked files of this one, as they are now. */
function copy() {
  const path = mkdtempSync(join(tmpdir(), 'rename-app-'));
  copies.push(path);
  for (const file of git(root, 'ls-files', '-z').split('\0').filter(Boolean)) {
    if (!existsSync(join(root, file))) continue;
    mkdirSync(dirname(join(path, file)), { recursive: true });
    cpSync(join(root, file), join(path, file));
  }
  git(path, 'init', '-q');
  commit(path);
  return path;
}

function commit(path) {
  git(path, 'add', '--all');
  git(path, '-c', 'user.name=Test', '-c', 'user.email=test@example.com', 'commit', '-q', '--no-verify', '-m', 'test: copy');
}

const rename = (path, names = NAMES) =>
  spawnSync(process.execPath, ['scripts/rename-app.mjs', ...Object.entries(names).flatMap(([key, value]) => [`--${key}`, value])], {
    cwd: path,
    encoding: 'utf8',
  });

test('leaves no name of the template, and works only once', () => {
  const path = copy();
  const result = rename(path);
  assert.equal(result.status, 0, result.stderr);

  const read = (file) => readFileSync(join(path, file), 'utf8');
  git(path, 'add', '--all');
  const tracked = git(path, 'ls-files').split('\n').filter((file) => file && file !== 'docs/crear-una-app.md');
  assert.deepEqual(tracked.filter((file) => /com\/example|rename-app|template\.yml/.test(file)), []);
  const old = /com\.example\.(?!com\b)|StarterApplication|(?<!spring-(boot|modulith)-)starter|\bapp_rt_|Mi App|@ahernandez986/;
  assert.deepEqual(tracked.filter((file) => old.test(read(file))), []);

  assert.ok(existsSync(join(path, 'backend/src/main/java/mx/inventada/recetas/RecetasApplication.java')));
  assert.ok(existsSync(join(path, 'backend/src/test/java/mx/inventada/archfixtures')));
  assert.deepEqual(['name', 'slug', 'scheme'].map((key) => JSON.parse(read('mobile/app.json')).expo[key]), [
    'Mis Recetas 2.0',
    'mis-recetas',
    'mis-recetas',
  ]);
  assert.doesNotMatch(read('SECURITY.md'), /template/i);
  assert.match(read('docker-compose.yml'), /^name: mis-recetas$/m);
  assert.match(read('docker-compose.yml'), /POSTGRES_DB: mis_recetas$/m);
  assert.match(read('backend/src/main/resources/application.yml'), /issuer: mis-recetas\n\s+audience: mis-recetas-api\n/);
});

test('rejects wrong names and writes nothing', () => {
  const path = copy();
  const wrong = [
    { name: "D'Origen" },
    { name: 'a: b' },
    { package: 'recetas' },
    { package: 'com.example.recetas' },
    { package: 'mx.inventada.new' },
    { package: 'mx.inventada.apiprobe' },
    { slug: 'Mis_Recetas' },
    { slug: 'pg-recetas' },
    { slug: 'template1' },
    { slug: 'yes' },
    { prefix: 'no' },
    { package: 'mx.inventada.spring' },
    { prefix: 'r' },
    { prefix: 'rec_rt_' },
    { owner: '@persona inventada' },
  ];
  for (const change of wrong) {
    const result = rename(path, { ...NAMES, ...change });
    assert.equal(result.status, 1, JSON.stringify(change));
    assert.match(result.stderr, new RegExp(`--${Object.keys(change)[0]} is missing or not valid`));
  }
  assert.equal(rename(path, {}).status, 1);
  assert.equal(git(path, 'status', '--porcelain'), '');
});

test('accepts a team as the owner, and rejects a name that the app already uses', () => {
  const path = copy();
  assert.match(rename(path, { ...NAMES, name: 'Ajustes' }).stderr, /choose another --name/);
  assert.equal(git(path, 'status', '--porcelain'), '');

  assert.equal(rename(path, { ...NAMES, owner: 'inventada/equipo-movil' }).status, 0);
  assert.equal(readFileSync(join(path, '.github/CODEOWNERS'), 'utf8'), '* @inventada/equipo-movil\n');
});

test('does not mix with other changes', () => {
  const path = copy();
  writeFileSync(join(path, 'README.md'), 'Mine');

  assert.match(rename(path).stderr, /Commit or undo your changes first/);
  assert.equal(git(path, 'status', '--porcelain'), ' M README.md\n');
});

test('writes nothing if a name of the template is somewhere it does not know', () => {
  const path = copy();
  writeFileSync(join(path, 'docs/new.md'), 'The starter app\n');
  commit(path);

  assert.match(rename(path).stderr, /Nothing was written\.\ndocs\/new\.md:1/);
  assert.equal(git(path, 'status', '--porcelain'), '');
});
