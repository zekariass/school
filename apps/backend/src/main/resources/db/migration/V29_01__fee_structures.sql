-- M31a · school fees, part 1: fee structures, billing schedules and automatic invoicing (Database_Design §4.28 and §4.36).
--
-- What this creates: fee items, structures and their items, payment plans, assignments (with per-student optional items),
-- discounts, billing schedules, invoice runs (with their exceptions), invoices, lines and instalments, the invoice
-- numbering, and the guardian link flags can_view_fees / can_pay_fees. The payment tables (payments, manual_payments,
-- payment_allocations, receipts, cash sessions, claims, receiving accounts, payment methods) belong to M22 and M31b/c and are
-- NOT created here.
--
-- Deviations from the design doc (also noted there, "As built"):
--   * Every tenant-owned table carries school_id with composite foreign keys to its parents (DB §1): fee_items,
--     fee_structures, fee_structure_items, payment_plans, student_fee_assignments, fee_discounts, fee_billing_schedules,
--     invoice_runs, invoices, invoice_lines and invoice_installments all have (id, school_id) uniqueness where they are
--     referenced.
--   * New tables: student_fee_assignment_items (the optional items of one assignment: transport, meals), invoice_run_exceptions
--     (students that a run could not bill, a code only, listed in the app and never in a notification) and invoice_sequences
--     (invoice numbering per school and year, a locked row).
--   * invoice_runs gains billing_cycle, issue_date, due_after_days (what a queued manual run needs after its approval),
--     based_on_run_id (the dry run a real manual run follows), lease_until (a run is processed by one instance at a time),
--     error_code and counters; one real SCHEDULE run per (schedule, billing_key).
--   * invoices gains issued_at, fee_structure_id, cancelled_at/by and cancel_reason_code (a code only), and CHECKs that keep
--     total = subtotal - discount. invoice_lines gains school_id.
--   * fee_billing_schedules gains activation_mode (SECOND_PERSON | SINGLE_PERSON | DISABLED: how the activation was allowed,
--     so a one-person school's self-approval stays visible) and one live schedule per structure and cycle.
--   * student_fee_assignments gains ended_on.
--   * fee_discounts reason_code is a closed code list; the free text of the discount never exists.

-- --- guardian link flags (P3 columns) ---------------------------------------------------------------------------------
alter table student_guardians
  add column can_view_fees boolean not null default true,
  add column can_pay_fees  boolean not null default true;

-- --- fee setup ---------------------------------------------------------------------------------------------------------
create table fee_items (
  id                  uuid primary key default uuidv7(),
  school_id           uuid not null references schools,
  name                text not null check (char_length(name) between 1 and 120),
  category            text not null check (category in ('TUITION', 'TRANSPORT', 'MEALS', 'REGISTRATION', 'UNIFORM', 'OTHER')),
  amount_minor        bigint not null check (amount_minor > 0 and amount_minor <= 1000000000000),
  currency_code       char(3) not null references currencies,
  academic_year_id    uuid,
  academic_period_id  uuid,
  is_active           boolean not null default true,
  foreign key (academic_year_id, school_id) references academic_years (id, school_id),
  foreign key (academic_period_id, school_id) references academic_periods (id, school_id),
  unique (id, school_id),
  -- std
  created_at          timestamptz not null default now(),
  updated_at          timestamptz not null default now(),
  version             int not null default 0
);
create index ix_fee_items_school on fee_items (school_id, id desc);
create index ix_fee_items_year on fee_items (academic_year_id) where academic_year_id is not null;
create index ix_fee_items_period on fee_items (academic_period_id) where academic_period_id is not null;

create table fee_structures (                    -- what a grade (and campus) is charged in one academic year
  id                uuid primary key default uuidv7(),
  school_id         uuid not null references schools,
  name              text not null check (char_length(name) between 1 and 120),
  academic_year_id  uuid not null,
  grade_level_id    uuid,
  campus_id         uuid,
  currency_code     char(3) not null references currencies,
  status            text not null default 'DRAFT' check (status in ('DRAFT', 'ACTIVE', 'ARCHIVED')),
  foreign key (academic_year_id, school_id) references academic_years (id, school_id),
  foreign key (grade_level_id, school_id) references grade_levels (id, school_id),
  foreign key (campus_id, school_id) references campuses (id, school_id),
  unique (id, school_id),
  -- std
  created_at        timestamptz not null default now(),
  updated_at        timestamptz not null default now(),
  version           int not null default 0
);
create index ix_fee_structures_school on fee_structures (school_id, id desc);
create index ix_fee_structures_year on fee_structures (academic_year_id);
create index ix_fee_structures_grade on fee_structures (grade_level_id) where grade_level_id is not null;
create index ix_fee_structures_campus on fee_structures (campus_id) where campus_id is not null;

create table fee_structure_items (
  id              uuid primary key default uuidv7(),
  structure_id    uuid not null,
  school_id       uuid not null,
  fee_item_id     uuid not null,
  billing_cycle   text not null check (billing_cycle in ('ONCE', 'MONTHLY', 'TERMLY', 'YEARLY')),
  is_optional     boolean not null default false,  -- transport, meals: assigned per student
  foreign key (structure_id, school_id) references fee_structures (id, school_id) on delete cascade,
  foreign key (fee_item_id, school_id) references fee_items (id, school_id),
  unique (structure_id, fee_item_id),
  unique (id, school_id)
);
create index ix_fee_structure_items_item on fee_structure_items (fee_item_id);
create index ix_fee_structure_items_school on fee_structure_items (school_id);

create table payment_plans (                     -- instalments within one invoice
  id              uuid primary key default uuidv7(),
  school_id       uuid not null references schools,
  name            text not null check (char_length(name) between 1 and 120),
  installments    jsonb not null check (jsonb_typeof(installments) = 'array'), -- [{shareBps, dueOffsetDays}], shares add up to 10000
  is_active       boolean not null default true,
  unique (id, school_id),
  -- std
  created_at      timestamptz not null default now(),
  updated_at      timestamptz not null default now(),
  version         int not null default 0
);
create index ix_payment_plans_school on payment_plans (school_id, id desc);

create table student_fee_assignments (
  id                uuid primary key default uuidv7(),
  school_id         uuid not null references schools,
  student_id        uuid not null references student_profiles,
  academic_year_id  uuid not null,
  fee_structure_id  uuid not null,
  payment_plan_id   uuid,
  status            text not null default 'ACTIVE' check (status in ('ACTIVE', 'ENDED')),
  effective_on      date not null,
  ended_on          date,
  assigned_by       uuid not null references users,
  foreign key (academic_year_id, school_id) references academic_years (id, school_id),
  foreign key (fee_structure_id, school_id) references fee_structures (id, school_id),
  foreign key (payment_plan_id, school_id) references payment_plans (id, school_id),
  check ((status = 'ENDED') = (ended_on is not null)),
  unique (id, school_id),
  -- std
  created_at        timestamptz not null default now(),
  updated_at        timestamptz not null default now(),
  version           int not null default 0
);
create unique index ux_fee_assignment_active on student_fee_assignments (student_id, academic_year_id) where status = 'ACTIVE';
create index ix_fee_assignments_school on student_fee_assignments (school_id, id desc);
create index ix_fee_assignments_structure on student_fee_assignments (fee_structure_id, status);
create index ix_fee_assignments_plan on student_fee_assignments (payment_plan_id) where payment_plan_id is not null;
create index ix_fee_assignments_year on student_fee_assignments (academic_year_id);
create index ix_fee_assignments_assigned_by on student_fee_assignments (assigned_by);

create table student_fee_assignment_items (      -- the optional structure items one student takes (transport, meals)
  assignment_id       uuid not null,
  school_id           uuid not null,
  structure_item_id   uuid not null,
  primary key (assignment_id, structure_item_id),
  foreign key (assignment_id, school_id) references student_fee_assignments (id, school_id) on delete cascade,
  foreign key (structure_item_id, school_id) references fee_structure_items (id, school_id)
);
create index ix_fee_assignment_items_item on student_fee_assignment_items (structure_item_id);
create index ix_fee_assignment_items_school on student_fee_assignment_items (school_id);

create table fee_discounts (
  id              uuid primary key default uuidv7(),
  school_id       uuid not null references schools,
  student_id      uuid not null references student_profiles,
  fee_item_id     uuid,
  discount_type   text not null check (discount_type in ('PERCENT', 'FIXED')),
  value_bps       int check (value_bps between 1 and 10000),
  amount_minor    bigint check (amount_minor > 0),
  reason_code     text not null check (reason_code in ('SIBLING', 'SCHOLARSHIP', 'STAFF_CHILD', 'HARDSHIP', 'OTHER')), -- a code only
  valid_from      date not null,
  valid_to        date,
  approved_by     uuid not null references users,
  status          text not null default 'ACTIVE' check (status in ('ACTIVE', 'ENDED')),
  foreign key (fee_item_id, school_id) references fee_items (id, school_id),
  check ((discount_type = 'PERCENT') = (value_bps is not null)),
  check ((discount_type = 'FIXED') = (amount_minor is not null)),
  check (valid_to is null or valid_to >= valid_from),
  unique (id, school_id),
  -- std
  created_at      timestamptz not null default now(),
  updated_at      timestamptz not null default now(),
  version         int not null default 0
);
create index ix_fee_discounts_student on fee_discounts (student_id, status);
create index ix_fee_discounts_school on fee_discounts (school_id, id desc);
create index ix_fee_discounts_item on fee_discounts (fee_item_id) where fee_item_id is not null;
create index ix_fee_discounts_approved_by on fee_discounts (approved_by);

create table fee_billing_schedules (             -- the periodic payment set-up of a school
  id               uuid primary key default uuidv7(),
  school_id        uuid not null references schools,
  fee_structure_id uuid not null,
  cycle            text not null check (cycle in ('ONCE', 'MONTHLY', 'TERMLY', 'YEARLY')),
  day_of_month     smallint not null default 1 check (day_of_month between 1 and 28),
  due_after_days   smallint not null default 14 check (due_after_days between 0 and 365), -- due date = issue date + this
  starts_on        date not null,
  ends_on          date,
  next_run_on      date,
  status           text not null default 'DRAFT' check (status in ('DRAFT', 'ACTIVE', 'PAUSED', 'ENDED')),
  created_by       uuid not null references users,
  approved_by      uuid references users,         -- activation needs a different person unless single-person mode
  approved_at      timestamptz,
  activation_mode  text check (activation_mode in ('SECOND_PERSON', 'SINGLE_PERSON', 'DISABLED')),
  foreign key (fee_structure_id, school_id) references fee_structures (id, school_id),
  check (ends_on is null or ends_on >= starts_on),
  check ((approved_by is null) = (approved_at is null)),
  check ((approved_by is null) = (activation_mode is null)),
  check (activation_mode is distinct from 'SECOND_PERSON' or approved_by <> created_by),
  unique (id, school_id),
  -- std
  created_at       timestamptz not null default now(),
  updated_at       timestamptz not null default now(),
  version          int not null default 0
);
create unique index ux_fee_schedule_live on fee_billing_schedules (fee_structure_id, cycle)
  where status in ('DRAFT', 'ACTIVE', 'PAUSED');
create index ix_fee_schedules_school on fee_billing_schedules (school_id, id desc);
create index ix_fee_schedules_due on fee_billing_schedules (next_run_on) where status = 'ACTIVE';
create index ix_fee_schedules_created_by on fee_billing_schedules (created_by);
create index ix_fee_schedules_approved_by on fee_billing_schedules (approved_by) where approved_by is not null;

-- --- invoicing ---------------------------------------------------------------------------------------------------------
create table invoice_runs (                      -- automatic invoicing: one run, many invoices
  id                 uuid primary key default uuidv7(),
  school_id          uuid not null references schools,
  schedule_id        uuid,
  fee_structure_id   uuid not null,
  billing_cycle      text not null check (billing_cycle in ('ONCE', 'MONTHLY', 'TERMLY', 'YEARLY')),
  billing_key        text not null,              -- 'MONTH|2026-12', 'TERM|<period id>', 'YEAR|<year id>', 'ONCE|<structure id>'
  issue_date         date not null,
  due_after_days     smallint not null check (due_after_days between 0 and 365),
  trigger            text not null check (trigger in ('SCHEDULE', 'MANUAL')),
  dry_run            boolean not null default false,
  based_on_run_id    uuid,                       -- the dry run a real manual run follows
  status             text not null default 'QUEUED' check (status in ('QUEUED', 'RUNNING', 'DONE', 'FAILED', 'CANCELLED')),
  students_considered int not null default 0,
  invoices_created   int not null default 0,
  invoices_skipped   int not null default 0,
  exceptions_count   int not null default 0,
  requested_by       uuid references users,      -- null for a scheduled run
  approved_by        uuid references users,      -- a MANUAL real run needs a second person (setting)
  approval_mode      text check (approval_mode in ('SECOND_PERSON', 'SINGLE_PERSON', 'DISABLED')),
  lease_until        timestamptz,
  error_code         text,
  started_at         timestamptz,
  finished_at        timestamptz,
  created_at         timestamptz not null default now(),
  foreign key (schedule_id, school_id) references fee_billing_schedules (id, school_id),
  foreign key (fee_structure_id, school_id) references fee_structures (id, school_id),
  foreign key (based_on_run_id, school_id) references invoice_runs (id, school_id),
  check (trigger = 'MANUAL' or requested_by is null),
  check (trigger = 'SCHEDULE' or requested_by is not null),
  check (not dry_run or status in ('DONE', 'FAILED')),
  unique (id, school_id)
);
create unique index ux_invoice_run_scheduled on invoice_runs (schedule_id, billing_key)
  where trigger = 'SCHEDULE' and not dry_run;
create unique index ux_invoice_run_manual_live on invoice_runs (fee_structure_id, billing_key)
  where trigger = 'MANUAL' and not dry_run and status in ('QUEUED', 'RUNNING');
create index ix_invoice_runs_school on invoice_runs (school_id, id desc);
create index ix_invoice_runs_structure on invoice_runs (fee_structure_id);
create index ix_invoice_runs_schedule on invoice_runs (schedule_id) where schedule_id is not null;
create index ix_invoice_runs_based_on on invoice_runs (based_on_run_id) where based_on_run_id is not null;
create index ix_invoice_runs_requested_by on invoice_runs (requested_by) where requested_by is not null;
create index ix_invoice_runs_approved_by on invoice_runs (approved_by) where approved_by is not null;

create table invoice_run_exceptions (            -- what a run could not bill: a student id and a code, never a name or an amount
  id          uuid primary key default uuidv7(),
  run_id      uuid not null,
  school_id   uuid not null,
  student_id  uuid not null references student_profiles,
  reason_code text not null check (reason_code in ('NO_ASSIGNMENT')),
  foreign key (run_id, school_id) references invoice_runs (id, school_id) on delete cascade
);
create index ix_invoice_run_exceptions_run on invoice_run_exceptions (run_id, id);
create index ix_invoice_run_exceptions_school on invoice_run_exceptions (school_id);
create index ix_invoice_run_exceptions_student on invoice_run_exceptions (student_id);

create table invoice_sequences (                 -- numbering per school and year (a locked row, rolled back with a failed invoice)
  school_id     uuid not null references schools,
  invoice_year  smallint not null,
  last_no       bigint not null default 0,
  primary key (school_id, invoice_year)
);

create table invoices (
  id                  uuid primary key default uuidv7(),
  school_id           uuid not null references schools,
  invoice_number      text not null,
  student_id          uuid not null references student_profiles,
  bill_to_guardian_id uuid references guardian_profiles,
  currency_code       char(3) not null references currencies,
  issue_date          date not null,
  due_date            date not null,
  subtotal_minor      bigint not null check (subtotal_minor >= 0),
  discount_minor      bigint not null default 0 check (discount_minor >= 0),
  total_minor         bigint not null check (total_minor >= 0),
  amount_paid_minor   bigint not null default 0 check (amount_paid_minor >= 0), -- recomputed from payment_allocations, never by deltas
  status              text not null default 'DRAFT'
                        check (status in ('DRAFT', 'ISSUED', 'PARTIALLY_PAID', 'PAID', 'OVERDUE', 'VOID', 'CANCELLED')),
  billing_key         text,
  run_id              uuid,
  fee_structure_id    uuid,
  issued_at           timestamptz,
  cancelled_at        timestamptz,
  cancelled_by        uuid references users,
  cancel_reason_code  text check (cancel_reason_code in ('ERROR', 'DUPLICATE', 'WITHDRAWN', 'OTHER')),
  foreign key (run_id, school_id) references invoice_runs (id, school_id),
  foreign key (fee_structure_id, school_id) references fee_structures (id, school_id),
  check (total_minor = subtotal_minor - discount_minor),
  check (due_date >= issue_date),
  check ((status = 'CANCELLED') = (cancelled_at is not null)),
  unique (school_id, invoice_number),
  unique (id, school_id),
  -- std
  created_at          timestamptz not null default now(),
  updated_at          timestamptz not null default now(),
  version             int not null default 0
);
-- A rerun creates nothing twice: one invoice per student and billing period.
create unique index ux_invoice_billing_key on invoices (school_id, student_id, billing_key) where billing_key is not null;
create index ix_invoices_school on invoices (school_id, id desc);
create index ix_invoices_student on invoices (student_id, id desc);
create index ix_invoices_run on invoices (run_id) where run_id is not null;
create index ix_invoices_structure on invoices (fee_structure_id) where fee_structure_id is not null;
create index ix_invoices_due on invoices (due_date) where status in ('ISSUED', 'PARTIALLY_PAID', 'OVERDUE');
create index ix_invoices_bill_to on invoices (bill_to_guardian_id) where bill_to_guardian_id is not null;
create index ix_invoices_cancelled_by on invoices (cancelled_by) where cancelled_by is not null;

create table invoice_lines (
  id                  uuid primary key default uuidv7(),
  invoice_id          uuid not null,
  school_id           uuid not null,
  fee_item_id         uuid,
  description         text not null,
  quantity            int not null default 1 check (quantity > 0),
  unit_amount_minor   bigint not null check (unit_amount_minor >= 0),
  discount_minor      bigint not null default 0 check (discount_minor >= 0),
  total_minor         bigint not null check (total_minor >= 0),
  foreign key (invoice_id, school_id) references invoices (id, school_id) on delete cascade,
  foreign key (fee_item_id, school_id) references fee_items (id, school_id),
  check (total_minor = quantity * unit_amount_minor - discount_minor)
);
create index ix_invoice_lines_invoice on invoice_lines (invoice_id);
create index ix_invoice_lines_item on invoice_lines (fee_item_id) where fee_item_id is not null;
create index ix_invoice_lines_school on invoice_lines (school_id);

create table invoice_installments (
  id              uuid primary key default uuidv7(),
  invoice_id      uuid not null,
  school_id       uuid not null,
  installment_no  smallint not null check (installment_no > 0),
  due_date        date not null,
  amount_minor    bigint not null check (amount_minor > 0),
  paid_minor      bigint not null default 0 check (paid_minor >= 0 and paid_minor <= amount_minor),
  foreign key (invoice_id, school_id) references invoices (id, school_id) on delete cascade,
  unique (invoice_id, installment_no),
  unique (id, school_id)
);
create index ix_invoice_installments_school on invoice_installments (school_id);
create index ix_invoice_installments_due on invoice_installments (due_date) where paid_minor < amount_minor;
