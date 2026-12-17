# `payments` module: the provider-neutral payment core (M22a)

The payment core collects money for something another module owns (a **payable**) through a payment **provider** of the
payable's country. It knows nothing about invoices, listings or plans, and no provider, country or bank is named in its code.
Sources: `docs/Database_Design.md` §4.26 (and its "As built (M22a)" block), spec §61, decisions D30, D37, D42.

Everything here ships **off**: the feature `payments` (default off) gates every school payable, no country has an enabled
provider (`country_payment_providers` is empty), the real adapters `CHAPA` and `ARIFPAY` (M22b) exist only when switched on
with their credentials, and `SIMULATED` runs only in the `local` and `test` profiles.

## The rules every change must keep

1. **A payment is SUCCEEDED only when the provider's own status query confirms it** (D30): the server asks the provider
   (`PaymentProvider.queryStatus`), and `domain.PaymentMatch` requires the provider to report SUCCEEDED for our merchant
   reference (and our provider reference when both sides have one) with exactly the payment's amount and currency. Nothing else
   is success: not a webhook body, not the payer's redirect, not a client. A database CHECK (`ck_payments_success_verified`)
   refuses SUCCEEDED without `verification_status = 'VERIFIED'`.
2. **One path to an outcome.** Every trigger (verified webhook, the payer's confirm, the poller, a resumed attempt) goes through
   `application.PaymentVerifier`: the provider call runs outside any transaction, then one short transaction locks the payment
   row, re-reads it and applies the decision once. SUCCEEDED, its audit row and `PaymentSucceeded` happen exactly once per
   payment, however many duplicates race.
3. **A mismatch needs a person.** A provider answer that claims success for another amount, currency or reference marks the
   payment `verification_status = MISMATCH` (sticky; the payer sees `needsReview`); it never succeeds or fails automatically,
   and it keeps its payable's one live attempt, so nobody can open a second checkout for it until a person resolves it (M29).
4. **Money is never lost.** A FAILED or CANCELLED (expired) payment still turns SUCCEEDED when the provider later confirms a
   matching success; owners must accept a `PaymentSucceeded` after a `PaymentFailed`.
5. **Webhooks** (`POST /api/v1/payments/webhooks/{provider}`, public by design): rate limit per provider and client address
   (fails closed), body size limit, signature verified by the adapter in constant time **before** anything is parsed or
   stored, stale timestamps refused, once per `(provider, event id)` (a PROCESSED or IGNORED event is a replay: 200, no effect),
   a provider outage leaves the event FAILED and answers 503 so the provider retries. The webhook body is never stored or
   logged: `payment_webhook_events.payload` holds the normalized notice (references only).
6. **Data minimisation.** The core stores ids, amounts, codes and references. No payer name, phone, child's name or provider
   body is stored, logged, audited or put in an event (`PaymentNoSecretLeakTest` is the canary). `failure_reason` is a code.
   `payment_transactions` is append-only (trigger) and holds the provider's normalized answer when it changed a payment.
7. **Credentials** (M22b) come from configuration (the secrets store) only, one properties record per adapter with a redacting
   `toString`; never logged, audited, returned or put in an exception. Adapter exceptions carry a code, never a provider's text.
8. **Rate limits** all fail closed: `payment-webhook-ip`, `payment-initiate-user` (each attempt opens a checkout),
   `payment-confirm-user` (each check calls the provider), `payment-reconciliation-export`.

## For modules that own a payable (M31b fees, M27 tutor listings, M31 school plans)

- **Register a `PayableSource` bean** for your payable types (`SCHOOL_INVOICE`, `PLATFORM_INVOICE`, ...: upper-case codes). In
  `resolveForPayer(payer, type, id)` apply your own live access rules (a guardian pays only for a child with an ACTIVE,
  unrestricted link and `can_pay_fees`; a student never pays) and return empty both when the payable does not exist and when
  this payer may not pay it. Return what is due **now**, its currency, the country whose providers apply (the school's, else
  the payer's) and the school the money goes to (`null` for a platform charge). Throw your own `ApiException` when nothing is
  due. Never put a name or text in a `Payable`.
- **Pay through `POST /api/v1/payments`** (`{payableType, payableId, providerCode?}`, `Idempotency-Key`): the core takes the
  amount from you, never from the client. The client opens `checkoutUrl`, and when the payer returns it calls
  `POST /api/v1/payments/{id}/confirm`; it never reads the provider's redirect parameters.
- **Settle in your own listener** of `PaymentSucceeded` (`@ApplicationModuleListener`, idempotent by `paymentId`, e.g. a unique
  `payment_allocations` row per payment): allocations, totals, receipt and notification in **your** transaction. The event is
  delivered at least once and may arrive after a `PaymentFailed` for the same payment (late success). An overpayment is your
  rule (fees: a credit on the student's account).
- **Until your listener has settled a success, refuse new payments of what it paid**: the core's own check only sees live
  attempts of the same payable (and answers 409 `payment.already_paid` when the payable's live attempt succeeded while you were
  being asked), so between SUCCEEDED and your settlement your `resolveForPayer` must not report the amount as still due
  (fees: `InvoicePayables.SETTLING`, 409 `fee.payment_in_progress` for every payable of the invoice).
- **Add your typed column** when your table exists: e.g. M31b adds `payments.invoice_id uuid references invoices` with a
  CHECK that it equals `payable_id` when `payable_type = 'SCHOOL_INVOICE'` (Database_Design §4.26 as built), in your own
  migration. Do not edit this module's migration.
- **Gate your own feature**: school payables are also gated by the `payments` feature of the school; platform charges are
  gated only by your module's own flag and by the providers enabled for the country.
- **Refunds do not exist** (D30, D37): money returned to a payer is a reversal recorded by finance (M29), never a provider call.
- **Register a `PayableReversal` bean** for your types (M29) so that finance can mark one of your payments REVERSED. The core calls
  `reverse` inside the reversal's own transaction after locking the payment row: reverse your effects under your own locks, idempotently,
  or throw a 409 `ApiException` with your code (it rolls everything back). `check` says the same without writing (the console's
  confirmation). Without a bean your type cannot be reversed (409 `payment.reversal_unsupported`). See "Reconciliation and reversals".

## Which provider a payment uses (M22b: country-aware, data only)

- The providers of a payment are the **enabled rows of `country_payment_providers` for the payable's country**, in
  `sort_order` (then code): the first is the country's default, and a payer may name another enabled provider of the country
  (`providerCode`). Rows whose adapter is not configured on the instance, or whose adapter does not collect the payable's currency
  (`school.payments.providers.<code>.currencies`), are skipped. Nothing is cached: an operator's change applies to the next payment.
- A **school payable's country is the school's own** (`tenancy.CountryResolver.forSchool`); an owner that names another country
  is refused (programming error, nothing opened). A platform charge uses the country its owner resolved.
- **Switching a country between providers** (Ethiopia: Chapa or ArifPay) is a data change: `sort_order` or `is_enabled`
  (`docs/ops/Runbook.md` §16). There is no per-school choice: the platform holds one merchant account per provider.
- `PaymentProvidersCheck` logs an ERROR at start (it never refuses to start: one operator row must not take the platform down) when a country enables a provider whose adapter is not
  configured. Methods (banks, wallets, cards) are rows of `payment_methods` linked to their provider by `payment_provider_methods`
  (both seeded by the operator; never a list in code).

## Provider adapters (M22b: `CHAPA`, `ARIFPAY`; later M-Pesa, Flutterwave, Pesapal ...)

- **One bean per provider** in `infrastructure`, conditional on `school.payments.providers.<code>.enabled`, whose `code()` is a
  row of `payment_providers` (seeded in the adapter's migration), with one `@ConfigurationProperties` record (credentials from
  the environment, redacting `toString`) and a constructor that refuses to start without its credentials.
- **Every call through `ProviderHttpClient`**: connect and request timeouts, redirects never followed, answers bounded to 64 KiB,
  one retry of a GET (status query) for a network error or timeout and **never of a POST** (a create may have reached the
  provider; our merchant reference is the provider's idempotency key, so a repeated create is refused there), a circuit breaker,
  a per-instance call limit and a 429's `Retry-After`. No body is logged; exceptions are `ProviderUnavailableException` codes.
- **Send only what the provider requires** (amount, currency, our merchant reference, the return URL; a payer contact only if the
  provider demands it for a hosted checkout, and then the minimum) and assert the request body field by field in the contract test.
- **Map, never decide**: `queryStatus` maps the provider's own answer field by field into `ProviderStatus`; an unknown status is
  PENDING, an HTTP 200 with a failure envelope is "unavailable", a missing field is reported missing (never filled in from the
  request: a provider that does not report its currency gives no currency, and `PaymentMatch` refuses success). Amounts go
  through `ProviderAmounts` (exact, `currencies.minor_units`, never rounded).
- **Webhooks**: the provider's own signature over the raw body, in constant time, before parsing; when a provider signs nothing
  (ArifPay), a per-payment HMAC token in the notification URL we give it (`WebhookRequest.query`). Where the provider sends no
  event id, the event id is the SHA-256 of the signed body. Throw `InvalidWebhookException` with a reason (never the parser's
  exception: it quotes the body).
- **Contract tests without network**: a stub on the loopback interface serving the provider's documented answers, stored as test
  resources with a `SOURCES.txt` naming each page; success, failure, pending, cancelled, amount, currency and reference
  mismatches, malformed answers, HTTP 200 failures, timeouts, 5xx, and every webhook refusal.
- **Deployment rules** in `DeploymentConfigValidator` (required, not a sample or test value, https, the provider's test mode
  refused in production), a Threat_Model row for the new third party (TB13) and a Runbook entry.
- Per provider (details, documentation read and what must be confirmed in each sandbox: `docs/as-built/M22b.md`):
  - **Chapa**: `POST /v1/transaction/initialize` (`amount`, `currency`, `tx_ref`, `return_url`), `GET /v1/transaction/verify/{tx_ref}`;
    webhook `x-chapa-signature` = hex HMAC-SHA256(secret hash, raw body) only (the static `chapa-signature` is refused);
    `expected-mode` keeps test-mode answers out of production.
  - **ArifPay**: `POST /api/checkout/session` (`nonce` = our reference, one generic item, `currency`, redirect URLs, our
    per-payment `notifyUrl`), `GET /api/checkout/session/{sessionId}`; the notification is authenticated by our token
    (`sig` = base64url HMAC-SHA256(our key, "arifpay-notify:v1:" + ref)) and its `nonce`; ArifPay does not retry notifications,
    so the status poller matters.

## API

| Endpoint | Who | Notes |
|---|---|---|
| `POST /api/v1/payments` | the payer (the owner's `PayableSource` decides) | 201 new, 200 resumed; 404 `payment.payable_not_found` (also when the school's `payments` feature is off), 422 `payment.no_provider`, 409 `payment.in_progress` / `payment.already_paid`, 503 `payment.provider_unavailable`, 429 `payment.rate_limited`; `@Idempotent` |
| `GET /api/v1/payments/{id}` | the payer | 404 `payment.not_found` for everybody else |
| `POST /api/v1/payments/{id}/confirm` | the payer | asks the provider now; 503 `payment.provider_unavailable`; rate limited |
| `POST /api/v1/payments/webhooks/{provider}` | the provider (signature) | public; 401 `payment.webhook_invalid`, 404 `payment.webhook_provider_unknown`, 413 `payment.webhook_too_large`, 429, 503; hidden from OpenAPI |
| `GET /api/v1/platform/payments/reconciliation.csv?from&to&providerCode` | `platform.payments.read` (platform administrators) | manual reconciliation; UTC days, at most 93; audited; rate limited; no payer data |

## Settings (`school.payments.*`)

`checkout-ttl` (PT30M), `expiry-grace` (PT15M), `webhook-max-bytes` (65536), `webhook-per-minute` (300 per provider and
address), `initiate-per-hour` (20 per payer), `confirm-per-minute` (10 per payer), `poll-batch` (50), `poll-max-backoff` (PT1H),
`return-url` (`SCHOOL_PAYMENTS_RETURN_URL`, https in deployed profiles), `reconciliation-max-days` (93);
`simulated.enabled` (default false; refused outside `local`/`test`), `simulated.webhook-secret`, `simulated.tolerance` (PT5M).

`providers.chapa.*` (`SCHOOL_PAYMENTS_CHAPA_*`): `enabled` (false), `base-url` (`https://api.chapa.co`), `secret-key`,
`webhook-secret`, `currencies`, `expected-mode` (`live` required in production). `providers.arifpay.*`
(`SCHOOL_PAYMENTS_ARIFPAY_*`): `enabled` (false), `base-url`, `api-key`, `webhook-secret` (ours, 32+ characters), `notify-url`
(`https://<api host>/api/v1/payments/webhooks/ARIFPAY`), `currencies`, `sandbox` (refused in production), `item-name`
("Payment"). Both: `connect-timeout` (PT5S), `request-timeout` (PT20S), `max-calls-per-minute` (120), `failure-threshold` (5),
`open-for` (PT30S).

## Jobs

`payments.status-poll` (every minute, ShedLock, returns `Integer`): claims due open payments with `FOR UPDATE SKIP LOCKED`,
leases them five minutes ahead, asks the provider outside any transaction, backs off exponentially (one minute to
`poll-max-backoff`), and ends an unpaid payment as CANCELLED (EXPIRED) after the checkout time plus the grace.

## Reconciliation and reversals (M29)

Owner decision of 16 December 2026: reconcile **without** the providers' settlement report files for now, with a pluggable import point for
them. As built: `docs/as-built/M29.md`; schema: Database_Design §4.26 "As built (M29)"; finance steps: Runbook 20.4. Ships off
(`payments.reconciliation.enabled`, platform setting, default false).

1. **The run** (`PaymentReconciler`, job `payments.reconcile`: every minute, ShedLock, returns `Integer`; a run finance asked for, else the
   nightly one after `daily-at`) asks each provider's **status API only** (never a create) about: open payments older than `stale-after`,
   FAILED and CANCELLED ones and SUCCEEDED ones of the window (`payments.reconciliation.window_days`, default 14), and every payment held as
   MISMATCH that a person has not closed, whatever its age. A payment is asked again after `recheck-after`; a REVERSED one never. Provider calls
   run outside any transaction.
2. **What it does with the answer.** An open, FAILED or CANCELLED payment goes through `PaymentVerifier.applyAnswer` (trigger `RECONCILE`), the
   one path to an outcome: a matching success is applied **once** (row lock; `PaymentSucceeded` once; owners idempotent by payment) and kept as
   a `MISSED_SUCCESS` discrepancy RESOLVED by the system (`AUTO_APPLIED`); a success with another amount, currency or reference becomes the
   sticky MISMATCH plus an OPEN discrepancy. **A SUCCEEDED payment is never changed automatically**: when the provider now answers otherwise
   (another amount, failed, unknown) it is an OPEN discrepancy for a person. A MISMATCH payment is re-asked and stays in the queue.
   (SUCCEEDED-but-not-VERIFIED cannot exist: `ck_payments_success_verified`.)
3. **Throttling.** `max-calls-per-run` (500), `calls-per-minute` per provider across instances (rate limit `payment-reconcile-provider`, fails
   closed: a refusal ends that provider's part of the run, Redis down fails the run), `max-consecutive-errors` (3) provider errors in a row and
   the provider is left alone for the run; a failing payment backs off (one hour doubling to `max-backoff`, 24 h). One REQUESTED or RUNNING
   run at a time (partial unique index); a run RUNNING longer than `stale-run-after` (1 h) is marked FAILED (`ABANDONED`).
4. **Discrepancies** (`payment_discrepancies`): kind, what we had, what the provider said, when found and last seen. One OPEN row per payment and
   kind (seen again: `seen_count`); decided once, RESOLVED or IGNORED, with who, when and a code (trigger); the same observation is not raised
   again after a decision, a different one is. Deciding never moves money, except **RETURNED_TO_PAYER** of a mismatch kind on a MISMATCH
   payment (the return's reference required): the payment ends FAILED (`MISMATCH_RETURNED`), `PaymentFailed` follows, and the payable can be
   paid again. A mismatch is never accepted as a success (D30).
5. **Reversal** (`PaymentReversals`, `POST /platform/payments/{id}/reversal`): a SUCCEEDED, VERIFIED payment becomes REVERSED with a reason
   code (`REFUND_OUTSIDE`, `CHARGEBACK`, `PROVIDER_REVERSED`, `OTHER`) and the provider's or bank's reference, always the whole payment, in
   **one transaction**: payment row locked; the owner's `PayableReversal.reverse` (or its 409); status REVERSED; a `payment_transactions` row
   (REVERSAL, FINANCE, `provider_status` REVERSED); the append-only `payment_reversals` row (a deferred trigger refuses a REVERSED payment
   without it); every OPEN discrepancy of the payment RESOLVED as `REVERSAL_RECORDED`; audit `payment.reversed` (ids and codes, **never an
   amount or the reference**); `payments.PaymentReversed` (ids and codes). Lock order: the payment, then the owner's rows; deciding a
   discrepancy takes the payment first too.
6. **Owners** (each in its own module): `fees.application.FeePaymentReversals` (the manual-payment void rule: negative allocations, invoice
   reopened, credit reversed, receipt VOIDED `RETURNED`; 409 `fee.credit_in_use`, `fee.reversal_not_settled`, `fee.invoice_not_payable`),
   `billing.application.PlatformInvoiceReversals` (the administrator's void of a PAID invoice, `REFUNDED`; 409 `billing.reversal_not_settled`,
   `billing.reversal_state`), `tutoring.application.TutoringPaymentReversals` (allowed only when tutoring's own RECORDED refunds equal the
   whole payment; 409 `tutoring.reversal_refund_first`). Listener: `settlements.application.SettlementReversals` (credit if missing, then the
   reversal, idempotent; the sweep stays the safety net).
7. **Settlement reports** (not built): `domain.SettlementReportParser` is the import point (no implementation), with the tables
   `payment_settlement_reports` and `payment_settlement_lines` (append-only, a line matched once) and discrepancies with source
   `SETTLEMENT_REPORT`. Missing: a parser per provider (from the owner's sample files), the upload endpoint (who, size, a second person), the
   matching pass and its tests.
8. **Data.** Finance sees ids, codes, amounts and references, never a payer (`PaymentSummary` has no payer column); a lookup by reference is a
   POST body, audited without the value; the references finance types live only in `payment_reversals`, `payment_transactions` and
   `payment_discrepancies` (`PaymentReconciliationNoLeakTest`).

| Endpoint (`platform.payments.reconcile`, platform scope) | Notes |
|---|---|
| `GET /api/v1/platform/payments/reconciliation` | overview: on/off, window, open discrepancies per kind, last and open run |
| `GET|POST /api/v1/platform/payments/reconciliation/runs` | list; request a run (201, `@Idempotent`; 403 `payment.reconciliation_disabled`, 409 `payment.reconciliation_running`, 10 an hour) |
| `GET /api/v1/platform/payments/discrepancies[?status&kind&providerCode&schoolId&paymentId]`, `GET .../{id}` | keyset; the detail carries the payment and its history |
| `POST .../discrepancies/{id}/resolve` `{resolutionCode, reference?}`, `POST .../{id}/ignore` `{reasonCode}` | 409 `payment.discrepancy_decided`, `payment.discrepancy_resolution_invalid`; 400 `payment.discrepancy_reference_required` |
| `POST /api/v1/platform/payments/lookup` `{reference}` | merchant or provider reference, exact; 404 `payment.not_found` |
| `GET|POST /api/v1/platform/payments/{paymentId}/reversal` | preview (allowed, refusal code, effects per owner); reverse (201, `@Idempotent`, 30 an hour) |

Rate limits (all fail closed, `RateLimitCallersTest.MUST_BE_CLOSED`): `payment-reconcile-provider`, `payment-reconcile-request`,
`payment-reversal-write`, `payment-discrepancy-write`, `payment-reconcile-lookup`. Properties `school.payments.reconciliation.*`:
`stale-after` (PT2H), `recheck-after` (P2D), `max-calls-per-run` (500), `calls-per-minute` (60), `max-consecutive-errors` (3), `max-backoff`
(PT24H), `daily-at` (02:30 UTC), `stale-run-after` (PT1H).

## Tests

`PaymentReconciliationTest`, `PaymentReconciliationNoLeakTest` (M29; the owners' reversal tests are `fees.FeePaymentReversalTest`,
`tutors.TutorListingReversalTest`, `tutoring.TutoringPaymentReversalTest`, `settlements.SettlementReversalEventTest`),
`PaymentFlowApiTest`, `PaymentWebhookTest` (the named test of the webhook's `MatrixAllowList` entry), `PaymentPollingTest`,
`PaymentNoSecretLeakTest`, `PaymentReconciliationReportTest`, `domain.PaymentMatchTest`,
`application.SimulatedProviderNeverDeployedTest`, `DeploymentConfigValidatorTest` (payments cases), the payment cases of
`AuthorizationMatrixTest`. Tests use `support.FakePayableSource` (type `TEST_CHARGE`) and drive `SimulatedPaymentProvider`.
M22b: `infrastructure.ChapaPaymentProviderTest`, `infrastructure.ArifPayPaymentProviderTest` (contract tests against the
documented answers in `src/test/resources/payments/<provider>`), `infrastructure.ProviderHttpClientTest`,
`infrastructure.ProviderAmountsTest`, `infrastructure.ProviderAdaptersWiringTest`, `application.PaymentProviderSelectionTest`,
`application.PaymentWebhooksQueryTest`, `PaymentCountryTest`.

## Data governance (M21b)

`application/PaymentsDataSubject` is the module's `PersonalDataHook`. Export: the person's own payments as the payer (what it was for,
the amount, status, references, times) and the provider's status changes; never a webhook body. Erasure keeps every payment and its
append-only transactions as financial records (`LEGAL_RECORD`, the period is counsel's) and clears the checkout link of a payment that
is no longer live.
