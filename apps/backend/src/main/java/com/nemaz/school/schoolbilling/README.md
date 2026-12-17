# `schoolbilling` module: what a school pays the platform for its plan (M31)

A school pays **yearly** for a plan (`SCHOOL_BASIC`, `SCHOOL_STANDARD`, `SCHOOL_PREMIUM`; the free plan has no price). The price depends on the
**size of the school**: its `school_students` rows with status `ACTIVE` at the moment of the quote or the invoice. The price list is
`subscriptions` (`PlanPricing.quoteForSchool`, `SchoolPriceCalculator`), the invoice and the payment are `billing`'s (`PlatformInvoices`,
payable `PLATFORM_INVOICE`, the platform's merchant account, D46), and this module owns what paying buys (`SchoolInvoiceSubscriber`), the
trial, the grace, the reminders and the per-school discounts. Sources: owner decisions of 16 December 2026, D35, D37, D42, D46,
`docs/as-built/M31.md`.

## Rules every change must keep

1. **Ships off.** `school_billing.enabled` (default false; platform, country or school scope). Off: every school endpoint answers 403
   `school_billing.disabled` (after the 404/403 of `SchoolGate`), the payable is "not found", the job sends no reminder, the menu item is hidden.
2. **Prices are data** (D42). A school plan's STANDARD price version has a mode: `FLAT` (one amount), `BAND` (size bands with an amount and a
   discount each; `amount_minor` of the version is 0) or `PER_STUDENT` (an amount per student; tiers carry **graduated** volume discounts: the
   discount of a tier applies to the students in it, so one more student never lowers the price). Tiers start at 0, follow each other without a
   gap and the last is open (`SchoolPriceCalculator.validate`); they are written with the version and never edited (`plan_price_tiers_guard`).
   Promotions are refused for school plans (409 `billing.promotion_not_supported`): use a per-school discount. A FLAT price of 0 (the seeded
   placeholders) is not sellable. School plans are billed `YEARLY` only (400 `billing.period_not_supported`).
3. **Arithmetic** in whole minor units, never floating point: list = band amount, or Σ students × unit per tier; size discount = per tier
   `round_half_up(subtotal × bp / 10000)`; school discount = `round_half_up((list − size discount) × bp / 10000)`; amount = list − size
   discount − school discount (≥ 0). A database CHECK keeps `amount_minor = standard_amount_minor − size_discount_minor − school_discount_minor`
   on school invoices.
4. **The invoice is a snapshot.** It copies the price version, the student count, the mode, both discounts (and the discount's id and basis
   points) and never changes (trigger). A school that grows or shrinks pays the new size on its next invoice. One open invoice per school
   (unique index): asking again for the same plan answers it (200), another plan voids it (`REPLACED`) unless money for it may still arrive
   (409 `billing.payment_in_progress`); a stale one is voided (`EXPIRED`) and replaced.
5. **Periods** are 12 calendar months in the school's own zone. While a billing run gives the school its plan (trial, paid year or grace) the
   next year starts where the run ends; otherwise when the payment takes effect. At most one year ahead (409 `school_billing.paid_ahead`). The
   plan of a paid year in force is not changed (409 `school_billing.plan_change_unsupported`; proration is a follow-up); during a trial or the
   grace another plan may be bought.
6. **Trial** once per school and only for a school that never had any subscription row (`school_billing.trial_days`, default 90, 0 = none), of
   a plan with a sellable price that fits the school's size; no grace.
7. **Unpaid**: after the year ends the run is `PAST_DUE` and the school **keeps its plan** for `school_billing.grace_days` (default 30); then
   it is `EXPIRED` and the school falls back to the `SCHOOL_FREE` entitlements (the existing rule of the subscriptions module). **No data is
   ever deleted.** Entitlements read `grace_ends_at` against the clock (`SubscriptionRepository.findCovering`), so a late job never keeps or
   drops a plan; every run change publishes `SubscriptionAssigned` so the cached configuration is evicted.
8. **A plan assigned by hand** (P1, `billing_managed = false`) blocks billing while it is in force (409 `school_billing.managed_by_platform`);
   a payment that arrives anyway ends it and starts a paid year (money is always honoured).
9. **Lock order:** the school's billing lock (`SchoolBillingLock`, a transaction advisory lock) before any invoice row, on every path: issue,
   trial, settlement, reversal (billing calls `lock`), the job, discounts.
10. **Who:** `school.plan.manage` (PLATFORM_ADMIN, COUNTRY_ADMIN, ORGANIZATION_ADMIN, SCHOOL_ADMIN; not the fee finance roles by default) reads,
    tries, asks for invoices and pays (`mayPay` reads it live for the signed-in payer). Prices, tiers, discounts and every `school_billing.*`
    setting need `platform.billing.manage` at platform scope (`SchoolBillingSettingsGuard` for settings, whatever endpoint carries them).
11. **No text, no person in notices.** `SCHOOL_PLAN_ENDING|GRACE|EXPIRED|PAID` go to the school's plan managers with the school's name only
    (never an amount, plan, count, date or discount), once per run, end and offset. The discount note lives only in its row (never audit, events,
    notices or logs; the request record redacts it). Audit rows: `school_billing.trial_start|paid|reversed|lapse|discount.create|discount.revoke`
    and the billing module's invoice rows.

## Settings (platform or country; the switch also school)

`school_billing.enabled` (false), `trial_days` (0..365, 90), `grace_days` (1..120, 30), `renewal_reminder_days` ([30, 7, 1]),
`grace_reminder_days` ([7, 1]), `invoice_valid_days` (1..90, 30).

## API

| Endpoint | Who | Notes |
|---|---|---|
| `GET /api/v1/schools/{id}/billing` | `school.plan.manage` | state `NONE|MANUAL|TRIALING|ACTIVE|GRACE|EXPIRED`, plan, dates, student count, trial, discount, open invoice, `blocked` |
| `GET .../billing/quotes` | same | every plan with a sellable price in the school's country, priced for the school now (lines, discounts, `fits`) |
| `POST .../billing/trial {planCode}` | same | 409 `trial_unavailable|trial_used|plan_too_small`, 422 `no_price`, 429 |
| `POST .../billing/invoices {planCode}` | same, `@Idempotent` | 201 new / 200 open; 409 `managed_by_platform|paid_ahead|plan_change_unsupported|plan_too_small|nothing_to_pay`, 422 `no_price` |
| `GET .../billing/invoices`, `GET .../billing/invoices/{invoiceId}` | same | keyset; a paid invoice is the receipt |
| `GET /api/v1/platform/billing/school-discounts` | `platform.billing.manage` | in force or scheduled, keyset |
| `GET/POST /api/v1/platform/billing/schools/{id}/discounts` | same | create: percent (bp 1..10000), reason code, note ≤ 500, days in the school's zone; 409 `discount_overlaps` |
| `POST .../discounts/{discountId}/revoke` | same | 409 `discount_revoked` |

Paying is `POST /payments {payableType: PLATFORM_INVOICE, payableId}`; prices by size are `POST /platform/billing/plans/{code}/prices` with
`pricingMode` and `tiers`; a reversal is the billing module's void of a paid invoice.
