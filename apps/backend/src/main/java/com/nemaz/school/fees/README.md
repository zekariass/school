# `fees` module (M31a: structures, schedules, automatic invoicing; M31b: payments, cash, receipts, credit in use)

School fees. Part 1 (M31a) bills; part 2 (M31b) takes the money: in-app payments through the payment core (`payments` module, M22a),
cash, cheques and deposit slips recorded by the school, allocations, credits and receipts. Part 3 (M31d) reports. Verified external
transfers (claims) are M31c. Spec: `docs/Database_Design.md` §4.28, §4.26 and §4.36 (with their "As built" blocks),
`docs/Education_Platform.md` §134.7, decisions D15, D16, D30, D37, D42, D45. As-built notes: `docs/as-built/M31a.md`,
`docs/as-built/M31b.md`, `docs/as-built/M31b-credit.md` (credit in use, D47).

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
`students/{id}/statement`, `roles`, `student-search`; and `/api/v1/me/fees/{balances,invoices,invoices/{id}}` for guardians.

### The fee desk's student picker (`GET .../fees/student-search`, `FeeStudentSearch`)

A bursar or finance manager holds neither `school.students.manage` nor teacher status, so the school's student list is refused to them,
yet every fee action starts by choosing a student. This is the one narrow read for it. Rules every change must keep:

- **Who:** `school.fees.read`, `.manage` or `.record` at the school (whole school), or at a **campus** (that campus's students only; a
  campus grant never covers the school; a student without a campus is seen only school-wide). `school.fees.report` alone (campus
  administrators) is **not** enough. A school the caller cannot see is 404, a member without the permission 403, then 403
  `fee.feature_disabled`.
- **What comes back:** `FeeStudentChoice` = id, display name, the names of the current classes and the campus name. **Never** a date
  of birth, gender, username, student number, contact, guardian, status or avatar: a new field needs the no-leak test
  (`FeeStudentSearchTest`) and a reason. The student number may be *searched* (prefix or part) but is not returned.
- **Search:** `q` (at most 100 characters; display name, the folded name key `student_profiles.name_fold`, or student number; `%` and `_`
  are text), `includeFormer` (the current or latest enrolment of any status, for statements and invoice filters), keyset paging on
  (display name, enrolment id).
- **Limit:** 120 searches per minute and person, bucket `fee-student-search`, failing **closed** (429 `fee.rate_limited`, 503
  `rate_limit.unavailable`). Not audited (it reads names the fee lists already show).

## Settings, permissions, notification types

Settings `fees.second_approval`, `fees.single_person_mode`, `fees.reminders.due_days_before` (R__20); permissions `school.fees.read|manage|
record|verify|void|report` and roles `SCHOOL_BURSAR`, `SCHOOL_FINANCE_MANAGER` (R__40); notification types above (R__50).

## Part 2 (M31b): payments, cash and receipts

### Rules every change must keep

- **Ships off.** In-app payment needs the school's `fees` **and** `payments` features (both default off) and a provider enabled for
  the school's country (none is). Cash and receipts need `fees`. Without them: 404 to payers, 403 `fee.feature_disabled` to staff,
  empty lists and 404 to guardians, no notices.
