# Threat model

> **Status note (1 December 2026):** this document was written in M15a, before M15c (web and edge hardening) and M15d (backend hardening) were merged. Findings about the Content-Security-Policy and security headers (T-01, T-09, U-49) and about rate limits failing open without Redis (T-50, U-50) were mitigated by those slices; re-check every row marked *Not met* or *Partly* against `main` before relying on it.

*Version 1, 1 December 2026 (M15a, security groundwork). Written against the code on `main` at commit `cb46c0a`. Companion documents: `docs/security/ASVS_L2_Checklist.md`, `docs/security/Pentest_Brief.md`, `SECURITY.md`, `docs/ops/Runbook.md` (section 15, security scanning).*

This is a written threat model of the platform **as built**, not as specified. It was produced by reading the code, the tests, the deployment kit and the CI, and every control named below was found by opening the file (or the test) given as its pointer. Where a control is described in `CLAUDE.md`, a rule book or the Runbook but could not be found in the code, or is weaker in the code than described, it is listed in section 8 and marked in the tables as **GAP**.

What this document is not: it is not a penetration test, and nothing in it was verified against a running deployment. No staging or production environment exists yet (U-24). Anything that depends on how the platform is deployed (Cloudflare, the VM, managed storage) is marked **to verify**.

## Contents

