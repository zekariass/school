# `settlements` module: paying schools out (decision D46)

The platform's merchant account (the payment core, `payments`, M22) collects what families pay in the app for a school (fees, M31b). This
module keeps what the platform owes each school and records how platform finance pays it out. Pattern: the tutor payouts of M49 (D60):
**a payout is a record of a bank transfer made outside the system**, approved by two different people whatever the amount. No
provider payout or split-settlement API is called. As-built: `docs/as-built/D46.md`; schema: `docs/Database_Design.md` §4.44; finance steps:
Runbook 20.3; threats: Threat_Model T-530 to T-536.

The module depends only on `payments` (the `PaymentSucceeded` event), `tenancy` (settings, the country of a school, its name), `audit`,
`notifications`, `governance` (the data-subject hook), `system` (rate limits) and `common`. It reads the `payments` row and the `receipts`
number of a payment with read-only SQL (as the fee settlement and the analytics do); it never writes another module's table.

## Rules every change must keep

1. **Ships off.** `settlements.enabled` (PLATFORM, COUNTRY; default false) gates the school's pages (every school endpoint but the overview
   answers 403 `settlement.disabled`; the overview says `enabled: false` and nothing else), registering an account, creating and approving a
   payout. **The ledger is kept whatever it says** (a credit is bookkeeping of money already received), and a transfer that was made is always
   recordable (PAID and FAILED need no switch).
2. **The ledger is append-only** (`school_settlement_entries`; trigger, retention hatch only; `AppendOnlyTablesTest`). Signed minor units in the
   payment's currency (the school's country's, never a literal). Entry types: `PAYMENT` (+), `PROCESSING_COST` (−), `REVERSAL` (−),
   `PROCESSING_COST_REVERSAL` (+), `PAYOUT` (−), `PAYOUT_RETURNED` (+). Idempotent per payment and type, and per payout and type (unique
   indexes). Balance = the sum of the entries; *pending* = entries with `available_at` in the future; *available* = the rest.
