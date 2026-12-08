# `fees` module (M31a: structures, schedules, automatic invoicing; M31b: payments, cash, receipts)

School fees. Part 1 (M31a) bills; part 2 (M31b) takes the money: in-app payments through the payment core (`payments` module, M22a),
cash, cheques and deposit slips recorded by the school, allocations, credits and receipts. Verified external transfers (claims) are
M31c and reports M31d. Spec: `docs/Database_Design.md` §4.28, §4.26 and §4.36 (with their "As built" blocks),
`docs/Education_Platform.md` §134.7, decisions D15, D16, D30, D37, D42, D45. As-built notes: `docs/as-built/M31a.md`,
`docs/as-built/M31b.md`.

## Rules every change must keep

- **Ships off.** Feature `fees` defaults to off and is entitled to SCHOOL_PREMIUM and ENTERPRISE. Every staff endpoint answers 403
  `fee.feature_disabled` without it (after the 404/403 of `SchoolGate`); guardian endpoints answer empty lists and 404.
- **Money** is `bigint` minor units in the currency of the school's country (`CountryResolver.forSchool(...).currencyCode()`), never a
  literal. An invoice line copies the fee item's name and amount when the invoice is issued: changing an item never changes an invoice.
- **Who sees what.** Staff: `school.fees.read` (look), `school.fees.manage` (set up and run); `school.staff.manage` hands out the two
  finance roles (`FeeRoleService`, the generic role endpoint cannot, because a school administrator does not hold the role's
  permissions). Guardians: only an ACTIVE, not custody-restricted `student_guardians` link with `can_view_fees` (`GuardianAccess`,
  read on every request). Teachers and students have no endpoint and no balance anywhere. Discount reasons are codes, shown to
  staff with `school.fees.read` only, never in audit rows, notices or guardian views.
- **Two people.** Activating a billing schedule and approving a manual real run need a holder of `school.fees.manage` who is not
  the creator or requester (`FeeAccess.approval`). `fees.single_person_mode` (a one-person school) or `fees.second_approval` off lets
  the same person do both; the audit rows (`fees.schedule.activate`, `fees.run.request`, `fees.run.approve`) carry
  `activationMode`/`approvalMode` and `flagged`. Settings are school-scope only.
