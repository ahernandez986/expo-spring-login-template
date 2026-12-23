# Contributing

How to work in this repository. The [decisions](docs/adr/README.md) behind the login are in Spanish.

## Workflow

1. Start from an issue with acceptance criteria.
2. Create a branch and make small commits that follow [Conventional Commits](https://www.conventionalcommits.org/), in English.
3. Open one pull request per task and fill in the template. One that touches authentication or personal data also needs a security review.
4. Resolve every conversation before merging.

## Backend structure

Each module in `backend/` uses these packages. Tests fail if a class breaks the rules.

| Package | Contents | May not use |
|---|---|---|
| `<module>` | Public API for other modules | Adapters, web or database |
| `<module>.domain` | Business rules | Anything except plain Java and domain classes |
| `<module>.application` | Use cases and ports | Any technology except a few Spring annotations and events |
| `<module>.adapter` | Web and other technology | Database or persistence classes, except in `adapter.persistence` |

A module can only use the public API of another one, without cycles, and cannot be opened with `@NamedInterface` or an open `@ApplicationModule`. Ports use their own paging types instead of Spring Data ones. Shared configuration and generated code also belong to the adapter of a module: web security and error responses live in `auth.adapter`. The rules cannot see which tables an SQL query names, so review that by hand. If a rule gets in the way, propose an ADR instead of disabling it.

### Events between modules

Publish a record such as `UserDeletedEvent` from the public API of its module, inside the transaction that makes the change. Its fields can only be `UUID` identifiers. Consume it with `@ApplicationModuleListener`.

An event stays in `event_publication` until its listener finishes. Unfinished events run again when the application starts, so a listener can receive the same event twice and must be idempotent. There is no polling, to let the database suspend.

## Quality gates

`./mvnw verify` fails if a `domain` or `application` package has less than 80% line or branch coverage. Each package counts on its own, and packages without classes do not count. The build also fails if the tests ran without coverage data. The report is in `backend/target/site/jacoco/index.html`.

[SonarQube Cloud](https://sonarcloud.io/) is optional. To use it, add the secret `SONAR_TOKEN` and the variables `SONAR_ORGANIZATION` and `SONAR_PROJECT_KEY` to the repository. Its job is not required, so an outage does not block merges. A failure shows in red, and Render, if it waits for the checks, does not deploy that commit: add the token and both variables together. Pull requests from forks and Dependabot skip it, because they receive no secrets.

The gate only sees `domain` and `application`. The architecture rules keep classes in known layers, but logic placed in the public API of a module is not measured: keep it out in review.

## Dependencies and security scans

Dependabot proposes updates every Monday, a week after each release, and security updates as soon as an advisory exists. In `mobile/` it only proposes patches, and none for the packages that the Expo SDK pins: change those with `npx expo install --fix` when upgrading the SDK. In `api/` it skips TypeScript 7, which the client generator does not support yet. Dependabot pull requests skip the SonarQube Cloud analysis because they receive no secrets. Nothing merges automatically: read the diff, and take extra care with changes to `pom.xml`, `.mvn/`, `package-lock.json` or `.github/`.

`overrides` in `mobile/package.json` forces two versions that npm would not choose. `react-dom` follows the React of the SDK. `css-select` 7, only inside `react-native-svg`, brings the patched `css-what` and `domutils`. After updating the SDK or `react-native-svg`, check whether each one is still needed.

Docker images are pinned by digest, and Dependabot updates the digests within the same major version. Tests read the PostgreSQL image from `docker-compose.yml`, so local runs, CI and tests use the same one.

CodeQL analyses Java, TypeScript and the workflows on every pull request and every Monday. It does not run in private repositories, where it needs a paid licence. Fix or dismiss with a reason every high or critical alert before merging. A new repository gets one about disabled CSRF protection in `SecurityConfiguration`. It is a false positive while no cookie authenticates a request: tokens travel in the `Authorization` header, and `ContractTests` checks that one in a cookie gets 401. Enable the protection if a cookie is ever used to sign in.

## API contract

[api/openapi.yaml](api/openapi.yaml) is the source of truth. To change the API:

1. Edit the contract. Errors use the shared `Problem` response (RFC 9457). List each error status that the app must handle, because `default` accepts any of them.
2. Regenerate the TypeScript client with `scripts/check-api-client.sh` (Node 24). The first run fails because the client changed; commit the new files in `mobile/src/api/generated` and never edit them by hand.
3. Implement the change in the backend and add a request for each new operation to `ContractTests`, with only the required fields. Never copy an exception message into a `ProblemDetail` or a `ResponseStatusException`; tests cannot detect it.

A contract can be merged before its code. Such operations go in the `NOT_BUILT` list of `ContractTests`, and the task that builds one removes it from there; the tests fail if a listed operation already answers, or if a missing one is not listed.

`IsolationTests` needs an attack for every operation with a token, and fails if one is missing: another user, with every identifier and secret of the victim, must not read or change anything of theirs. A route with an id answers the same 404 for the id of another user as for an unknown one. Send each attack through `attack`, which adds the data of the victim, and also check that the operation works for its own user. The test compares every table with a `user_id` column, so a new one needs a row for the victim in `person`, with a text of its own in `rememberSecrets` if it holds any. A table without that column fails until `rowsOf` or the closed list says what to do with it.

`ContractRulesTests` checks the file itself. Every operation needs an access token except a closed list, no token goes in a URL, every operation with a token declares 401 and 429, every 401 declares `WWW-Authenticate`, and every 429 and 503 declares `Retry-After`. A new public operation or URL parameter must be added to its lists, so that a review sees it. The backend also rejects every route without a token, so a public one must be opened in `SecurityConfiguration` and listed in `ContractTests` by the task that builds it. Do not extend a schema with `allOf`: the validator rejects the fields of the other part.

CI fails if a route is missing from the contract or the API, if a response does not match, or if the client is out of date. The generator has its own dependencies in `api/`, so they never reach the app.

## Mobile app

Add libraries with `npx expo install`, so their versions match the SDK, and only if they work in Expo Go. Keep the SDK at the version that Expo Go supports on the App Store. Anything named `EXPO_PUBLIC_` is visible in the app, so it can never hold a secret. Outside development the app only accepts an HTTPS address.

`src/identity.ts` holds the name, the logo, and the summary and features of the welcome screen. The colors and the letter are in `src/theme/`. `app.json` repeats the name, because it cannot read that file, and also has the `slug` and the `scheme`; it has no icon or splash screen yet. A test fails if the names differ, or if another source file in `src/`, except tests, writes the name or the summary as a whole text.

Routes live in `src/app/` and only compose screens: tests and logic go in the other folders. Only `session/tokenStore.ts` may keep tokens, and a test fails if the app uses another storage. For any operation that needs a session, pass `session.client` to the generated client: it adds the token and renews it once for every waiting request. Never send a refresh token from anywhere else.

`__mocks__/` replaces the native libraries in every test, and `src/testing/fakeServer.ts` replaces the network: a request that the test did not describe fails.

`expo-router` brings `react-native-reanimated` and `react-native-gesture-handler` in versions other than the ones of Expo Go. The app does not load them, because the drawer and the JavaScript stack are not used. Before using either, install them with `npx expo install`.

## Protection of `main`

GitHub does not copy these settings to a repository created from a template. Create a ruleset for `main` that:

- requires a pull request, with every conversation resolved, and blocks force pushes and deletion;
- requires these checks: `API client`, `Backend tests`, `Compose smoke test`, `Mobile app`, `Secret scan` and `Conventional commits`;
- in a public repository, also requires `Analyze (actions)`, `Analyze (java-kotlin)` and `Analyze (javascript-typescript)`. In a private one they never run, so requiring them would block every pull request.

With the free plan, a private repository has no rulesets, secret scanning or private vulnerability reporting. Nothing then blocks a merge with failed checks or a direct push to `main`, which Render deploys if CI passes.

## Deployment

Render builds `backend/Dockerfile` and deploys `main` after CI passes; the database is on Neon. The service address is not published in the repository.

**Startup.** The free plan has 0.1 CPU and 512 MB, and the service sleeps after 15 minutes without requests. To wake up faster, the image:

- records a Java AOT cache while it is built, by starting the app once against a throwaway PostgreSQL. The training stage uses the same image as `docker-compose.yml`, which `DockerImagesTests` checks;
- runs with the serial collector, the C1 compiler only and a fixed 256 MB heap. The cache only works with the same options it was recorded with, and a heap set as a percentage would follow the host's memory on Render, which is much larger than the 512 MB limit, and disable the cache.

`scripts/smoke-test.sh` fails if the JVM cannot use the cache, instead of letting it start slowly without it.

**Database roles.** Flyway connects as the owner of the database; the application connects as a role that can only read and write data. `afterMigrate.sql` grants that role, named by `DB_USERNAME`, the right to connect, which Neon removes from new databases, and access to every table after each migration, except the migration history. The start fails if that role does not exist or its name is not a plain identifier, instead of running without the grants. Spring Modulith's own schema creation is off, so Flyway is the only one that changes the schema. Locally and in CI both are the same role.

| Render variable | Value |
|---|---|
| `DB_URL` | JDBC address of the Neon database, with `sslmode=require&channelBinding=require` |
| `DB_USERNAME`, `DB_PASSWORD` | The application role, with data access only |
| `SPRING_FLYWAY_USER`, `SPRING_FLYWAY_PASSWORD` | The role that owns the database and runs the migrations |
| `AUTH_SIGNING_KEYS` | The keys that sign and verify access tokens; see [Signing keys](#signing-keys) |
| `AUTH_GOOGLE_CLIENT_ID`, `AUTH_GOOGLE_CLIENT_SECRET` | The Google client; see [Google login](#google-login) |
| `AUTH_GOOGLE_CALLBACK_URI` | HTTPS address of the service plus `/api/v1/auth/google/callback` |
| `AUTH_APP_REDIRECT_URIS` | Addresses of the app that can receive a login code |
| `AUTH_ALLOWED_EMAILS` | The only people who can sign in; see [Authorized emails](#authorized-emails) |
| `PRIVACY_CONTACT_EMAIL` | The public contact of the [privacy notice](#privacy-notice) |

Create the application role with SQL, not in the Neon Console: roles created in the console or API join `neon_superuser`. Leave the password out of the statement and generate it with **Reset password** in the console, so it is not kept in the SQL history. The migration role must not belong to `neon_superuser` either.

The migration password is still in the environment of the running app, because Flyway runs at startup. The separation protects against bugs and SQL injection through the application connection, not against someone who can run code in the process: they would get the migration role, which owns only this database.

### Google login

The login needs its four variables. Without any of them it is turned off: the application starts, the start of the login answers 503, and the exchange rejects every code without asking the database. With only some of them the application does not start and says what is missing.

**The client.** In [Google Auth Platform](https://console.cloud.google.com/auth/clients), create a *Web application* client for each environment, so that a leaked local secret never works in production. The only scopes are `openid`, `email` and `profile`. The authorized redirect URI is the value of `AUTH_GOOGLE_CALLBACK_URI`, compared exactly. For a local run in the browser of the computer it is `http://localhost:8080/api/v1/auth/google/callback`, and a phone needs [a tunnel](docs/crear-una-app.md#6-prueba-el-login-en-el-iphone); Google accepts plain HTTP only for localhost, and never an IP address of the local network. Google shows the secret only when it is created: store it directly in `.env` or in Render.

The *Testing* status of the Google project does not decide who can sign in: with these scopes [Google does not require being a test user](https://support.google.com/cloud/answer/15549945). That is the job of the [list of authorized emails](#authorized-emails).

**Addresses of the app.** `AUTH_APP_REDIRECT_URIS` lists them separated by commas, without query or fragment, and they are compared character by character. In Expo Go the address is `exp://<address of the computer>:8081/--/auth`, as `Linking.createURL('auth')` returns it. It contains the IP address of the computer, so it changes with the network: check it when the login answers 400, and run `docker compose up --detach` after changing it, because `restart` does not read `.env` again. Real addresses go only in `.env` or in Render, never in a commit; examples use `192.0.2.10`.

The cookie of the login is `Secure`. Desktop browsers accept it over HTTP on localhost, but a phone needs HTTPS.

### Token names

`auth.tokens` of `application.yml` holds the issuer and the audience of the access tokens, and the prefix of the refresh tokens ([ADR 0013](docs/adr/0013-valores-propios-de-cada-app.md)). The application does not start with an empty or wrong one. Change them only through a pull request, never with a variable in Render.

- **Never change the prefix while people use the app.** Their sessions could no longer be renewed, and the app would not send them back to sign in. It does not revoke anything either, so it is no way to close sessions.
- `api/openapi.yaml`, `mobile/src/session/session.ts` and `.gitleaks.toml` repeat the prefix. `AuthSettingsTests` fails if one is different.

### Attempt limits

The numbers and their reasons are in [ADR 0007](docs/adr/0007-limites-en-memoria.md). Over a limit, the API answers 429 with the seconds to wait in `Retry-After`. The start of the login, which a browser opens, returns to the app with the error instead.

- They are in `auth.limits` of `application.yml`. A period lasts from one minute to one day, and is in minutes without a unit. The application does not start with a missing or wrong limit.
- The counters live in memory: a restart or a deployment resets them.
- Render sets `RENDER=true` in every service, and only then does the backend read the address of the client from `CF-Connecting-IP`. Never set it anywhere else: a client could forge the header.
- In tests, `FakeGoogle.LimitsTime` keeps the limits recovered. Call `stop()` to test them, as `LimitTests` does.

### Authorized emails

`AUTH_ALLOWED_EMAILS` lists the only people who can sign in, separated by commas, for example `persona_inventada@gmail.com`. Real addresses go only in `.env` or in Render, never in a commit.

- **Only complete `@gmail.com` addresses.** For [other addresses](https://developers.google.com/identity/gsi/web/guides/verify-google-id-token), Google warns that the owner may have changed even if `email_verified` is true.
- Upper and lower case are the same, but dots count: write the address as the Google account shows it.
- Empty or missing, nobody can sign in. With an invalid address the application does not start, and the error does not repeat the value.
- The list opens the door, but the identity is the `sub` of Google. Another Google account with the same email is another user.

**To remove someone**, edit the list in Render, choose **Save and deploy**, and check that the deployment is live: if the new list is invalid, Render keeps the previous version running with the previous list. If the person changed the email of their Google account, remove the address that was in the list.

The access does not end at once. The list is checked at each login and at each refresh, which closes the session. An access token already issued works for up to 15 minutes and 30 seconds, and a login code issued just before the change can still be exchanged for 60 seconds.

Turning the login off, by removing the Google variables, also stops the refresh of everyone who signed in with Google, with a 401. It does not close the sessions: a refresh token that has not expired works again when the login is back on.

A rejected attempt leaves no data of the person. Like every other rejected login, refresh, reauthentication or request, it adds one to the `auth.rejections` counter, by kind, which is not public. Each kind writes at most one log line per minute with how many there were, never who sent them. `UNAUTHORIZED_ACCOUNT` is an email that is not in the list, and `GOOGLE_FAILURE` in every login usually means a wrong client secret.

### Privacy notice

`docs/aviso-de-privacidad.md` is the text that people accept, in Spanish. The backend serves an identical copy, `backend/src/main/resources/privacy-notice.md`, because the Docker build only sees `backend/`.

**The contact.** Neither file has the address: it replaces a mark when the application starts. `PRIVACY_CONTACT_EMAIL` is a dedicated mailbox, never a personal one, because anyone can read the notice without signing in. With the login on, the application does not start without it, and then Render keeps the previous version running. Changing the address does not create a new version of the notice.

**To change the text**, even a comma:

1. Edit the document, with a new version and date in its third line, and copy it over the one in the backend.
2. Add the version and its SHA-256 to `PrivacyNoticeTextTests`. Never change the hash of a version already published. Update the version in `LoginFlow` too.
3. When it is deployed, everyone must accept the new version before using the app again. Without it, the API only allows reading the notice and the profile, accepting it, signing out, refreshing, and deleting the account. While Render replaces the previous version, that one may still record the old notice; the person is simply asked to accept again.

A new route needs the current notice by default. The exceptions are in `SecurityConfiguration`, and a test compares them with the 403 responses of the contract.

### Signing keys

`AUTH_SIGNING_KEYS` is a JWK Set. The only key with its private part signs; the others verify tokens that were already issued ([ADR 0005](docs/adr/0005-llaves-es256-y-rotacion.md)). The application does not start if it is missing or invalid, and then Render keeps the previous version running. Use an environment variable, not a Secret File, which Render copies into the Docker build context, and never name it in an `ARG` of the Dockerfile.

Docker Compose, the tests and the image build set `AUTH_TEMPORARY_KEY_ALLOWED=true` instead, which signs with a key that is lost on every restart. Set it too if you start the backend with Maven. Never set it in Render.

`scripts/new-signing-key.mjs` (Node 24) prepares the value and never shows it. Run it in your own terminal, not inside a Claude Code session. `wl-copy` and `wl-paste` are for Wayland; use `pbcopy` and `pbpaste` on macOS. Afterwards run `wl-copy --clear`, and delete the value from the clipboard history if you keep one. There is no backup: if the key is lost, do an emergency rotation.

**First key.** Run `node scripts/new-signing-key.mjs | wl-copy`, paste it in Render and choose **Save only**. The next deployment uses it.

**Normal rotation**, once a year. Nobody has to sign in again.

1. Copy the current value from Render.
2. Run `wl-paste | node scripts/new-signing-key.mjs --rotate | wl-copy`. The new key becomes active, and the previous one loses its private part.
3. Paste the result in Render and choose **Save and deploy**. Check that `/.well-known/jwks.json` shows both keys.
4. At least 16 minutes after the previous version stopped, copy the value again, run the same command with `--finish` instead of `--rotate`, and save and deploy.

**Emergency rotation**, if the private key may have leaked. Never use `--rotate`: it would keep accepting the leaked key.

If only the key leaked, for example through a paste in the wrong place:

1. Create a set with only a new key, as for the first one, but choose **Save and deploy**.
2. Check that the deployment is live and that `/.well-known/jwks.json` shows only the new key. Tokens signed with the old one stop working when the previous version stops, and the app renews its session.

If it leaked from Render, from the running process or from an unknown place, every other secret was exposed too, and a new key would leak again. In this order:

1. Suspend the service in Render.
2. Close the way in: change the Render password, end its other sessions, delete its API keys, and fix the code if that was the cause.
3. Change the password of both Neon roles. Then restart the Neon compute, because a new password does not close the connections that are already open.
4. Compare the tables, triggers, functions and permissions with the Flyway migrations, because the migration role could have left something behind. Then delete every session, refresh token, login code, and reauthentication request and permission, and review the users and their identities.
5. Change the Google client secret and create a new set of keys, even if you already changed it before step 2.
6. Save every new value, resume the service and check `/.well-known/jwks.json`. Everyone signs in again.

## Secrets and real data

Never commit tokens, real email addresses or other personal data. Use invented examples.

Install [gitleaks](https://github.com/gitleaks/gitleaks) 8.30.1 and enable the hook once per clone:

```bash
git config core.hooksPath .githooks
```

The hook scans history before each push, and CI scans it again. If a secret is ever pushed, revoke it first: deleting the commit is not enough.
