-- M31b follow-up · a student's credit applied to a later invoice, and returned to the family outside the system
-- (owner decision D47; Database_Design §4.36 and its "As built (M31b follow-up: credit use)" block; D15, D30). Ships off with
-- the `fees` feature (default off): nothing here is reachable by a school without it.
--
-- Two new requests, each with the two-person rule of manual payments (a second person decides; only the school's
-- single-person mode lets the requester decide, and then the row's *_mode says SINGLE_PERSON):
--   * fee_credit_applications: use part of a student's credit to pay one of the student's open invoices. Approved, it writes
--     allocations (payment_allocations.credit_application_id) and one negative APPLIED row of the credit; voided, a negative
--     allocation for each and a REVERSAL of the credit row.
--   * fee_credit_returns: money of the credit handed back to the family outside the system (mobile money, a bank transfer, a
--     cheque, cash), recorded by the bursar. Verified, it writes one negative RETURNED row of the credit; voided, a REVERSAL.
--
-- Money history stays append-only: what was requested never changes, decisions never change, the status moves only forward,
-- DELETE only through the retention hatch (`school.retention_purge`, transaction-local), which no job uses yet.
-- student_fee_credits gains a guard: a REVERSAL undoes exactly one movement of the same account (same school, student,
-- currency and source, the opposite amount), and a negative row is written only under the account's lock and never takes the
-- balance below zero (the application takes the same lock first and answers 409 before the database would refuse).
-- No recipient's name, account or phone number is stored (data minimisation): a return holds a method code, a reference of at
-- most 60 characters and the date.

-- ---------------------------------------------------------------------------------------------------------------------------
-- The lock of one credit account (school, student, currency): taken by the application before it reads a balance it will
-- spend, and by the guard of student_fee_credits before any negative row. Order on every path: invoices (id order), then this
-- lock, then the receipt counter.
-- ---------------------------------------------------------------------------------------------------------------------------

create function fee_credit_lock(p_school uuid, p_student uuid, p_currency text) returns void language plpgsql as $$
begin
  perform pg_advisory_xact_lock(hashtextextended('fees.credit|' || p_school::text || '|' || p_student::text || '|' || upper(trim(p_currency)), 0));
end;
$$;

-- ---------------------------------------------------------------------------------------------------------------------------
-- Credit applied to a later invoice
-- ---------------------------------------------------------------------------------------------------------------------------

create table fee_credit_applications (
  id                  uuid primary key default uuidv7(),
  school_id           uuid not null references schools,
  student_id          uuid not null references student_profiles,
  invoice_id          uuid not null,
  amount_minor        bigint not null check (amount_minor > 0),
  currency_code       char(3) not null references currencies,
  status              text not null default 'PENDING' check (status in ('PENDING', 'APPLIED', 'REJECTED', 'VOIDED')),
  requested_by        uuid not null references users,
  requested_at        timestamptz not null,
  approved_by         uuid references users,
  approved_at         timestamptz,
  approval_mode       text check (approval_mode in ('SECOND_PERSON', 'SINGLE_PERSON')),
  rejected_by         uuid references users,
  rejected_at         timestamptz,
  rejection_code      text check (rejection_code in ('WRONG_AMOUNT', 'WRONG_STUDENT', 'WRONG_INVOICE', 'NOT_RETURNED', 'DUPLICATE', 'OTHER')),
  rejection_mode      text check (rejection_mode in ('SECOND_PERSON', 'SINGLE_PERSON')),
  voided_by           uuid references users,
  voided_at           timestamptz,
  void_reason_code    text check (void_reason_code in ('ERROR', 'DUPLICATE', 'WRONG_STUDENT', 'WRONG_INVOICE', 'TRANSFER_FAILED', 'OTHER')),
  void_mode           text check (void_mode in ('SECOND_PERSON', 'SINGLE_PERSON')),
  foreign key (invoice_id, school_id) references invoices (id, school_id),
  unique (id, school_id),
  constraint ck_fee_credit_applications_approver
    check (approved_by is null or approved_by <> requested_by or approval_mode = 'SINGLE_PERSON'),
  constraint ck_fee_credit_applications_rejecter
    check (rejected_by is null or rejected_by <> requested_by or rejection_mode = 'SINGLE_PERSON'),
  constraint ck_fee_credit_applications_voider
    check (voided_by is null or voided_by <> requested_by or void_mode = 'SINGLE_PERSON'),
  constraint ck_fee_credit_applications_approved
    check ((status in ('APPLIED', 'VOIDED')) = (approved_by is not null and approved_at is not null and approval_mode is not null)),
  constraint ck_fee_credit_applications_rejected
    check ((status = 'REJECTED') = (rejected_by is not null and rejected_at is not null and rejection_code is not null and rejection_mode is not null)),
  constraint ck_fee_credit_applications_voided
    check ((status = 'VOIDED') = (voided_by is not null and voided_at is not null and void_reason_code is not null and void_mode is not null)),
  -- std
  created_at          timestamptz not null default now(),
  updated_at          timestamptz not null default now(),
  version             int not null default 0
);
create index ix_fee_credit_applications_school on fee_credit_applications (school_id, status, id desc);
create index ix_fee_credit_applications_student on fee_credit_applications (student_id, id desc);
create index ix_fee_credit_applications_invoice on fee_credit_applications (invoice_id);
create index ix_fee_credit_applications_currency on fee_credit_applications (currency_code);
create index ix_fee_credit_applications_requester on fee_credit_applications (requested_by);
create index ix_fee_credit_applications_approver on fee_credit_applications (approved_by) where approved_by is not null;
create index ix_fee_credit_applications_rejecter on fee_credit_applications (rejected_by) where rejected_by is not null;
create index ix_fee_credit_applications_voider on fee_credit_applications (voided_by) where voided_by is not null;

-- What was requested never changes (and names an invoice of the same student in the same currency); the status moves forward
-- only (PENDING -> APPLIED | REJECTED, APPLIED -> VOIDED); a decision once made never changes. DELETE only through the hatch.
create function fee_credit_applications_guard() returns trigger language plpgsql as $$
begin
  if tg_op = 'INSERT' then
    if not exists (select 1 from invoices i where i.id = new.invoice_id and i.school_id = new.school_id
                   and i.student_id = new.student_id and i.currency_code = new.currency_code) then
      raise exception 'fee_credit_applications: the invoice must be the same student''s, in the same currency';
    end if;
    if new.status <> 'PENDING' then
      raise exception 'fee_credit_applications: a request starts PENDING';
    end if;
    return new;
  end if;
  if tg_op = 'DELETE' then
    if coalesce(current_setting('school.retention_purge', true), '') = 'on' then
      return old;
    end if;
    raise exception 'fee_credit_applications is append-only';
  end if;
  if (new.id, new.school_id, new.student_id, new.invoice_id, new.amount_minor, new.currency_code, new.requested_by,
      new.requested_at, new.created_at)
     is distinct from
     (old.id, old.school_id, old.student_id, old.invoice_id, old.amount_minor, old.currency_code, old.requested_by,
      old.requested_at, old.created_at) then
    raise exception 'fee_credit_applications is append-only: a request is never edited';
  end if;
  if (old.approved_by is not null and (new.approved_by, new.approved_at, new.approval_mode)
        is distinct from (old.approved_by, old.approved_at, old.approval_mode))
     or (old.rejected_by is not null and (new.rejected_by, new.rejected_at, new.rejection_code, new.rejection_mode)
        is distinct from (old.rejected_by, old.rejected_at, old.rejection_code, old.rejection_mode))
     or (old.voided_by is not null and (new.voided_by, new.voided_at, new.void_reason_code, new.void_mode)
        is distinct from (old.voided_by, old.voided_at, old.void_reason_code, old.void_mode)) then
    raise exception 'fee_credit_applications is append-only: a decision is never changed';
  end if;
  if new.status is distinct from old.status and not (
       (old.status = 'PENDING' and new.status in ('APPLIED', 'REJECTED'))
       or (old.status = 'APPLIED' and new.status = 'VOIDED')) then
    raise exception 'fee_credit_applications is append-only: the status % cannot become %', old.status, new.status;
  end if;
  return new;
end;
$$;
create trigger tr_fee_credit_applications_guard before insert or update or delete on fee_credit_applications
  for each row execute function fee_credit_applications_guard();
create trigger tr_fee_credit_applications_no_truncate before truncate on fee_credit_applications
  for each statement execute function append_only_no_truncate();

-- ---------------------------------------------------------------------------------------------------------------------------
-- Credit returned to the family outside the system
-- ---------------------------------------------------------------------------------------------------------------------------

create table fee_credit_returns (
  id                  uuid primary key default uuidv7(),
  school_id           uuid not null references schools,
  student_id          uuid not null references student_profiles,
  method              text not null check (method in ('MOBILE_MONEY', 'BANK_TRANSFER', 'CHEQUE', 'CASH')),
  amount_minor        bigint not null check (amount_minor > 0),
  currency_code       char(3) not null references currencies,
  returned_on         date not null,
  reference           text check (reference is null or length(reference) between 1 and 60), -- the transfer or cheque number
  status              text not null default 'PENDING' check (status in ('PENDING', 'VERIFIED', 'REJECTED', 'VOIDED')),
  recorded_by         uuid not null references users,
  recorded_at         timestamptz not null,
  verified_by         uuid references users,
  verified_at         timestamptz,
  verification_mode   text check (verification_mode in ('SECOND_PERSON', 'SINGLE_PERSON')),
  rejected_by         uuid references users,
  rejected_at         timestamptz,
  rejection_code      text check (rejection_code in ('WRONG_AMOUNT', 'WRONG_STUDENT', 'WRONG_INVOICE', 'NOT_RETURNED', 'DUPLICATE', 'OTHER')),
  rejection_mode      text check (rejection_mode in ('SECOND_PERSON', 'SINGLE_PERSON')),
  voided_by           uuid references users,
  voided_at           timestamptz,
  void_reason_code    text check (void_reason_code in ('ERROR', 'DUPLICATE', 'WRONG_STUDENT', 'WRONG_INVOICE', 'TRANSFER_FAILED', 'OTHER')),
  void_mode           text check (void_mode in ('SECOND_PERSON', 'SINGLE_PERSON')),
  unique (id, school_id),
  -- a transfer, a mobile-money payment and a cheque always have a number; cash may not
  constraint ck_fee_credit_returns_reference check (method = 'CASH' or reference is not null),
  constraint ck_fee_credit_returns_verifier
    check (verified_by is null or verified_by <> recorded_by or verification_mode = 'SINGLE_PERSON'),
  constraint ck_fee_credit_returns_rejecter
    check (rejected_by is null or rejected_by <> recorded_by or rejection_mode = 'SINGLE_PERSON'),
  constraint ck_fee_credit_returns_voider
    check (voided_by is null or voided_by <> recorded_by or void_mode = 'SINGLE_PERSON'),
  constraint ck_fee_credit_returns_verified
    check ((status in ('VERIFIED', 'VOIDED')) = (verified_by is not null and verified_at is not null and verification_mode is not null)),
  constraint ck_fee_credit_returns_rejected
    check ((status = 'REJECTED') = (rejected_by is not null and rejected_at is not null and rejection_code is not null and rejection_mode is not null)),
  constraint ck_fee_credit_returns_voided
    check ((status = 'VOIDED') = (voided_by is not null and voided_at is not null and void_reason_code is not null and void_mode is not null)),
  -- std
  created_at          timestamptz not null default now(),
  updated_at          timestamptz not null default now(),
  version             int not null default 0
);
create index ix_fee_credit_returns_school on fee_credit_returns (school_id, status, id desc);
create index ix_fee_credit_returns_student on fee_credit_returns (student_id, id desc);
create index ix_fee_credit_returns_currency on fee_credit_returns (currency_code);
create index ix_fee_credit_returns_recorder on fee_credit_returns (recorded_by);
create index ix_fee_credit_returns_verifier on fee_credit_returns (verified_by) where verified_by is not null;
create index ix_fee_credit_returns_rejecter on fee_credit_returns (rejected_by) where rejected_by is not null;
create index ix_fee_credit_returns_voider on fee_credit_returns (voided_by) where voided_by is not null;

create function fee_credit_returns_guard() returns trigger language plpgsql as $$
begin
  if tg_op = 'INSERT' then
    if new.status <> 'PENDING' then
      raise exception 'fee_credit_returns: a return is recorded PENDING';
    end if;
    return new;
  end if;
  if tg_op = 'DELETE' then
    if coalesce(current_setting('school.retention_purge', true), '') = 'on' then
      return old;
    end if;
    raise exception 'fee_credit_returns is append-only';
  end if;
  if (new.id, new.school_id, new.student_id, new.method, new.amount_minor, new.currency_code, new.returned_on, new.reference,
      new.recorded_by, new.recorded_at, new.created_at)
     is distinct from
     (old.id, old.school_id, old.student_id, old.method, old.amount_minor, old.currency_code, old.returned_on, old.reference,
      old.recorded_by, old.recorded_at, old.created_at) then
    raise exception 'fee_credit_returns is append-only: a recorded return is never edited';
  end if;
  if (old.verified_by is not null and (new.verified_by, new.verified_at, new.verification_mode)
        is distinct from (old.verified_by, old.verified_at, old.verification_mode))
     or (old.rejected_by is not null and (new.rejected_by, new.rejected_at, new.rejection_code, new.rejection_mode)
        is distinct from (old.rejected_by, old.rejected_at, old.rejection_code, old.rejection_mode))
     or (old.voided_by is not null and (new.voided_by, new.voided_at, new.void_reason_code, new.void_mode)
        is distinct from (old.voided_by, old.voided_at, old.void_reason_code, old.void_mode)) then
    raise exception 'fee_credit_returns is append-only: a decision is never changed';
  end if;
  if new.status is distinct from old.status and not (
       (old.status = 'PENDING' and new.status in ('VERIFIED', 'REJECTED'))
       or (old.status = 'VERIFIED' and new.status = 'VOIDED')) then
    raise exception 'fee_credit_returns is append-only: the status % cannot become %', old.status, new.status;
  end if;
  return new;
end;
$$;
create trigger tr_fee_credit_returns_guard before insert or update or delete on fee_credit_returns
  for each row execute function fee_credit_returns_guard();
create trigger tr_fee_credit_returns_no_truncate before truncate on fee_credit_returns
  for each statement execute function append_only_no_truncate();

-- ---------------------------------------------------------------------------------------------------------------------------
-- Allocations may come from a credit application (the third source, beside an in-app and a manual payment)
-- ---------------------------------------------------------------------------------------------------------------------------

alter table payment_allocations add column credit_application_id uuid;
alter table payment_allocations add constraint fk_payment_allocations_credit_application
  foreign key (credit_application_id, school_id) references fee_credit_applications (id, school_id);
alter table payment_allocations drop constraint payment_allocations_check;
alter table payment_allocations add constraint ck_payment_allocations_source
  check (num_nonnulls(payment_id, manual_payment_id, credit_application_id) = 1);
create index ix_payment_allocations_credit_application on payment_allocations (credit_application_id)
  where credit_application_id is not null;

-- ---------------------------------------------------------------------------------------------------------------------------
-- The credit ledger: two new movements (APPLIED, RETURNED, both negative), the guard of reversals and of the balance
-- ---------------------------------------------------------------------------------------------------------------------------

alter table student_fee_credits add column credit_application_id uuid;
alter table student_fee_credits add column credit_return_id uuid;
alter table student_fee_credits add constraint fk_student_fee_credits_credit_application
  foreign key (credit_application_id, school_id) references fee_credit_applications (id, school_id);
alter table student_fee_credits add constraint fk_student_fee_credits_credit_return
  foreign key (credit_return_id, school_id) references fee_credit_returns (id, school_id);
alter table student_fee_credits drop constraint student_fee_credits_kind_check;
alter table student_fee_credits drop constraint student_fee_credits_check;
alter table student_fee_credits drop constraint student_fee_credits_check1;
alter table student_fee_credits add constraint ck_student_fee_credits_kind
  check (kind in ('OVERPAYMENT', 'REVERSAL', 'APPLIED', 'RETURNED'));
alter table student_fee_credits add constraint ck_student_fee_credits_source
  check (num_nonnulls(payment_id, manual_payment_id, credit_application_id, credit_return_id) = 1);
-- an overpayment adds, a use or a return takes away; a reversal has the opposite sign of what it reverses (the guard checks it)
alter table student_fee_credits add constraint ck_student_fee_credits_sign
  check ((kind = 'OVERPAYMENT' and amount_minor > 0) or (kind in ('APPLIED', 'RETURNED') and amount_minor < 0) or kind = 'REVERSAL');
alter table student_fee_credits add constraint ck_student_fee_credits_kind_source
  check ((kind <> 'APPLIED' or credit_application_id is not null) and (kind <> 'RETURNED' or credit_return_id is not null)
         and (kind <> 'OVERPAYMENT' or payment_id is not null or manual_payment_id is not null));
create unique index ux_student_fee_credits_application on student_fee_credits (credit_application_id)
  where kind = 'APPLIED';
create unique index ux_student_fee_credits_return on student_fee_credits (credit_return_id)
  where kind = 'RETURNED';
create index ix_student_fee_credits_application_fk on student_fee_credits (credit_application_id) where credit_application_id is not null;
create index ix_student_fee_credits_return_fk on student_fee_credits (credit_return_id) where credit_return_id is not null;

create function student_fee_credits_guard() returns trigger language plpgsql as $$
declare
  reversed student_fee_credits%rowtype;
  balance bigint;
begin
  if new.kind = 'REVERSAL' then
    select * into reversed from student_fee_credits where id = new.reverses_id;
    if not found or reversed.kind = 'REVERSAL' or reversed.school_id <> new.school_id or reversed.student_id <> new.student_id
       or reversed.currency_code <> new.currency_code or new.amount_minor <> -reversed.amount_minor
       or (reversed.payment_id, reversed.manual_payment_id, reversed.credit_application_id, reversed.credit_return_id)
          is distinct from (new.payment_id, new.manual_payment_id, new.credit_application_id, new.credit_return_id) then
      raise exception 'student_fee_credits: a reversal undoes exactly one movement of the same account';
    end if;
  end if;
  if new.amount_minor < 0 then
    perform fee_credit_lock(new.school_id, new.student_id, new.currency_code);
    select coalesce(sum(c.amount_minor), 0) into balance from student_fee_credits c
      where c.school_id = new.school_id and c.student_id = new.student_id and c.currency_code = new.currency_code;
    if balance + new.amount_minor < 0 then
      raise exception 'student_fee_credits: a credit never goes below zero';
    end if;
  end if;
  return new;
end;
$$;
create trigger tr_student_fee_credits_guard before insert on student_fee_credits
  for each row execute function student_fee_credits_guard();