- **Money is history, never edited** (database triggers): `payment_allocations` and `student_fee_credits` are append-only (a
  reversal is a row of the opposite sign naming the row it reverses, once; credit uses and returns: see "Credit in use" below); `receipts` change only by the one-time void (and later the one-time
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
- **Two people** (`ManualPaymentService`; the one exception for small cash in a session is under "Cash sessions", off by default):
  `school.fees.record` records (PENDING, nothing allocated); verify and reject need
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

## Receipt PDF and public check (M31b follow-up)

### Rules every change must keep

- **Made on demand, stored nowhere** (`ReceiptPrintService`, `fees.infrastructure.ReceiptRenderer`): the receipt is immutable but
  for its one-time void, so a page made now is current. `receipts.media_id` stays unused and there is no media purpose.
- **Same readers as the receipt**: the service asks `ReceiptService` before anything else. Never add a second rule.
- **Figures only from the stored receipt** (number, issue date, method, lines, totals, status); nothing is summed or recomputed. The
  school's name, address and contact lines and the student's name are read at printing. One document for everybody: no staff name,
  no payer, no void reason.
- **A voided receipt** carries the mark across every page and a boxed sentence with the date of the void.
- The engine and font are those of report cards (`common.pdf`); text the font cannot show refuses the print (422
  `fee.receipt_unprintable`). Dates follow the school's calendar. Labels are `fee.receipt.pdf.*` in both bundles.
- **Verification**: the QR opens the web page of printed documents, `{verify-base-url}/{language}/verify/{token}`, which asks the
  one public `POST /api/v1/documents/verify` (`reportcards`; fees implements `reportcards.VerifiableReceipts`). The answer for a
  receipt: VALID or VOIDED, school name, receipt number, school-local issue date, amount and currency, nothing else. The token is
  derived (`reportcards.ReceiptCodes`: an HMAC of the receipt id under `school.documents.secrets.*`), never stored; the first print
  sets `receipts.verification_hash`. Without a key and address nothing is printed (503 `fee.receipt_print_unavailable`). The check
  keeps working when the school switches fees off.
- Rate limit `fee-receipt-print-user` (300 an hour per person, fails closed); audit `fees.receipt.print` with ids only.

| Endpoint | Who |
|---|---|
| `GET .../fees/receipts/{id}/pdf[?language=]` | `school.fees.read` |
| `GET /api/v1/me/fees/receipts/{id}/pdf[?language=]` | the receipt's guardian readers |

Tests: `FeeReceiptPdfTest` (set `-Dreceipt.pdf.dir=` to look at the pages).

## Credit in use (M31b follow-up, owner decision D47)

A student's credit (an overpayment kept, a late second success) **can pay a later invoice** and **can be returned to the family**;
the return is made outside the system (mobile money, a bank transfer, a cheque, cash) and recorded. Both need a second person.

### Rules every change must keep

- **Ships off** with the `fees` feature (403 `fee.feature_disabled` to staff, an empty list to guardians, no notices).
- **Two people, as for manual payments.** A use is requested and a return recorded with `school.fees.record` (PENDING: nothing
  moves); approve, verify and reject need `school.fees.verify`, void needs `school.fees.void`, and each is refused to the person who
  requested or recorded it (403 `fee.second_person_required`) unless the school's `fees.single_person_mode` is on; then the row
  (`approval_mode`, `verification_mode`, `rejection_mode`, `void_mode` = `SINGLE_PERSON`) and the audit (`flagged`) say so
  (`FeeAccess.moneyDecision`, shared with `ManualPaymentService`). Named CHECKs refuse an unflagged self-decision in the database.
- **Never more than there is.** A request asks for at most what the credit has **free** (its balance less what PENDING uses and
  returns hold) and at most what is open on the invoice (less what PENDING manual payments and uses of that invoice hold): 409
  `fee.credit_insufficient`, `fee.credit_more_than_open`. Approving or verifying checks again **under the locks**: the invoice
  (`FeeLedger.lockInvoices`), then the credit account (`FeeLedger.lockCredit`, the SQL function `fee_credit_lock`, a transaction
  advisory lock per school, student and currency), then the balance and what is open are read. Lock order on every money path:
  invoices (id order), the credit account, the receipt counter. The database guard of `student_fee_credits` takes the same lock
  for any negative row and refuses a balance below zero.
- **One write path.** Everything goes through `CreditLedger`, next to `FeeLedger` and built on it: a use writes allocations
  (`payment_allocations.credit_application_id`, inside the invoice the oldest instalment first) and one negative APPLIED credit row,
  then settles the invoice **from its totals**; a return writes one negative RETURNED row; a void writes a negative allocation for
  each allocation and one REVERSAL of the credit row (the guard checks it is the exact opposite of one movement of the same account
  and source). Nothing is ever updated or deleted.
- **A payment's void waits for its credit.** Voiding a manual payment whose credit was used or returned since is refused (409
  `fee.credit_in_use`, `FeeLedger.requireCreditUnspent`) until that use or return is voided first.
- **The invoice** must be the same student's, at the same school, open and in the school's currency (404 `fee.invoice_not_found`,
  409 `fee.invoice_not_payable`; at approval also `fee.nothing_due` when it was paid meanwhile). The currency of a return is the
  school's (never sent).
- **No receipt for a use of credit**: a receipt records money the school received, which happened (and was receipted, as a CREDIT
  line) when the credit arose; the application with its allocations is the record of the use. A return is recorded with its method,
  its reference (required unless cash; at most 60 characters, no control or format characters) and the day (the school's today or
  up to a year back, 400 `fee.returned_on_invalid`). **No name, account or phone number** of whoever received the money is stored.
