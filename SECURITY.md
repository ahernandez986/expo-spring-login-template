# Security policy

This template signs people in and keeps their sessions, and every app made from it inherits its mistakes, so security reports are welcome.

**In an app made from this template,** review this file: the time frames are a promise of whoever maintains it. GitHub does not copy its settings either: turn on private vulnerability reporting and secret scanning with push protection in **Settings > Advanced Security**. A private repository has no public reports, so give another contact.

## Report a vulnerability

Use **Report a vulnerability** in the [Security tab](../../security) of this repository. It opens a private advisory that only the maintainer can see. Do not open a public issue.

Include the steps to reproduce it and its impact. Use invented data: never send real tokens or personal data.

| Step | Time frame |
|---|---|
| First response | 7 days |
| Assessment and plan | 14 days |
| Fix of a high or critical issue | 30 days, or a documented mitigation |

The project is maintained by one person in their spare time, so these are goals, not guarantees. There is no bug bounty.

## Supported versions

Only `main` receives fixes. An app already made from the template does not receive them by itself: whoever maintains it has to copy them.

## Scope

**In scope:** the backend in `backend/`, the app in `mobile/`, the API contract and the CI workflows.

**Out of scope:** apps made from the template, which have their own maintainers; social engineering; findings in Google, Neon, Render, Expo or GitHub themselves; and anything that requires a jailbroken phone.

## Third-party components

