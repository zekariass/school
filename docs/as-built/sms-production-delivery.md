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