- **Who reads.** Staff with `school.fees.read`: the lists and single records (`credit-applications`, `credit-returns`, with staff
  names) and the student's credit (`students/{id}/credit`: balance, `pendingMinor`, `availableMinor`, the latest 100 movements
  with their source ids). Guardians: `GET /api/v1/me/fees/credits` for children of an ACTIVE, unrestricted link with
  `can_view_fees`, read live, only schools with the feature: balances and movements (kind, amount, time; the invoice of a use; the
  method and day of a return); never staff, a reference, a reason or a pending request.
- **Numbers shown are the numbers enforced.** A staff invoice's `openAfterPendingMinor` is `CreditLedger.openAfterPending`, the
  check a new use passes; `GET .../fees/credit-pending-count` (`school.fees.read`) counts the two PENDING queues. Staff views also
  name who approved, verified, rejected or voided, and staff movements carry the invoice number.
- **Notices** `FEE_CREDIT_APPLIED` (a use approved) and `FEE_CREDIT_RETURNED` (a return verified) to guardians with `can_view_fees`
  and `can_receive_notifications`, the school's name only, once per person and record; nobody is told of a request, a rejection or
  a void.
- **Data minimisation and audit**: audit rows (`fees.credit_application.request|approve|reject|void`,
  `fees.credit_return.record|verify|reject|void`) carry ids, codes and flags, never an amount, a name or a reference; request and
  view records redact `toString` (`FeeCreditNoTextLeakTest`).
- **Rate limits** (fail closed): `fee-credit-record-user` (requests and recordings) and `fee-credit-decide-user` (decisions), 200 an
  hour per person each.
- **Data governance**: uses and returns are financial records of the school, kept with it like the rest of the fee history (the
  `fees` module is on the M21b pending list: export and erasure rules with counsel); the retention hatch is wired into both new
  tables' triggers, and no job uses it yet.

### Endpoints

| Endpoint | Who |
|---|---|
| `GET .../fees/credit-applications`, `GET .../credit-applications/{id}` | `school.fees.read` |
| `POST .../fees/credit-applications` (`@Idempotent`) | `school.fees.record` |
| `POST .../credit-applications/{id}/approve`, `/reject` | `school.fees.verify`, a second person |
| `POST .../credit-applications/{id}/void` | `school.fees.void`, a second person |
| `GET .../fees/credit-returns`, `GET .../credit-returns/{id}` | `school.fees.read` |
| `POST .../fees/credit-returns` (`@Idempotent`) | `school.fees.record` |
| `POST .../credit-returns/{id}/verify`, `/reject` | `school.fees.verify`, a second person |
| `POST .../credit-returns/{id}/void` | `school.fees.void`, a second person |
| `GET /api/v1/me/fees/credits` | guardians (see above) |

Error codes: `fee.credit_insufficient`, `fee.credit_more_than_open`, `fee.credit_in_use`, `fee.credit_application_not_found`,
`fee.credit_application_state`, `fee.credit_return_not_found`, `fee.credit_return_state`, `fee.returned_on_invalid`,
`fee.reference_required` (and `fee.amount_invalid`, `fee.reference_invalid`, `fee.invoice_not_found`, `fee.invoice_not_payable`,
`fee.nothing_due`, `fee.student_not_found`, `fee.second_person_required`, `fee.rate_limited`).

### Tests

`FeeCreditUseTest` (two persons for every decision, single-person mode flagged in the row, the audit and the database, more than
the credit or the invoice refused, held amounts, voids and the payment void that waits for its credit, returns, concurrent uses and
returns, a double approval, a use racing two payments of the same invoice, the guardian view and who may not read it, idempotent
requests), `FeeCreditNoTextLeakTest`, `AppendOnlyTablesTest#feeCreditUseRefusesEditsGuardsTheBalanceAndTheRetentionHatchDeletes`,
the `feeCreditCases` of `AuthorizationMatrixTest`.

## Part 3 (M31d): reports

Arrears and ageing, collection summary, cash book, receipts register and a student's statement, on screen and as CSV. As-built:
`docs/as-built/M31d.md`. A claims log waits for claims (M31c, not built).

### Rules every change must keep

