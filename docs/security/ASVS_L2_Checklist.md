# OWASP ASVS 4.0.3, level 2 checklist

> **Status note (1 December 2026):** this document was written in M15a, before M15c (web and edge hardening) and M15d (backend hardening) were merged. Findings about the Content-Security-Policy and security headers (T-01, T-09, U-49) and about rate limits failing open without Redis (T-50, U-50) were mitigated by those slices; re-check every row marked *Not met* or *Partly* against `main` before relying on it.

> **U-51 (17 December 2026):** the second factor for privileged accounts changed rows 2.2.2, 2.2.3, 2.3.2, 2.5.5 to 2.5.7, 2.7.1, 2.8.1 to 2.8.5, 3.7.1, 4.3.1 and 8.3.1 and the counts below (docs/as-built/U-51.md).

*Version 1, 1 December 2026 (M15a). Standard: OWASP Application Security Verification Standard 4.0.3, requirements of level 1 and level 2. Level 3 only requirements are left out. Companion documents: `docs/security/Threat_Model.md`, `docs/security/Pentest_Brief.md`.*

This is a **self-assessment from the code and the tests**, made conservatively. A requirement is marked **Met** only when the control (or the test) was opened and found as described; the pointer is in the last column. Requirement texts are short paraphrases: chapter and number identify the original. Nothing here replaces the external penetration test (M15 step 1), which must confirm every **Met** that depends on authorization and every item marked **To verify**.

| Mark | Meaning |
|---|---|
| **Met** | The control exists and was found, with a pointer |
| **Partly** | Part of the requirement is met; the note says what is missing |
| **Not met** | The control does not exist (a Part C item exists for it) |
| **Not applicable** | The requirement does not apply; the reason is given |
| **To verify** | Needs the penetration test, a deployment, or evidence not in the repository |

Pointer abbreviations: `BE/` = `apps/backend/src/main/java/com/nemaz/school/`, `BT/` = `apps/backend/src/test/java/com/nemaz/school/`, `RES/` = `apps/backend/src/main/resources/`, `WEB/` = `apps/web/`, `MOB/` = `apps/mobile/src/`, `INFRA/` = `infra/deploy/`. `T-nn` and `A-nn` are threat and abuse-case ids of the threat model; `U-nn` are Part C items of `docs/Implementation_Plan.md`.

## Summary

| Chapter | Met | Partly | Not met | Not applicable | To verify | Total |
|---|---:|---:|---:|---:|---:|---:|
| V1 Architecture, design and threat modelling | 18 | 19 | 1 | 0 | 1 | 39 |
| V2 Authentication | 24 | 9 | 6 | 12 | 1 | 52 |
| V3 Session management | 14 | 2 | 1 | 1 | 0 | 18 |
| V4 Access control | 6 | 3 | 0 | 0 | 0 | 9 |
| V5 Validation, sanitisation and encoding | 18 | 1 | 0 | 6 | 5 | 30 |
| V6 Stored cryptography | 6 | 4 | 2 | 1 | 0 | 13 |
| V7 Error handling and logging | 7 | 4 | 0 | 0 | 1 | 12 |
| V8 Data protection | 4 | 12 | 0 | 0 | 1 | 17 |
| V9 Communications | 1 | 2 | 0 | 0 | 5 | 8 |
| V10 Malicious code | 2 | 0 | 0 | 1 | 2 | 5 |
| V11 Business logic | 4 | 3 | 1 | 0 | 0 | 8 |
| V12 Files and resources | 9 | 4 | 0 | 1 | 1 | 15 |
| V13 API and web service | 3 | 3 | 0 | 4 | 3 | 13 |
| V14 Configuration | 11 | 6 | 3 | 2 | 2 | 24 |
| **All** | **127** | **72** | **14** | **28** | **22** | **263** |

Of 235 applicable requirements, 127 are met (54 percent). The **Not met** rows are the ones to read first:

| Requirement | Not met | Item |
|---|---|---|
| 1.6.2 | Secrets protected with key vaults or API-based alternatives | U-58 |
| 2.1.1 | Passwords at least 12 characters | U-54 |
| 2.1.7 | New passwords are checked against breached or common passwords | U-54 |
| 2.2.2 | SMS and e-mail only as a secondary factor, not the primary authenticator | U-08, U-51 |
| 2.3.2 | Subscriber-provided authenticators (FIDO, U2F) are supported | U-51 |
| 2.3.3 | Renewal instructions are sent before time-bound authenticators expire | see note |
| 2.4.5 | An extra secret-salt (pepper) iteration is applied | U-54 |
| 3.4.4 | Cookies use the `__Host-` prefix | U-49 |
| 6.4.1 | A secrets-management solution (vault) is used | U-58 |
| 6.4.2 | Key material is not exposed to the application | U-58 |
| 8.3.2 | Users can remove or export their data | U-59 |
| 11.1.8 | Alerting is configurable for automated attacks | U-45 |
| 14.2.6 | Third-party libraries are sandboxed or encapsulated | U-57 |
| 14.4.2 | API responses carry `Content-Disposition: attachment; filename="api.json"` | see note |
| 14.4.3 | A Content-Security-Policy mitigates XSS | U-49 |

The three that matter most for a platform of children's data: **4.3.1** (administrative interfaces without multi-factor authentication), **14.4.3** (no Content-Security-Policy), **2.2.2** and **2.7.1** (SMS or e-mail codes are the primary authenticator).

---

## V1 Architecture, design and threat modelling

Met 18, Partly 19, Not met 1, Not applicable 0, To verify 1.

