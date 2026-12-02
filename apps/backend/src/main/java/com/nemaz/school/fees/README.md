# `fees` module (M31a: structures, schedules, automatic invoicing)

School fees, part 1. The payment side (providers, cash, receipts, claims) is M22 and M31b/c and is **not** here; the only seam is
`InvoiceSettlement`. Spec: `docs/Database_Design.md` §4.28 and §4.36 (with its "As built" block), `docs/Education_Platform.md` §134.7,
decisions D15, D16, D37, D42, D45. As-built note: `docs/as-built/M31a.md`.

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