1. [Method and rating scale](#1-method-and-rating-scale)
2. [System, data flows and trust boundaries](#2-system-data-flows-and-trust-boundaries)
3. [Assets and actors](#3-assets-and-actors)
4. [STRIDE per trust boundary](#4-stride-per-trust-boundary)
5. [Children's data](#5-childrens-data)
6. [Abuse cases](#6-abuse-cases)
7. [Top risks, ranked](#7-top-risks-ranked)
8. [Documented controls that are missing or weaker in the code](#8-documented-controls-that-are-missing-or-weaker-in-the-code)
9. [Open questions for the owner](#9-open-questions-for-the-owner)
10. [Recommended actions and where they are tracked](#10-recommended-actions-and-where-they-are-tracked)
11. [How this document was verified, and its limits](#11-how-this-document-was-verified-and-its-limits)

---

## 1. Method and rating scale

**Method.** STRIDE (Spoofing, Tampering, Repudiation, Information disclosure, Denial of service, Elevation of privilege) applied to each **trust boundary** of the data-flow diagram in section 2. Each threat names its asset, actor and vector, the mitigation that exists **with a pointer to the code or test that provides it**, a residual-risk rating and a recommended action. Abuse cases (section 6) approach the same system from the attacker's side. The children's-data section (5) approaches it from the data's side.

**Pointer conventions.** Paths are relative to the repository root. To keep the tables readable:

| Short form | Means |
|---|---|
| `BE/` | `apps/backend/src/main/java/com/nemaz/school/` |
| `BT/` | `apps/backend/src/test/java/com/nemaz/school/` |
| `RES/` | `apps/backend/src/main/resources/` |
| `WEB/` | `apps/web/` |
| `MOB/` | `apps/mobile/src/` |
| `INFRA/` | `infra/deploy/` |

**Residual risk** is the risk that remains **after** the existing mitigations, for the platform at pilot scale (a few schools, children and families, one VM):

| Rating | Meaning |
|---|---|
| **High** | A realistic attacker or mistake could expose or damage children's data, or take over a privileged account, with the controls as they are today. Fix before the pilot, or accept in writing. |
| **Med** | Needs a more capable attacker, an unlikely failure, or limits the impact. Fix before the pilot where cheap; otherwise plan it. |
| **Low** | A control exists and holds under the cases considered; the remaining risk is hygiene or depends on something outside the platform. |

**Status marks** in the tables: **GAP** = a documented control is missing or weaker in the code (also in section 8); **to verify** = depends on a deployment, a third party or a penetration test.

---

## 2. System, data flows and trust boundaries

### 2.1 Components

| Component | What it is | Where |
|---|---|---|
| Browser | Parents, teachers, administrators and students with a phone or e-mail account or a class code | n/a |
| Web server and BFF | Next.js 16 standalone server; pages, Server Components and the Route Handlers under `/api/auth`, `/api/invitations`, `/api/bff`; holds the session in httpOnly cookies | `WEB/` |
| Phone app | Expo SDK 58 (iOS, Android); refresh token in the secure store, SQLite offline cache and outbox | `MOB/` |
| API | Spring Boot 4.2 (Java 25); REST, a STOMP WebSocket gateway, scheduled jobs, the Modulith event outbox | `apps/backend` |
| Proxy | Caddy: routes the web and API hostnames, strips internal headers, caps bodies | `INFRA/Caddyfile` |
| PostgreSQL 18 | All durable data, one application role | `RES/db/migration` |
| Redis | Rate limits, caches, deny-list, WebSocket tickets and fan-out | `BE/system/ratelimit`, `BE/identity/infrastructure` |
| Object storage | S3-compatible (Cloudflare R2 in production): media originals and renditions | `BE/media` |
| ClamAV | Malware scanner for non-image uploads, over the clamd protocol on the internal network | `BE/media/infrastructure/ClamAvScanner.java` |
| Third parties | Cloudflare (TLS, tunnel, WAF), Expo push, an SMS provider (**not built**), a translation provider (**SPI only**), Sentry (optional, off) | see section 4.7 |
| CI/CD | GitHub Actions, GHCR images, an SSH deploy to the VM | `.github/workflows` |
| Payment providers | Per country, enabled by data (`country_payment_providers`, empty today); behind the `PaymentProvider` port. Only the in-memory simulated adapter exists (local and test profiles); the real adapter is M22b | `BE/payments` |

### 2.2 Data-flow diagram

```mermaid
flowchart LR
  subgraph NET["Untrusted: the internet and personal devices"]
    BR["Browser (parent, teacher, admin, student)"]
    PH["Phone app (Expo): SecureStore, SQLite outbox"]
    AT["Attacker, scraper, bot"]
  end

  subgraph EDGE["Edge (to verify at deployment)"]
    CF["Cloudflare: TLS, WAF, rate limit, tunnel"]
  end

  subgraph HOST["One VM, Docker network school-internal"]
    PX["Caddy proxy"]
    WEB["Web server + BFF (Next.js)"]
    API["API (Spring Boot): REST, /ws, jobs, event outbox"]
    CL["ClamAV"]
    RD[("Redis")]
    PG[("PostgreSQL")]
  end

  subgraph TP["Third parties and storage"]
    S3[("Object storage (R2)")]
    EX["Expo push, then APNs and FCM"]
    SMS["SMS provider (not built)"]
    TR["Translation provider (SPI only)"]
    SE["Sentry (optional, off)"]
    PP["Payment provider (M22a: simulated only)"]
  end

  subgraph CICD["Build and deploy"]
    GH["GitHub Actions and GHCR"]
  end

  BR -->|"TB1 HTTPS pages and /api/*"| CF
  PH -->|"TB1 HTTPS REST and wss /ws, bearer token"| CF
  AT -.->|"TB1 abuse"| CF
  CF -->|"TB2 tunnel, plain HTTP inside"| PX
  PX --> WEB
  PX --> API
  WEB -->|"TB3 server to server: bearer token plus shared-secret headers"| API
  API -->|"TB4 SQL, one role"| PG
  API -->|"TB5 cache, limits, tickets"| RD
  API -->|"TB7 clamd stream"| CL
  API -->|"TB6 S3 API, presigned URLs"| S3
  BR -.->|"TB6 presigned PUT and GET"| S3
  PH -.->|"TB6 presigned PUT and GET"| S3
  API -->|"TB8 HTTPS, generic text"| EX
  API -.->|"TB8 OTP and invitation text"| SMS
  API -.->|"TB8 masked text, off by default"| TR
  API -.->|"TB8 scrubbed errors"| SE
  API -.->|"TB13 checkout and status query"| PP
  PP -.->|"TB13 signed webhook, public endpoint"| CF
  GH -->|"TB9 SSH deploy, images by digest"| HOST
```

### 2.3 Trust boundaries

| Id | Boundary | What crosses it | Main controls |
|---|---|---|---|
| TB1 | Internet / devices to the edge and the apps | Pages, API calls, cookies, bearer tokens, uploads, WebSocket | Cloudflare, Origin check, rate limits, bearer-only API |
| TB2 | Edge to the VM | Plain HTTP over the tunnel, `X-Forwarded-For` | Caddy trusted proxies, header stripping |
| TB3 | Web server (BFF) to API | The user's bearer token, the forwarded client address, the shared secret | Allowlists in `WEB/lib/bff.ts`, `WebForwardedIpFilter` |
| TB4 | API to PostgreSQL | All data; **one role** that can also change the schema | Parameterised SQL, composite foreign keys, triggers |
| TB5 | API to Redis | Rate-limit counters, caches, deny-list, tickets | Password, hashed keys, fail-open/fail-closed per use |
| TB6 | API, browser and phone to object storage | Media bytes, presigned URLs | Short-lived presigned URLs, purpose policies, scanning |
| TB7 | API to the scanner | The bytes of every non-image upload | Fail closed, size and time limits |
| TB8 | API to third parties | Push tokens and generic text, phone numbers and codes, masked text, error events | SPIs, generic texts, scrubbers, off by default |
| TB9 | CI/CD to the host | Images, the deploy kit, SSH | Digest pinning in production, environment approval, host key pinning |
| TB10 | Privilege boundary inside the API: platform staff and support | Account search, locks, support views | Permissions, reason codes, time boxes, audit |
| TB11 | **Tenant boundary** (school A, school B, family) inside the API and the database | Every school-owned row | `school_id` on rows, `SchoolGate`, `ClassAccess`, `GuardianAccess`, live SQL predicates |
| TB12 | **Adult-to-child boundary** (messaging, feed, support, reviewers) | Messages, posts, comments, reports | Messaging rule book, safeguarding floor, consent gates |
| TB13 | **Payment providers** (M22a; only the simulated provider exists) | Checkout requests (our merchant reference, amount, currency) and status queries out; signed webhooks in, unauthenticated | Signature first, the server's own status query decides, once per event id, body limit, fail-closed rate limit (T-150 to T-157) |

---

## 3. Assets and actors

### 3.1 Assets (what an attacker wants, or what we must not lose)

| Id | Asset | Why it matters |
|---|---|---|
| A1 | Children's personal data: names, class membership, attendance, points, photos, portfolio work, messages, health-related absence reasons | Legal duty (Proclamation 1321/2024, to confirm with counsel), safeguarding, trust |
| A2 | Safeguarding incidents and moderation cases (narratives, notes, reporter identity) | Most sensitive text in the system; harm to a child or a reporter |
| A3 | Guardian and staff contact data (phone numbers, e-mail addresses) | Phishing, harassment, identification of a child's family |
| A4 | Privileged accounts: platform administrators, support agents, school administrators, safeguarding leads | One compromise reaches many schools |
| A5 | Authentication secrets: refresh tokens, class codes (printed QR sheets), parent codes, attendance card tokens, JWT signing keys, peppers | Account takeover and impersonation |
| A6 | Integrity of consent records, attendance, points, audit log, moderation history | Decisions about children rest on them |
| A7 | Availability of sign-in, attendance and messaging during the school day | Teachers rely on it daily |
| A8 | Media in object storage | Children's photos, documents |
| A9 | Deployment secrets and the CI/CD path | Control of everything |
| A10 | Tutors' identity documents and qualification certificates (M25; adults' data, not children's) | Identity theft and fraud; read only by the tutor and platform reviewers (T-160) |

### 3.2 Actors

| Id | Actor | Capability assumed |
|---|---|---|
| X1 | Anonymous internet attacker, scraper, bot | Any public endpoint, large traffic, many IP addresses |
| X2 | Registered adult with bad intent (a guardian, a parent of another child) | A valid account, a link to one child |
| X3 | A student (child) | A class code or account, curiosity, shared devices |
| X4 | Malicious or curious teacher or school staff | Valid access to their own classes |
| X5 | Malicious or compromised school administrator | Administrative access within one school |
| X6 | Platform staff: support agent, moderator, platform administrator (insider or compromised) | Cross-school reach, by design limited |
| X7 | A person with a lost or stolen phone, or a shared school device | Physical access to a signed-in device |
| X8 | Supply-chain attacker (npm, Maven, GitHub Actions, base images) | A poisoned dependency or build step |
| X9 | A compromised third party (storage, push, SMS, Cloudflare) | Whatever that party can see |
| X10 | An operator with host access (the owner, a contractor) | Reads `.env`, database, backups |

---

## 4. STRIDE per trust boundary

Each table row is one threat. Columns: **ID**, **S/T/R/I/D/E** category, **Threat** (asset; actor; vector), **Existing mitigation and pointer**, **Residual**, **Recommended action** (`U-nn` ids are the Part C items of `docs/Implementation_Plan.md` created by this milestone, section 10).

### 4.1 TB1 and TB3: browser, web server (BFF) and API

| ID | Cat. | Threat | Existing mitigation and pointer | Residual | Action |
|---|---|---|---|---|---|
| T-01 | S, E | **XSS runs script as the user.** A1, A4; X1, X2, X3; text a user controls (names, posts, messages, comments, announcements, incident text) rendered in the web app | Every user text is rendered as React text, never as HTML: the only `dangerouslySetInnerHTML` is the constant theme script (`WEB/app/[locale]/layout.tsx`); links only through `linkify`/`messageSegments` (http and https); privacy tests scan the sources (`WEB/components/moderation/privacy.test.ts`, `WEB/components/console/privacy.test.ts`); server side plain text (`BE/common/text/PlainText.java`, `BE/communications/application/BodyText.java`); tokens are in httpOnly cookies (`WEB/lib/server/session-core.ts`, `buildSessionCookieOptions`). **GAP: no Content-Security-Policy anywhere** (`WEB/next.config.ts` sets four headers, `INFRA/Caddyfile` two; a search of the repository for `Content-Security-Policy` finds nothing), so one escaping bug is not contained and script can call the BFF with the user's cookies | **Med** | U-49 |
| T-02 | S | **CSRF on state-changing requests.** A1, A5; X1; a page on another origin posts to the BFF | The API reads no cookie and takes bearer tokens only (CSRF disabled on purpose, `BE/system/security/SecurityConfig.java`); the BFF checks `Origin`, else `Sec-Fetch-Site`, on POST, PUT, PATCH and DELETE (`WEB/lib/origin.ts`, `guardOrigin` in `WEB/lib/server/responses.ts`, called by all nine Route Handlers except the GET-only `auth/expired`), cookies are `SameSite=Lax`; test `WEB/lib/origin.test.ts`. Residual nuisance: `GET /api/auth/expired` clears the cookies (a forced sign-out, documented in the file) | Low | none |
| T-03 | I | **Tokens reach browser JavaScript.** A5; X1 via XSS | Endpoints that return tokens are refused by the BFF (`isTokenIssuingPath`, `WEB/lib/bff.ts`) and have their own Route Handlers that set cookies and return `{ok:true}` (`WEB/app/api/auth/login-code/route.ts`, `otp/verify`, `invitations/accept`); request header allowlist drops `Cookie` and `Authorization`; response header allowlist; `WEB/lib/bff.test.ts` | Low | none |
| T-04 | S, T | **The BFF becomes an open proxy or reaches internal paths** (actuator, docs). A9; X1 | `isAllowedUpstreamPath`: only `/api/v1/...` and only `[A-Za-z0-9._~-]` segments, `redirect: "error"` (`WEB/lib/bff.ts`, `WEB/app/api/bff/[...path]/route.ts`); Caddy answers 404 for `/actuator/*` except health and info (`INFRA/Caddyfile`); `WEB/lib/bff.test.ts` | Low | none |
| T-05 | S, E | **SSRF through the upload proxy** (`PUT /api/bff/uploads/{mediaId}` streams to a URL the browser names). A9; X1, X2 | Only used in proxy mode; target must be on `UPLOAD_PROXY_ORIGINS` (empty by default in production), must end in `/{mediaId}/original`, must carry `X-Amz-Signature`, no credentials in the URL, `redirect: "error"`, requires a session cookie (`WEB/lib/upload-proxy.ts`, `WEB/lib/server/env.ts`, `WEB/app/api/bff/uploads/[mediaId]/route.ts`); `WEB/lib/upload-proxy.test.ts` | Low | none |
| T-06 | S | **Open redirect after sign-in.** A5; X1 (phishing) | `sanitizeNextPath` rejects `//`, backslashes, control characters, absolute URLs (`WEB/lib/safe-redirect.ts`, used by `WEB/proxy.ts` and `auth/expired`); `WEB/lib/safe-redirect.test.ts` | Low | none |
| T-07 | S, D | **Forged client address defeats or abuses per-address rate limits** (sign-in, class codes, reports). A5, A7; X1 | The API trusts `X-School-Client-Ip` only with `X-School-Web-Secret` equal to the shared secret (SHA-256 digests, `MessageDigest.isEqual`), exactly one valid IP literal, repeated headers refused (`BE/system/security/WebForwardedIpFilter.java`); `ClientRequests.ip()` never reads `X-Forwarded-For`; Caddy deletes both headers from inbound requests (`INFRA/Caddyfile`); the BFF discards browser-sent identity headers (`buildUpstreamHeaders`, `WEB/lib/bff.ts`); the web container has no published port; tests `BT/system/security/WebForwardedIpFilterTest.java`, `WebForwardedIpApiTest.java`, `WEB/lib/server/client-ip.test.ts`. **Weak point: the secret is optional** (`DeploymentConfigValidator` accepts none). Without it every web sign-in shares one bucket keyed by the web server's address, so one attacker can lock **all** web class-code sign-ins out with 20 bad tries per 15 minutes (`AuthRateLimits.loginCodeAttempt`) | Med until the secret is set | U-50 (make the secret mandatory in `prod`) |
| T-08 | R | **Actions cannot be attributed.** A6; X4, X5, X6 | `AuditLog.record(...)` inside the mutation's transaction with actor, roles, school, target, outcome, request id, address, user agent (`BE/audit/AuditLog.java`, table `audit_logs`, `RES/db/migration/V1_07__audit.sql`); denied and failed sign-ins are audited (`TokenService`, `LoginCodeSignInService`); The audit viewer is `GET /platform/audit-logs` (in the matrix, platform only). The log itself can be altered by the application role (T-61) | Med | U-52 |
| T-09 | I | **Technology and error disclosure.** A9; X1 | Problem-details errors without stack traces (`BE/common/error/ProblemDetailFactory.java`; `BT/system/api/ApiBehaviourTest.java`, `unexpectedErrorsDoNotLeakInternals`); health shows status only (`management.endpoint.health.show-details: never`); Prometheus and docs refused in `prod` (`DeploymentConfigValidator.exposure`). `X-Powered-By: Next.js` is still sent (`poweredByHeader` is not turned off in `WEB/next.config.ts`) | Low | U-49 |
| T-10 | D | **Body floods and slow requests exhaust memory.** A7; X1 | Caddy caps bodies (64 MB web, 16 MB API, `INFRA/Caddyfile`); Cloudflare in front (to verify). The BFF reads the whole body with `request.arrayBuffer()` (`WEB/app/api/bff/[...path]/route.ts`) and the idempotency filter buffers request bodies (`BE/system/idempotency/IdempotencyFilter.java`); the API sets no JSON body limit of its own | Low | U-58 |
| T-11 | E | **Client-side checks stand in for authorization.** A1; X2, X3 | Authorization is server-side; clients show or hide controls only from API flags (`CLAUDE.md`, per-feature rules); the server answers 404 or 403 itself (T-60 to T-64) | Low | pentest |
| T-12 | S, I | **Stolen refresh cookie (`sch_rt`) or access cookie (`sch_at`).** A5; X1, X7 | Access token 15 minutes, refresh token 256 random bits stored only as SHA-256, rotation on every use, **reuse revokes the whole family** and is audited (`BE/identity/application/TokenService.java`); session family absolute 30 days, idle 14 days (class-code sessions 7 and 2 days, `IdentityProperties`); logout revokes; deny-list in Redis; tests `BT/identity/TokenLifecycleTest.java`. Cookies are `httpOnly`, `Secure` in production, `SameSite=Lax`, host-only; not `__Host-` prefixed | Low | none |
| T-13 | E | **JWT forgery or algorithm confusion.** A4, A5; X1 | ES256 only, `typ at+jwt`, issuer, audience, `sub`, `sid`, expiry and `nbf` validated (`BE/identity/infrastructure/JwtConfig.java`); deployed profiles require valid P-256 keys with a private first key and refuse ephemeral keys (`DeploymentConfigValidator.jwt`); roles are **not** in the token, they are loaded per request and cached for at most 10 minutes with eviction after changes (`BE/authorization/application/GrantCache.java`, `GrantCacheConfig`); account status cached for at most 60 seconds (`UserSnapshotCacheConfig`) | Low | none |

### 4.2 Authentication and account lifecycle (all clients)

| ID | Cat. | Threat | Existing mitigation and pointer | Residual | Action |
|---|---|---|---|---|---|
| T-20 | S | **Password guessing and credential stuffing.** A4, A5; X1 | Argon2id (`BE/identity/infrastructure/IdentityConfig.java`), 5 failures lock the credential for 15 minutes, 10 per identifier and 50 per address per 15 minutes, uniform 400 for unknown user, wrong password, locked and inactive (`BE/identity/application/PasswordSignInService.java`, `AuthRateLimits.password`); `BT/identity/PasswordSignInTest.java`. No client screen offers password sign-in today (API only); student password sign-in is off by default (`students.password_login.enabled`, `RES/db/migration/R__20_definitions.sql`). Minimum length is 10 and there is no breached-password check (`MeService.MIN_PASSWORD_LENGTH`) | Low | U-54 |
| T-21 | S, E | **One-time-code interception or guessing, SIM swap.** A4, A5; X1, X2 | 6 random digits, stored as `HMAC-SHA256(pepper, challenge:code)`, constant-time compare (`BE/identity/application/OtpCodes.java`), 5 requests per destination and 30 per address per hour, 10 verifications per 15 minutes per destination (`AuthRateLimits`), attempts counted in the database as well (`OtpChallengeStore`); `BT/identity/OtpSignInTest.java`. **GAP: no second factor.** Platform administrators, support agents, school administrators and safeguarding leads sign in with an SMS or e-mail code or a password only; an SMS code is a "restricted" authenticator (ASVS 2.7.1). The real SMS provider does not exist yet (U-08), so this is untested at scale | **High** for privileged accounts | U-51 |
| T-22 | I | **Account enumeration.** A3; X1 | Code requests answer the same whether or not an account exists, delivery happens after commit on another thread (`BE/identity/application/OtpSignInService.java`); password and class-code failures are one 400; administrator lookup is limited to 30 per 15 minutes (`AuthRateLimits.userLookup`); platform search needs an exact phone, e-mail or id and **fails closed** without Redis (`BE/identity/application/PlatformUserSearch.java`); invitation codes limited per destination and address; `BT/guardians/InvitationAccountSafetyTest.java` | Low | none |
| T-23 | E | **Role-assignment escalation.** A4; X4, X5, X6 | Granting or revoking a role at a scope needs every permission of that role at that scope (`BE/authorization/application/RoleAssignmentService.java`, `AuthorizationService.canGrant`), the last platform administrator cannot be revoked; `BT/authorization/RoleAssignmentApiTest.java`, `AuthorizationMatrixTest.java` | Low | none |
| T-24 | S | **Takeover through an invitation or a recycled phone number.** A1, A3; X2 | Accepting an invitation creates a **PENDING** link, the school confirms (D12); tokens single use, 14 days, stored as hashes, never logged; at most 10 live per student; `BT/guardians/GuardianInvitationFlowTest.java`, `InvitationAccountSafetyTest.java` | Low | none |
| T-25 | E | **First administrator backdoor.** A4; X10 | Created only when no active platform administrator exists, from explicit configuration, idempotent under an advisory lock (`BE/identity/application/BootstrapAdmin.java`); the deployed profiles refuse the development administrator (`DeploymentConfigValidator.bootstrapAdmin`); `BT/identity/BootstrapAdminTest.java` | Low | none |
| T-26 | R | **Credential changes go unnoticed by the owner of the account.** A4; X1 | Changing a password revokes the other sessions (`MeService.changePassword`) and is audited. **GAP: no notification** is sent to the user after a change of password or phone (ASVS 2.2.3); no "new sign-in" notice | Low | U-51 |
| T-27 | D | **Revocation lag when Redis is down.** A5; X1 | The deny-list lives in Redis and fails open (`BE/identity/infrastructure/SessionDenyList.java`), so a revoked access token lives until it expires (15 minutes); refresh is checked in the database and is exact | Low | none |

### 4.3 TB1: the phone app and its offline data

| ID | Cat. | Threat | Existing mitigation and pointer | Residual | Action |
|---|---|---|---|---|---|
| T-30 | I | **Refresh token stolen from the phone.** A5; X7 | Only the refresh token is persisted, in `expo-secure-store`; the access token stays in memory (`MOB/lib/session/tokens.ts`); rotation and reuse detection (T-12); sign-out revokes and wipes (`wipeOfflineData`, `MOB/lib/sync/runtime.ts`). No certificate pinning (a decision, not a bug: Cloudflare certificates rotate) | Low | U-55 (decide) |
| T-31 | I | **Children's names and marks read from a lost or shared phone.** A1; X7 | The offline cache holds per class the roster (ids, display names, avatar media ids), the roll, points and templates, with a maximum age; the outbox holds ids, marks and numbers only, never notes or tokens in the clear; both are owner-scoped, removed at sign-out and when the session ends; a roll older than 3 days cannot be edited; offline identity (name and role codes, 7 days) is removed at sign-out (`MOB/lib/sync/outbox-sql.ts`, `MOB/lib/session/offline-identity.ts`; privacy tests `MOB/lib/attendance-qr/privacy.test.ts`, `MOB/lib/portfolio/privacy.test.ts`). **GAP: the SQLite file itself is not encrypted** by the app (only the sealed card tokens are), no app lock exists, and `app.json` does not set the Android backup flag, so the platform default applies (to verify in the prebuilt manifest) | **Med** | U-55 |
| T-32 | I | **Sealed QR card tokens recovered from disk.** A5; X7 | AES-256-GCM through `expo-crypto`, random key per install in the keychain/keystore (`AFTER_FIRST_UNLOCK_THIS_DEVICE_ONLY`), the operation id as additional authenticated data, key deleted at sign-out (`MOB/lib/sync/token-seal.ts`, `shredSealKey`); the token never enters the payload column (`MOB/lib/sync/outbox-sql.ts`); tests `MOB/lib/sync/outbox-sql.test.ts`, `MOB/lib/sync/checkin.test.ts` | Low | none |
| T-33 | T | **Replay or tampering of queued operations.** A6; X7, X4 | Each operation has one client id and is idempotent on the server (APPLIED, DUPLICATE); every operation is authorised again by the same rules as the online endpoint; conflicts never overwrite; request size and per-user rate limit (`BE/sync/application/SyncService.java`, `SyncApiTest`) | Low | none |
| T-34 | I | **Push notifications expose content.** A1; X9 | Titles and bodies come from `notification.<type>.*` templates, generic, no child names, no message text; `data.path` is a relative app path (`BE/notifications`, `CLAUDE.md` rules; `NotificationTypesSeedTest`; `BT/messaging/NoTextLeakTest.java`). Apple, Google and Expo see device tokens and the generic text | Low | DPAs (T-80) |
| T-35 | S | **Deep-link or custom-scheme hijack of an invitation.** A1; X1 | The scheme `school://invite/{token}` can be registered by another app on Android; universal links need the `assetlinks.json` and `apple-app-site-association` files that are not served yet (U-15). A stolen token is single use and only creates a PENDING link that a school must approve | Low | U-15 |
| T-36 | T | **A rooted or jailbroken device, a modified app.** A6; X7 | Not mitigated by design; the server never trusts the client (server-side authorization, device time never decides: `RollService`) | Low | none |

### 4.4 TB6 and TB7: object storage and scanning

| ID | Cat. | Threat | Existing mitigation and pointer | Residual | Action |
|---|---|---|---|---|---|
| T-40 | I | **A child's photo or document is read by someone who may not.** A1, A8; X1, X2, X4 | Access follows the owning object: each purpose registers a `MediaPurposePolicy` (`canCreate`/`canRead`); images are served only as re-encoded variants, never the original; signed GET links live 5 minutes (`StorageProperties.readUrlTtl`); feed, portfolio, assignment, submission and incident media are read only through their post, item, assignment, submission or incident (`PostMediaPolicy`, `PortfolioMediaPolicy`, `AssignmentMediaPolicies`, `IncidentMediaPolicy`), and consent is re-checked on every read; tests `BT/media/MediaAttachApiTest.java`, `BT/feed/FeedMediaAccessTest.java`, `BT/portfolio/PortfolioMediaAccessTest.java`, `BT/feed/ConsentGateTest.java`. A signed link is a bearer link for 5 minutes and can be forwarded | Low | none |
| T-41 | T, E | **Malicious upload: malware, polyglot, type spoofing, oversized file, file swapped after the check.** A1, A8; X1, X2 | Type and size per purpose (`BE/media/application/PurposeRules.java`), magic-byte check at completion (`MagicBytes.java`), images re-encoded from pixels (`ImageProcessor`), every other kind scanned by ClamAV and **fail closed** (`SCANNING`, `QUARANTINED`, `Media.ready()` refuses unscanned documents), the scanned bytes are the served bytes (server-side copy to `.../original`), 7-day deletion of quarantined objects; tests `BT/media/MediaUploadApiTest.java`, `MediaMalwareScanApiTest.java`, `BT/media/infrastructure/ClamAvScannerTest`. Not yet deployed: the ClamAV service must run (U-24, Runbook 7.1). Signature-based scanning does not stop a zero-day. Downloads are `Content-Disposition: attachment` (`MediaReads`) | **Med** until ClamAV runs, then Low | U-24 |
| T-42 | S | **Reuse of an upload URL.** A8; X1 | Presigned PUT lives 10 minutes and binds content type and length (`S3ObjectStorage.presignPut`, `StorageProperties.uploadUrlTtl`); the swap case is handled by the copy-then-scan design (T-41) | Low | none |
| T-43 | D | **Storage cost or disk exhaustion by one user or school.** A7; X2, X5 | 120 upload tickets per user per hour (`MediaUploads.UPLOADS_PER_HOUR`), per-purpose size limits, 100 MB ceiling. No quota per school (`storage_bytes` entitlement is not enforced, U-12) | Low | U-12 |
| T-44 | I | **Bucket exposed or mis-configured** (public listing, CORS `*`, no lifecycle rule). A1, A8; X9, X10 | `create-bucket` must be false in deployed profiles and the bucket is created by hand (`DeploymentConfigValidator.storage`, Runbook section 10). **To verify** against the real bucket: no public access, CORS limited to the web origin, versioning and lifecycle | **Med** (unverified) | U-58 |
| T-45 | D | **Scanner down or slow blocks uploads.** A7; X1 | Fail closed by design: documents stay unreadable, are retried with back-off and are quarantined after 1 hour or 8 attempts; metrics `school.media.scan.*`; alerts are written in Runbook 7.1 and not yet wired | Low | U-24 |

### 4.5 TB5: Redis

| ID | Cat. | Threat | Existing mitigation and pointer | Residual | Action |
|---|---|---|---|---|---|
| T-50 | D, E | **Redis outage turns off the rate limits.** A5, A7; X1 | `RedisRateLimiter.consume` **allows the request** when Redis cannot be reached (`BE/system/ratelimit/RedisRateLimiter.java`, documented in `BE/system/RateLimiter.java`); only `consumeStrict` fails closed, and it is used for platform account search and the two support-session limits (`PlatformUserSearch`, `SupportSessionService`). Class-code sign-in, OTP requests, password sign-in, uploads, reports and messages all fail open. The database holds counters only for the OTP verify attempts and the password lock. The Runbook says "Redis down: the API is unready by design" (`docs/ops/Runbook.md` section 12), but readiness only drives the container health check: the Caddy API block has no health check (`INFRA/Caddyfile`), so traffic still reaches an "unready" API. **No test exercises a Redis outage** | **Med** | U-50 |
| T-51 | I | **Redis content is read or written by an intruder.** A5; X10, X8 | Password required by the compose file, no published port, rate-limit keys are SHA-256 of the identifier (never phone or e-mail in clear), tickets stored as hashes (`BE/realtime/application/RealtimeTickets.java`, `BT/realtime/RealtimeGatewayTest.java`), caches hold role grants and account status only (`BT/system/cache/RedisCacheWritesTest.java`). Inside the Docker network the connection is not TLS. The ticket value is `userId:sessionId`, so anybody who can write to Redis can mint a WebSocket ticket for any user (the doorbell carries ids only) | Low | U-58 |
| T-52 | E | **Stale authorization after a revocation.** A4; X4, X5 | Grants evicted after commit; worst case 10 minutes if eviction fails (logged); account status 60 seconds (`GrantCache`, `UserSnapshotCache`); family links, class membership and messaging eligibility are read live in SQL on every request (`BE/messaging/infrastructure/Eligibility.java`, `GuardianAccess`) | Low | none |

### 4.6 TB4 and TB11: PostgreSQL and tenant isolation

| ID | Cat. | Threat | Existing mitigation and pointer | Residual | Action |
|---|---|---|---|---|---|
| T-60 | I, E | **IDOR across tenants or families: read or change another school's or family's data.** A1, A2; X2, X3, X4, X5 | School-owned rows carry `school_id` with composite foreign keys (DB design 1). Access goes through shared checks: `SchoolGate` (404 for non-members, 403 for members without the permission), `ClassAccess` (including `canViewRoster`), `GuardianAccess`, `AccessControl.accessible`, the single-SQL visibility predicates of the feed, portfolio and messaging (`FeedVisibility`, `PortfolioAudience`, `Eligibility`), `IncidentAccess` (404 for everybody but leads). Tests: `BT/authorization/AuthorizationMatrixTest.java` (2,644 lines, 202 hand-written `Case` entries; platform, school-admin and module endpoints against every persona including another school's administrator and a student of another school), `BT/messaging/MessagingPolicyMatrixTest.java`, `BT/portfolio/PortfolioVisibilityMatrixTest.java`, `BT/safeguarding/IncidentVisibilityTest.java`, `BT/guardians/GuardianAccessTest.java`. **GAP: authorization is by convention, not by construction.** The API has 421 operations (12 public); only 53 `@PreAuthorize` annotations exist (service-level checks cover the rest) and **no test enumerates the handler methods** to fail when a new endpoint has no check or no matrix entry (a search of the tests for `RequestMappingHandlerMapping` finds nothing). There is no row-level security in PostgreSQL: one application role reads every school | **High** (impact) / Med (likelihood) | U-53, penetration test |
| T-61 | T, R | **History is rewritten: audit log, consent, points, messages, moderation.** A6; X5, X6, X10, a compromised API | Database triggers refuse UPDATE and DELETE on eight tables: `moderation_actions`, `safeguarding_incident_notes`, `portfolio_approvals`, `account_lock_actions`, `support_access_sessions`, `staff_attendance_corrections`, `attendance_checkins`, `attendance_checkin_removals` (`RES/db/migration/V13_01`, `V13_02`, `V12_01`, `V18_01`, `V15_01`, `V17_01`; tests per table, for example `BT/moderation/CaseWorkflowTest.java`). **GAP:** (a) `consent_records` blocks UPDATE only, DELETE is allowed (`V5_02__consent.sql`: `before update`); (b) `audit_logs` (`V1_07__audit.sql` says so in its header), `point_transactions` and `messages` have no database protection and rely on the application; (c) there is a single database role (the owner of the tables), so a compromised API process or SQL injection can also drop a trigger or set the `school.retention_purge` setting that lets the purge path delete rows | **Med** | U-52 |
| T-62 | I | **Data at rest is read from a disk, a snapshot or a backup.** A1, A2, A3; X10, X9 | Safeguarding narratives and notes: AES-256-GCM with a key id and the record as additional data, keys only in the environment, deployed profiles refuse the repository's development keys (`BE/safeguarding/infrastructure/IncidentCipher.java`, `BT/safeguarding/EncryptionAndHoldTest.java`); backups are age-encrypted, the private key is offline (`scripts/ops/backup-postgres.sh`, Runbook 8). **Everything else** (messages, names, posts, attendance, phone numbers) is plaintext in PostgreSQL and relies on the provider's volume encryption, which no document or code verifies (spec 131 says "encrypt at rest") | **Med** (to verify) | U-58 |
| T-63 | T, E | **SQL injection.** A1; X1, X2 | All queries use bound parameters (Spring Data JPA, `JdbcClient` named parameters); dynamic SQL is assembled from constants and predicate fragments built by the access classes, and `limit` values are integers (reviewed in `BE/attendance/application/*`, `BE/imports/application/ImportStore.java`, `BE/calendar/application/CalendarAccess.java`); Bean Validation on request records; CodeQL (new, `.github/workflows/security.yml`) will scan for it | Low | pentest, CodeQL |
| T-64 | D | **Expensive queries and lists.** A7; X1, X2, X4 | Keyset pagination with a maximum page of 100 (`BE/common/pagination/Cursors.java`), report endpoints are capped and rate limited and audited (for example `attendance/report.csv`), imports are asynchronous with batches. A load test has not been run (M15 step 3) | Low | M15 load test |
| T-65 | I | **Database traffic read inside the network.** A1; X10 | The JDBC URL is operator-supplied; `sslmode=require` is advised for managed Postgres (`INFRA/.env.example`) but **not enforced** by the startup validator | Low | U-58 |
| T-66 | T | **A malicious or mistaken migration.** A6; X8, X10 | Applied migrations are immutable and new ones must be in order (`scripts/ci/check-migrations-immutable.sh`, required check `migrations`); migrations run once as a separate job (`--migrate`), the running API validates only. The runtime role is the same as the migration role | Low | U-52 |

### 4.7 TB8: third parties

| ID | Cat. | Threat | Existing mitigation and pointer | Residual | Action |
|---|---|---|---|---|---|
| T-80 | I | **Push provider sees device tokens and notification text.** A1, A3; X9 | The only outbound HTTP client in the backend is the Expo sender with a fixed base URL (`BE/notifications/infrastructure/ExpoPushSender.java`; a search for `RestClient`, `HttpClient` and `URL(` finds no other); texts are generic; the `log` provider is refused in `prod`. No data-processing agreement exists yet (M15 step 4) | Low | U-10 and M15 step 4 |
| T-81 | I | **SMS provider sees phone numbers, one-time codes and invitation links.** A3, A5; X9 | The adapter does not exist; only the console provider (it writes codes to the log) which `prod` refuses and `staging` allows only with `SCHOOL_SMS_ALLOW_CONSOLE=true` (`DeploymentConfigValidator.providers`); announcement SMS is off by default, capped, opt-outs apply (`docs/ops/sms-provider-adapter.md`). Staging logs contain codes: never ship them (Runbook 7) | **Med** once the provider is chosen | U-08 |
| T-82 | I | **Children's text sent to a translation provider.** A1; X9 | The SPI `TranslationProvider` has no production implementation (only a test double); translation is off by default, sends masked text of published content only (`BE/feed/application/TranslationService.java`, `BE/messaging/application/MessageTranslations.java`; `BT/feed/TranslationTest.java`, `BT/messaging/TranslationTest.java`) | Low now, **Med** if enabled | owner decision (section 9) |
| T-83 | I | **The storage and edge providers see everything they carry.** A1, A8; X9 | Cloudflare terminates TLS, so it sees traffic in the clear; R2 stores media. Both are inherent to the hosting choice (`docs/ops/Hosting_Options.md`); media is stored with random keys and served through short links; region and data-processing terms are open (counsel, section 9) | **Med** (legal, not technical) | M15 step 4 |
| T-84 | I | **Error tracking leaks personal data.** A1; X9 | Off unless `SENTRY_DSN` is set; request data, users, breadcrumbs and server name never leave (`BE/system/observability/SentryScrubber.java`, `PiiScrubber`; `BT/system/observability/SentryScrubberTest.java`, `ErrorTrackingDisabledTest.java`) | Low | none |
| T-85 | D | **A provider outage.** A7; X9 | Push down: the in-app inbox and WebSocket doorbells remain; SMS down: staff cannot receive codes (students and passwords unaffected); storage down: media unavailable, everything else works | Low | none |

### 4.8 Background work and events

| ID | Cat. | Threat | Existing mitigation and pointer | Residual | Action |
|---|---|---|---|---|---|
| T-70 | T, R | **Duplicate or lost events and job runs.** A6; internal | At-least-once outbox with idempotent listeners, ShedLock on every job and a test that no locked method returns a primitive (`BT/system/events/EventOutboxTest.java`, `BT/system/scheduling/SchedulerLockMethodsTest.java`, `BE/system/events/EventPublicationMaintenance.java`) | Low | none |
| T-71 | I | **Children's text leaks into events, audit rows, logs or notifications.** A1, A2; internal | Rule and canaries: `BT/messaging/NoTextLeakTest.java`, `BT/safeguarding/NoTextLeakTest.java`, `BT/portfolio/PortfolioNoTextLeakTest.java`, `BT/portfolio/PortfolioModerationNoTextLeakTest.java`, `BT/communications/AnnouncementModerationNoTextLeakTest.java`, `BT/attendance/CheckinNoSecretLeakTest.java`; request records override `toString` | Low | none |
| T-72 | D | **A failed job or a growing outbox goes unnoticed.** A7; internal | Last run and result of each job, incomplete publications and failed deliveries are shown in the platform console (`BE/platformadmin/application/PlatformHealthService.java`); **no alert** is wired (U-45 item 3) | Low | U-45 |
| T-73 | I, T | **A child's fee balance is read by someone who may not, or an invoice is issued twice or approved by one person alone (M31a, school fees).** A1, A2; X2, X3, X4, X5 | Staff read invoices only with `school.fees.read` at the school (`SchoolGate`: 404 outside the school, 403 for teachers, students and a campus administrator); guardians only through an ACTIVE, not custody-restricted `student_guardians` link with `can_view_fees`, read from the database on every request (`GuardianFeeService`); a discount shows as an amount and its reason is a code only staff with `school.fees.read` see (never in audit rows, notices or guardian views); notices carry the school name and due date only, never an amount or a child's name, and never reach a student account (`FeeNotifications`); the feature ships off (`fees` flag, plan entitlement). Invoicing is idempotent by `invoices.billing_key` with a unique `(school_id, student_id, billing_key)`, runs are claimed by one instance at a time and chunks use `FOR UPDATE SKIP LOCKED`; activating a billing schedule or approving a manual run needs a second holder of `school.fees.manage` unless the school switched single-person mode on, and the audit row is then flagged (`fees.schedule.activate`, `fees.run.request`); tests `BT/fees/GuardianFeesTest.java`, `BT/fees/FeeInvoicingTest.java`, `BT/fees/FeeApprovalTest.java`, `BT/fees/FeeNotificationsTest.java`, the fee cases of `BT/authorization/AuthorizationMatrixTest.java`. Payments, cash and receipts (M22, M31b) are not built yet and get their own rows | Low | none |

### 4.9 TB10: the platform console, locks and support access

| ID | Cat. | Threat | Existing mitigation and pointer | Residual | Action |
|---|---|---|---|---|---|
| T-90 | I, E | **A support agent reads children's data they have no need for.** A1, A2; X6 | Support view is read-only, time-boxed, tied to a reason code and a reason of 10 to 500 characters, never on oneself or on platform staff, shows no messages, posts, portfolio, narratives or secrets, each read counted and audited, open and read limits fail closed, platform administrators see an oversight list (`BE/platformadmin/application/SupportSessionService.java`, `SupportAccountQueries`; table trigger `tr_support_access_sessions_guard`; `BT/platformadmin/SupportViewTest.java`). The reason is free text and there is no second person approving a session | Low | none |
| T-91 | E | **A platform administrator account is taken over.** A4, A1, A2; X1, X6 | Role changes and locks are permission-checked, audited and reason-coded; the last administrator cannot be removed; nobody is notified automatically about an incident. **GAP: no multi-factor authentication** and no IP restriction in front of `/platform` (see T-21) | **High** | U-51 |
| T-92 | D | **Account locks abused to shut a victim out.** A7; X6 | Platform permission, reason code and note, every session revoked, append-only history (`BE/identity/application/AccountLockService.java`, table `account_lock_actions`; `BT/identity/PlatformUserAdministrationTest.java`) | Low | none |
| T-93 | I | **Account search used for enumeration, or its input leaked.** A3; X6 | Exact phone, e-mail or id only, masked results, strict rate limit that fails closed (`BE/identity/application/PlatformUserSearch.java`, T-22). **GAP:** the search is `GET /api/v1/platform/users/search?phone=&email=` (`BE/identity/api/PlatformUserController.java`), so the phone number or address searched for is in the URL and reaches edge, proxy and browser history (ASVS 8.3.1) | Low | U-51 |
| T-94 | I | **Operator reads secrets from the server.** A9; X10 | All application secrets in `/opt/school/.env` (mode 600), none in GitHub; rotation steps in Runbook 6. There is no vault; the safeguarding key sits next to the database credentials | Low | U-58 |

### 4.10 TB9: CI/CD, images and dependencies

| ID | Cat. | Threat | Existing mitigation and pointer | Residual | Action |
|---|---|---|---|---|---|
| T-100 | T, E | **A poisoned npm, Maven or action dependency.** A9; X8 | Lockfile committed and `npm ci` in CI and in the image build; Dependabot weekly for npm, Maven, GitHub Actions and Docker (`.github/dependabot.yml`); **new in M15a:** dependency review on pull requests, `npm audit`, Trivy over the lockfiles and `pom.xml`, secret scanning, CodeQL (`.github/workflows/security.yml`). Third-party actions are pinned by commit SHA there; the existing workflows use major tags (`actions/checkout@v7` and so on). No `CODEOWNERS` file protects `.github/`, `infra/` or the security configuration, and the repository is private on the free plan, where branch protection and required checks are **not enforced** (U-60). While it is private, dependency review, CodeQL and SARIF uploads are skipped (they need Advanced Security; they switch on if the repository becomes public) | **Med** | U-57 |
| T-101 | T | **A tampered or vulnerable image reaches production.** A9; X8 | Production resolves tags to **immutable digests** and refuses tags not on `main` and not `vMAJOR.MINOR.PATCH` (`.github/workflows/deploy-prod.yml`, `deploy.yml`); reviewers must approve the production environment (owner setting, Runbook 4); images carry provenance and an SBOM (`images.yml`); containers run as non-root, read-only, `cap_drop: ALL`, `no-new-privileges` (`INFRA/docker-compose.yml`, Dockerfiles). Base images are tags, not digests; images are not signed or verified at deploy; **new:** Trivy scan of both images (`.github/workflows/image-scan.yml`) | Low | U-57 |
| T-102 | E | **CI secrets or the deploy key are stolen.** A9; X8 | Workflows run with `contents: read`; `pull_request` (never `pull_request_target`); secrets only in environments; the SSH key is dedicated and the host key pinned (`deploy.yml`); application secrets are not in GitHub | Low | U-57 |
| T-103 | I | **Secrets committed to the repository.** A9; X8 | Dev-only credentials are documented and refused by the deployed profiles (`DeploymentConfigValidator`: `KNOWN_*` sets); **new:** gitleaks over the full history with an allowlist of exact files (`.gitleaks.toml`). Run locally on 1 December 2026: no leak in 202 commits after the allowlist | Low | none |

### 4.11 Real-time gateway

| ID | Cat. | Threat | Existing mitigation and pointer | Residual | Action |
|---|---|---|---|---|---|
| T-110 | S, E | **A WebSocket client reads another user's queue or sends commands.** A1; X1, X2 | CONNECT must carry a bearer token or a single-use ticket (256 random bits, 60 seconds, `GETDEL`, stored hashed, needs an `Origin`), a revoked session or suspended account cannot connect, clients may only SUBSCRIBE to their own `/user/queue/*` and never SEND, foreign origins refused at the handshake (`BE/realtime/infrastructure/StompAuthInterceptor.java`, `RealtimeConfig`, `RealtimeTickets`); tests `BT/realtime/RealtimeGatewayTest.java` (token, ticket, origin, revoked-session, subscribe and send cases). The payload is a doorbell with ids only | Low | none |

### 4.12 Data governance: retention, legal holds, export and erasure (M21a)

*Added with M21a (2 December 2026).* New endpoint family `/api/v1/me/data-requests`, `/api/v1/schools/{id}/data-governance/*` and `/api/v1/platform/data-governance/*`, and new jobs that delete children's data. Everything ships switched off (`governance.retention.enabled`, `governance.requests.enabled`). Rules: `BE/governance/README.md`.

| ID | Cat. | Threat | Existing mitigation and pointer | Residual | Action |
|---|---|---|---|---|---|
| T-250 | S, I | **Someone exports a child's data by pretending to be its guardian, or with a borrowed, unlocked device.** A1; X2, X7 | A guardian acts for a child only with an ACTIVE, not custody-restricted link that allows consent decisions (`GuardianAccess.can(..., GIVE_CONSENT)`, `BE/guardians/application/GuardianDataSubject.java`), checked again at every download; everybody else gets the 404 of an unknown person; a school-managed child account cannot file itself; the sign-in behind the session must be at most 15 minutes old (`BE/identity/application/IdentityDataSubject.java#signedInAt`); an export is assembled at download time, never stored, limited in downloads and time, `Cache-Control: no-store`, every download audited (`BE/governance/application/DataSubjectRequestService.java`); tests `BT/governance/DataSubjectRequestTest.java` (restricted, revoked, pending, other guardians, teacher, administrator, another school's administrator, the re-authentication case) | Low | none |
| T-251 | I | **An export leaks another child's data, a moderation or safeguarding note, or the existence of a report, case or hold.** A1, A2; X2 | Each module's hook exports the person's own data only (no tags of other children, no other person's comment, no review or restriction note, no moderation state); requesters and schools see a hold only as IN_REVIEW and no per-module outcome or count (`RequestModels.Status#toPublic`); hook rules in `BE/governance/PersonalDataHook.java`; test `DataSubjectRequestTest.anExportHoldsOnlyThePersonsOwnDataAndIsLimited` | Low | none |
| T-252 | T, D | **An erasure or a purge destroys evidence or data under a legal hold.** A2, A6; X5, X6 | Every purge and every erasure transaction reads the holds under a shared advisory lock that placing a hold takes exclusively (`BE/governance/application/GovernanceLegalHolds.java#inForce`); a held person, a held school, a held moderation case or incident (`LegalHoldSource`) turns a request HELD and only the platform resumes it; moderation evidence, safeguarding records, custody restrictions and consent decisions are kept by rule; media under `media.legal_hold` is never discarded; erasure needs the approval of every school that holds a record of the person; tests `BT/governance/RetentionPurgeTest.java`, `DataSubjectRequestTest.aLegalHoldStopsTheRequestAndOnlyThePlatformResumesIt`, `.aSchoolHoldPlacedAfterTheApprovalStopsTheErasureBeforeAnythingIsErased` | Low | none |
| T-253 | E, R | **A school administrator holds, approves or reads requests of another school, or a request is decided without a trace.** A1; X5 | `school.data_governance.manage` through `SchoolGate` (404 to non-members, 403 to members without it); a school holds only itself and people with a record in it and lifts only its own holds; every decision, hold, release, download and completion is audited with ids and codes only (the hold note never); `AuthorizationMatrixTest` governance cases; test `DataSubjectRequestTest.aSchoolHoldsOnlyItselfAndItsOwnPeopleAndLiftsOnlyItsOwnHolds` | Low | none |
| T-254 | D | **Erasing a person locks the platform or a school out.** A4, A7; X2, X6 | The account of a person with an ACTIVE administrative role is not anonymized (ACTIVE_ROLE) until the roles are revoked by the usual, audited path | Low | none |

### 4.13 Tutor directory: onboarding, verification, profile and search (M25, M26)

Adults who list themselves as tutors upload identity documents; platform reviewers read them. The directory profile and search (M26) have rows T-166 to T-171; inquiries and the subscription arrive with M27 and get their own rows then. The whole area ships switched off (`tutor_directory.enabled`, default off, platform or country scope), so none of it is reachable in a deployment that has not opened it.

| ID | Cat. | Threat | Existing mitigation and pointer | Residual | Action |
|---|---|---|---|---|---|
| T-160 | I | **A tutor's identity document or certificate is read by somebody who should not.** A1, A2, A4; X1, X3 | Purpose `VERIFICATION_DOC` has its own media policy: the tutor, and holders of `platform.tutors.review` (platform administrators and platform moderators only) once the file belongs to a *submitted* request; no school, campus, organization or country role, no other tutor, no support agent and no safeguarding lead reads it (a stranger gets 404). Files are malware-scanned and only READY files attach or sign; a document of a review cannot be deleted by its tutor (evidence); every signed-URL read is audited (`media.read`, purpose only) and the reviewer's detail read is audited and rate limited (`tutor.review.read`, 300 an hour, fails closed). Never in logs, events, audit metadata or notifications (`BE/tutors/application/TutorMediaPolicy.java`; `BT/tutors/TutorMediaPolicyTest.java`, `TutorNoTextLeakTest.java`) | Low | none |
| T-161 | E | **A minor, or a child's account, becomes a tutor.** A3, A7; X1 | Only a plain, ACTIVE, phone-verified account that is not and never was a student profile, whose known date of birth shows 18 or over, with a declaration of being an adult; managed students and any account with a student profile are refused (`tutor.not_eligible`), and everything about tutors is 404 for an account without a profile (`BE/tutors/application/TutorAccess.java`; `BT/tutors/TutorOnboardingTest.java`). The declaration is not proof: the reviewer checks age against the identity document. Nothing in this slice lets a tutor see or contact a student or a guardian | Med | none (accepted, DB §4.27 residual risk) |
| T-162 | E | **A reviewer approves their own profile, or two reviewers collide.** A4; X6 | A reviewer never reviews their own request, listing or suspension (`tutor.review_own`); decisions lock the profile and the request and need PENDING_REVIEW; a listing decision names the content revision it read, so text changed meanwhile cannot be approved unseen (`BE/tutors/application/TutorReviewService.java`; `BT/tutors/TutorVerificationTest.java`, `TutorListingReviewTest.java`) | Low | none |
| T-163 | T | **A verified tutor changes their qualifications or documents after the check.** A3; X1 | Any change of a qualification or an identity document returns a VERIFIED tutor to review at once (a CHANGE request) and the profile leaves VERIFIED; a change of listing text or photo sends a LISTED listing back to review; the country cannot change after a first submission (`BE/tutors/application/TutorVerificationService.java`, `TutorProfileService.java`) | Low | none |
| T-164 | I | **Reviewer notes or reasons leak to the tutor, or text leaks into the audit trail.** A3; X6 | The tutor sees only a status and a reason *code*; the reviewer's note (at most 500 characters) is returned to reviewers only; audit rows carry ids, codes and counts, notifications are generic (`TUTOR_VERIFICATION_UPDATED`, `TUTOR_LISTING_REVIEWED`); canary test plants markers in every text field and searches audit, events and notifications (`BT/tutors/TutorNoTextLeakTest.java`) | Low | none |
| T-165 | D | **Document uploads or review reads are used to exhaust storage or scrape.** A3; X1 | Upload limits of the purpose (images and PDF), per-user upload and attach limits (`media-upload-user`, `tutor-document-attach`, `tutor-verification-submit`, `tutor-profile-create`, all failing closed except the media upload limit), at most one open request per tutor (partial unique index) | Low | none |
| T-166 | E | **A child, a student or a stranger uses the tutor directory.** A3, A7; X1 | Search, profile and reference reads need a sign-in and a *verified adult* (Messaging_Rules R14): a plain ACTIVE account that never was a student, with a verified phone and a date of birth of 18 or over, or an ACTIVE, not custody-restricted guardian link; a student, a former student and any managed account meet 404 `tutor.directory_not_found` on every read whether or not the directory is on (the same answer as for an unknown tutor), any other adult 403 `tutor.directory_not_available`, anonymous callers 401; a visitor sees only the tutors of their own country while the directory is on there (`BE/tutors/application/TutorDirectoryAccess.java`; `BT/tutors/TutorDirectoryAccessTest.java`, `AuthorizationMatrixTest`) | Med | none (accepted: the date of birth is declared, DB §4.27 residual risk; the phone check, the refusal of every student profile and the report flow of M27 are the mitigations) |
| T-167 | I | **Search or a profile gives away contact data, an address or an identity.** A3; X1 | The public views have no field for a phone number, e-mail address, address, coordinate, document, qualification, verification state, note, reason or birth date (a schema test walks the types), locations are administrative areas with an optional neighbourhood name of at most 80 characters and the table has no address column, and a test plants a phone and an e-mail on the tutor and searches every answer (`BE/tutors/application/TutorDirectoryModels.java`; `BT/tutors/TutorDirectorySchemaTest.java`, `TutorDirectorySearchTest.java`) | Low | none |
| T-168 | I | **A listing photo, or another picture of the tutor, is read by somebody who should not.** A1, A3; X3 | The directory adds one reader rule to the avatar policy of `identity` through `AvatarViewerRule`: a verified adult of the tutor's country reads exactly the upload named as the listing photo while the tutor is in the directory (verified, approved, unsuspended, directory on); not the tutor's other avatars, not the avatar of anybody not listed, not for a student or an unverified adult; evaluated on every signed-URL request, nothing cached (`BE/tutors/application/TutorPhotoViewerRule.java`, `BE/identity/application/AvatarMediaPolicy.java`; `BT/tutors/TutorDirectoryPhotoTest.java`) | Low | none |
| T-169 | D, I | **The directory is scraped to list every tutor, or a family's interest is inferred.** A3; X1 | Sign-in and a verified adult, one country, 60 searches an hour and 300 a day and 200 profile reads an hour per person (all fail closed), at most 20 cards a page, keyset paging with no total count and no export, no contact data in any answer; searches and profile views are not stored per person (`BE/tutors/application/TutorDirectoryService.java`; `BT/tutors/TutorDirectorySearchTest.java`) | Low | none (a determined adult can still read the public profiles slowly; they are public by design) |
| T-170 | T, R | **Rank is bought or gamed.** A3; X1 | Order is relevance of the words typed, then the week of the tutor's latest change, then a daily rotation; there is no money, subscription or hidden score in it, every page returns the factors with `paidPlacement=false`, and activity moves a week at a time so repeated small edits change nothing (`BE/tutors/application/TutorDirectoryService.java`; `BT/tutors/TutorDirectorySearchTest.java`) | Low | none |
| T-171 | T | **Free text that families read is changed after the review to carry contact details or an address.** A3; X1 | The words a family reads (headline, bio, photo, subject names, neighbourhood names) are reviewed per content revision: any change raises the revision and takes a LISTED listing out of the directory until a reviewer approves that revision (409 `tutor.listing_changed` otherwise); the review queue shows subjects and neighbourhoods; every other field is a number or a closed list (`BE/tutors/application/ListingRevision.java`, `TutorListingService.java`; `BT/tutors/TutorDirectoryProfileTest.java`, `TutorNoTextLeakTest.java`) | Low | none |

### 4.14 Quiz engine: online quizzes and their answers (M18b)

Students take quizzes online; teachers write the keys. The secure exams of M42 reuse this engine and add their own rows. Boundary: the student's request path against the staff's. Test classes are in `com.nemaz.school.grading` (`BT` = `apps/backend/src/test/java/com/nemaz/school`).

| ID | Cat. | Threat | Existing mitigation and pointer | Residual | Action |
|---|---|---|---|---|---|
| T-240 | I | **An answer key, an explanation or a per-option verdict reaches a student or guardian before release** (an extra field, a debug response, the answer echo of a save). | Separate records: everything a student receives is a `QuizPaperModels` record (typed, no opaque value); options hold id and text only, the key is another column; the student's queries (`QuizPaperQueries`) select no key column, only `QuizKeyedQueries` does; the save answers a count and the clock; marks reach families only through the published assessment. `QuizSecrecyArchitectureTest` fails the build on a forbidden property name, an opaque type, a released type outside the review endpoint, a staff type reachable from the student controller, or a class outside the reviewed list that names the key columns; `QuizAnswerSecrecyTest` searches every student response at every stage for canary strings and key property names | Low | |
| T-241 | I, E | **The released review is read too early or by the wrong person.** | One endpoint, one service (`QuizReviewService`): the caller is the student or a guardian with an ACTIVE, unrestricted link allowing academics; the quiz is over and released (NEVER never, MANUAL needs a teacher after the close, AT_CLOSE after the close); the assessment's marks are PUBLISHED (taking them back closes the review again); the child has a graded attempt. All checked before a key is read, one 403 for every refusal, every read audited with ids. `QuizEngineTest`, `QuizAnswerSecrecyTest`, matrix case "GET the released review of a child" | Low | |
| T-242 | T | **A student gains time or answers after the deadline** (a changed device clock, a replayed or delayed save, a late submit). | The deadline is computed by the server at the start (the earlier of the time limit and the closing time) and tightened by an early close; every save and submit is judged on the server's `Clock` (the device is never asked), with a small configured grace for the network; a later request is 409 and the attempt ends at its deadline with what was saved (committed, `noRollbackFor`); a job ends attempts nobody touched. `QuizEngineTest.theServersClockDecidesWhenAnAttemptEnds`, `closingEndsRunningAttemptsAndTheSweepEndsForgottenOnes` | Low | |
| T-243 | E | **More attempts than allowed, or two attempts at once** (parallel starts, retries, another device). | One attempt in progress per student and quiz (partial unique index plus an advisory lock), `(quiz, student, attempt number)` unique, the count checked after the lock; a start retry (same `clientOpId`) or a second start returns the running attempt; a save retry changes nothing. `QuizEngineTest.anAttemptIsIdempotentAndTheNumberOfAttemptsIsLimited`, `QuizDataTest` | Low | |
| T-244 | E | **A student reads or changes another student's attempt, takes a quiz of another class or school, or a guardian answers for the child.** | Every attempt read and write is by the caller's own id (404 otherwise); the quiz must be PUBLISHED and the caller ACTIVE in its class (404 otherwise, a draft does not exist for students); only the student starts, saves and submits; a guardian reads only quizzes whose marks are published, through the child's ACTIVE, unrestricted, academics-allowed link, re-read on every request. `QuizEngineTest`, matrix cases of the student endpoints | Low | |
| T-245 | E | **A subject teacher, an assistant, a student or a stranger reads the keys or the attempts of another subject, or grades it.** | Staff endpoints use the gradebook's rules (`GradingAccess`: lead and co-teachers every subject, subject teachers their subject, the two permissions; a quiz of an unreadable subject is 404; a readable subject that is not writable is 403); a student calling a staff endpoint gets 403 and no key. `QuizEngineTest.subjectLimitsAndWhoMayWriteAQuiz`, `QuizAnswerSecrecyTest`, matrix cases | Low | |
| T-246 | T | **A key or a published mark changes under students** (questions edited after the quiz was given, a grade changed after publication). | Questions change only while the quiz is a DRAFT and are frozen when it is opened; grading is refused once the assessment is PUBLISHED (a manager's take-back and amendments follow M18a and M40); a grade needs the attempt's current version. `QuizEngineTest` | Low | |
| T-247 | I | **Answers, essay text, teacher feedback or keys leak into logs, audit, events, notifications or a `toString`.** | Audit entries carry ids, counts and codes; no event or notification is published by the quiz engine beyond the existing generic `RESULTS_PUBLISHED`; request and view records that hold text or a key redact `toString`. `QuizNoTextLeakTest` | Low | |
| T-248 | D | **Oversized answers or papers.** | Essay 10,000 characters, short text 500, at most 100 answers a request, 100 questions a quiz and 10 options a question, validated before any write. `QuizGraderTest`, `QuizEngineTest` | Low | |

---

## 5. Children's data

### 5.1 What data of minors exists, where, who can read it, how long it is kept

"Read" lists the roles the code allows; the API is the authority and answers 404 or 403 to everybody else. Retention is what the code does today; "none" means that no job removes the data.

| Data | Where (tables, store) | Who can read it | Protection beyond access control | Retention today |
|---|---|---|---|---|
| Identity of a student: display name, class, enrollment, (full level only) date of birth, gender, username | `student_profiles`, `school_students`, `class_students`, `users` | School staff by `DataAccessLevel`; the student's own account; linked, unrestricted guardians for their child; teachers of the class | Date of birth, gender and username only at FULL level; custody-restricted links are invisible to teachers (D9) | None; export and erasure of the account (M21a) are built and switched off until the legal review; profiles and memberships follow in M21b |
| Student login codes (class QR sheets) | `student_login_codes` (HMAC only); plaintext exists once, on the printed sheet and in teacher memory | Issuing teachers see the codes once (per class, or for several classes at once through `POST /schools/{id}/login-codes/bulk`, all-or-none, `no-store`); nobody reads them again. A graduating student's codes are revoked by the year-end rollover | HMAC with the pepper; never logged or audited; revoked on re-issue; valid 365 days by default, 730 at most | Until expiry or revocation |
| Attendance rolls, absence reports (reasons and notes are health data), QR check-ins | `attendance_*`, `absence_reports`, `attendance_checkins` | Class teachers, managers, linked guardians (their child); reasons and notes only the reporter, the student's LEAD, CO and SUBJECT teachers and `school.attendance.manage` | Reasons never in events, notifications, logs, audit; check-ins append-only; **no location** (D38, schema test) | None |
| Points and badges | `point_transactions`, `point_balances` | Class staff, the student, linked guardians; HOME points only the family | Append-only by code; HOME excluded from every aggregate | None |
| Photos, posts, stories, comments | `posts`, `stories`, `media` and storage | Class and school audience by `FeedVisibility`; tagged students visible only to those who may know them | Media-publication consent checked on **every read** (UNKNOWN counts as no); photos withheld from everybody but the author and moderators; signed 5-minute links | None (feed maintenance removes expired stories only) |
| Portfolio items (work, photos, reflections, comments) | `portfolio_items`, `portfolio_*`, `media` | Creator; reviewers; others only when APPROVED and within the lower of the item's and the school's visibility | Consent re-checked on every read; history append-only | Deleted items removed after the school's policy and evidence holds released when their case ends (M21a, switched off until the legal review); export and erasure hook wired |
| Student number and ID card (M35, ships off): the number, the card number and dates, the photo of a card (media purpose `ID_PHOTO`), the QR credential | `school_students.student_number`, `id_cards`, `attendance_credentials`, `media` | School staff with `school.idcards.manage`; the student and their active, unrestricted guardians read the card's state and photo (never the QR); a scanning teacher sees a first name and an avatar only | The QR is a random credential (HMAC stored only), shown once, never the number; the photo is a school record read through its card only, re-encoded variants, never attachable to a post; revoked with the person's place in the school | Ended cards removed after the school's policy (category `ID_CARDS`, placeholder 1095 days, off until the legal review); exported and erased with the person |
| Timetable lessons (M37a, ships off): class, subject, room, teachers, per-date substitutions and cancellations (the reason is a code kept for the school); **no child's data**, but it tells where a class is and who teaches it | `timetable_*`, `bell_*`, `rooms` | Class members, the teachers of the lesson, guardians of a student of the class (their child's classes only, never a teacher's other classes), `school.timetable.manage` (drafts too) | Access through `ClassAccess` and the caller's own lessons in one SQL (`LessonQueries`); published versions immutable by trigger; notifications carry the school's name only, never why (`TimetableNotifications`) | None (erasure and retention hooks: M21) |
| Learning evidence and mastery decisions (a student's result, attempt or portfolio item against a curriculum objective, and a teacher's decision of where the student stands; M16a and M16b, off by default) | `learning_evidence`, `mastery_records` | The student, the ACTIVE teachers of the student's classes and the student's guardians (ACTIVE, unrestricted link with `can_view_academics`); **never classmates, other children's guardians, administrators or another school** (the same 404 as for an unknown student); the teacher's basis note and who decided are given to staff only | Ids, a 0 to 1 score, a level code and times only (no text except the teacher's note of at most 500 characters, which no list, export, audit row, event or log carries); mastery is written only by a teacher of the student for that subject (never automatic, never an administrator); written only while the school has the `curriculum` feature on; every read by somebody other than the student is audited with ids; `MasteryApiTest`, `CurriculumGovernanceTest`, `LearningEvidenceTest` | Placeholder periods `LEARNING_EVIDENCE` and `MASTERY_RECORDS` (1825 days, DELETE, not legally reviewed, off while `governance.retention.enabled` is off); export and erasure hook `curriculum` (M16b) |
| Assignments and submissions (M17a, ships off): the work a teacher sets and what a child hands in (text, photos, PDFs), the teacher's feedback, who helped (a guardian or the child) | `assignments`, `assignment_*`, `submission_attachments`, `media` | An assignment: its reviewing teachers (LEAD, CO_TEACHER, the subject's SUBJECT_TEACHER), other class teachers and class managers (not drafts), the addressed students and their linked guardians (ACTIVE, unrestricted, `can_view_academics`). A submission: the student, their linked guardians, and the reviewing teachers once handed in; **never classmates, other teachers, managers or other schools** | One SQL predicate for lists, single reads, the calendar and both media policies (`AssignmentAudience`); documents attach only when READY after the malware scan (`MediaService.requireAttachable`); text, feedback and file names never in logs, events, audit or notifications (`AssignmentNoTextLeakTest`); notifications carry the school's name only | `ASSIGNMENT_SUBMISSIONS` purge (placeholder 1,095 days, off until the legal review); erasure hook `AssignmentDataSubject` |
| Marks, feedback, rubric comments and period grades (M18a, ships off): a child's results of exams, projects and participation, the teacher's comments and the period line | `assessments`, `assessment_results`, `assessment_result_rubric_scores`, `period_grades` | The class's lead and co-teachers, the subject teacher (their subject only), `school.grading.read` and `school.grading.manage`; the child and ACTIVE, unrestricted guardians with `can_view_academics` read **published** results of that child only (never a classmate, an average or a rank) | One visibility rule per read (`GradingAccess`, `FamilyViews`: the child's own rows with the result and its assessment PUBLISHED, link read on every request); unpublished marks are invisible to families; a published assessment cannot change and only a manager takes it back with a reason code; marks, feedback and comments never in logs, events, audit metadata or notifications (`GradingNoTextLeakTest`); the notification names the school only | None (erasure and retention hooks: M21) |
| Digital library (M19, ships off): staff-made resources (a file or an http/https link, title, description, licence and the rights attestation), who they are shared with (grade, class, school, person, public), collections, curriculum tags; **no child's data** (students and guardians only read; nothing of their reading is recorded), but a rule can name one person | `library_resources`, `resource_access_rules`, `resource_collections*`, `resource_categories`, media purpose LIBRARY | The creator and `school.library.manage` of the school; everybody else only through a rule of a PUBLISHED resource, evaluated live by **one SQL predicate** (`LibraryVisibility`: lists, single reads, collections, the media policy, the curriculum policy and the report check cannot disagree; another school sees nothing; a custody-restricted, revoked or pending guardian, a former class member and a removed teacher lose access at once) | Files only READY (virus-scanned), images only as re-encoded variants, the original of a document or audio signed only where the licence and the owner allow downloading; no hosted video; links are plain http/https (no `javascript:`, `data:`, credentials), never fetched by the server; takedown by a manager or a moderation case (a copyright report hides it until decided, the original is kept as evidence); text never in audit, events or logs (`LibraryNoTextLeakTest`) | Deleted resources removed after the `LIBRARY_DELETED_RESOURCES` period (a placeholder policy, off until the governance switch); data-subject export and erasure hook (`LibraryDataSubject`) |
| Learning evidence (a student's result or attempt against a curriculum objective; M16a, off by default) | `learning_evidence` | Nobody through the API yet: M16a only writes it (`curriculum.LearningEvidence`); the read side (the student, linked guardians, the class's teachers; never classmates) arrives with M16b | Ids, a 0 to 1 score and times only (no text); one row per student, objective and source; written only while the school has the `curriculum` feature on; audit rows carry ids and the kind of source, never the score; `LearningEvidenceTest` | None; erasure hook not wired (M21) |
| School fee invoices, balances and discounts of a student (M31a) | `invoices`, `invoice_lines`, `invoice_installments`, `student_fee_assignments`, `fee_discounts`, `invoice_runs`, `invoice_run_exceptions` | Finance staff by `school.fees.read`; guardians with an ACTIVE, not custody-restricted link and `can_view_fees`; never teachers or students | Feature flag off by default; discount reasons are codes and stay with finance staff; notices carry no amount or name | None; erasure hook not wired (U-26) |
| Messages with or about students | `messages`, `message_edits`, `conversations` | Participants; guardians as read-only observers of an adult-student conversation; reviewers only through the audited, reason-bound review read | Student messaging off by default and never without safeguarding; no student directory; text never in events, notifications, pushes, audit | **None: nothing is purged** (Messaging_Rules open question 8) |
| Reports, moderation cases, safeguarding incidents | `content_reports`, `moderation_*`, `safeguarding_*` | Reporter identity: leads and platform moderators; incidents: school safeguarding leads and platform leads only (404 to all others) | Incident narratives and notes AES-256-GCM encrypted; text only in its own table; legal hold | Defaults 2 years (cases) and 7 years (incidents), **placeholders pending counsel** (`R__20_definitions.sql`) |
| Guardian links, consent records | `student_guardians`, `consent_records` | School staff with the permission; the guardian themself | Consent ledger blocks UPDATE in the database (DELETE is not blocked: T-61) | Consent decisions kept as a legal record; ended invitations lose their destination after the school's policy, links are revoked and lose their notes on an erasure (custody restrictions are kept) (M21a, switched off until the legal review) |
| Roster import files and rows | `import_jobs`, `import_job_rows`, storage | Importing administrators | Rows never in logs, audit or events | Purged 30 days after creation or 7 days after commit, whichever applies (`ImportMaintenance`, Runbook 13) |
| Offline sync operations | `sync_operations` | Server only | Ids and marks only | Payload and state purged after 30 days (`SyncRetention`) |
| Idempotency records | `idempotency_keys` | Server only | Keyed by user | 24 hours (`Idempotent`); they store the **response body of every create call**, which can contain a child's name |
| Notifications and push devices | `notifications`, `push_devices` | The recipient | Generic text; device tokens | Purged after the school's policy (M21a, placeholder 365 days, switched off until the legal review); exported and erased with the person |
| Audit log | `audit_logs` | Platform administrators (viewer, counts), school administrators for their school | Ids, codes, counts; phone and e-mail masked; no text | None; retention is a counsel decision (open) |
| Payments (M22a core; no school uses it yet) | `payments`, `payment_transactions`, `payment_webhook_events` | The payer; platform administrators through the reconciliation report (no payer column) | Ids, amounts, codes and references only: no payer name or phone, no child's name, no provider body; `payment_transactions` append-only | None yet (financial records: retention to be set with counsel, M21) |
| Analytics | `analytics_daily` | Platform administrators (all schools), school administrators (own school) | Aggregates only, no user columns (`AnalyticsSchemaTest`); no SDK in any app | 25 months |
| Phone offline cache | SQLite on the teacher's phone | The person holding the unlocked phone | Owner-scoped, wiped at sign-out; **not encrypted by the app** | Maximum age per kind; a roll older than 3 days is read-only |
| Backups | Encrypted objects in the backup bucket | Whoever holds the offline age private key | age encryption; restore drill documented | 14 days (Runbook 13): deleted data survives in backups until then |

### 5.2 Who can read children's data without a link to the child (the insider list)

| Role | What they can read | What limits them |
|---|---|---|
| Support agent (platform) | One account's status, memberships, devices, recent audit events, delivery status | Reason, time box, audit, no content |
| Platform moderator | Reported content and cases; tutors' identity documents of submitted verification requests (adults' data, no children's) | Case-bound, rate limited, audited, reporter identity rules; document reads audited (T-160) |
| Platform administrator | Everything the platform exposes cross-school: users by exact search, schools, audit viewer, analytics, health | Permissions, audit; **no MFA** (T-91) |
| School administrator | All data of their school, including staff and guardians' contact data | Per-permission; their actions are audited; cannot read incidents (404) or other schools |
| Safeguarding lead | Incidents of their school | Audited reads, conflict-of-interest 404, rate limit |
| Messaging reviewer | One conversation at a time, only when `admin_visible` or reported | Reason of 10 to 300 characters, 30 reads an hour, audit row |
| Operator with host access | Everything except safeguarding text (needs the key, which is in the same `.env`) | Policy only (T-94) |

### 5.3 Gaps in the children's-data picture

1. Export and erasure for a data subject exist for the modules with a hook (M21a: identity, guardians, consent, notifications, portfolio, governance) and are switched off until the legal review; the other modules are handled by hand (Runbook 13) until M21b registers their hooks.
2. Messages, audit rows, idempotency bodies, notifications, feed content, the support-session reason text and the phone cache have no retention or only a short technical one. Counsel decisions are open.
3. Encryption at rest is application-level for incidents only.
4. Analytics have no small-cell suppression; a school with a handful of students shows counts that are almost individual (Low).

---

## 6. Abuse cases

Each case lists what an abuser does, what stops them today, and what is left. Ratings are residual.

| ID | Abuse case | What stops it today (pointer) | Left over | Residual | Action |
|---|---|---|---|---|---|
| A-01 | **Credential stuffing and class-code guessing.** An attacker tries leaked passwords, or random class codes, from many addresses | Password: lock after 5 failures, 10 per identifier, 50 per address (T-20). Class code: 20 failures per address and 10 per code prefix per 15 minutes, 300 attempts of any kind per address (`AuthRateLimits.loginCodeAttempt`); every wrong, expired or revoked code and an inactive school is the same 400 `auth.invalid_code`; text codes have 31^10 (about 8.2e14, 49.5 bits) values and QR tokens 128 bits; codes are HMAC-hashed. With 100,000 live text codes a random guess succeeds with probability about 1.2e-10; at 1,000 addresses and 20 guesses per 15 minutes the expected time to the first hit is more than ten years. **Redis down:** the limits are off (T-50), the same guessing runs at network speed, the order of one hit in about three months at 1,000 requests a second, ignoring Cloudflare. **Secret unset:** one attacker locks all web students out (T-07) | Fail-open limits; code lifetime 365 days; printed sheets | Low (Med in the two failure modes) | U-50 |
| A-02 | **Account enumeration** (is this number registered? is this child here?) | T-22; invitation preview shows only school and the child's first name to a holder of the token (`InvitationPreview`) | Timing side channels were designed against (delivery after commit) but not measured | Low | pentest |
| A-03 | **IDOR across tenants or children** (change an id in a path) | T-60: 404 for objects the caller cannot see, 403 for missing permission; matrices; guardians never reach rosters or other children (`canViewRoster`) | 421 operations, convention-based coverage | **Med** | U-53, pentest |
| A-04 | **Privilege escalation through role assignment**, or by editing someone else's membership | T-23; the last administrator is protected; teachers and students are not role assignments but membership rows managed through the people module | Not reviewed hand-by-hand against DB design 5 (M15 step 2) | Low | M15 step 2 |
| A-05 | **Insider misuse by a support agent** | T-90 | Free-text reason; no approval by a second person | Low | none |
| A-06 | **Insider misuse by a school administrator** (reads staff and family contact data, exports, changes consent or settings) | Per-permission checks; CSV exports audited and rate limited; consent ledger is append-only except DELETE (T-61); settings that a rule forbids are refused by `SettingChangeGuard` beans (`SafeguardingSettingsGuard`); incidents invisible (404) | A school administrator may mark consent, link guardians and read everything in the school by design | Med | policy, audit review |
| A-07 | **Insider misuse by a teacher** (contact a child outside the rules, read other classes) | Messaging policy, live eligibility, safeguarding floor with guardians as observers, student messaging off by default, no student directory, report and block (T-120 below); class access through `ClassAccess` | A teacher may still write to a child inside the rules; guardians and reviewers are the check | Low | none |
| A-08 | **Content abuse** (bullying, explicit or unsafe content, doxxing, spam) | One reporting dialog to a moderation queue, rate limits, hold and hide without destroying evidence, platform moderators, emergency information shown to children (`BT/moderation/ReportingTest.java`, `CaseWorkflowTest.java`); announcements are plain text, student contributions always wait for a teacher and guardian contributions wait unless the school switches that off (`BE/feed/application/ContributionService.java`) | No automatic content scanning of text or images; moderation is human | Med | owner policy |
| A-09 | **Scraping** (bulk read of public or semi-public data) | Almost nothing is public: the public endpoints are `/meta`, one policy read, emergency info (rate limited per address), the invitation preview and sign-in; keyset pagination capped at 100; per-endpoint limits on search-like reads | No generic per-user read rate limit; Cloudflare rate limits are an owner setting (Runbook 9.5, to verify) | Low | U-58 |
| A-10 | **DoS on expensive endpoints** (CSV reports, imports, sync with 1,000 operations, uploads, WebSocket) | Report rows capped and rate limited, imports asynchronous, sync request size and rate limits, 120 upload tickets per hour, ticket limits, body caps in Caddy | Limits fail open without Redis (T-50); not load tested (M15 step 3); the idempotency filter buffers request bodies | Med | U-50, M15 load test |
| A-11 | **SSRF and URL handling** | The API has no outbound fetch of user-supplied URLs (translation and SMS adapters get text, not URLs; the only HTTP client is the fixed Expo endpoint). The web has two server-side fetches of non-fixed targets: the BFF upstream path (allowlisted, T-04) and the upload proxy (T-05). Media is only ever fetched by a signed URL the API created. Users' links in text are rendered, never fetched (no link-preview feature) | A future adapter or link preview needs its own review | Low | note in `CLAUDE.md` if added |
| A-12 | **Supply chain** | T-100 to T-103 | Maven has no dependency lock or checksum verification; actions in existing workflows use major tags; base images unpinned; no signing | Med | U-57 |
| A-13 | **Parent-code and invitation abuse** (guess a printed code, farm invitations) | Parent codes: rate limits per client address and code, HMAC storage, single use, revocable (`BE/guardians/application/InvitationRateLimits.java`; `BT/guardians/ParentCodeTest.java`); invitations 3 per destination and 20 per address per hour; accepting only creates a PENDING link | PENDING links depend on the school reading them carefully | Low | none |
| A-14 | **QR check-in fraud** (photograph a rotating code and send it to a classmate; copy a card) | T-140 to T-145 below: one accepted check-in per student per session, lock window, teacher live list and correction, SUSPECTED_COPY flag, `REJECTED_*` answers; the spec names the known limits | Remote check-in with a shared photo remains possible within the window; the school administrator is not notified of SUSPECTED_COPY (U-38) | Low | U-38 |
| A-15 | **Support or password-reset social engineering** (talk a person at the school into issuing a code or linking a guardian) | Class codes are issued only to teachers of the class and managers; guardian links need a school decision; custody restriction | A human process; training material is part of M15 step 6 | Med | training |
| A-16 | **Report abuse** (false reports to silence or harass a teacher or child) | Rate limits (20 a day, 10 for students), reports do not remove content by themselves, reporter identity restricted, generic thank-you answer | Moderators must judge | Low | none |
| A-17 | **Lost-device abuse** (a teacher's phone, a shared family phone) | T-30, T-31, T-32 | Unencrypted SQLite, no app lock | Med | U-55 |

Additional messaging threats (referenced as T-120 to T-125 in A-07):

| ID | Cat. | Threat | Existing mitigation and pointer | Residual |
|---|---|---|---|---|
| T-120 | E | An adult contacts a child outside the rules (grooming) | Every read and write passes `MessagingPolicy` and the live SQL of `Eligibility`; a membership row grants nothing; the safeguarding floor adds guardians as observers or makes the conversation `admin_visible`; student messaging is off by default; no student directory; blocks; refusals are the generic `messaging.not_allowed` (`docs/Messaging_Rules.md` R1 to R5; `BT/messaging/MessagingPolicyMatrixTest.java`, `SafeguardingFloorTest.java`, `StudentMessagingTest.java`, `BlockTest.java`) | Low |
| T-121 | I | Message text exposed | Plain text in `messages`; never in events, notifications, pushes, audit or logs (`NoTextLeakTest`); no end-to-end encryption by design (moderation needs it); **no retention** | Med |
| T-122 | E | A reviewer reads more than needed | Reviewers are never members; reads need a reason (10 to 300 characters), are rate limited (30 an hour) and write an audit row with the reason (`BE/messaging/application/ReviewService.java`; `BT/messaging/ReviewTest.java`). The reason is free text in the audit log (open question 6) | Low |
| T-123 | S | Impersonation by display name | People are identified by member id, guardians as role labels, no phone, e-mail, date of birth or username ever | Low |
| T-124 | D | Message floods | Per-user rate limits in `MessageService` (fail open without Redis) | Low |
| T-125 | I | Contact details exchanged in text | Links are rendered only if http or https; the platform does not read text | Low |

Additional safeguarding and reporting threats:

| ID | Cat. | Threat | Existing mitigation and pointer | Residual |
|---|---|---|---|---|
| T-130 | I | Reporter identity or report text leaks | Identity only to leads and platform moderators (`reporterIdentityVisible`), report text only in its own table, never in events, logs, audit or list endpoints (`BT/safeguarding/NoTextLeakTest.java`, `BT/moderation/ReportingTest.java`) | Low |
| T-131 | I | Incident text read by an operator | AES-GCM envelope per record with the record as additional authenticated data (`IncidentCipher`); a key id for rotation; key only in the environment; deployed profiles refuse the repository keys; the key is on the same host as the database | Low |
| T-132 | E | A lead reads an incident about themself or their own child | `IncidentAccess.conflicted` answers 404 | Low |
| T-133 | I | Held evidence stays forever | A hold stops purges; `moderation_case_id` is never cleared by the owners' retention jobs yet (U-27) | Med (privacy) |

QR check-in credentials:

| ID | Cat. | Threat | Existing mitigation and pointer | Residual |
|---|---|---|---|---|
| T-140 | S | Forged or copied card | 128 random bits, only `HMAC(pepper, token)` stored under an active key id (old keys still verify, re-hashed on first scan), one live credential per person, revocation with a reason, `SUSPECTED_COPY` flag (`BE/attendance/application/AttendanceKeys.java`, `CredentialService.java`; `BT/attendance/StaticScanApiTest.java`, `AttendanceCredentialApiTest.java`) | Low |
| T-141 | T | Replay or double scan | One write path (`RollService.markFromCheckin`), school-local date, lock window with no override, PRESENT or LATE only, never overwrites, append-only ledger (`BE/attendance/application/CheckinLedger.java`; `BT/attendance/RotatingQrApiTest.java`) | Low |
| T-142 | I | Token appears in a log, audit row, event or error | Redacting `toString`, the sync ledger strips the token, issue answers `Cache-Control: no-store` and is never `@Idempotent`; canary `BT/attendance/CheckinNoSecretLeakTest.java` | Low |
| T-143 | I | Location tracking | No latitude, longitude, address or network column exists (D38; schema test) | Low |
| T-144 | I | A scan reveals whether a token belongs to another school | Unknown, malformed, expired and other-school tokens are the same `REJECTED_INVALID` | Low |
| T-145 | D | Scan floods | Per-user, per-session rate limits (`CheckinService`: `attendance-scan`, `attendance-checkin`, `attendance-checkin-session`) | Low |

Payment core (M22a, trust boundary TB13; added 2 December 2026). Only the simulated provider exists; the real adapter (M22b) adds its own rows when it is built. Rules: `BE/payments/README.md`.

| ID | Cat. | Threat | Existing mitigation and pointer | Residual |
|---|---|---|---|---|
| T-150 | S, T | A forged or tampered webhook marks a payment paid | The webhook is only a doorbell: its status and amount are never read. The adapter verifies the signature first, in constant time (`MessageDigest.isEqual`), before parsing; nothing is stored before it (`BE/payments/application/PaymentWebhooks.java`, `BE/payments/infrastructure/SimulatedPaymentProvider.java`). Success needs the provider's own status query, made by the server, to report SUCCEEDED for our merchant reference with the exact amount and currency (`BE/payments/domain/PaymentMatch.java`); a database CHECK refuses SUCCEEDED without verification (`ck_payments_success_verified`). Tests `BT/payments/PaymentWebhookTest.java`, `BT/payments/domain/PaymentMatchTest.java` | Low |
| T-151 | T, R | A replayed webhook or parallel duplicates apply an outcome twice | Once per (provider, event id) (unique key; a PROCESSED or IGNORED event is answered 200 with no effect); signed timestamps older or newer than 5 minutes are refused; the outcome is applied under a row lock after re-reading the payment, so SUCCEEDED, its audit row and the `PaymentSucceeded` event happen once (`PaymentVerifier`); `PaymentWebhookTest` (replay, stale, eight parallel deliveries plus a confirm) | Low |
| T-152 | T | A success for another amount, currency or payment is accepted | A provider answer that does not match exactly is a MISMATCH: never success, never automatic failure, sticky until a person decides; audited (`payment.mismatch`); the payer sees that a person checks it (`PaymentWebhookTest`) | Low |
| T-153 | S | The client or the redirect claims success | No endpoint takes a status or an amount from a client; the amount comes from the payable's owner (`PayableSource`); the payer's return only triggers the server's status query (`POST /payments/{id}/confirm`); `PaymentFlowApiTest` | Low |
| T-154 | D | Webhook floods or large bodies | Per provider and client address limit that fails closed (`payment-webhook-ip`); the body is read up to 64 KiB, larger is 413 before the signature is computed; unknown providers 404; a provider outage answers 503 so the provider retries, and the status poller asks about every open payment anyway (`PaymentStatusPoller`) | Low |
| T-155 | I | Webhook bodies, signatures, checkout links or provider keys leak into logs, audit, events or tables | Bodies are never stored (the event keeps the normalized notice), exceptions carry codes only, records that hold a secret redact `toString`, checkout links are dropped when a payment ends; canary `BT/payments/PaymentNoSecretLeakTest.java` | Low |
| T-156 | E | The simulated provider (it confirms payments without money) runs in a deployed environment | Three guards: the adapter bean exists only in the `local` and `test` profiles and only when switched on; the provider registry refuses a simulated adapter outside them; `DeploymentConfigValidator` refuses the switch in every other profile, a bare `docker run` included (`BT/payments/application/SimulatedProviderNeverDeployedTest.java`, `BT/system/startup/DeploymentConfigValidatorTest.java`) | Low |
| T-157 | E, I | Somebody pays for, reads or confirms another person's payment | The payable's owner decides who may pay (404 otherwise, the same as "does not exist"); a payment is visible and confirmable by its payer only (404 for everybody else); one live attempt per payable; the reconciliation report is for platform administrators only (`platform.payments.read`), audited, rate limited, without payer data; `AuthorizationMatrixTest` payment cases | Low |

Student numbers, ID cards and the transferred status (M35, backend; ships off; added 2 December 2026). Rules: `BE/idcards/README.md`, `BE/people/package-info.java`.

| ID | Cat. | Threat | Existing mitigation and pointer | Residual |
|---|---|---|---|---|
| T-200 | S, E | The student number is used as a credential, or guessed from a card | The QR of a card is the M7e attendance credential: 128 random bits, only its keyed hash stored, **never derived from the number or the card number**; the number is an identifier shown on the card, no endpoint takes a number (every call addresses a student by UUID); a number is allocated from a counter and carries a Luhn digit only to catch typos (`BT/idcards/IdCardApiTest.java`, `BT/people/StudentNumberApiTest.java`) | Low |
| T-201 | I | The card's QR token leaks (log, audit, event, list, cache, idempotency store) | Returned once by the issue and the batch endpoint with `Cache-Control: no-store`; those calls are not `@Idempotent`; lists and the guardian's and student's own views never carry it (a digital card shows state, not a QR); redacting `toString` on every record that holds one; canary `BT/idcards/IdCardApiTest.java#theQrTokenIsNeverInTheAuditLogTheEventsTheNotificationsOrAnyList` | Low |
| T-202 | E, I | Another family, a scanning teacher or another school reads a card or its photo | `/me/id-cards` returns the caller's own cards; `/me/children/{id}/id-cards` only for an ACTIVE, not custody-restricted guardian (404 otherwise); the photo (purpose `ID_PHOTO`) is read through its card only (student, active guardians, `school.idcards.manage`), signed variants only, never an original; a scanner sees first name and avatar only (`BT/idcards/IdCardPhotoTest.java`, matrix cases) | Low |
| T-203 | I | A card photo reaches the feed or another object | `ID_PHOTO` media is attached only by the card module; the feed, stories, portfolio, avatars and messages call `requireAttachable` with their own purpose, which refuses it (`IdCardPhotoTest#aCardPhotoNeverEntersTheFeedOrAnyOtherObject`); the media-publication consent rule would apply if a photo were ever shown outside the card, which no endpoint does | Low |
| T-204 | E | A lost, copied or kept card still works | One live card and one live credential per person; reissue and revoke end the card and its credential in one transaction (the scanner then answers REJECTED_REVOKED and logs it); expiry is the credential's own `expires_at`; a withdrawn or transferred student's cards and credential end in the transaction of the status change (`people.StudentDeparture`), a leaving staff member's after commit | Low |
| T-205 | E | A teacher, a student or another school marks a child transferred, or reads the status of another school's child | `school.students.manage` only (403 for members, 404 otherwise, another school's administrator gets `student.not_found`); one transaction; audited with ids, the date and counts; the destination is never recorded (D39) (`BT/people/StudentTransferApiTest.java`, matrix cases) | Low |
| T-206 | I | The transferred status or its notification discloses where a child went or why | No destination, reason, request or package exists in the model; the guardian notification is generic (the school's name only, never the child's name, the date or the word "transferred"); the guardian's child list shows status and the day the child left, nothing else of that school | Low |
| T-207 | D | A batch issue or a bulk numbering run floods the database or hands out tokens in bulk | At most 500 students per batch and 5,000 per numbering call, behind the manager permission and the feature flag, audited with counts; numbering runs under a school-wide advisory lock and a locked counter row; the batch answer is the only place the tokens exist | Low |
| T-208 | T | Two admissions or two runs get the same student number | The counter row is locked inside the admission transaction (a rolled-back admission gives the number back), a typed or imported number that collides is skipped, and the unique index `ux_school_student_number` is the final guard (`StudentNumberApiTest#concurrentAdmissionsNeverProduceADuplicateOrAGap`) | Low |

Curriculum editor, adoption and mastery (M16b; added 2 December 2026). Platform reference data (no children's data) is edited by platform administrators; the school-side endpoints read and write children's learning data and ship off behind the `curriculum` feature.

| ID | Cat. | Threat | Existing mitigation and pointer | Residual |
|---|---|---|---|---|
| T-210 | T, E | A syllabus is edited under tags, evidence or mastery that already point at it, or by someone other than a platform administrator | Every editor endpoint needs `platform.curriculum.manage` (platform administrators only); only a DRAFT version's content can change (409 `curriculum.version_not_editable` otherwise, the version row is locked for the change), an ACTIVE one changes by cloning into a new draft; every change is audited with ids and kinds, never the text; `CurriculumEditorApiTest`, `AuthorizationMatrixTest` | Low |
| T-211 | T, D | A malicious or broken CSV corrupts a version or exhausts the server | At most 10 MB and 100000 rows, UTF-8 only, parsed with a bounded reader; the whole file is validated first and one problem writes nothing (one transaction); the import is idempotent by code and never deletes; only a DRAFT takes it; row problems are codes, no file text is kept (only its SHA-256 and the counts); `CurriculumImportApiTest`, `ImportDomainTest` | Low |
| T-212 | S, E | A teacher, an administrator, a guardian or a student records or changes mastery for a child they do not teach | One write path (`Mastery.record`): an ACTIVE LEAD, CO_TEACHER or SUBJECT_TEACHER of that subject of an active class the student is an ACTIVE member of, and the school subject is mapped to the objective's subject (assistants, administrators, other teachers and former teachers are refused with the same 403 `curriculum.mastery_denied`, so no one learns which students exist); `MasteryApiTest`, `AuthorizationMatrixTest` | Low |
| T-213 | I | A classmate, another child's guardian, an administrator or another school reads a child's evidence or mastery | One read rule (`Mastery.viewerOf`): the student, their ACTIVE class teachers, their guardians (`GuardianAccess`, `view_academics`); everybody else gets 404 `curriculum.student_not_found`, the same as for an unknown student; the feature switch is revealed only to those who may read; the basis note and the deciding teacher are given to staff only; staff and guardian reads are audited; `MasteryApiTest` | Low (administrators have no read: an owner decision, B3) |
| T-214 | I | Mastery notes or levels leak through audit rows, exports, events or logs | Audit rows carry ids only (never the level or the note); the export holds level, time and objective of the person's own records and never the note; there are no events and no notifications; `MasteryApiTest#auditRowsNameTheStudentAndTheObjectiveNeverTheLevelOrTheNote`, `CurriculumGovernanceTest` | Low |
| T-215 | I | A school adopts or maps to another country's or an unpublished version | A school may adopt only an ACTIVE version of an education system available to it (its own, else international or of its country; read from the data, no country literal): a draft, a retired version and a foreign system look like an unknown id (404); a mapping needs a currently followed adoption; `CurriculumAdoptionApiTest` | Low |

---

## 7. Top risks, ranked

Ranking combines impact on children's data, likelihood and how cheap the fix is. "Tracked as" points to the Part C item created by this milestone (section 10).

| Rank | Risk | Residual | Why it ranks here | Tracked as |
|---|---|---|---|---|
| 1 | **No second factor for platform administrators, support agents, school administrators and safeguarding leads** (T-21, T-91); sign-in is an SMS or e-mail code, and the SMS provider is not even chosen | High | One takeover reaches many schools, locks, role grants, support views and the audit viewer; ASVS 4.3.1 (administrative interfaces use MFA) is a level 1 requirement | U-51 |
| 2 | **Tenant isolation and authorization rest on convention** across 421 operations: 53 `@PreAuthorize`, no completeness test, no row-level security (T-60) | High impact, Med likelihood | One forgotten check is a cross-school IDOR; the matrix test only covers the endpoints someone listed | U-53; penetration test (M15) |
| 3 | **A single database role** can rewrite audit rows, points, messages and consent (DELETE), drop triggers and run DDL (T-61, T-66) | Med | A compromised API process or an injection bug has no second wall; the "append-only" statements in the docs are partly true | U-52 |
| 4 | **No Content-Security-Policy** on the web app (T-01) | Med | The only containment for an escaping bug; the BFF cookies ride with injected requests | U-49 |
| 5 | **Rate limits fail open when Redis is down**, including class-code sign-in; an unready API still receives traffic; web sign-ins share one bucket when the forwarded-address secret is unset (T-07, T-50, A-01) | Med | Turns the main online guessing defence off exactly when the platform is degraded; no test covers an outage | U-50 |
| 6 | **Children's data on phones is not encrypted by the app** and the backup behaviour is unverified (T-31) | Med | A lost teacher phone exposes names and attendance of whole classes | U-55 |
| 7 | **Retention and data-subject rights are missing** for messages, audit, idempotency bodies, held evidence and the phone cache; no export or erasure (section 5) | Med (legal) | The pilot makes the platform a processor of children's data under a law that is not yet reviewed with counsel | U-59, M21 |
| 8 | **Nothing was ever run on a real deployment** (no Cloudflare, VM, bucket, ClamAV, TLS settings): encryption at rest, HSTS, bucket policy, WAF rules and database TLS are all "to verify" (T-44, T-62, T-65) | Med (unverified) | Controls that only exist on paper | U-24, U-58 |
| 9 | **Password policy below ASVS** (10 characters, no breached-password check) and no notice after a change of credential (T-20, T-26) | Low | Passwords are API-only today; the gap grows when a web password screen is built (U-28) | U-54 |
| 10 | **Supply chain**: unpinned base images and first-party actions, no `CODEOWNERS`, no signed images, open dependency findings (`npm audit`: `cross-spawn` critical in the Windows-only code path of build tooling, `minimatch`) (T-100, T-101) | Med | Dependabot and the new scanners help; the pipeline is the shortest path to production | U-56, U-57 |

---

## 8. Documented controls that are missing or weaker in the code

Found while verifying pointers. None is a new vulnerability by itself; each is a statement in a document that a reader would take as stronger than the code. Each has a row in section 10.

| # | Where it is written | What the code does | Consequence | Item |
|---|---|---|---|---|
| 1 | `CLAUDE.md` (Backend, consent): "`consent_records` is append-only" | `V5_02__consent.sql` creates `before update` only; DELETE is allowed. `BT/consent/ConsentTest.java` tests the UPDATE only | A deleted consent row would silently turn into UNKNOWN (which counts as no) or, worse, remove a withdrawal | U-52 |
| 2 | `CLAUDE.md`: "`point_transactions` is append-only"; the audit log is called append-only | No database protection on `point_transactions` or `audit_logs` (the `V1_07` header says so); single database role | Integrity depends on the application and the operator | U-52 |
| 3 | `docs/ops/Runbook.md` section 12: "Redis down: the API is unready by design" | Readiness includes Redis, but only the container health check reacts; Caddy sends traffic to the API regardless; the limiter fails open | The platform serves requests without rate limits during a Redis outage | U-50 |
| 4 | `BE/system/RateLimiter.java`: "sign-in must keep working, and the database-side limits (OTP attempts, password lockout) still apply" | True for OTP verification and password lock; **false for the class-code sign-in**, which has no database-side limit | Class-code guessing is unlimited without Redis | U-50 |
| 5 | `RES/application-deployed.yaml` comment: "set `SERVER_FORWARD_HEADERS_STRATEGY=framework`" | The compose file sets `native` (`INFRA/docker-compose.yml`) | Both work behind Caddy; the comment and the file disagree; `native` trusts Tomcat's default internal-proxy ranges | U-58 |
| 6 | Spec section 131: "encrypt data in transit and at rest" | Only incidents are encrypted by the application; transit encryption inside the Docker network (Redis, database, ClamAV, API) is plain unless the operator configures it | The statement depends on the host | U-58 |
| 7 | `docs/Implementation_Plan.md` C: two different rows are both called U-46 (mobile low data; release-gate analytics) | n/a | Ambiguous references | note in section 10 |
| 8 | M15 step 2 asks for the role by endpoint matrix to be "generated from `AuthorizationMatrixTest`" | The matrix test is a list of hand-written cases (202 `Case` entries); no generator exists | The audit matrix has to be built; coverage of the 421 operations is unknown | U-53 |
| 9 | The M15a brief says images are published only once configured | `images.yml` publishes to GHCR on every push to `main` with the repository token; only the deploy workflows are gated | None security-wise; noted so the image scan is not mistaken for a gate | none |

---

## 9. Open questions for the owner

1. **Multi-factor authentication for privileged accounts (U-51).** Is a time-based one-time password (authenticator app) acceptable for platform staff, school administrators and safeguarding leads, or is a security key required? Should it be mandatory before the pilot?
2. **Who may be a platform administrator or support agent, and how many?** Two named people with MFA and a written joint-control rule, or more?
3. **Retention periods and a data-subject procedure** (counsel): messages, audit log, feed posts, notifications, phone caches, idempotency records, held evidence. Defaults in the code (2 and 7 years for moderation and incidents) are placeholders.
4. **Class-code lifetime.** 365 days by default and up to 730 means a lost printed sheet is a live credential for a year. Shorter (for example one term) with a one-click class reissue?
5. **Translation provider.** Will any provider be used for children's text? If yes: which, where does it process data, who signs the data-processing agreement?
6. **Database privileges.** Accept a two-role design (migration owner and a limited runtime role) with the runtime role unable to alter history tables? It needs a small, careful migration and a deployment change.
7. **Content scanning.** Should photos and text be scanned automatically for unsafe content (cost, privacy, a third party), or stay human-moderated?
8. **Penetration test.** Who performs it, when (after staging is up, U-24), and who accepts residual findings in writing? Budget and scope: `docs/security/Pentest_Brief.md`.
9. **Cloudflare plan and rules.** Are the WAF and rate-limit rules of Runbook 9 going to be applied, and does the plan allow Access in front of `/platform` and staging?
10. **Phone data at rest.** Is encrypting the offline cache (a native SQLite build or per-field sealing) acceptable in effort and performance, or is "device encryption plus a short maximum age" the accepted position?
11. **Repository visibility and branch protection.** The repository is private on the free plan: GitHub Advanced Security (CodeQL, dependency review, code scanning) is not available, and **branch protection and required checks are not enforced** (U-60). Upgrade, or accept that merges rely on agreement? If the repository is ever made public, see "Re-check if the repository becomes public" in section 11.
12. **Security contact.** Fill the placeholder in `SECURITY.md` and decide who reads reports.

---

## 10. Recommended actions and where they are tracked

The new Part C items (`docs/Implementation_Plan.md`, section C2 "Pre-pilot" and C3). "Pre-pilot" blocks M15 as the plan defines it; the owner can accept a risk in writing instead.

| Item | Change | Severity | When |
|---|---|---|---|
| U-49 | Web: add a Content-Security-Policy (nonce-based, report-only first), turn off `X-Powered-By`, set HSTS where the app serves it, verify the headers behind Cloudflare | Med | Pre-pilot |
| U-50 | Rate limits and Redis: fail closed (or a small in-process fallback limiter) for class-code sign-in, OTP request and verify, password; make `SCHOOL_WEB_FORWARDED_IP_SECRET` mandatory in `prod`; route traffic only to a ready API; test the outage | Med | Pre-pilot |
| U-51 | Multi-factor authentication or step-up for platform staff, school administrators and safeguarding leads; notifications after a change of credential; optional Cloudflare Access in front of `/platform`; move the platform user search from a query string to a POST | High | Pre-pilot |
| U-52 | Database integrity: block DELETE on `consent_records`; protect `audit_logs`, `point_transactions` (and decide for `messages`); a migration role separate from the runtime role; move the purge bypass out of reach of the runtime role | Med | Pre-pilot (the roles) / Later |
| U-53 | Authorization completeness: a test that lists every handler method and fails unless it has a permission check or an entry in a reviewed list; generate the role by endpoint matrix (M15 step 2) | High (impact) | Pre-pilot |
| U-54 | Password policy: 12 characters minimum, breached-password check, strength guidance; student initial passwords | Low | Before a web password screen |
| U-55 | Phone: decide on encrypting the SQLite cache, set the Android and iOS backup flags, an optional app lock, decide on certificate pinning, check the custom scheme | Med | Pre-pilot (decision) |
| U-56 | Dependencies: act on the first reports of `npm audit`, Trivy and dependency review (today `cross-spawn` critical and `minimatch` moderate through the Expo and ESLint tooling), set a response time per severity | Med | Now |
| U-60 | Branch protection and CI minutes: the repository is private on the free plan, so required checks and review rules are not enforced and Advanced Security is unavailable; owner to upgrade to GitHub Pro (or a team plan) or accept in writing | Med | Pre-pilot (owner decision) |
| U-57 | Supply chain: `CODEOWNERS` for `.github`, `infra` and the security configuration; pin base images by digest; decide on pinning first-party actions by SHA; sign images and verify at deploy; a Maven dependency lock or checksum policy | Med | Pre-pilot / Later |
| U-58 | Deployment verification (needs a real environment): disk encryption, bucket policy and CORS, database and Redis TLS, HSTS and TLS settings, WAF rules, `SERVER_FORWARD_HEADERS_STRATEGY` comment, request-body limits, Redis ticket value, secrets handling | Med | With U-24 |
| U-59 | Children's-data retention and rights: a schedule for messages, audit, idempotency bodies, notifications, held evidence, phone cache; small-cell rule for analytics; export and erasure (M21) | Med (legal) | Pre-pilot (schedule); M21 |

Two rows of the plan are both called U-46 (section 8, item 7); this milestone did not renumber them.

---

## 11. How this document was verified, and its limits

**Verified by opening the file**: every pointer in the tables. The main checks: the security configuration, the rate limiter and its callers (`grep` for `consumeStrict` finds three uses, all platform-admin), the token service, the JWT configuration, the startup validator, the forwarded-address filter and its web counterpart, the BFF and its helpers, every Route Handler for `guardOrigin`, the media upload and scan pipeline, the incident cipher and access class, the support-session service, the realtime ticket service, the migrations for triggers (`grep -i "create trigger"` lists ten triggers: eight append-only guards, the consent UPDATE guard and the country-enable guard), the deployment compose file, the Caddyfile and the workflows. OpenAPI was read to count operations (421, of which 12 have no security requirement).

**Run locally**: `gitleaks` v8.30.1 over the full history of a clone (202 commits) and over the working tree: 23 findings before the allowlist, all `generic-api-key` in test fixtures and the development profile; none after. `npm audit --omit=dev --package-lock-only`: four findings (one critical in `cross-spawn`, three moderate in `minimatch` and the Expo tooling).

**Not verified**: the GitHub workflows have never run (they were checked for YAML syntax only); no environment exists; no browser or device was used; Spring Security's default response headers are described from its documented behaviour, and no test in the repository asserts them; ClamAV, Cloudflare and the storage provider were not exercised; the number of authorization gaps (if any) is unknown by construction (that is T-60).

**Out of scope of this version**: payments and school fees beyond the provider-neutral core of M22a (which has its own rows, T-150 to T-157, and boundary TB13; the real provider adapter M22b and M31 add theirs), tutors (M25 to M27), the AI assistant, assignments, assessments, the library and the other curriculum consumers (M17 to M42; the curriculum itself, M16, has its own rows, T-158 to T-163). Each needs its own threat-model section when built; M22, M31b and M31c and M27 are marked **Opus** in the plan for that reason.

**Re-check if the repository becomes public** (it is private now): the history for secrets and personal data (gitleaks over everything, plus a look at `docs/`, `infra/`, fixtures and the dev-only credentials in `application-local.yaml`); whether this directory, which lists known weaknesses, should be published before they are fixed; the `SECURITY.md` contact and private vulnerability reporting; branch protection; and the first dependency-review and CodeQL results.

**When to update**: at every milestone that adds an endpoint family, a third party, a new kind of credential or a new kind of children's data; after the penetration test; after the first deployment. The definition of done in the plan (A4) should gain a line for it (done in this change).
