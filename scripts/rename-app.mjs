#!/usr/bin/env node
// Gives a new app its own names, once. See docs/crear-una-app.md.
// It checks everything before the first write, and at the end it removes itself.
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync, mkdirSync, readdirSync, readFileSync, renameSync, rmdirSync, rmSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { parseArgs } from 'node:util';

const USAGE = `Usage: node scripts/rename-app.mjs --name "Mis Recetas" --package mx.example.recetas --slug mis-recetas --prefix recetas --owner github-user
  --name     what people read, up to 30 letters, digits, spaces, dots and hyphens
  --package  Java package, with three or more parts and not under com.example
  --slug     3 to 30 lowercase letters, digits and hyphens: scheme of the app, token issuer and database
  --prefix   2 to 10 lowercase letters and digits: beginning of the refresh tokens. It cannot change later
  --owner    GitHub user or team/name who reviews the changes`;

const GUIDE = 'docs/crear-una-app.md';
/** Only useful in the template. */
const OWN_FILES = ['scripts/rename-app.mjs', 'scripts/rename-app.test.mjs', '.github/workflows/template.yml'];
const JAVA_WORDS = new Set(
  `abstract assert boolean break byte case catch char class const continue default do double else enum extends false
  final finally float for goto if implements import instanceof int interface long native new null package private
  protected public return short static strictfp super switch synchronized this throw throws transient true try void
  volatile while`.split(/\s+/),
);
/** YAML reads these as a boolean or as nothing. */
const YAML_WORDS = ['yes', 'no', 'on', 'off', 'true', 'false', 'null'];
/** PostgreSQL already has a role or a database with these names. */
const DATABASE_WORDS = ['postgres', 'template0', 'template1', 'public', 'none'];
/** Packages of the tests that must stay outside the one of the app. */
const TEST_PACKAGES = ['archfixtures', 'apiprobe', 'outboxprobe'];
const PRIVACY_NOTICES = ['docs/aviso-de-privacidad.md', 'backend/src/main/resources/privacy-notice.md'];

process.chdir(join(import.meta.dirname, '..'));
const { name, package: javaPackage, slug, prefix, owner } = options();
const group = javaPackage.slice(0, javaPackage.lastIndexOf('.'));
const last = javaPackage.slice(group.length + 1);
const mainClass = `${last[0].toUpperCase()}${last.slice(1)}Application`;
const database = slug.replaceAll('-', '_');

if (git('status', '--porcelain') !== '') fail('Commit or undo your changes first, so that this one can be undone.');

const files = new Map(
  git('ls-files', '-z')
    .split('\0')
    .filter((path) => path && path !== GUIDE && !OWN_FILES.includes(path) && existsSync(path))
    .map((path) => [path, readFileSync(path, 'utf8')]),
);

// `identity.test.ts` would fail, because the name must be written only once.
const texts = new RegExp(`[>'"\`] ?${name.replaceAll('.', '\\.')} ?[<'"\`{·]`);
const repeated = [...files].filter(([path, text]) => /^mobile\/src\/(?!.*\.test\.)/.test(path) && texts.test(text.replace(/\s+/g, ' ')));
if (repeated.length > 0) fail(`The app already uses "${name}" as a text: choose another --name.\n${repeated.map(([path]) => path).join('\n')}`);