- **Idempotent invoicing.** `invoices.billing_key` (`MONTH|2026-12`, `TERM|<period id>`, `YEAR|<year id>`, `ONCE|<structure id>`) with
  `unique (school_id, student_id, billing_key)`. A run is claimed by one instance (`lease_until`), bills 100 students per
  transaction with `FOR UPDATE SKIP LOCKED` on the assignments and is resumable (FAILED, or RUNNING past its lease, is claimed
  again). **Never lock the structure row FOR UPDATE on the run path** (the invoices' foreign key takes KEY SHARE on it: a deadlock
  with the run row). Jobs: `fees.schedule-run` and `fees.reminders` (hourly, `Integer`, behave as daily jobs per school by the
  school's own date).
- **Balances are recomputed, not moved.** `InvoiceSettlement.settle` sets `amount_paid_minor` and each installment's `paid_minor`
  from the totals the payment side computed from its allocations; calling it twice changes nothing and a smaller total reverses.
- **Notifications** (`INVOICE_ISSUED`, `INVOICE_DUE`, `INVOICE_OVERDUE`, `FEE_RUN_COMPLETED`): school name and due date (counts for the
  run summary) only, never an amount, a child's name or an exception. Guardians need `can_view_fees` and
  `can_receive_notifications`; never a student account; all handlers are idempotent (`alreadyNotified`).
- Text blocks: a leading space in a text block's first line is stripped; join SQL fragments with a normal string such as `" where "`.

## Endpoints (all under `/api/v1/schools/{schoolId}/fees` unless noted)

`items`, `structures` (+ `activate`, `archive`), `payment-plans`, `assignments` (+ `bulk`, `optional-items`, `end`), `discounts`
(+ `end`), `schedules` (+ `activate`, `pause`, `resume`, `end`), `runs` (+ `approve`, `cancel`, `exceptions`), `invoices` (+ `cancel`),
`students/{id}/statement`, `roles`; and `/api/v1/me/fees/{balances,invoices,invoices/{id}}` for guardians.

## Settings, permissions, notification types

Settings `fees.second_approval`, `fees.single_person_mode`, `fees.reminders.due_days_before` (R__20); permissions `school.fees.read|manage|
record|verify|void|report` and roles `SCHOOL_BURSAR`, `SCHOOL_FINANCE_MANAGER` (R__40); notification types above (R__50).

## Part 2 (M31b): payments, cash and receipts

### Rules every change must keep

- **Ships off.** In-app payment needs the school's `fees` **and** `payments` features (both default off) and a provider enabled for
  the school's country (none is). Cash and receipts need `fees`. Without them: 404 to payers, 403 `fee.feature_disabled` to staff,
  empty lists and 404 to guardians, no notices.
- **Money is history, never edited** (database triggers): `payment_allocations` and `student_fee_credits` are append-only (a
  reversal is a negative row naming the row it reverses, once); `receipts` change only by the one-time void (and later the one-time
  PDF and QR attachment); `manual_payments` never change what was recorded and move only PENDING → VERIFIED | REJECTED and
  VERIFIED → VOIDED; `receipt_sequences` only count up by one. DELETE only through the retention hatch, which no job uses yet.
  `AppendOnlyTablesTest` covers them.
- **One write path.** Every confirmed payment goes through `FeeLedger.apply` (allocations to the student's invoices in the given
  order, each up to what is open, inside an invoice to the named instalment then the oldest; the rest a credit; invoices settled
  through `InvoiceSettlement.settle` **from the allocation totals**; one receipt). A void goes through `FeeLedger.reverseManual`.
  Invoices are locked in id order before anything is decided, then the receipt counter: keep that order.
- **In-app payments** (`InvoicePayables`, a `payments.PayableSource` for `SCHOOL_INVOICE` and `SCHOOL_INVOICE_INSTALLMENT`): the
  amount is what is open now, computed from the invoice and its allocations, never from the client. Payer: an ACTIVE, not
  custody-restricted link with `can_view_fees` **and** `can_pay_fees`, read live; everybody else, and a draft, void or cancelled
  invoice, is "not found". A paid invoice or instalment is 409 `fee.nothing_due`; a live attempt on the same invoice under the other
  payable type is 409 `fee.payment_in_progress`. The payment core fills `payments.invoice_id` by trigger.
- **Confirmed but not settled yet** (`InvoicePayables.SETTLING`: a SUCCEEDED, VERIFIED payment of the invoice, whole or an
  instalment, without its receipt): every payable of that invoice is 409 `fee.payment_in_progress` for every payer, and the
  guardian's invoice and balance views answer `canPay` false, until `FeeOnlinePayments` has written the receipt (the ledger shows
  the money only then). Live attempts and unsettled successes are read in one statement. A mismatched payment keeps the invoice's
  one live attempt instead (it is never SUCCEEDED); FAILED, CANCELLED and REVERSED payments do not count. A settlement that fails
  is logged at ERROR and rolled back, and the outbox delivers the event again every minute (the platform health overview counts
  incomplete events), so a stuck invoice is visible; keep any new settling path inside this rule.
- **Settling** (`FeeOnlinePayments`, an idempotent listener of `PaymentSucceeded`): re-reads the payment (only a SUCCEEDED, VERIFIED
  row of a school invoice counts), locks the invoice and does nothing when the payment already has its receipt (unique
  `receipts.payment_id` backs it). A late success for an invoice another payment settled (or that was cancelled meanwhile) becomes
  a **credit**, never a second allocation. `PaymentFailed` changes nothing.
