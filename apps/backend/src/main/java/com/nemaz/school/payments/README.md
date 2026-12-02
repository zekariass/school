# `payments` module: the provider-neutral payment core (M22a)

The payment core collects money for something another module owns (a **payable**) through a payment **provider** of the
payable's country. It knows nothing about invoices, listings or plans, and no provider, country or bank is named in its code.
Sources: `docs/Database_Design.md` §4.26 (and its "As built (M22a)" block), spec §61, decisions D30, D37, D42.

Everything here ships **off**: the feature `payments` (default off) gates every school payable, no country has an enabled
provider (`country_payment_providers` is empty), and the only adapter that exists is `SIMULATED`, which runs only in the
`local` and `test` profiles.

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
- **Add your typed column** when your table exists: e.g. M31b adds `payments.invoice_id uuid references invoices` with a
  CHECK that it equals `payable_id` when `payable_type = 'SCHOOL_INVOICE'` (Database_Design §4.26 as built), in your own
  migration. Do not edit this module's migration.
- **Gate your own feature**: school payables are also gated by the `payments` feature of the school; platform charges are
  gated only by your module's own flag and by the providers enabled for the country.
- **Refunds do not exist** (D30, D37): money returned to a payer is a reversal recorded by finance (M29), never a provider call.

## For provider adapters (M22b)

- Implement `domain.PaymentProvider` in `infrastructure`, as a bean whose `code()` is a row of `payment_providers` (seed it in
  your migration) and enable it per country in `country_payment_providers` (data, by an operator; never in code). Methods (banks,
  wallets) are rows of `payment_methods`.
- `verifyWebhook`: the signature first, constant time (`MessageDigest.isEqual`), stale timestamps refused where the provider
  signs one; parse only after; throw `InvalidWebhookException` with a reason (never the parser's exception: it quotes the body).
- `queryStatus`: server to server; map into `ProviderStatus`; a missing field is never success. Every network failure, timeout or
  5xx is `ProviderUnavailableException`. Add timeouts and a circuit breaker; never log a body.
- Pass the provider only what it requires (amount, currency, our merchant reference, the return URL; a payer contact only if the
  provider demands one, and then the minimum).
- Add the adapter's secrets to `DeploymentConfigValidator` (required, not a sample value) and a `KNOWN_*` refusal for any
  development value, with tests; update `docs/security/Threat_Model.md` (TB13) for the new third party.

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

## Jobs

`payments.status-poll` (every minute, ShedLock, returns `Integer`): claims due open payments with `FOR UPDATE SKIP LOCKED`,
leases them five minutes ahead, asks the provider outside any transaction, backs off exponentially (one minute to
`poll-max-backoff`), and ends an unpaid payment as CANCELLED (EXPIRED) after the checkout time plus the grace.

## Tests

`PaymentFlowApiTest`, `PaymentWebhookTest` (the named test of the webhook's `MatrixAllowList` entry), `PaymentPollingTest`,
`PaymentNoSecretLeakTest`, `PaymentReconciliationReportTest`, `domain.PaymentMatchTest`,
`application.SimulatedProviderNeverDeployedTest`, `DeploymentConfigValidatorTest` (payments cases), the payment cases of
`AuthorizationMatrixTest`. Tests use `support.FakePayableSource` (type `TEST_CHARGE`) and drive `SimulatedPaymentProvider`.