Dependabot watches the dependencies and actions, and CodeQL watches the code, only in a public repository ([CONTRIBUTING.md](CONTRIBUTING.md#dependencies-and-security-scans)). Vulnerable components are updated within these time frames (ASVS 5.0 V15.1.1):

| Severity | Time frame |
|---|---|
| Critical or high | 7 days |
| Medium | 30 days, or an accepted risk recorded in the threat model |
| Low | With the next regular update |

## How the project is protected

- [Threat model](docs/threat-model.md), with a STRIDE analysis per area and the accepted risks.
- [Architecture decisions](docs/adr/README.md).
- Secrets: gitleaks before each push and in CI, plus GitHub secret scanning with push protection, once it is turned on.
- `main` only changes through pull requests with required checks. A new repository does not copy this rule ([CONTRIBUTING.md](CONTRIBUTING.md)).

## OWASP coverage

The goal is a focused subset, not full ASVS coverage. References are to [OWASP ASVS 5.0.0](https://github.com/OWASP/ASVS/releases/tag/v5.0.0_release), level 2 or lower, and the [OWASP API Security Top 10 (2023)](https://owasp.org/API-Security/editions/2023/en/0x11-t10/).

### Verified by tests today

| Requirement | What is checked | Test |
|---|---|---|
| ASVS V13.4.5, API8 | Only the health endpoint of Actuator is exposed, without details | `ContractTests`, `BackendIntegrationTests` |
| ASVS V16.5.1, API8 | Errors use Problem Details without exception messages, also for unexpected ones | `ContractTests` |
| ASVS V16.2.5 | Exception messages, which could contain personal data, stay out of the logs | `ContractTests` |
| ASVS V4.1.1 | Every response declares a content type that matches the contract | `ContractTests` |
| API9 | Every route matches the OpenAPI contract, and the contract has no route the API lacks | `ContractTests` |
| ASVS V9.1.1, V9.1.2, V9.2.1, V9.2.3 | Access tokens need a known key, ES256, and a valid issuer, audience and dates | `AccessTokenTests`, `AuthSettingsTests`, `ContractTests` |
| ASVS V8.2.1 | Only authorized and verified emails can sign in, and a rejected one leaves no data in the database or the logs | `GoogleLoginTests`, `AuthorizedEmailsTests` |
| ASVS V6.8.2, V10.5.1, V10.5.2, V10.5.4 | An ID token needs the signature of Google, this client as audience and the nonce of that login. The user is the `sub`, never the email | `GoogleLoginTests` |
| ASVS V10.1.2, V10.2.1 | Every login has its own `state`, nonce and PKCE verifier, and the app checks its own `state` before exchanging a code | `GoogleLoginTests`, `login.test.tsx` |
| ASVS V10.4.1, V10.4.2, V10.4.3, V10.4.6 | Exact return addresses, and a 60-second code that works once, only with its S256 verifier. Using it again with the verifier closes the session that it opened, while the purge has not deleted the code | `GoogleLoginTests` |
| ASVS V7.2.4, V7.4.1, V10.4.5 | New session on login, logout ends it, refresh tokens rotate, and reuse closes the session | `SessionTests`, `GoogleLoginTests` |
| ASVS V7.3.2, V10.4.8 | A session and its tokens end 15 days after the login, used or not. There is no shorter limit for inactivity | `SessionTests`, `AccessTokenClaimsTests` |
| ASVS V10.4.9 | The user sees their open sessions in the app and closes one or all the others | `SessionTests`, `security.test.tsx` |
| ASVS V14.2.1 | No token, email or name in an address. A token in the URL is ignored | `GoogleLoginTests`, `ContractTests` |
| ASVS V16.3.1, V16.3.2 | Successful logins, sign-outs and reauthentications leave a security event. Rejected logins, exchanges, refreshes, reauthentications and requests (401, 403 and 429) are counted by kind, with at most one log line per minute and kind, and no personal data. Successful refreshes only update the last use of the session | `LimitTests`, `RejectionLogTests`, `SessionTests`, `GoogleLoginTests` |
| ASVS V6.1.1, V2.4.1, API4 | Login, exchange, refresh, reauthentication and session routes limit their attempts, and public routes, reauthentication and the acceptance of the privacy notice reject large bodies. The [threat model](docs/threat-model.md) explains what the limits do not prevent | `LimitTests`, `PrivacyNoticeTests`, `AttemptLimitsTests`, `AuthSettingsTests`, `ClientAddressTests` |
| ASVS V8.2.2, API1 | A user reads and changes only their own data. Every operation with a token has an attack between two users, and one without it fails the build | `IsolationTests`, `SessionTests`, `PurgeTests` |
| ASVS V8.2.1, V8.2.2, API1, API5 | Without the current privacy notice the API refuses every operation except a closed list, and a user reads and changes only their own profile and acceptance | `PrivacyNoticeTests` |
| ASVS V6.8.4, V10.3.4 | Deleting the account needs a permission from a recent login with the same Google account, bound to the session, single use and valid for 5 minutes. The [threat model](docs/threat-model.md) explains what it cannot prove | `AccountDeletionTests` |
| ASVS V14.2.4 | Deleting the account deletes everything about the user, and nothing of another | `AccountDeletionTests` |
| ASVS V14.2.4 | Retention: expired codes, sessions, unfinished users and security events are deleted, and the server adds no email, token or address to the events. The device name is text that the app sends | `PurgeTests` |
| ASVS V2.3.3 | Events are stored in the same transaction as the change, or not at all | `OutboxTests` |

### Left to each app

| Requirement | Control |
|---|---|
| ASVS V8.2.2, API1 | Data of a new module also belongs to one user. `IsolationTests` fails until its routes and tables have their attack |
| ASVS V14.2.4 | A new module deletes its data when an account is deleted ([ADR 0011](docs/adr/0011-borrado-de-cuenta-entre-modulos.md)) |
| ASVS V15.1.2, V15.2.1 | Dependencies are inventoried and updated on time. Dependabot watches them, and actions and images are pinned, but Maven dependencies are not pinned by hash and there is no SBOM |

**Met in part, by decision:** ASVS V7.5.2 asks for authentication before closing sessions. The app asks for the passcode of the iPhone, but only the phone checks it, so the API does not require it from someone with a stolen token. Asking Google instead would slow down whoever is throwing an intruder out. The [threat model](docs/threat-model.md) explains the remaining risk. ASVS V7.4.2 asks to end the sessions of a deleted or disabled account. Deleting it does, but the access token of someone removed from the list of emails still works for up to 15 minutes and 30 seconds, and the list of closed sessions is lost if the server restarts ([RA-02](docs/threat-model.md#ra-02-un-token-revocado-puede-servir-tras-un-reinicio)).

A row belongs to the first table only when a test proves it.