const noticeHash = hashOfNotice();
everywhere('com.example.starter', javaPackage);
for (const test of TEST_PACKAGES) everywhere(`com.example.${test}`, `${group}.${test}`);
everywhere('com/example/archfixtures', `${group.replaceAll('.', '/')}/archfixtures`);
everywhere('StarterApplication', mainClass);
everywhere('app_rt_', `${prefix}_rt_`);
everywhere('Mi App', name);
inFile('.gitleaks.toml', '"starter-token"', `"${slug}-token"`);
inFile('.github/CODEOWNERS', '@ahernandez986', `@${owner}`);
for (const path of ['api/package.json', 'api/package-lock.json']) inFile(path, '"starter-api"', `"${slug}-api"`);
for (const path of ['mobile/package.json', 'mobile/package-lock.json']) inFile(path, '"starter-app"', `"${slug}-app"`);
inFile('mobile/app.json', '"starter"', `"${slug}"`);
inFile('mobile/src/app.test.tsx', "'starter://", `'${slug}://`);
inFile('scripts/smoke-test.sh', 'starter-smoke-', `${slug}-smoke-`);
inFile('backend/pom.xml', '<groupId>com.example</groupId>', `<groupId>${group}</groupId>`);
inFile('backend/pom.xml', '<artifactId>starter</artifactId>', `<artifactId>${slug}</artifactId>`);
inFile('backend/pom.xml', '<name>starter</name>', `<name>${slug}</name>`);
const configuration = 'backend/src/main/resources/application.yml';
inFile(configuration, 'name: starter\n', `name: ${slug}\n`);
inFile(configuration, 'issuer: starter\n', `issuer: ${slug}\n`);
inFile(configuration, 'audience: starter-api\n', `audience: ${slug}-api\n`);
inFile(configuration, 'refresh-prefix: app\n', `refresh-prefix: ${prefix}\n`);
inFile(configuration, 'localhost:5432/starter}', `localhost:5432/${database}}`);
inFile(configuration, 'DB_USERNAME:starter}', `DB_USERNAME:${database}}`);
inFile('docker-compose.yml', 'name: starter\n', `name: ${slug}\n`);
for (const path of ['docker-compose.yml', 'backend/Dockerfile']) inFile(path, /(?<![\w-])starter(?![\w-])/g, database);
inFile(javaFile('DatabaseRolesTests'), '"starter_', `"${database}_`);
for (const test of ['AccessTokenTests', 'AuthSettingsTests']) {
  inFile(javaFile(test), '"starter"', `"${slug}"`);
  inFile(javaFile(test), '"starter-api"', `"${slug}-api"`);
}
// Nobody has accepted this notice yet, so its first version can still change.
inFile(javaFile('PrivacyNoticeTextTests'), noticeHash, hashOfNotice());
files.set('README.md', readme());
inFile('SECURITY.md', /^This template signs[^]*?\n\n## Report/gm, `${name} signs people in and keeps their sessions, so security reports are welcome.\n\n## Report`);
inFile('SECURITY.md', / An app already made from the template .*/g, '');
inFile('SECURITY.md', 'apps made from the template, which have their own maintainers; ', '');

const forgotten = [...files].flatMap(([path, text]) =>
  text
    .split('\n')
    .map((line, index) => [`${path}:${index + 1}`, line])
    .filter(([, line]) => /com[./]example[./](?!com\b)|StarterApplication|(?<!spring-(boot|modulith)-)starter/.test(line))
    .map(([place]) => place),
);
if (forgotten.length > 0) fail(`These lines still have the old names. Nothing was written.\n${forgotten.join('\n')}`);

for (const [path, text] of files) writeFileSync(path, text);
move('backend/src/main/java', 'starter', javaPackage);
const sources = join('backend/src/main/java', ...javaPackage.split('.'));
renameSync(join(sources, 'StarterApplication.java'), join(sources, `${mainClass}.java`));
move('backend/src/test/java', 'starter', javaPackage);
for (const test of TEST_PACKAGES) move('backend/src/test/java', test, `${group}.${test}`);
for (const path of OWN_FILES) rmSync(path);
// Generated. Maven would mix the classes of the old package with the new ones.
rmSync('backend/target', { recursive: true, force: true });
console.log(`Done. Review the changes with "git add --all && git diff --cached", and go on with ${GUIDE}.`);

function options() {
  const text = { type: 'string' };
  let values;
  try {
    ({ values } = parseArgs({ options: { name: text, package: text, slug: text, prefix: text, owner: text } }));
  } catch (error) {
    fail(`${error.message}\n${USAGE}`);
  }
  const problems = [];
  const check = (option, pattern, accepted = () => true) => {
    const value = values[option] ?? '';
    if (!pattern.test(value) || !accepted(value)) problems.push(`--${option} is missing or not valid`);
  };
  check('name', /^\p{L}[\p{L}\p{N} .-]{0,28}[\p{L}\p{N}]$/u);
  check(
    'package',
    /^[a-z][a-z0-9]*(\.[a-z][a-z0-9]*){2,}$/,
    (value) =>
      !value.startsWith('com.example.') &&
      // Its main class would be SpringApplication, which already exists.
      !value.endsWith('.spring') &&
      !value.split('.').some((part) => JAVA_WORDS.has(part) || TEST_PACKAGES.includes(part)),
  );
  // PostgreSQL reserves every role that begins with pg_.
  check(
    'slug',
    /^(?!pg-|starter)[a-z][a-z0-9]*(-[a-z0-9]+)*$/,
    (value) => value.length >= 3 && value.length <= 30 && ![...YAML_WORDS, ...DATABASE_WORDS].includes(value),
  );
  check('prefix', /^[a-z][a-z0-9]{1,9}$/, (value) => !YAML_WORDS.includes(value));
  check('owner', /^[A-Za-z0-9-]+(\/[A-Za-z0-9._-]+)?$/);
  if (problems.length > 0) fail(`${problems.join('\n')}\n${USAGE}`);
  return values;
}

function everywhere(from, to) {
  let found = false;
  for (const [path, text] of files) {
    if (!text.includes(from)) continue;
    found = true;
    files.set(path, text.replaceAll(from, () => to));
  }
  if (!found) fail(`"${from}" is not here. Nothing was written: this app may already have its names.`);
}

function inFile(path, from, to) {
  const before = files.get(path);
  const after = before?.replaceAll(from, () => to);
  if (before === undefined || (after === before && from !== to)) fail(`${path} does not have ${from}. Nothing was written.`);
  files.set(path, after);
}

function javaFile(className) {
  return [...files.keys()].find((path) => path.endsWith(`/${className}.java`)) ?? fail(`${className}.java is not here.`);
}

function hashOfNotice() {
  const [text, copy] = PRIVACY_NOTICES.map((path) => files.get(path));
  if (text === undefined || text !== copy) fail(`${PRIVACY_NOTICES.join(' and ')} must be the same. Nothing was written.`);
  return createHash('sha256').update(text).digest('hex');
}

function move(root, from, toPackage) {
  const source = join(root, 'com/example', from);
  const target = join(root, ...toPackage.split('.'));
  mkdirSync(dirname(target), { recursive: true });
  renameSync(source, target);
  for (let path = dirname(source); path !== root && readdirSync(path).length === 0; path = dirname(path)) {
    rmdirSync(path);
  }
}

function readme() {
  return `# ${name}

Describe here what the app does.

The app is made with [Expo](https://expo.dev/) and the backend with [Spring Boot](https://spring.io/projects/spring-boot). Only authorized people can sign in, with Google. It started from [expo-spring-login-template](https://github.com/ahernandez986/expo-spring-login-template).

- [CONTRIBUTING.md](CONTRIBUTING.md): how to work here, and how to configure and deploy it.
- [Threat model](docs/threat-model.md) and [SECURITY.md](SECURITY.md).
- [Decisions](docs/adr/README.md) behind the login.
`;
}

function git(...args) {
  return execFileSync('git', args, { encoding: 'utf8' });
}

function fail(message) {
  console.error(message);
  process.exit(1);
}