- **Ships off** with the `fees` feature. Nothing is written but the audit row of an export; nothing is e-mailed.
- **Who and about whom** is `FeeReportAccess` only: `school.fees.report` at the school (or above) for the whole school; at a campus
  for the students whose current enrolment is at that campus (`Reach.students`, in every query; another student's statement is
  404). `CAMPUS_ADMIN` holds no other fee permission. Teachers, students, guardians and the bursar have no report.
- **No second rule** (`FeeReportQueries`): open = an ISSUED, PARTIALLY_PAID or OVERDUE invoice's total less its allocations;
  overdue = due date before the school's today; collected = lines of receipts still ISSUED; cash = VERIFIED cash manual payments;
  credit = the sum of `student_fee_credits`. A use of credit is never collected money. Pending and rejected items appear nowhere;
  voided ones appear as voided and are not counted. Every sum is per currency.
- **Days**: a manual payment's day is `received_on`; an in-app payment's is the school-local day of its receipt.
- **Fee types** are never apportioned: an invoice that bills several categories shows them together.
- **Cash book** is per recorder and day; cash given back out of credit is its own column. An entry of cash recorded in a cashier
  session names the session with its status and single-person flag. The session's difference (latest count, while it waits or is
  signed off) covers all of the session's students, so only a school-wide report selects or exports it, never a campus one.
  Cash counted at once (`CASH_SESSION`) is verified cash like any other.
- **Exports**: `CsvCells.safe` on every text cell, audit `fees.report.export` (never a name or an amount), rate limit
  `fee-report-export` (10 per 10 minutes, fails closed), at most 50,000 rows, `no-store`, no name in a file name.
- **Cursors** carry dates, ids and numbers only, never a name.

### Endpoints (under `/api/v1/schools/{schoolId}/fees/reports`, each report also as `.csv`)

