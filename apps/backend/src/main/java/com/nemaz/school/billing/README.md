# `billing` module: what the platform charges (M27 part B)

Invoices of the **platform itself** (Database_Design §4.26 `platform_invoices`): a tutor's listing (M27b) and a school's plan (M31). It sits between the
price list (`subscriptions.PlanPricing`), the payment core (`payments`) and the module that owns the subscription (`tutors` today). It knows no
tutor: the owner plugs in through `PlatformInvoiceSubscriber`. Sources: D35, D46 (the platform's merchant account collects), D30, D37,
`docs/as-built/M27b.md`.

## Rules every change must keep

1. **An issued invoice never changes.** `issue` copies the quote (price version, currency, amount, list amount, promotion) and the number
   (`PI-<year>-<6 digits>`, a gapless counter per platform and year); the trigger of the tutor listing subscription migration refuses any edit of what it says and any delete. Only the
   status moves (ISSUED, PAID, VOID; allowed transitions only), the period it finally covers, the payment and subscription links, and the tutor link
   (to null on erasure). So a price change reaches the next invoice only, and the history of what was charged is the table.
2. **The payable** (`PlatformInvoicePayables`, type `PLATFORM_INVOICE`): the amount, currency and the country whose providers apply come from the invoice
   row, never from a client; the payee is the platform (`school_id` null, the platform's merchant account, never a school). Who may pay is the subscriber
   module's live rule (`mayPay`); anybody else, an unknown and a void invoice are "not found" (404 from the core). 409 `billing.nothing_due` (paid),
   `billing.invoice_expired` (past its last valid UTC day, `due_date`), `billing.payment_in_progress` (a payment the provider confirmed that is not settled yet).
3. **Success comes only from the payment core** (`PaymentSucceeded`, verified with the provider, D30). `PlatformInvoiceSettlement` re-reads the payment
   (SUCCEEDED and VERIFIED, a platform invoice), locks the subscriber and then the invoice (the one lock order of the module, also used by the administrator's void; the subscriber's own mutations lock their own row first), records the payment once (`platform_invoice_payments`, key = payment id) and, in the
   **same transaction**, calls `PlatformInvoiceSubscriber.settled` and marks the invoice PAID with the period really bought. An exception rolls it all
   back and the outbox delivers the event again. A verified payment that is not needed (the invoice is already paid, was voided by the platform, belongs
   to nobody any more, or the amount is not the invoice's) is recorded as `SURPLUS` and audited, applied nowhere: money is never lost and never counted
   twice, and finance returns it outside the system (D37). A late success of an invoice the system voided as `EXPIRED` is still applied.
4. **Reversal** (`PlatformInvoiceAdmin.voidInvoice`, `platform.billing.manage`): voiding a PAID invoice records that the money was returned outside the
   system and has the subscriber take back the period (`reversed`); voiding an open one cancels it. The `payments` row stays as the provider confirmed
   it (M29's reconciliation reads both; its reversal should call this).
5. **Expiry** (job `billing.invoice-expiry`, hourly, ShedLock, returns `Integer`): an invoice nobody paid by its due date is VOID (`EXPIRED`), unless a
   payment of it is still going on (initiated or pending at the provider, or confirmed and not settled yet: `PlatformInvoices.paymentInProgress`, one
   definition); asking for a new one at the tutor's side does the same at once, and answers 409 `billing.payment_in_progress` while a payment is going on.
5a. **Prices are for a billing period** (`plan_prices.billing_period`, the plan's period when the version was added, never changed) and a price is only
   set in a currency that an enabled provider of its country collects (`PriceCurrencyPolicy`, 422 `billing.currency_not_collectable`).
6. **No text, no person.** Invoices and payments hold ids, amounts, dates and codes (`description` is the code `TUTOR_PRO MONTHLY`); audit rows carry ids,
   codes and amounts (`billing.invoice.issue|paid|void|reverse|expire|surplus_payment`). No tax lines: the model has none (a decision for the owner and
   counsel when invoices become tax documents).
6a. **Subscriber types** (M31): `TUTOR` (column `tutor_id`, owner `tutors`) and `SCHOOL` (column `school_id`, owner `schoolbilling`). Every
   query reads the subscriber through `subscriberColumn(type)` or the `case subscriber_type ...` expression, never `tutor_id` alone. A school's
   invoice is issued with `PlatformInvoices.Sizing` (student count, pricing mode, size discount, school discount, its id and basis points), which
   the invoice keeps forever; `amount = standard − size discount − school discount` is a CHECK. One open invoice per subscriber (two unique
   indexes). A school's void reason `REPLACED` means the school asked for another plan.
7. **Dependencies:** `billing` uses `payments` and `subscriptions` (and `common`, `audit`), and is used by `tutors` and `schoolbilling`; it depends on no subscriber module
   (`ModularityTest`). `subscriptions` must not depend on `payments` or `billing` (`tenancy` depends on `subscriptions`, `payments` on `tenancy`).
8. A new subscriber type implements `PlatformInvoiceSubscriber` once (`subscriberType`, `mayPay`, `settled`, `reversed`) and issues through
   `PlatformInvoices`; a new endpoint needs a case in `AuthorizationMatrixTest`.

## API

| Endpoint | Who | Notes |
|---|---|---|
| `GET /api/v1/platform/billing/invoices?status&subscriberType&countryCode&subscriberId&cursor&limit` | `platform.billing.manage` | keyset, newest first, ids and amounts only; `countryCode` (case-insensitive) and `subscriberId` (the tutor) narrow it (M27c) |
| `GET /api/v1/platform/billing/invoices/{id}` | `platform.billing.manage` | 404 `billing.invoice_not_found` |
| `POST /api/v1/platform/billing/invoices/{id}/void` | `platform.billing.manage` | `{reasonCode: REFUNDED|MISTAKE|FRAUD|OTHER}`; 409 `billing.invoice_void`; audited |

The school's own plan invoices are in `schoolbilling` (`/schools/{id}/billing/invoices`). The tutor's own invoice endpoints are in the `tutors` module (`/tutors/me/listing-subscription/invoices`). Paying is `POST /payments` of the payment core.
