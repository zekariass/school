# As built: production delivery of sign-in codes by SMS

Behaviour after this change. Not tied to a milestone; folded into the plan by the coordinator (Implementation Plan, part B2a and part C:
the owner's "SMS provider" decision becomes a configuration step, Handover 6.3). Rule book and operator steps: `docs/ops/sms-provider-adapter.md`
and Runbook section 18. The migration is `V<n>_01__sms_delivery.sql` (provisional number, renumbered at merge).

## What exists

- **A new module `sms`** (`com.nemaz.school.sms`, `api` / `application` / `domain` / `infrastructure`). It depends on `identity` (number parsing,
  an administrator's own verified number), `tenancy` (settings), `reference` (enabled countries), `communications` (the adapter contract) and
  `audit`; none of them depends on it. `identity` reads two `sms.*` settings through `tenancy` and keeps its own constants (a test compares them).
- **`school.sms.provider=routed`** selects `sms.application.RoutedSmsSender` as the `system.SmsSender`; `console` stays for local, test and a
  staging without SMS. `SmsSender` gained `send(phone, text, Purpose)` (`SIGN_IN_CODE`, `INVITATION`, `NOTICE`, `TEST`); the two-argument method
  remains. `communications.SmsAdapter.SmsResult` gained `retryable` and `cost` (`SmsResult.transientFailure`). With `routed`,
  `RoutedSmsAdapter` serves announcement SMS for every country that has no adapter of its own; `SystemSmsAdapter` exists only with `console`.
- **Data**: `sms_providers` (kind `HTTP_GATEWAY` or `AFRICASTALKING`, configuration without secrets, webhook mode), `sms_country_config`
  (sign-in enabled, providers in order, sender id), `sms_delivery_attempts` (ledger, append-only), `sms_alerts`. The numbers are 11 platform
  settings (country overrides for the budgets, the per-minute rate and the per-prefix rate) and the deny list `sms.deny_prefixes`
  (`R__20_definitions.sql`, `sms.application.SmsLimitKeys` carries the same bounds).
- **Permissions** `platform.sms.read` and `platform.sms.manage` (PLATFORM scope, PLATFORM_ADMIN).
- **Endpoints** (all in `AuthorizationMatrixTest`): `GET /api/v1/platform/sms/overview|summary|alerts`, `PUT .../providers/{id}`,
  `PUT .../countries/{code}`, `PUT .../limits`, `PUT .../deny-prefixes`, `POST .../alerts/{id}/acknowledge`, `POST .../test-send`; and the public
  `POST /api/v1/sms/receipts/{providerId}` (`MatrixAllowList`, `SecurityConfig.SMS_RECEIPT_PATH_PREFIX`).
- **Console**: `/platform/sms` (section `sms`, group Operations; Countries, Providers, Limits, Delivery tabs; test message; alerts) and an SMS
  block in the system health page. `en` and `am` messages (`console.sms.*`; the Amharic needs native review). `sms-privacy.test.ts` is the canary.

## The send path

`SmsDispatcher.dispatch` (one text): non-geographic or malformed number and the deny list first (`SKIPPED`), then the country must be an enabled
country with `signin_enabled`, then `SmsGate` (per-number caps, per-prefix and per-country rates, hourly and daily budget; Redis counters and,
for the budgets, the ledger as a second count; every limiter call is `CLOSED`), then the country's providers in order: an open circuit is skipped;
a transient failure is retried with a doubling pause up to `sms.provider.max_attempts` and then the next provider is used; a clear rejection
ends the send (no retry, no other provider); a failure of the account (`auth_failed`, `insufficient_balance`, `invalid_sender_id`,
`secret_missing`, `provider_misconfigured`) goes to the next provider without a retry. Every provider call is one ledger row. The send runs on the
executor thread after commit, so the HTTP answer of a sign-in request never depends on it.

## The request path (identity)

`AuthRateLimits.smsRequest` runs for an SMS destination before any account is looked up, in `OtpSignInService.request` and
`InvitationSignInService.requestCode` (after the invitation key is checked): a cap per client address and hour
(`sms.signin.per_address_per_hour`, 429 like the other address limits) and a resend cooldown per number (`sms.signin.resend_cooldown_seconds`):
inside it the request is answered as usual, no new code is made and the earlier one stays valid. Both fail closed (503). Existing limits
(5 per destination, 30 per address and hour) are unchanged. `OtpSignInTest` was adapted (a resend now needs the cooldown to pass; the address
test uses e-mail for the generic 30-per-hour limit and a new test covers the SMS cap of 12).

## Startup

`DeploymentConfigValidator`: in a deployed profile `school.sms.provider` is `routed` (or, in staging, `console` with its flag);
`school.sms.allow-insecure-urls` must not be set. `SmsStartupCheck` (an `ApplicationRunner`, deployed profiles with `routed` only) refuses to
start when a country enabled for sign-in has no ready provider, is not an enabled country, or when the platform default country has no ready
configuration; the message lists names, never values. `school.sms.defer-config-check=true` lets a first start through (an alert stays open).

## Tests added or changed

`SmsAdaptersTest` (both adapters against a mock HTTP server: requests, encodings, statuses, JSON paths, timeouts, malformed answers, redirects,
URL policy), `SmsDeliveryTest` (routing, retry, fallback, no fallback after a rejection, breaker and alert, deny list, caps, rates, budgets, a
flushed or down Redis), `SmsSignInFlowTest` (generic answer, cooldown, address cap, 503), `SmsSettingsTest` (floors, cross rules, bounds equal the
definitions), `SmsReceiptTest` (signature, token, replay, forged, oversized, unknown), `SmsNoLeakTest` (canaries over logs, tables, audit, events,
answers), `SmsAdminApiTest`, `SmsStartupCheckTest`, `AppendOnlyTablesTest` (the ledger and `SmsRetention`), `RateLimitCallersTest`,
`DeploymentConfigValidatorTest`, the matrix cases, and on the web `sms.test.tsx`, `sms.test.ts`, `sms-privacy.test.ts` and the health tests.

## Decisions to confirm

1. **Credentials by reference.** Names must start with `SCHOOL_SMS_SECRET_`; the compose file passes the example names only (the operator adds
   the ones he invents). Alternative: a mounted secrets directory.
2. **Gateway hosts** are an operator allow-list (`SCHOOL_SMS_GATEWAY_ALLOWED_HOSTS`), not free data, so a platform administrator cannot point a
   provider at an arbitrary host. The built-in Africa's Talking hosts need no entry.
3. **A held-back send is silent**; only the per-address cap (like the other address limits) and a Redis outage (503) are visible to the caller.
4. **The bootstrap administrator needs a working provider** to sign in with a code: first start uses `SCHOOL_SMS_DEFER_CONFIG_CHECK` and a
   configuration written to the database (Runbook 18.2). A seeded bootstrap provider from the environment was not built.
5. **Africa's Talking receipts** are unsigned by the provider: shared-token mode behind a proxy that adds the header, or no receipts.
6. **Per-number caps** count sign-in codes (5) and all texts (8) per hour; the existing request limits (5 and 3 per hour) stay in front.
7. **The Amharic texts** of `console.sms.*` and the `error.sms.*` and `sms.test.message` keys need a native reviewer.

## Hardening after the security review

Each item has a named test (`finding<n>_...` in `SmsHardeningTest`, `SmsHardeningUnitTest`, `SmsRequestLimitsTest`, `SmsStartupCheckTest`,
`AnnouncementChannelsTest`, `SmsReceiptTest`, `SmsAdaptersTest`) and the no-leak canary covers the new paths.

1. **Anonymous cost.** Invitation codes are their own purpose (`INVITE_CODE`). A country's rate and budgets are shared between three classes,
   each counted on its own and in the country total: sign-in codes of existing accounts (all of it), invitation codes and texts (`sms.share.invite_percent`,
   30) and announcements (`sms.share.notice_percent`, 30); the guard keeps the two together at 80 or less. One invitation can cause only
   `sms.invite.per_key_per_day` (5) code texts a day (`AuthRateLimits.inviteKeySms`, 429), and the address cap also counts the IPv6 /48 (4 times the
   cap). The resend cooldown is per flow.
2. **Announcements.** They use their share only (no per-prefix limit: a school's guardians share number ranges; the school caps of the channel stay).
   A text the country's limits hold back is `SmsResult.transientFailure("throttled")`: the announcement channel puts the row back to PENDING with a
   two-minute pause (the rest of the chunk waits too) and gives it up as FAILED `throttled` after six hours.
3. **Who may change a setting.** `SmsSettingsGuard` refuses any `sms.*` change by a signed-in user without `platform.sms.manage` at PLATFORM scope
   (`sms.manage_required`), whichever endpoint it goes through; the settings service audits the change.
4. **Ambiguous failures and the budget.** `SmsResult.ambiguousFailure` (a timeout or a broken connection after the request was written): never
   retried at that provider, at most one other provider is tried. Only failures before anything could be sent (`connect_failed`, `busy`) are
   retried. Every provider call is charged against the budgets (Redis and the ledger count calls, not messages) and all calls of a message
   carry one client reference.
5. **Number type.** Only MOBILE and FIXED_LINE_OR_MOBILE numbers are texted (`number_type_denied`, a sampled ledger row, no alert).
6. **Credentials.** A credential is only a header with one secret reference and an optional fixed scheme word; no secret in the URL or body; the
   overview hides any other header value. Error tokens go through a closed vocabulary (`ErrorCodes`); a message id must be a short token and is
   dropped when it contains a credential of its request; a cost must look like a currency and an amount.
7. **Silent drops.** An enabled country with no configuration or with sign-in off raises a `NO_PROVIDER` alert (shown in the health overview); the
   platform default country cannot be switched off (409 `sms.default_country_required`); the Africa's Talking sandbox is not ready in a deployed
   environment (`sandbox_not_allowed`, also in the startup check); `SCHOOL_SMS_DEFER_CONFIG_CHECK` set while everything is ready keeps a
   `DEFERRAL_STILL_SET` alert open (and logs an error) at every start until the variable is removed.
8. **Breaker and ledger.** A half-open probe is always settled or given back (`CircuitBreaker.release`); a ledger write that fails (or a cost
   over the column) never changes the outcome of a message the provider accepted.
9. **HTTP.** One dedicated bounded pool (32 workers, 64 queued, refused beyond) with one overall deadline for headers and body; on a timeout the
   task is interrupted and the body stream closed. A replaced provider's client is shut down. The blocked ranges include carrier-grade NAT
   (100.64/10), NAT64 (64:ff9b::/96), benchmarking, reserved and IETF ranges. The host is also on the operator's allow-list and is checked again at every
   send; the JDK client cannot pin the connection to the checked address, so the allow-list is what contains a rebinding name.
10. **Smaller.** The provider-save audit row lists the names of the fields that changed (never a value); an Africa's Talking form-encoded receipt is
   covered by a test through the whole filter chain; an unknown, unconfigured and invalid provider id answer the same 404; the resend cooldown is
   per flow.

## Second review (round 2)

Named tests: `round2_finding<n>_...` in `SmsAdaptersTest`, `HttpCallsTest`, `SmsHardeningTest`, `SmsHardeningUnitTest`, `AnnouncementChannelsTest`.

1. **5xx.** Only 425, 429 and 503 are retried at the same provider; every other 5xx and a 408 are ambiguous in both adapters (a parsed Africa's
   Talking answer with 407/500/501 stays transient). `transientStatuses` is validated (failure statuses only, no overlap with success).
2. **Worker pool.** 32 core threads (dropped when idle) and 32 queued; a task that never started within its deadline is a safe `busy`
   (retried, not a breaker failure and the half-open probe is given back) instead of an ambiguous timeout.
3. **Gate order.** The recipient's limits are only looked at first, the country's rate and budgets are counted, and the recipient's counters
   are counted last, so a held-back announcement text cannot use up a person's sign-in allowance. The announcement channel holds the rest of
   the chunk only for a country-level throttle (`throttled`); a number at its own limit (`throttled_recipient`) holds only its own row.
4. **Withdrawn or hidden.** `claim()` joins the announcement and leaves rows of a withdrawn or hidden one alone; a result "held back" that
   arrives after a withdrawal or a moderation hide writes SKIPPED `WITHDRAWN` / `MODERATION`, not PENDING.
5. **Probe.** The charge of the next call is inside the try that gives the half-open probe back.
6. **Validity.** `ProviderRegistry.adapter()` returns nothing for an enabled row that does not validate; both validators refuse unknown
   top-level keys; a key named like a credential in the URL query or the body must be a placeholder.
7. **Default country.** `SmsDefaultCountryGuard` (with the routed sender) refuses a `platform.default_country` without a ready SMS
   configuration (`sms.default_country_not_ready`).
8. **Eviction.** Saving a provider evicts and closes only that provider's client.
9. **Docs and window.** `docs/Database_Design.md` section 4.39 documents the four tables and the new column; the six-hour give-up window of a
   held-back announcement text starts at the first attempt (`announcement_recipients.sms_first_attempt_at`).