`` (what the caller's reports cover), `arrears`, `collections?from&to`, `cash-book?from&to&recorderId`, `receipt-register?year`,
`students/{id}/statement`. Error codes: `fee.report_range_invalid`, `fee.report_too_large`, `fee.rate_limited`,
`fee.student_not_found`, `fee.feature_disabled`.

### Tests

`FeeReportsTest`, the `feeReportCases` of `AuthorizationMatrixTest`.

## Cash sessions (M31b follow-up, D30 and D37)

A cashier's day or shift: opening float, the cash they record, their count, and a different person's sign-off.

### Rules every change must keep

- **Ships off** with the `fees` feature. **Counting at once is off by default**: `fees.cash.approval_threshold_minor` and
  `fees.cash.session_at_once_limit_minor` (school scope, minor units of the school's currency) are 0, and then every manual payment
  needs a second person exactly as before.
- **Open** (`school.fees.record`): one open session per cashier and school (partial unique index), optionally at a campus; one
  currency per session (the school's). **Cash** the cashier records while it is open belongs to it (`manual_payments.cash_session_id`,
  set at the insert, never changed). Cheques and slips never do; a session is never required to record cash.
- **Close** (`school.fees.record`, only the cashier): the counted amount, opening float included. The server computes expected =
  float + the session's PENDING and VERIFIED payments, and the difference; a difference needs a reason code (`WRONG_CHANGE`,
  `ENTRY_ERROR`, `UNRECORDED_MONEY`, `CASH_PAID_OUT`, `MISSING_CASH`, `OTHER`). Cash credit returns (D47) are not subtracted: cash
  paid out of the drawer shows as a difference and is explained.
- **Close for an absent cashier** (`school.fees.verify`, never the cashier): the same count with a required reason code
  (`CASHIER_UNAVAILABLE`, `CASHIER_LEFT`, `ACCESS_REMOVED`, `OTHER`), stored as `counted_by` and audited.
- **Sign off or reject** (`school.fees.verify`): never the cashier or the counter, except in `fees.single_person_mode`, flagged in
  the row (`decision_mode`) and the audit. The request names the count. Sign-off needs no PENDING payment in the session
  (`fee.cash_session_pending_entries`) and the expected amount unchanged since the count (`fee.cash_session_changed`). A payment
  voided after the sign-off shows on the session (`changedSinceCount`). A rejected count (`RECOUNT_NEEDED`, `ENTRY_WRONG`,
  `DIFFERENCE_UNEXPLAINED`, `MONEY_NOT_HANDED_OVER`, `OTHER`) is followed by a new one.
- **Counted at once** only when all hold: cash, joining the recorder's open session, **below** the threshold, the session opened on
  the **school's today**, and the session's at-once total (voided ones included) plus the amount **within** the session limit. Then
  it is VERIFIED, allocated and receipted in the recording transaction (`verification_mode = CASH_SESSION`,
  `requires_second_approval = false`; the database allows that only for cash of an open session). Otherwise it stays PENDING;
  recording is never refused for it. A void is still a second person's.
- **History is never edited** (triggers): `cash_sessions` changes only its status (OPEN → CLOSED → SIGNED_OFF | REJECTED,
  REJECTED → CLOSED, each backed by its count); `cash_session_counts` is written only for an open or sent-back session, never
  changes a figure and is decided once, while the session is closed.
- **Locks**: the session row first, then invoices, the credit account, the receipt counter. Recording cash locks the open session
  before writing, so a closing counts it or it joins no session.
- **Audit** `fees.cash_session.open|close|close_for_cashier|sign_off|reject`: ids, codes and flags, never an amount or a name. Rate limits: the
  `fee-payment-record-user` and `fee-payment-decide-user` buckets.
- **Cash book** (part 3): each entry shows its session; the difference only school-wide.

### Endpoints

| Endpoint | Who |
|---|---|
| `GET .../fees/cash-sessions` (`status`, `mine`), `GET .../cash-sessions/{id}` | `school.fees.read` |
| `POST .../fees/cash-sessions` (`@Idempotent`) | `school.fees.record` |
| `POST .../cash-sessions/{id}/close` (`@Idempotent`) | `school.fees.record`, the cashier |
| `POST .../cash-sessions/{id}/close-for-cashier` (`@Idempotent`) | `school.fees.verify`, not the cashier |
| `POST .../cash-sessions/{id}/sign-off`, `/reject` | `school.fees.verify`, neither cashier nor counter |
| `GET .../fees/manual-payments?cashSessionId=` | `school.fees.read` |

Error codes: `fee.cash_session_open`, `fee.cash_session_not_found`, `fee.cash_session_state`, `fee.cash_session_not_yours`, `fee.cash_session_own`,
`fee.cash_amount_invalid`, `fee.cash_difference_reason_required`, `fee.cash_session_pending_entries`, `fee.cash_session_changed`
(and `fee.campus_invalid`, `fee.second_person_required`, `fee.rate_limited`).

### Tests

`FeeCashSessionTest`, `AppendOnlyTablesTest#cashSessionsRefuseEditsAndDeletesButTheRetentionHatchDeletes`, the
`feeCashSessionCases` of `AuthorizationMatrixTest`.

## Data governance (M21b)

`application/FeesDataSubject` is the module's `PersonalDataHook`. Export: a student's fee assignment and discounts, invoices with lines
and instalments, manual payments, receipts and credit movements; a guardian's invoices billed to them (never the child's id) and the
receipts of their online payments. Erasure **keeps the ledger** (invoices, manual payments, allocations, receipts, credit movements,
credit applications and returns, cash sessions: `LEGAL_RECORD`, they name nobody once the accounts are anonymized) and removes what
is not the ledger: the student's discounts (the reason code is family data), their billing exceptions, their open fee assignment
(ended) and a guardian's `bill_to_guardian_id` on invoices.

## A reversed in-app payment (M29)

Platform finance may mark a verified in-app fee payment REVERSED (a refund made outside the system, or a chargeback; the payment core's
`PaymentReversals`, Runbook 20.4). The fee side is `FeePaymentReversals` (a `payments.PayableReversal`), run **inside the reversal's
transaction**, with the manual-payment void's rule (`FeeLedger.reverseOnline`, the same code as `reverseManual`):

- only a payment whose receipt exists (the fees settled its success): before that 409 `fee.reversal_not_settled` (the settlement reads the
  payment before it locks the invoice, so a reversal must not overtake it);
- locks: the payment (the core), the payment's invoices (id order), the credit account, then the receipt row;
- a negative allocation per allocation of the payment and a REVERSAL of the overpayment credit it left, each once; refused with 409
  `fee.credit_in_use` while that credit was used for another invoice or returned to the family since (void that use or return first);
- the invoices settled again from their totals (open again; a cancelled invoice is 409 `fee.invoice_not_payable`), the receipt VOIDED
  (`RETURNED`, by the finance person); no notification; audit `fees.payment.reverse` (ids, counts, the reason code, never an amount);
- a second call writes nothing. Tests: `FeePaymentReversalTest`.