| # | Requirement | Mark | Evidence, reason or gap |
|---|---|---|---|
| 1.1.1 | Secure software development lifecycle | Partly | `CLAUDE.md`, Plan A3 and A4 (definition of done), required checks `js`, `backend`, `migrations`, owner approval of every merge; no formal secure-coding training or review checklist beyond these |
| 1.1.2 | Threat modelling for every design change | Partly | First model written in M15a (`docs/security/Threat_Model.md`); the plan's definition of done now asks for an update per milestone; not yet practised on each change |
| 1.1.3 | User stories carry security constraints | Met | `docs/Education_Platform.md` section 134 lists a **Security** line per capability; Plan A4 item 3 requires allow/deny tests per role; rule books name a test per rule |
| 1.1.4 | Trust boundaries, components and data flows documented | Met | Threat model sections 2.1 to 2.3 (data-flow diagram, TB1 to TB12) |
| 1.1.5 | High-level architecture and connected remote services analysed for security | Partly | Threat model 4.7 (third parties); data-processing agreements and the analysis of Cloudflare and the storage provider are open (M15 step 4) |
| 1.1.6 | Centralised, vetted, reusable security controls | Met | `BE/common/security/AccessControl.java`, `SchoolGate.java`, `academic/ClassAccess.java`, `guardians/GuardianAccess.java`, `audit/AuditLog.java`, `system/RateLimiter.java`; boundaries enforced by `BT/ModularityTest.java` |
| 1.1.7 | Secure coding checklists and requirements available to developers | Met | `CLAUDE.md` (per-feature privacy and security rules), Plan A3 and A4, `docs/Messaging_Rules.md`, `Safeguarding_Rules.md`, `Portfolio_Rules.md` |
| 1.2.1 | Unique low-privilege OS accounts per component | Partly | Backend runs as uid 10001, web as `node`, ClamAV drops to `clamav` (`apps/backend/Dockerfile`, `apps/web/Dockerfile`, `INFRA/docker-compose.yml`); the API connects to the database as a runtime login with row privileges only, separate from the migration role that owns the schema (U-52, T-61; the deployed profiles refuse a privileged login) |
| 1.2.2 | Communication between components is authenticated | Partly | BFF to API: bearer token plus shared-secret headers (`WebForwardedIpFilter`); API to PostgreSQL and Redis: passwords; API to ClamAV: the clamd protocol has no authentication and relies on the internal network |
| 1.2.3 | One vetted authentication mechanism | Met | All sign-in paths end in `BE/identity/application/TokenService.java`; one JWT decoder (`JwtConfig`) |
| 1.2.4 | All authentication paths have consistent strength | Partly | OTP, password, class code and invitation differ on purpose (T-20, T-21, A-01); no multi-factor path exists for privileged accounts |
| 1.4.1 | Access control enforced at trusted points, never the client | Met | `BE/system/security/SecurityConfig.java` (deny by default), `@PreAuthorize`, `SchoolGate`; clients only show or hide from API flags (`CLAUDE.md`) |
| 1.4.4 | A single, vetted access-control mechanism for all requests | Partly | `@authz` permissions, `AccessControl`, `ClassAccess`, `GuardianAccess` and several module predicates are reused, but there is no single choke point and no completeness test (T-60, U-53) |
| 1.4.5 | Attribute- or feature-based access control (permissions allocated through roles) | Met | Permission codes in `BE/common/security/Permissions.java` and `RES/db/migration/R__40_roles_permissions.sql`, kept equal by `BT/authorization/RolesAndPermissionsSeedTest.java` |
| 1.5.1 | Input and output requirements by data type, content and law | Partly | Per-feature rules in `CLAUDE.md` and the rule books; the legal basis awaits counsel (U-10) |
| 1.5.2 | No serialization of untrusted objects between client and server | Met | JSON only; no Jackson default typing anywhere in `apps/backend/src/main`; no Java serialization |
| 1.5.3 | Input validation on a trusted service layer | Met | Bean Validation on request records (`@Valid`), `BT/system/api/ApiBehaviourTest.java` `validationErrorsListFields`; clients re-validate only for UX |
| 1.5.4 | Output encoding near the interpreter | Met | React escaping in `apps/web`; JSON responses; no server-side HTML templates |
| 1.6.1 | Key management policy and lifecycle | Met | `docs/ops/Runbook.md` section 6 (inventory, creation, rotation per secret) |
| 1.6.2 | Secrets protected with key vaults or API-based alternatives | **Not met** | Secrets are environment variables from a mode-600 `.env` on the VM; no vault (T-94, U-58). Accepted for a single-VM pilot only if the owner says so |
| 1.6.3 | Keys replaceable, with a process to re-encrypt data | Partly | Key ids and overlap rotation for incidents, attendance and JWT keys (Runbook 6); re-encryption of old incident text is **not automatic**; peppers cannot be re-hashed |
| 1.6.4 | Client-side secrets treated as insecure | Met | No secret in either app; only the refresh token in `expo-secure-store` (`MOB/lib/session/tokens.ts`); `EXPO_PUBLIC_*` holds only the API URL (`MOB/lib/api-url.ts`) |
| 1.7.1 | Common logging format | Met | ECS JSON on stdout in deployed profiles (`RES/application-deployed.yaml`), request and trace ids on every line (`application.yaml`, `logging.pattern.correlation`) |
| 1.7.2 | Logs sent to a remote system for analysis and alerting | To verify | Runbook 7 recommends shipping the Docker JSON logs; nothing is configured and no environment exists |
| 1.8.1 | Sensitive data identified and classified | Partly | Threat model section 5 (children's data table); `CLAUDE.md` per-feature rules; no formal classification scheme |
| 1.8.2 | Each protection level has encryption, integrity and retention requirements | Partly | Threat model 5.1 lists what exists; retention and at-rest encryption have gaps (U-59, U-58) |
| 1.9.1 | Communications between components are encrypted | Partly | Edge TLS at Cloudflare; storage over HTTPS (`DeploymentConfigValidator.storage`); inside the Docker network API to web, Redis, ClamAV and (unless the operator sets `sslmode`) PostgreSQL are plain (T-51, T-65) |
| 1.9.2 | Each side of a link verifies the other | Partly | Public CAs are validated by default for Expo and storage (no trust-all code: a search of `apps/backend/src/main` finds none); internal links rely on the network |
| 1.10.1 | Source control with change tickets and access control | Partly | Git with pull requests and the owner approving every merge (`CLAUDE.md`, Runbook 4); the repository is private on the free plan, where branch protection and required checks are **not enforced** (U-60) |
| 1.11.1 | All components documented by business or security function | Met | Plan A2 (repository map), module `package-info.java` files, threat model 2.1 |
| 1.11.2 | High-value flows do not share unsynchronised state | Met | Row lock on refresh rotation (`TokenService.rotate`), `GETDEL` for tickets (`RealtimeTickets`), advisory lock plus unique index for point awards (`AwardService`), tested by `BT/realtime/RealtimeGatewayTest.java` (`ticketsAreSingleUseUnderRacingRedemptions`) and `BT/identity/TokenLifecycleTest.java` |
| 1.12.1 | Uploads are stored outside the web root | Met | Object storage only (`BE/media/infrastructure/S3ObjectStorage.java`) |
| 1.12.2 | Uploads served as downloads or from an unrelated domain with CSP | Partly | Signed links on the storage host, `attachment` for documents (`BE/media/application/MediaReads.java`), images only as re-encoded variants; no CSP (U-49) |
| 1.14.1 | Components of different trust are segregated | Partly | Internal network, one loopback proxy port, header stripping (`INFRA/docker-compose.yml`, `Caddyfile`); never run on a real VM (Runbook 14) |
| 1.14.2 | Binaries are deployed with signatures, trusted connections and verified endpoints | Partly | Production uses image digests and a pinned SSH host key (`.github/workflows/deploy.yml`); images are not signed or verified (U-57) |
| 1.14.3 | The pipeline warns of out-of-date or insecure components | Partly | Dependabot (`.github/dependabot.yml`) and the **new** `.github/workflows/security.yml` and `image-scan.yml`; not yet run on GitHub; dependency review and CodeQL are skipped while the repository is private (U-60) |
| 1.14.4 | The pipeline builds and verifies the secure deployment | Partly | `images.yml` builds on every PR, `deploy.sh` smoke tests and rolls back (Runbook 5); rehearsed locally only |
| 1.14.5 | Deployments are sandboxed, containerised or isolated | Met | Read-only filesystems, `cap_drop: ALL`, `no-new-privileges`, resource limits, internal network (`INFRA/docker-compose.yml`) |
| 1.14.6 | No unsupported or insecure client-side technology | Met | Next.js, React and Expo only; no plugins, Flash or applets (`apps/web/package.json`, `apps/mobile/package.json`) |

## V2 Authentication

Met 24, Partly 9, Not met 6, Not applicable 12, To verify 1.

| # | Requirement | Mark | Evidence, reason or gap |
|---|---|---|---|
| 2.1.1 | Passwords at least 12 characters | **Not met** | Minimum is 10 (`BE/identity/application/MeService.java`, `MIN_PASSWORD_LENGTH`) (U-54) |
| 2.1.2 | Passwords of 64 characters allowed, above 128 refused | Met | `PasswordSignInService.MAX_PASSWORD_LENGTH = 128`, enforced in `MeService` |
| 2.1.3 | No truncation or case change of the password | Met | Argon2 hashes the whole value (`BE/identity/infrastructure/IdentityConfig.java`) |
| 2.1.4 | Any printable Unicode character, including spaces, is allowed | To verify | Only the length is checked; no test with Unicode or spaces |
| 2.1.5 | Users can change their password | Met | `PUT /api/v1/me/password` (`BE/identity/api/MeController.java`) |
| 2.1.6 | Changing needs the current and the new password | Met | `MeService.changePassword` (current password required once one exists; a first password needs a sign-in within the last minutes) |
| 2.1.7 | New passwords are checked against breached or common passwords | **Not met** | No check exists (U-54) |
| 2.1.8 | A password-strength meter is provided | Not applicable | No client screen sets or changes a password today (API only; U-28) |
| 2.1.9 | No composition rules (mixed case, digits) | Met | Length only |
| 2.1.10 | No periodic rotation | Met | None exists |
| 2.1.11 | Paste and password managers are allowed | Not applicable | No password screen in the web or phone app today |
| 2.1.12 | A user can briefly view the masked password | Not applicable | No password screen in the web or phone app today |
| 2.2.1 | Anti-automation against breached-credential testing, brute force and lockout abuse | Partly | `AuthRateLimits`, 5-failure lock in `PasswordSignInService`, uniform failure answers; limits **fail open** without Redis and the shared web bucket needs the forwarded-address secret (T-07, T-50, U-50) |
| 2.2.2 | SMS and e-mail only as a secondary factor, not the primary authenticator | **Not met** (privileged: met) | SMS or e-mail one-time codes are how parents and teachers sign in (`OtpSignInService`); since U-51 a privileged account (platform and country roles, `platform.*`, safeguarding, conversation review, school administration) also needs its TOTP second factor (`MfaPolicy`, `MfaEnforcement`), and anyone may enrol. The SMS provider is U-08 |
| 2.2.3 | Users are notified after changes to authentication details | Met | U-51: `SIGN_IN_CHANGED` after a password set, change or reset and after every change of the second factor (on, off, reset, new recovery codes, a recovery code used), `SIGN_IN_NEW_DEVICE` after a sign-in on a new device; both cannot be switched off (`NotificationEvents`, T-26). No endpoint changes a phone or e-mail yet; the event is ready for it |
| 2.3.1 | Initial passwords and activation codes: random, short-lived, not the long-term secret | Partly | OTPs: `SecureRandom`, 5 minutes (`IdentityProperties.Otp`); invitation tokens 14 days, hashed; initial student passwords exist but the "must change" flag is not yet enforced (U-13) |
| 2.3.2 | Subscriber-provided authenticators (FIDO, U2F) are supported | **Not met** | TOTP only (U-51); WebAuthn is a follow-up of U-51 |
| 2.3.3 | Renewal instructions are sent before time-bound authenticators expire | **Not met** | Class codes expire (365 days default) without a notice; teachers reissue by hand (threat model, owner question 4) |
| 2.4.1 | Passwords stored salted with an approved one-way function | Met | Argon2id, `Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8` (`IdentityConfig`); the memory cost is the Spring default (16 MiB), below OWASP's current 19 MiB minimum: raise it with U-54 |
| 2.4.2 | Salt of at least 32 bits | Met | Argon2 encoder default salt (128 bits) |
| 2.4.3 | PBKDF2 with enough iterations | Not applicable | Argon2id is used |
| 2.4.4 | bcrypt with a work factor of 10 or more | Not applicable | Argon2id is used |
| 2.4.5 | An extra secret-salt (pepper) iteration is applied | **Not met** | Passwords have no pepper; one-time codes and class codes do (`OtpCodes`, `CodeHasher`) (U-54) |
| 2.5.1 | System-generated initial or recovery secrets are not sent in clear text | Partly | No password is ever sent; short-lived single-use codes go by SMS or e-mail (inherent to the channel) |
| 2.5.2 | No password hints or knowledge-based questions | Met | No such feature exists |
| 2.5.3 | Recovery does not reveal the current password | Met | Passwords exist only as hashes; recovery issues a new code |
| 2.5.4 | No shared or default accounts | Met | No seeded users; the first administrator comes from explicit configuration and the development one is refused (`BootstrapAdmin`, `DeploymentConfigValidator.bootstrapAdmin`) |
| 2.5.5 | The user is notified when an authentication factor changes | Met | As 2.2.3 (U-51) |
| 2.5.6 | Recovery uses a secure mechanism such as TOTP or push | Partly | A lost second factor: single-use recovery codes (keyed HMACs), else a platform administrator's audited reset after a call-back (Runbook 22). A lost first factor: a fresh one-time code to the registered phone or e-mail |
| 2.5.7 | Lost multi-factor devices are re-proofed as at enrollment | Met | After a reset (or switching off) the person enrols again exactly as the first time: a new secret, a first code, new recovery codes (U-51, `MfaService`) |
| 2.6.1 | Look-up secrets are single use | Not applicable | No recovery-code lists exist (class codes are a separate, documented design, D6) |
| 2.6.2 | Look-up secrets have enough randomness or a salted hash | Not applicable | As 2.6.1 |
| 2.6.3 | Look-up secrets resist offline attack | Not applicable | As 2.6.1 |
| 2.7.1 | Clear-text out-of-band authenticators (SMS) are not offered by default | Partly | SMS stays the default first factor for families and teachers; privileged accounts need TOTP on top (U-51) |
| 2.7.2 | Out-of-band codes expire after 10 minutes | Met | 5 minutes (`IdentityProperties.Otp.ttl`) |
| 2.7.3 | Codes are usable once, for the original request only | Met | `OtpChallengeStore.consume`, challenge bound to destination and purpose; `BT/identity/OtpSignInTest.java` |
| 2.7.4 | The out-of-band channel is secure and independent | Partly | SMS and e-mail are independent but not secure channels |
| 2.7.5 | Only a hash of the code is retained | Met | `HMAC-SHA256(pepper, challengeId:code)` in `OtpCodes` |
| 2.7.6 | Codes come from a secure RNG with at least 20 bits | Met | 6 digits from `SecureRandom` (about 19.9 bits; ASVS accepts six digits) |
| 2.8.1 | Time-based OTPs have a defined lifetime | Met | 30-second steps, one step either side (`Totp`, U-51) |
| 2.8.2 | Symmetric OTP keys are highly protected | Met | AES-256-GCM sealed with configured keys, bound to the account, never logged; deployed profiles refuse to start without a key (`MfaSecretCipher`, `DeploymentConfigValidator`) |
| 2.8.3 | Approved algorithms for OTP generation and verification | Met | RFC 6238 HMAC-SHA1 (the interoperable TOTP), tested against the RFC vectors (`TotpTest`) |
| 2.8.4 | A time-based OTP can be used once in its window | Met | The newest accepted step is stored under a row lock; the same or an older step is refused (`MfaService`, `SecondFactorTest#aCodeIsNeverAcceptedTwice`) |
| 2.8.5 | Re-use of a time-based OTP is logged, rejected and notified | Partly | Rejected and audited (`reason` `replayed_code`); the owner is not notified of a replay (follow-up) |
| 2.8.6 | A physical OTP generator can be revoked | Not applicable | No such device exists |
| 2.9.1 | Cryptographic verifier keys are stored securely | Not applicable | No cryptographic authenticators exist |
| 2.9.2 | Challenge nonces are at least 64 bits | Not applicable | No cryptographic authenticators exist |
| 2.9.3 | Approved algorithms for cryptographic authenticators | Not applicable | No cryptographic authenticators exist |
| 2.10.1 | Intra-service secrets are not unchanging, privileged credentials | Partly | Static secrets with a written rotation procedure (Runbook 6): database, Redis, shared forwarded-address secret, storage keys |
| 2.10.2 | Service accounts are not default credentials | Met | `DeploymentConfigValidator` refuses weak and development database, storage and pepper values; `BT/system/startup/DeploymentConfigValidatorTest.java` |
| 2.10.3 | Service passwords are protected against offline recovery | Partly | `/opt/school/.env` mode 600 owned by `deploy`; no vault (1.6.2) |
| 2.10.4 | No secrets in source code or repositories | Met | `.env` ignored by `.gitignore`; deployed profiles refuse the documented development values; gitleaks over 202 commits is clean after the allowlist (`.gitleaks.toml`, run 1 December 2026) |

## V3 Session management

Met 14, Partly 2, Not met 1, Not applicable 1, To verify 0.

| # | Requirement | Mark | Evidence, reason or gap |
|---|---|---|---|
| 3.1.1 | Session tokens never appear in URLs | Met | Tokens only in httpOnly cookies and `Authorization` headers; the WebSocket uses a single-use ticket instead of a token in the URL (`RealtimeTickets`). Invitation tokens are in the URL path by design; they are not session tokens |
| 3.2.1 | A new session token on authentication | Met | `TokenService.startSession` creates a new family and refresh token at every sign-in |
| 3.2.2 | Session tokens have at least 64 bits of entropy | Met | Refresh token 256 random bits (`TokenService.REFRESH_TOKEN_BYTES`) |
| 3.2.3 | Tokens stored in the browser only in secured cookies or session storage | Met | httpOnly cookies set by Route Handlers and `proxy.ts`; never returned to JavaScript (`WEB/lib/server/session-core.ts`, `WEB/lib/bff.ts`) |
| 3.2.4 | Tokens generated with approved algorithms | Met | `SecureRandom`, ES256 (`JwtConfig`) |
| 3.3.1 | Logout and expiry invalidate the session | Met | `TokenService.logout` revokes the family, the deny-list ends access tokens at once (fail-open without Redis, at most 15 minutes), `WEB/app/api/auth/logout/route.ts`; `BT/identity/TokenLifecycleTest.java` |
| 3.3.2 | Periodic re-authentication when sessions persist | Partly | Absolute 30 days and idle 14 days (class-code sessions 7 and 2 days) satisfy the level-1 bound; level 2 asks for 12 hours or 30 minutes idle with a second factor |
| 3.3.3 | Option to end other sessions after a password change | Met | `MeService.changePassword` revokes every other session; `POST /auth/logout-all` exists |
| 3.3.4 | Users can view and end their sessions and devices | Partly | Logout-all exists; there is no list of active sessions or devices |
| 3.4.1 | Cookies have the Secure attribute | Met | `isSecureEnvironment()` is true when `NODE_ENV=production` (`session-core.ts`; `session-core.test.ts`) |
| 3.4.2 | Cookies have HttpOnly | Met | `buildSessionCookieOptions` |
| 3.4.3 | Cookies have SameSite | Met | `SameSite=Lax` |
| 3.4.4 | Cookies use the `__Host-` prefix | **Not met** | Names are `sch_at` and `sch_rt` (host-only, path `/`, but no prefix) (U-49) |
| 3.4.5 | Cookie path is as precise as possible on shared domains | Met | Host-only cookies (no `Domain`), Runbook 9.7; only matters if another application shares the host |
| 3.5.1 | Users can revoke OAuth tokens of linked apps | Not applicable | No OAuth provider or linked apps |
| 3.5.2 | Session tokens rather than static API keys | Met | Bearer JWTs with rotation; no API keys |
| 3.5.3 | Stateless tokens resist tampering, replay, null cipher and key substitution | Met | ES256 only, `typ at+jwt`, issuer, audience, expiry, `sid` required, deny-list (`JwtConfig`, `SessionDenyList`) |
| 3.7.1 | Full session or re-authentication before sensitive transactions | Met | U-51 step-up: role grants and revocations, locks and second-factor resets, staff consent changes, exports and CSV, report jobs, data-subject decisions, one's own export and support views need a second-factor proof within 10 minutes (`@RequiresStepUp`, `StepUpEndpointsTest`); a first password still needs a recent sign-in (`MeService`) |

## V4 Access control

Met 6, Partly 3, Not met 0, Not applicable 0, To verify 0.

| # | Requirement | Mark | Evidence, reason or gap |
|---|---|---|---|
| 4.1.1 | Access control rules enforced on a trusted service layer | Met | `SecurityConfig`, `@PreAuthorize`, `SchoolGate`, `ClassAccess`, `GuardianAccess` in the API; clients never filter |
| 4.1.2 | Attributes used for decisions cannot be altered by users | Met | Actors come from `CurrentUser`, never from request ids (`CLAUDE.md`); roles are not in the token and are loaded per request (`PrincipalConverter`) |
| 4.1.3 | Least privilege: only authorised access to functions and data | Partly | Permission-based, scoped roles and deny-by-default (`anyRequest().authenticated()`); coverage of all 421 operations is by convention (T-60, U-53) |
| 4.1.5 | Access controls fail securely, including on exceptions | Met | `GlobalExceptionHandler`, `ProblemSecurityHandlers`; `BT/system/api/ApiBehaviourTest.java` `accessDeniedInsideControllersIsForbidden`, `everythingElseRequiresAuthenticationWithProblemDetails` |
| 4.2.1 | Protection against IDOR on create, read, update and delete | Partly | T-60: 404/403 rules, matrices (`AuthorizationMatrixTest`, `MessagingPolicyMatrixTest`, `PortfolioVisibilityMatrixTest`); the penetration test must confirm |
| 4.2.2 | Anti-CSRF for authenticated functions | Met | T-02: bearer-only API, BFF Origin check, SameSite=Lax, `WEB/lib/origin.test.ts` |
| 4.3.1 | Administrative interfaces use multi-factor authentication | Met | U-51: every privileged role must have a TOTP second factor (enforced by default, production refuses it off) and the console and school administration answer nothing else until it is set up (`MfaEnforcement`) |
| 4.3.2 | Directory browsing off; no `.git`, `.DS_Store` or similar exposed | Met | The web image copies only `.next/standalone`, `.next/static` and `public` (`apps/web/Dockerfile`); the API serves no static files |
| 4.3.3 | Step-up or segregation of duties for high-value actions | Partly | Separate platform roles (support agent, moderator, administrator), safeguarding lead apart from administrators, reviewers apart from members; no step-up, no second approver |

## V5 Validation, sanitisation and encoding

Met 18, Partly 1, Not met 0, Not applicable 6, To verify 5.

| # | Requirement | Mark | Evidence, reason or gap |
|---|---|---|---|
| 5.1.1 | Defence against HTTP parameter pollution | To verify | No explicit defence; relies on framework binding |
| 5.1.2 | Defence against mass assignment | Met | Requests are explicit Java records; entities are never bound from requests (for example `BE/guardians/api/GuardianInvitationController.java`) |
| 5.1.3 | Positive (allow-list) validation of all input | Partly | Bean Validation, enums and patterns (`@Pattern(regexp = "^[A-Z]{2}$")`), `PlainText`, `LoginCodeFormat.parse`; not every field has an allow list |
| 5.1.4 | Structured data is typed and validated against a schema | Met | Records with `@Valid`, setting values validated against JSON schemas (`R__20_definitions.sql`), OpenAPI snapshot (`BT/system/openapi/OpenApiSpecTest.java`) |
| 5.1.5 | Redirects only to allow-listed destinations | Met | `sanitizeNextPath` (same-origin paths only), `WEB/lib/safe-redirect.test.ts` |
| 5.2.1 | Untrusted HTML is sanitised | Not applicable | No HTML input exists: every user text is plain text (`PlainText`, `BodyText`) |
| 5.2.2 | Unstructured data is sanitised for characters and length | Met | `BE/common/text/PlainText.java` removes control and bidirectional characters; length limits on records |
| 5.2.3 | Input is sanitised before reaching mail systems | To verify | `SmtpEmailSender` builds messages from templates; header-injection cases not tested |
| 5.2.4 | No `eval` or dynamic code execution | Met | No `eval`, `new Function` or `innerHTML` in `apps/web` app code (a search finds only the constant theme script); none in the backend; `MOB/lib/messaging/render-safety.test.ts` forbids them in messaging |
| 5.2.5 | Template injection is prevented | Met | No server-side template engine renders user input; ICU messages receive user values only as arguments |
| 5.2.6 | SSRF is prevented by allow lists of protocols, domains, paths and ports | Met | T-04, T-05, A-11: allow-listed BFF path, upload proxy origin list, fixed Expo URL, no fetch of user URLs; payment adapters (M22b) call only their configured https base URL (deployed profiles), put only references matching a strict token pattern into a path and never follow a redirect (T-234) |
| 5.2.7 | SVG scriptable content is sanitised or disabled | Met | SVG is not an accepted type (`BE/media/application/MimeCatalog.java`); images are re-encoded |
| 5.2.8 | Scriptable template languages (Markdown, CSS, XSL, BBCode) are sanitised or disabled | Met | None rendered; links only through `linkify`/`messageSegments` (http and https) |
| 5.3.1 | Output encoding fits the interpreter and context | Met | React for HTML, Jackson for JSON, bound parameters for SQL |
| 5.3.2 | Output encoding preserves the user's character set and locale | To verify | UTF-8 and Ethiopic scripts are handled (`PersonNames`, fonts, catalogs); no end-to-end test of round trips |
| 5.3.3 | Context-aware escaping against reflected, stored and DOM XSS | Met | T-01 (React auto-escaping; the missing CSP is item 14.4.3) |
| 5.3.4 | Parameterised queries or ORM | Met | T-63: JPA and `JdbcClient` named parameters |
| 5.3.5 | Context-specific escaping where parameters are not available | Met | No such case found: dynamic fragments are built from constants (T-63) |
| 5.3.6 | Protection against JSON injection and JSON eval | Met | Jackson parsing; `JSON.parse` only in Route Handlers |
| 5.3.7 | Protection against LDAP injection | Not applicable | No LDAP |
| 5.3.8 | Protection against OS command injection | Met | No `ProcessBuilder` or `Runtime.exec` in the backend; no shell use with user data in the web app |
| 5.3.9 | Protection against local and remote file inclusion | Met | Object keys come from generated ids (`BE/media/application/MediaKeys.java`); filenames are sanitised and used only for download names |
| 5.3.10 | Protection against XPath and XML injection | To verify | Apache POI (XLSX import) and PDFBox parse untrusted files; XML hardening is the libraries' default and is not tested |
| 5.4.1 | Memory-safe string and buffer handling | Not applicable | Java and TypeScript; no unmanaged code in the application (native image codecs are libraries) |
| 5.4.2 | Format strings are constant | Not applicable | Java and TypeScript |
| 5.4.3 | Integer overflow is prevented | Not applicable | Java and TypeScript; sizes are checked against limits |
| 5.5.1 | Serialized objects carry integrity checks | Not applicable | No object serialization of untrusted data; JSON only |
| 5.5.2 | XML parsers disable external entities (XXE) | To verify | POI and PDFBox only; no first-party XML parsing; no test covers a hostile XLSX or PDF (add to the penetration test) |
| 5.5.3 | Deserialization of untrusted data is avoided | Met | JSON into explicit records; no default typing; no Java serialization |
| 5.5.4 | `JSON.parse` is used instead of `eval` | Met | `WEB/app/api/auth/login-code/route.ts` and the other handlers |

## V6 Stored cryptography

Met 6, Partly 4, Not met 2, Not applicable 1, To verify 0.

| # | Requirement | Mark | Evidence, reason or gap |
|---|---|---|---|
| 6.1.1 | Regulated personal data is encrypted at rest | Partly | Only safeguarding incident text is encrypted by the application (`IncidentCipher`); everything else relies on provider disk encryption that nothing verifies (T-62, U-58) |
| 6.1.2 | Regulated health data is encrypted at rest | Partly | Absence reasons and notes (`absence_reports`) are plaintext columns; disk encryption to verify (T-62) |
| 6.1.3 | Regulated financial data is encrypted at rest | Not applicable | No payments exist yet (M22 and later) |
| 6.2.1 | Cryptographic modules fail securely, no padding oracle | Met | AEAD (GCM) only; failures throw or return null (`IncidentCipher.decrypt`, `MOB/lib/seal/sealer.ts`: a value that does not open is dropped, an unreadable keystore throws) |
| 6.2.2 | Industry-proven algorithms and libraries | Met | AES-256-GCM, ES256, HMAC-SHA256, Argon2id, SHA-256 through the JDK, Nimbus, Spring Security and `expo-crypto` |
| 6.2.3 | IV, cipher configuration and block modes are secure | Met | Fresh random 96-bit nonce per record, 128-bit tag, record context as additional data (`IncidentCipher`) |
| 6.2.4 | Algorithms, key lengths and rounds can be changed | Partly | Envelope version `v1` and key ids, JWT `kid`; password hashes use a fixed encoder instead of a delegating one |
| 6.2.5 | No ECB, weak padding, small-block ciphers or MD5 and SHA-1 | Met | A search of `apps/backend/src/main` finds none (`bcprov` is a dependency; its use is limited to libraries) |
| 6.2.6 | Nonces are never reused with a key | Met | Random 96-bit nonce per record; incident volume is far below the birthday bound |
| 6.3.1 | Secrets and tokens use a cryptographically secure RNG | Met | `SecureRandom` in `TokenService`, `OtpCodes`, `LoginCodeService`, `RealtimeTickets`, `CredentialService`; a search finds no `java.util.Random` or `Math.random` in the backend |
| 6.3.2 | Random GUIDs are version 4 from a CSPRNG | Partly | Row ids are UUIDv7 (`BE/common/id/Ids.java`) and are never used as secrets; every secret is a separate random value |
| 6.4.1 | A secrets-management solution (vault) is used | **Not met** | `.env` on the host (T-94, U-58) |
| 6.4.2 | Key material is not exposed to the application | **Not met** | Keys are read by the application from its environment (U-58) |

## V7 Error handling and logging

Met 7, Partly 4, Not met 0, Not applicable 0, To verify 1.

| # | Requirement | Mark | Evidence, reason or gap |
|---|---|---|---|
| 7.1.1 | No credentials in logs; session tokens only hashed | Met | `TokenPair.toString` is redacted, canaries `CheckinNoSecretLeakTest` and the `NoTextLeakTest`s, Sentry scrubbers; the staging console SMS provider logs one-time codes by design and must not ship logs (Runbook 7) |
| 7.1.2 | No other sensitive data per privacy law in logs | Partly | Phone and e-mail masked (`BE/common/security/Masking.java`), rule book canaries; no systematic log review |
| 7.1.3 | Security events are logged: authentication, access-control and validation failures | Partly | Authentication and many denials are audited (`audit_logs`); ordinary 403 and 404 answers and validation failures are not recorded |
| 7.1.4 | Log events carry enough detail for a timeline | Met | Audit row: actor, roles, school, target, outcome, request id, address, user agent, changes (`V1_07__audit.sql`); log lines carry request and trace ids |
| 7.2.1 | All authentication decisions are logged | Met | `auth.*` audit actions in `TokenService`, `PasswordSignInService`, `OtpSignInService`, `LoginCodeSignInService` |
| 7.2.2 | All access-control decisions can be logged, failures are logged | Partly | As 7.1.3 |
| 7.3.1 | Log output is encoded against log injection | Met | Structured JSON logs; control characters stripped from user text (`PlainText`); unsafe request ids replaced (`ApiBehaviourTest.unsafeClientRequestIdsAreReplaced`) |
| 7.3.3 | Security logs are protected from access and modification | Partly | `audit_logs` refuses UPDATE, DELETE and TRUNCATE by trigger (every partition) and the API's runtime role holds only insert and select on it (U-52, T-61); a purge would go through an owner's function that audits itself (no audit purge exists yet). Container logs are rotated JSON files on the host (not protected) |
| 7.3.4 | Time sources are synchronised | To verify | The application uses an injected `Clock` and UTC; host NTP is not documented |
| 7.4.1 | Generic error messages, optionally with a support id | Met | `BT/system/api/ApiBehaviourTest.java` `unexpectedErrorsDoNotLeakInternals`; request id in problem details |
| 7.4.2 | Exception handling across the codebase | Met | `BE/common/error/GlobalExceptionHandler.java`, `ApiException` with stable codes, `MessagesTest` |
| 7.4.3 | A last-resort handler catches unhandled exceptions | Met | `@ExceptionHandler(Exception.class)` in `GlobalExceptionHandler` |

## V8 Data protection

Met 4, Partly 12, Not met 0, Not applicable 0, To verify 1.

| # | Requirement | Mark | Evidence, reason or gap |
|---|---|---|---|
| 8.1.1 | Sensitive data is not cached in server components | Partly | Caches hold role grants and account status only (`BT/system/cache/RedisCacheWritesTest.java`); Cloudflare must not cache API paths (Runbook 9.6, to verify) |
| 8.1.2 | Cached and temporary copies are protected or purged | Partly | Read-only containers with tmpfs, quarantined objects deleted after 7 days (`MediaMaintenance`); idempotency records keep response bodies for 24 hours |
| 8.1.3 | Few request parameters (hidden fields, cookies, headers) | Partly | Ids only in paths (`CLAUDE.md`); two session cookies; not audited endpoint by endpoint |
| 8.1.4 | Abnormal request volumes are detected and alerted | Partly | Rate limits and 429 answers, health view; no alert rules (U-45, Runbook 7 checklist) |
| 8.1.5 | Regular backups with test restores | Partly | `scripts/ops/backup-postgres.sh`, `.github/workflows/backup.yml`, `scripts/ops/restore-drill.sh`; exercised against local Postgres only (Runbook 14) |
| 8.1.6 | Backups are stored securely | Partly | age-encrypted, separate bucket and token, private key offline (Runbook 6 and 8); to verify live |
| 8.2.1 | Anti-caching headers for sensitive data | Partly | Spring Security's defaults for API responses (not tested), `cache-control: no-store` on BFF problems and sign-in answers, upstream `cache-control` relayed (`WEB/lib/bff.ts`) |
| 8.2.2 | No sensitive data or PII in browser storage | Met | Web storage holds only the calendar display choice and the sound mute flag (`CLAUDE.md`). The phone keeps children's names and marks offline by design (T-31), sealed since U-55: AES-256-GCM per value with a per-install key in the keychain/keystore that never leaves the phone and is shredded at sign-out, values bound to their row, only ids, codes, dates and numbers in the clear; no backup or device transfer of the app's files (`MOB/lib/seal`, `apps/mobile/plugins/with-data-protection.js`; tests `MOB/lib/seal/*.test.ts`, `MOB/lib/offline/cache.test.ts`, `MOB/lib/sync/outbox-sql.test.ts`) |
| 8.2.3 | Authenticated data is cleared when the session ends | Met | `wipeOfflineData`, `clearMessagingMemory`, query cache cleared at sign-out (`MOB/lib/sync/runtime.ts`, `MOB/lib/session`) |
| 8.3.1 | Sensitive data is not sent in the query string | Met | The platform user search and lookup take the phone, e-mail or id in a POST body (`POST /platform/users/search`, `/platform/users/lookup`); checked again in U-51: no endpoint takes a phone or e-mail as a query parameter; ids only elsewhere |
| 8.3.2 | Users can remove or export their data | Partly | M21a: export and erasure requests (`/api/v1/me/data-requests`, `BE/governance`) with hooks in identity, guardians, consent, notifications, portfolio and governance; switched off until the legal review; the other modules follow in M21b and are handled by the manual procedure of Runbook 13 meanwhile (U-59) |
| 8.3.3 | Clear language on collection and use; opt-in consent | Partly | Versioned policies and consent records (`BE/consent`, `R__60_policies.sql`); texts are drafts awaiting legal review (U-10) |
| 8.3.4 | All sensitive data identified, with a handling policy | Partly | Threat model section 5, `CLAUDE.md`, rule books; counsel pending |
| 8.3.5 | Access to sensitive data is audited | Partly | Audited: support reads, safeguarding reads, message reviews, exports, report reads; ordinary reads of student profiles by staff are not |
| 8.3.6 | Sensitive data is cleared from memory after use | To verify | Not examined; JVM and JavaScript runtimes do not guarantee it |
| 8.3.7 | Required encryption uses approved algorithms with integrity | Met | AES-256-GCM for incidents and sealed card tokens |
| 8.3.8 | Sensitive data has a retention class and is deleted on schedule | Partly | Imports, sync, analytics, stories, quarantined files and moderation have schedules; M21a adds policy-driven retention as data (`retention_policies`, legal holds honoured) for notifications, deleted portfolio items and their evidence holds, guardian invitations and data-subject requests, switched off until counsel confirms the periods; messages, audit and the remaining evidence holds follow in M21b (U-59) |

## V9 Communications

Met 1, Partly 2, Not met 0, Not applicable 0, To verify 5.

| # | Requirement | Mark | Evidence, reason or gap |
|---|---|---|---|
| 9.1.1 | TLS for all client connectivity, no fallback | To verify | Cloudflare "Always Use HTTPS" is an owner step (Runbook 9.2); the code requires https origins and storage URLs in deployed profiles |
| 9.1.2 | Only strong cipher suites enabled | To verify | Cloudflare setting |
| 9.1.3 | Only TLS 1.2 and 1.3 | To verify | Cloudflare minimum TLS version is an owner step (Runbook 9.2) |
| 9.2.1 | Server connections use trusted certificates | To verify | Public CAs by default; no trust-all code; PostgreSQL `sslmode` is operator-set |
| 9.2.2 | Encrypted communication for all inbound and outbound connections | Partly | Plain HTTP inside the Docker network, Redis and ClamAV without TLS, database TLS optional (T-51, T-65) |
| 9.2.3 | Encrypted connections to external systems are authenticated | Met | Default certificate validation for Expo, the storage client and the payment adapters' `ProviderHttpClient` (M22b; https base URLs required in deployed profiles); no override found |
| 9.2.4 | Certificate revocation (OCSP stapling) is configured | To verify | Cloudflare terminates public TLS |
| 9.2.5 | Backend TLS failures are logged | Partly | `ExpoPushSender` logs request failures; no general handler |

## V10 Malicious code

Met 2, Partly 0, Not met 0, Not applicable 1, To verify 2.

| # | Requirement | Mark | Evidence, reason or gap |
|---|---|---|---|
| 10.2.1 | No time bombs, back doors or unauthorised data collection in the code | To verify | Pull-request review and CodeQL (new); not independently reviewed |
| 10.2.2 | No excessive permissions to privacy-related features | Met | Phone: camera and photos with a stated purpose, microphone off, no location (`apps/mobile/app.json`); web: camera only on `/student-code` (`WEB/next.config.ts`) |
| 10.3.1 | Auto-updates come over secure channels and are signed | Not applicable | No over-the-air update package is installed (`expo-updates` is absent); store releases are signed by the stores |
| 10.3.2 | Integrity protection; no code from untrusted sources at run time | Met | No third-party scripts on the web (fonts via `next/font` are self-hosted at build); the phone bundles its code and fonts |
| 10.3.3 | Protection from subdomain takeover | To verify | DNS and Cloudflare setup, not yet done (Runbook 9) |

## V11 Business logic

Met 4, Partly 3, Not met 1, Not applicable 0, To verify 0.

| # | Requirement | Mark | Evidence, reason or gap |
|---|---|---|---|
| 11.1.1 | Flows are processed in order, without skipping steps | Met | State machines on the server: `PortfolioWorkflow`, incident workflow, announcement draft-preview-publish, invitation preview-code-accept (`BT/portfolio/PortfolioWorkflowTest.java`, `BT/safeguarding/IncidentWorkflowTest.java`) |
| 11.1.2 | Flows take realistic human time | Partly | Only through rate limits; no minimum times |
| 11.1.3 | Business limits enforced per user | Met | Per-user and per-address limits on uploads, reports, messages, check-ins, sync, lookups, exports (`RateLimiter` callers); fail open without Redis |
| 11.1.4 | Anti-automation against exfiltration, excessive requests, uploads and DoS | Partly | As 11.1.3, Caddy body caps, keyset page cap of 100; not load tested (M15 step 3) |
| 11.1.5 | Limits from threat modelling | Met | Examples: 10 live invitations per student, 20 reports a day, 365-day class codes, 120 uploads an hour, 1,000 sync operations a request (`R__20_definitions.sql`, `InvitationRateLimits`, `SyncController`) |
| 11.1.6 | No TOCTOU or race conditions on sensitive operations | Met | Row locks, advisory locks, `GETDEL`, unique indexes; `BT/identity/TokenLifecycleTest.java`, `BT/realtime/RealtimeGatewayTest.java` |
| 11.1.7 | Unusual business events are monitored | Partly | Analytics, system health, `SUSPECTED_COPY`; no alerting |
| 11.1.8 | Alerting is configurable for automated attacks | **Not met** | Not built (U-45 item 3) |

## V12 Files and resources

Met 9, Partly 4, Not met 0, Not applicable 1, To verify 1.

| # | Requirement | Mark | Evidence, reason or gap |
|---|---|---|---|
| 12.1.1 | Large files are refused | Met | Per-purpose limits and a 100 MB ceiling (`PurposeRules`), Caddy 64 MB and 16 MB body caps |
| 12.1.2 | Compressed files are checked against size and count limits | To verify | XLSX (a zip) is parsed by POI; no explicit decompression limit test |
| 12.1.3 | A per-user quota on file size and count | Partly | 120 upload tickets per user per hour; no storage quota (U-12) |
| 12.2.1 | File type validated by content | Met | `MagicBytes` at completion, images decoded and re-encoded, PDFs processed by PDFBox; `BT/media/MediaUploadApiTest.java` |
| 12.3.1 | User filenames are not used in filesystem paths | Met | Object keys are generated; names only in `Content-Disposition` |
| 12.3.2 | Filenames cannot cause local file disclosure | Met | As 12.3.1 |
| 12.3.3 | Filenames cannot cause remote file inclusion or SSRF | Met | As 12.3.1 |
| 12.3.4 | Reflective file download is prevented | Partly | `attachment` with a sanitised user filename (`MediaReads.attachment`) from the storage host; not a fixed name |
| 12.3.5 | Untrusted file metadata does not reach OS commands | Met | No OS commands are run |
| 12.3.6 | No code from untrusted sources is included or executed | Partly | Public registries with lockfiles; new scanning in CI (T-100) |
| 12.4.1 | Untrusted files stored outside the web root with limited permissions | Met | Object storage with a runtime token limited to one bucket (Runbook 10) |
| 12.4.2 | Untrusted files are scanned by antivirus | Partly | ClamAV pipeline, fail closed (`BE/media/infrastructure/ClamAvScanner.java`, `BT/media/MediaMalwareScanApiTest.java`); the service is not deployed yet (U-24) |
| 12.5.1 | The web tier serves only files with specific extensions | Not applicable | The web tier serves no uploaded files; downloads come from storage by signed link |
| 12.5.2 | Direct requests to uploaded files are never executed as HTML or script | Met | Documents are `attachment`, images are re-encoded and served with an image content type from the storage host |
| 12.6.1 | Allow list of systems the server may call | Met | T-04, T-05, A-11 |

## V13 API and web service

Met 3, Partly 3, Not met 0, Not applicable 4, To verify 3.

| # | Requirement | Mark | Evidence, reason or gap |
|---|---|---|---|
| 13.1.1 | All components parse URIs and encodings the same way | To verify | Caddy, Next.js and Spring each normalise paths; the proxy's actuator block and the BFF allowlist are built on exact segments; test in the penetration test |
| 13.1.3 | API URLs do not expose secrets | Partly | No tokens or keys in URLs except the platform user search (see 8.3.1) and invitation links (single use) |
| 13.1.4 | Authorization at the URI and at the resource level | Partly | Both are used (`@PreAuthorize` and object-level checks) but not everywhere by construction (T-60) |
| 13.1.5 | Unexpected content types are rejected (406 or 415) | To verify | Spring MVC default; not covered by a test |
| 13.2.1 | Only appropriate HTTP methods per action | Met | Explicit mappings; CORS allows `GET`, `POST`, `PUT`, `PATCH`, `DELETE`, `OPTIONS` (`SecurityConfig`) |
| 13.2.2 | JSON schema validation before accepting input | Met | Record validation plus the OpenAPI snapshot test |
| 13.2.3 | CSRF protection for REST services that use cookies | Met | T-02 |
| 13.2.5 | The incoming Content-Type is checked | To verify | As 13.1.5 |
| 13.2.6 | Headers and payload are trustworthy in transit | Partly | TLS at the edge; the internal hops are plain (T-51) |
| 13.3.1 | XSD validation for SOAP | Not applicable | No SOAP |
| 13.3.2 | Signed SOAP payloads | Not applicable | No SOAP |
| 13.4.1 | GraphQL query allow-listing or depth limits | Not applicable | No GraphQL |
| 13.4.2 | GraphQL authorization in the business layer | Not applicable | No GraphQL |

## V14 Configuration

Met 11, Partly 6, Not met 3, Not applicable 2, To verify 2.

| # | Requirement | Mark | Evidence, reason or gap |
|---|---|---|---|
| 14.1.1 | Secure and repeatable build and deployment | Met | CI/CD workflows, `INFRA/deploy.sh`, digest-pinned production deploys (Runbook 5) |
| 14.1.2 | Compiler flags enable overflow protections | Not applicable | Managed languages |
| 14.1.3 | Servers are hardened per vendor guidance | Partly | Container hardening and the startup validator (`DeploymentConfigValidator`); Tomcat and Caddy defaults otherwise; no benchmark run |
| 14.1.4 | Everything can be redeployed or restored in reasonable time | Partly | Runbook 5 and 8; rehearsed locally, never on a real VM (Runbook 14) |
| 14.2.1 | Components are up to date, checked by a dependency checker | Partly | Dependabot weekly; new scanners in `security.yml` (Trivy and `npm audit` run on a private repository; dependency review and CodeQL need a public repository or Advanced Security); open findings from `npm audit` (U-56) |
| 14.2.2 | Unneeded features, samples and default users are removed | Met | API docs and Prometheus off in `prod` (`DeploymentConfigValidator.exposure`), no default users, `API_DOCS_ENABLED: "false"` in the compose file |
| 14.2.3 | Externally hosted assets use Subresource Integrity | Not applicable | No externally hosted scripts or styles |
| 14.2.4 | Components come from trusted, maintained repositories | Met | Maven Central, npm, GHCR, official images |
| 14.2.5 | A software inventory (SBOM) is maintained | Partly | Images are built with `sbom: true` and provenance; lockfiles; no repository-level catalogue |
| 14.2.6 | Third-party libraries are sandboxed or encapsulated | **Not met** | Image, PDF and spreadsheet libraries run in the API process; only ClamAV is isolated (U-57) |
| 14.3.1 | Error messages are customised, no unintended disclosure | Met | T-09 |
| 14.3.2 | Debug modes are off in production | Met | Production builds, no developer consoles, docs off (`API_DOCS_ENABLED: "false"`), `__DEV__` guards on the phone |
| 14.3.3 | No detailed version information in headers | Partly | Caddy removes `Server`; `X-Powered-By: Next.js` is still sent (U-49) |
| 14.4.1 | Every response has a Content-Type with a safe charset | To verify | Framework defaults; no test |
| 14.4.2 | API responses carry `Content-Disposition: attachment; filename="api.json"` | **Not met** | Not set; `nosniff` and `application/json` give the main protection; not planned |
| 14.4.3 | A Content-Security-Policy mitigates XSS | **Not met** | None anywhere in the repository (T-01, U-49) |
| 14.4.4 | `X-Content-Type-Options: nosniff` on all responses | Met | `WEB/next.config.ts`, `INFRA/Caddyfile`, Spring Security default |
| 14.4.5 | HSTS on all responses | To verify | Neither `WEB/next.config.ts` nor `INFRA/Caddyfile` sets it; Cloudflare HSTS is an owner step (Runbook 9.2); Spring emits it only on requests it sees as secure |
| 14.4.6 | A suitable Referrer-Policy | Met | `strict-origin-when-cross-origin` (`WEB/next.config.ts`, `INFRA/Caddyfile`) |
| 14.4.7 | Content cannot be framed by third parties by default | Met | `X-Frame-Options: DENY` (`WEB/next.config.ts`); API by Spring's default (not tested) |
| 14.5.1 | Only the HTTP methods in use are accepted; invalid ones logged | Partly | Spring answers 405; no logging or alerting on them |
| 14.5.2 | The Origin header is not used for authentication or access control | Met | Only a CSRF check (`WEB/lib/origin.ts`) and the WebSocket origin allow list; never an authorisation input |
| 14.5.3 | CORS uses a strict allow list and never `null` | Met | Exact origins; the validator refuses wildcards and non-https (`SecurityConfig.corsConfigurationSource`, `DeploymentConfigValidator.cors`) |
| 14.5.4 | Headers added by a trusted proxy are authenticated | Met | `X-School-Client-Ip` is read only with the shared secret (`WebForwardedIpFilter`); Caddy strips both headers from the internet |

---

## How to keep this current

1. Re-run the review at every milestone that adds an authentication path, a new kind of data, a third party or a public endpoint, and after the penetration test.
2. A requirement may move to **Met** only with a pointer to the code or test; **To verify** items move after the penetration test or the first deployment.
3. Every **Not met** and **Partly** row has a Part C item or a stated reason; none was closed silently.
4. Requirements of ASVS level 3 are out of scope for the pilot; the platform's children's-data profile suggests adopting several of them (secrets in a vault, MFA for all staff, anti-automation by design) as it grows.