- **Two people** (`ManualPaymentService`): `school.fees.record` records (PENDING, nothing allocated); verify and reject need
  `school.fees.verify`, void needs `school.fees.void`, and each is refused to the recorder (403 `fee.second_person_required`)
  unless the school's `fees.single_person_mode` is on; then the row (`verification_mode`, `rejection_mode`, `void_mode` =
  `SINGLE_PERSON`) and the audit (`flagged`) say so. `fees.second_approval = false` does **not** relax money. The database CHECKs
  (`ck_manual_payments_verifier|rejecter|voider`) refuse a self-decision that is not marked single-person.
- **More than is open** is refused at recording (409 `fee.amount_exceeds_balance`, pending payments counted) unless the bursar sets
  `allowCredit`; at verification whatever no longer fits (the invoice was paid meanwhile) is kept as a credit.
- **Receipts**: numbered `RCT-<year>-<six digits>` per school and school-local year, gapless (the counter row is locked by the
  upsert and rolled back with a failed transaction), an immutable snapshot with `content_sha256` over a fixed text of what it
  says (`ReceiptWriter.contentHash`, recomputable from the row). A receipt names only its own student. Readers: finance staff
  (`school.fees.read`); guardians with an ACTIVE, unrestricted link and `can_view_fees`, and the in-app payer while such a link
  exists. Guardians never see who issued or voided it, or why.
- **Notices** (`FeeReceiptNotices`): `FEE_PAYMENT_RECEIVED` to the in-app payer, `FEE_RECEIPT_ISSUED` to the child's other guardians,
  only with `can_view_fees` and `can_receive_notifications`, the school's name only (never an amount, a balance, a number or a
  child's name), once per person and receipt. Nobody is notified of a rejection or a void.
- **Data minimisation**: no payer name is stored; reasons are codes; audit rows carry ids, codes and flags, never an amount, a
  name or a reference; request and view records redact `toString` (`FeePaymentNoTextLeakTest` is the canary).
- **Rate limits** (fail closed, `RateLimitCallersTest`): `fee-payment-record-user` and `fee-payment-decide-user` (200 an hour per
  person each). Paying goes through the core's `payment-initiate-user`.

### Endpoints (M31b)

| Endpoint | Who |
|---|---|
| `GET/POST .../fees/manual-payments`, `GET .../manual-payments/{id}` | read: `school.fees.read`; record (`@Idempotent`): `school.fees.record` |
| `POST .../manual-payments/{id}/verify`, `/reject` | `school.fees.verify`, a second person |
| `POST .../manual-payments/{id}/void` | `school.fees.void`, a second person |
| `GET .../fees/receipts`, `/receipts/{id}`, `GET .../fees/students/{id}/credit` | `school.fees.read` |
| `GET /api/v1/me/fees/receipts`, `/me/fees/receipts/{id}` | guardians (see above) |
| `POST /api/v1/payments` with `SCHOOL_INVOICE` or `SCHOOL_INVOICE_INSTALLMENT` | the payer (see above), through the payment core |

Error codes: `fee.nothing_due`, `fee.payment_in_progress`, `fee.amount_exceeds_balance`, `fee.received_on_invalid`,
`fee.reference_invalid`, `fee.manual_payment_not_found`, `fee.manual_payment_state`, `fee.receipt_not_found`, `fee.rate_limited`
(and M31a's `fee.amount_invalid`, `fee.invoice_not_found`, `fee.invoice_not_payable`, `fee.second_person_required`).

### Tests

`FeeOnlinePaymentTest`, `FeeManualPaymentTest`, `FeePaymentNoTextLeakTest`, `application.ReceiptContentTest`, the fee payment cases
of `AuthorizationMatrixTest` (`feePaymentCases`), `AppendOnlyTablesTest#feePaymentHistoryRefusesEditsAndDeletesButTheRetentionHatchDeletes`.
Support: `FeePaymentsTestSupport` (payments on, the simulated provider for the school's country, a bursar who is staff, two finance
managers, invoices written straight into the table).