3. **Credits** come only from a SUCCEEDED (or already REVERSED), VERIFIED payment with a `school_id` (any school payable): the listener of
   `PaymentSucceeded` re-reads the row (never the event's fields) and writes `PAYMENT` with `available_at = completed_at + settlements.hold_days`
   (of the school's country, at credit time), plus `PROCESSING_COST` = floor(amount × `settlements.processing_cost_bps` / 10 000) with the same
   availability when above 0 (the rate is stored on the row). Cash, cheques, deposit slips and credit uses never enter: they are not payments of
   the core. The job `settlements.sweep` (every five minutes, ShedLock, `Integer`) credits a verified school payment the listener missed.
4. **Reversals**: platform finance marks a payment `REVERSED` in the payment core (M29) and `payments.PaymentReversed` follows;
   `SettlementReversals` credits the payment if the ledger has not yet and writes `REVERSAL` and, when a cost was taken,
   `PROCESSING_COST_REVERSAL` at once (idempotent; the sweep stays the safety net and writes them for a payment it finds REVERSED), once, under
   the school's lock, available with what they reverse (at once when that was
   already available). A reversal in the hold period nets the pending balance to zero; one after a payout lowers the next payout (the available
   balance may go negative, and then nothing can be paid out until new money covers it).
5. **Lock order**: the school's settlement lock (`SettlementLedger.lock`, a transaction advisory lock on `settlement:<school>`) first, then rows
   (the account, the payout). Every payout decision, every account change and rejection, and every reversal take it; credits take none.
6. **Payouts** (`SchoolPayouts`): one open payout per school (partial unique index; the loser is 409 `settlement.payout_open_exists`). A payout
   covers the school's uncovered payment-side entries available at its cut-off (default now, never in the future) in the currency of the
   school's country, written in **one statement** (CTE) so the amount, the line count and the lines cannot disagree. Nothing to cover, or a sum
   of 0 or less, is 409 `settlement.nothing_to_pay`. Creating, approving and the second approval check that the amount is at most the school's
   available balance now (409 `settlement.payout_exceeds_balance`). **Every payout needs two approvals, whatever the amount** (owner decision,
   16 December 2026; there is no threshold setting): the first (CREATED → UNDER_REVIEW) by any finance person, the creator too; the second
   (UNDER_REVIEW → APPROVED) by somebody who is **neither the creator nor the first approver** (409 `settlement.payout_second_person`), so at
   least two people always decide. The trigger has no CREATED → APPROVED, and CHECKs require both approvals for APPROVED/PAID/FAILED and the
   second approver to differ from the first approver and the creator. PAID needs a bank reference and writes `PAYOUT`; FAILED
   writes `PAYOUT_RETURNED` and releases the lines; REJECTED releases the lines; an APPROVED payout is rejected only with `NOT_TRANSFERRED`.
   FAILED with `WRONG_ACCOUNT` or `ACCOUNT_CLOSED` sends the account back to UNVERIFIED. States are a trigger; the amount, account and cut-off of
   a payout never change (trigger).
7. **Statement lines** (`school_payout_lines`) change only by their one-time release (trigger); a partial unique index lets an entry be covered
   by one live payout at most.
8. **Accounts** (`SchoolPayoutAccounts`): one live account per school, registered by `school.fees.manage` at the school; the number is sealed
   (`AccountNumberCipher`, AES-256-GCM, keys `school.settlements.encryption.*`, AAD `school-payout-account:<id>:number`, 503
   `settlement.encryption_unavailable` without a key), the last four in the clear, every answer masked. Registering replaces the live account
   (its holder and envelope are erased), starts UNVERIFIED, is refused while a payout to the live account is open (409
   `settlement.account_in_use`) or for the same number (409 `settlement.account_exists`), is **not** `@Idempotent` (the store would keep the
   body) and tells every other finance person of the school (`SCHOOL_PAYOUT_ACCOUNT_CHANGED`, not switchable).
9. **Nobody acts on their own**: who registered an account never verifies, rejects or reads it (409 `settlement.account_own`; CHECK) and never
   creates, approves, pays, rejects or fails a payout to it (409 `settlement.payout_own`; the registrar is copied onto the payout for a CHECK).
10. **Data minimisation**: audit rows carry ids, codes and counts, **never an amount**, a number, a holder, a bank or a reference
    (`SettlementNoLeakTest`); request records with a number redact `toString`; notices carry the school's name only.

## Endpoints

| Endpoint | Who |
|---|---|
| `GET /api/v1/schools/{id}/payouts/overview` | `school.fees.manage` at the school (404 for who cannot see it, 403 for a member without it) |
| `POST .../payouts/account` | same; 403 `settlement.disabled` while off |
| `GET .../payouts/entries`, `GET .../payouts`, `GET .../payouts/{payoutId}`, `.../lines`, `.../statement.csv` | same |
| `GET /api/v1/platform/school-payouts/balances`, `/balances.csv` | `platform.school_payouts.manage` (platform scope) |
| `GET .../accounts`, `GET .../accounts/{id}/number` (no-store, audited), `POST .../accounts/{id}/verify`, `/reject` | same |
| `GET|POST .../payouts` (`@Idempotent` create), `GET .../payouts/{id}`, `/lines`, `POST .../payouts/{id}/approve`, `/second-approve`, `/reject`, `/paid`, `/failed` | same |

## Settings, permission, notifications, limits

Settings (`R__20`, need `platform.school_payouts.manage` at platform scope through any endpoint: `SettlementSettingsGuard`):
`settlements.enabled` (false), `settlements.hold_days` (7, 0..90), `settlements.processing_cost_bps` (0, 0..2000, PLATFORM only). There is
no approval threshold: two people approve every payout. Permission `platform.school_payouts.manage` (PLATFORM_ADMIN). Notification types
`SCHOOL_PAYOUT_PAID|FAILED`, `SCHOOL_PAYOUT_ACCOUNT_VERIFIED|REJECTED|CHANGED` to the holders of `school.fees.manage` granted at the school.
Rate limits (fail closed): `settlement-account-write` (10/h), `settlement-number-read` (60/h), `settlement-payout-write` (300/h),
`settlement-export` (20/h).

## Tests

`SchoolPayoutsTest`, `SchoolPayoutConcurrencyTest` (four racing creations; three racing second approvals; an approval racing a reversal), `SettlementNoLeakTest`,
`AppendOnlyTablesTest#schoolSettlementEntriesAndPayoutLinesRefuseEditsAndOnlyTheRetentionHatchDeletes`, `AuthorizationMatrixTest.schoolPayoutCases`,
`RateLimitCallersTest`. Web: `apps/web/lib/settlements/core.test.ts`, `apps/web/components/settlements/privacy.test.ts`.
