-- M31b · pay school fees in the app, record cash, cheques and deposit slips, allocations, credits and receipts
-- (Database_Design §4.36 and its "As built (M31b)" block, §4.26; spec §134.7; decisions D15, D30, D37, D42). Ships off with
-- the `fees` and `payments` features (both default off): nothing here is reachable by a school without them.
--
-- Money history is append-only: payment_allocations and student_fee_credits refuse UPDATE, DELETE and TRUNCATE (a reversal
-- is a negative row that names the row it reverses); receipts refuse DELETE and every UPDATE except the one-time void (status,
-- voided_*, void_reason_code, replaced_by) and the one-time attachment of the PDF (media_id) and the QR hash
-- (verification_hash); manual_payments never change what was recorded and move only PENDING -> VERIFIED | REJECTED and
-- VERIFIED -> VOIDED; receipt_sequences only count up by one (gapless). A DELETE passes only through the retention hatch
-- (`school.retention_purge`, transaction-local), which no job uses yet.
--
-- Deviations from the design doc (also noted there):
--   * payments.invoice_id (the typed column the payment core asks for) is filled by a trigger from the payable, because the
--     core writes only payable_type + payable_id: SCHOOL_INVOICE pays the invoice itself, SCHOOL_INVOICE_INSTALLMENT one of its
--     instalments. A composite foreign key ties the payment's school to the invoice's.
--   * manual_payments: no cash_session_id (cash sessions are not built in this slice: every manual payment needs a second
--     person instead), no payer_name (data minimisation: the receipt names the student only), no proof_media_id and no
--     claim_id (M31c). Added invoice_id (the invoice the bursar named; empty = oldest open first), allow_credit (an amount above
--     what is open needs an explicit credit), recorded_at, verification_mode and void_mode (SINGLE_PERSON flags the
--     single-person exception in the row itself, the "cash book" flag), rejected_by/at and reason codes instead of free text.
--   * payment_allocations: reverses_id (a reversal names the row it reverses, once).
--   * student_fee_credits (new): the credit on a student's account (an overpayment, a late second success) as an append-only
--     ledger; the balance is the sum.
--   * receipts: receipt_year and receipt_seq (the gapless counter), method, payer_user_id (the in-app payer), allocated_minor
--     and credit_minor, void_reason_code (a code, not text); verification_hash is filled by the QR slice and media_id by the
--     PDF slice (both nullable here). No payer_name.

-- ---------------------------------------------------------------------------------------------------------------------------
-- The typed invoice column of the payment core
-- ---------------------------------------------------------------------------------------------------------------------------

alter table payments add column invoice_id uuid;
alter table payments add constraint ux_payments_id_school unique (id, school_id);
alter table payments add constraint fk_payments_invoice foreign key (invoice_id, school_id) references invoices (id, school_id);
alter table payments add constraint ck_payments_invoice_type
  check (invoice_id is null or payable_type in ('SCHOOL_INVOICE', 'SCHOOL_INVOICE_INSTALLMENT'));
alter table payments add constraint ck_payments_school_invoice
  check (payable_type not in ('SCHOOL_INVOICE', 'SCHOOL_INVOICE_INSTALLMENT') or (invoice_id is not null and school_id is not null));
alter table payments add constraint ck_payments_invoice_payable
  check (payable_type <> 'SCHOOL_INVOICE' or invoice_id = payable_id);
create index ix_payments_invoice on payments (invoice_id) where invoice_id is not null;

create function payments_school_invoice() returns trigger language plpgsql as $$
begin
  if new.payable_type = 'SCHOOL_INVOICE' then
    new.invoice_id := new.payable_id;
  elsif new.payable_type = 'SCHOOL_INVOICE_INSTALLMENT' then
    select i.invoice_id into new.invoice_id from invoice_installments i where i.id = new.payable_id;
  elsif tg_op = 'INSERT' then
    new.invoice_id := null;
  end if;
  return new;
end;
$$;
create trigger tr_payments_school_invoice before insert or update of payable_type, payable_id, invoice_id on payments
  for each row execute function payments_school_invoice();

-- one checkout per invoice at a time, whichever payable it names (the whole invoice or one instalment): the read check in the
-- fees module answers the common case with a clear code, this index decides the race of two starts at the same moment (the
-- core's insert does nothing on a conflict and answers 409 payment.in_progress)
create unique index ux_payments_live_invoice on payments (invoice_id)
  where invoice_id is not null and status in ('INITIATED', 'PENDING');

-- an instalment is addressed together with its invoice, so an allocation can never name another invoice's instalment
alter table invoice_installments add constraint ux_invoice_installments_id_invoice unique (id, invoice_id);

-- ---------------------------------------------------------------------------------------------------------------------------
-- Cash, cheques and deposit slips
-- ---------------------------------------------------------------------------------------------------------------------------

create table manual_payments (
  id                  uuid primary key default uuidv7(),
  school_id           uuid not null references schools,
  student_id          uuid not null references student_profiles,
  invoice_id          uuid,                      -- the invoice the bursar named; null = the student's oldest open invoices first
  method              text not null check (method in ('CASH', 'CHEQUE', 'BANK_DEPOSIT_SLIP')), -- VERIFIED_TRANSFER: M31c
  amount_minor        bigint not null check (amount_minor > 0),
  currency_code       char(3) not null references currencies,
  received_on         date not null,
  reference           text check (reference is null or length(reference) between 1 and 60), -- cheque or slip number
  allow_credit        boolean not null default false,
  status              text not null default 'PENDING' check (status in ('PENDING', 'VERIFIED', 'REJECTED', 'VOIDED')),
  requires_second_approval boolean not null default true,
  recorded_by         uuid not null references users,
  recorded_at         timestamptz not null,
  verified_by         uuid references users,
  verified_at         timestamptz,
  verification_mode   text check (verification_mode in ('SECOND_PERSON', 'SINGLE_PERSON')),
  rejected_by         uuid references users,
  rejected_at         timestamptz,
  rejection_code      text check (rejection_code in ('NOT_RECEIVED', 'WRONG_AMOUNT', 'WRONG_STUDENT', 'DUPLICATE', 'OTHER')),
  rejection_mode      text check (rejection_mode in ('SECOND_PERSON', 'SINGLE_PERSON')),
  voided_by           uuid references users,
  voided_at           timestamptz,
  void_reason_code    text check (void_reason_code in ('ERROR', 'DUPLICATE', 'WRONG_STUDENT', 'BOUNCED', 'RETURNED', 'OTHER')),
  void_mode           text check (void_mode in ('SECOND_PERSON', 'SINGLE_PERSON')),
  foreign key (invoice_id, school_id) references invoices (id, school_id),
  unique (id, school_id),
  -- two people: whoever verifies, rejects or voids is not who recorded, unless the school's single-person mode allowed it
  constraint ck_manual_payments_verifier check (verified_by is null or verified_by <> recorded_by or verification_mode = 'SINGLE_PERSON'),
  constraint ck_manual_payments_rejecter check (rejected_by is null or rejected_by <> recorded_by or rejection_mode = 'SINGLE_PERSON'),
  constraint ck_manual_payments_voider check (voided_by is null or voided_by <> recorded_by or void_mode = 'SINGLE_PERSON'),
  constraint ck_manual_payments_verified
    check ((status in ('VERIFIED', 'VOIDED')) = (verified_by is not null and verified_at is not null and verification_mode is not null)),
  constraint ck_manual_payments_rejected
    check ((status = 'REJECTED') = (rejected_by is not null and rejected_at is not null and rejection_code is not null and rejection_mode is not null)),
  constraint ck_manual_payments_voided
    check ((status = 'VOIDED') = (voided_by is not null and voided_at is not null and void_reason_code is not null and void_mode is not null)),
  -- std
  created_at          timestamptz not null default now(),
  updated_at          timestamptz not null default now(),
  version             int not null default 0
);
create index ix_manual_payments_school on manual_payments (school_id, status, id desc);
create index ix_manual_payments_student on manual_payments (student_id, id desc);
create index ix_manual_payments_invoice on manual_payments (invoice_id) where invoice_id is not null;
create index ix_manual_payments_currency on manual_payments (currency_code);
create index ix_manual_payments_recorder on manual_payments (recorded_by);
create index ix_manual_payments_verifier on manual_payments (verified_by) where verified_by is not null;
create index ix_manual_payments_rejecter on manual_payments (rejected_by) where rejected_by is not null;
create index ix_manual_payments_voider on manual_payments (voided_by) where voided_by is not null;

-- What was recorded never changes; the status moves forward only (PENDING -> VERIFIED | REJECTED, VERIFIED -> VOIDED), and a
-- decision once made never changes. DELETE only through the retention hatch.
create function manual_payments_guard() returns trigger language plpgsql as $$
begin
  if tg_op = 'DELETE' then
    if coalesce(current_setting('school.retention_purge', true), '') = 'on' then
      return old;
    end if;
    raise exception 'manual_payments is append-only';
  end if;
  if new.school_id is distinct from old.school_id or new.student_id is distinct from old.student_id
     or new.invoice_id is distinct from old.invoice_id or new.method is distinct from old.method
     or new.amount_minor is distinct from old.amount_minor or new.currency_code is distinct from old.currency_code
     or new.received_on is distinct from old.received_on or new.reference is distinct from old.reference
     or new.allow_credit is distinct from old.allow_credit or new.recorded_by is distinct from old.recorded_by
     or new.recorded_at is distinct from old.recorded_at
     or new.requires_second_approval is distinct from old.requires_second_approval
     or new.created_at is distinct from old.created_at then
    raise exception 'manual_payments is append-only: a recorded payment is never edited';
  end if;
  if (old.verified_by is not null and (new.verified_by, new.verified_at, new.verification_mode)
        is distinct from (old.verified_by, old.verified_at, old.verification_mode))
     or (old.rejected_by is not null and (new.rejected_by, new.rejected_at, new.rejection_code, new.rejection_mode)
        is distinct from (old.rejected_by, old.rejected_at, old.rejection_code, old.rejection_mode))
     or (old.voided_by is not null and (new.voided_by, new.voided_at, new.void_reason_code, new.void_mode)
        is distinct from (old.voided_by, old.voided_at, old.void_reason_code, old.void_mode)) then
    raise exception 'manual_payments is append-only: a decision is never changed';
  end if;
  if new.status is distinct from old.status and not (
       (old.status = 'PENDING' and new.status in ('VERIFIED', 'REJECTED'))
       or (old.status = 'VERIFIED' and new.status = 'VOIDED')) then
    raise exception 'manual_payments is append-only: the status % cannot become %', old.status, new.status;
  end if;
  return new;
end;
$$;
create trigger tr_manual_payments_guard before update or delete on manual_payments
  for each row execute function manual_payments_guard();
create trigger tr_manual_payments_no_truncate before truncate on manual_payments
  for each statement execute function append_only_no_truncate();

-- ---------------------------------------------------------------------------------------------------------------------------
-- Allocations: which payment paid which invoice (and instalment). Append-only; a reversal is a negative row.
-- ---------------------------------------------------------------------------------------------------------------------------

create table payment_allocations (
  id                  uuid primary key default uuidv7(),
  school_id           uuid not null references schools,
  payment_id          uuid,
  manual_payment_id   uuid,
  invoice_id          uuid not null,
  installment_id      uuid,
  amount_minor        bigint not null check (amount_minor <> 0), -- a reversal is a negative row
  reverses_id         uuid references payment_allocations,
  allocated_at        timestamptz not null,
  allocated_by        uuid references users,          -- null = automatic (an in-app payment)
  foreign key (payment_id, school_id) references payments (id, school_id),
  foreign key (manual_payment_id, school_id) references manual_payments (id, school_id),
  foreign key (invoice_id, school_id) references invoices (id, school_id),
  foreign key (installment_id, invoice_id) references invoice_installments (id, invoice_id),
  check (num_nonnulls(payment_id, manual_payment_id) = 1),
  check ((amount_minor < 0) = (reverses_id is not null))
);
create unique index ux_payment_allocations_reversal on payment_allocations (reverses_id) where reverses_id is not null;
create index ix_payment_allocations_invoice on payment_allocations (invoice_id);
create index ix_payment_allocations_installment on payment_allocations (installment_id) where installment_id is not null;
create index ix_payment_allocations_payment on payment_allocations (payment_id) where payment_id is not null;
create index ix_payment_allocations_manual on payment_allocations (manual_payment_id) where manual_payment_id is not null;
create index ix_payment_allocations_school on payment_allocations (school_id, allocated_at);

create function payment_allocations_append_only() returns trigger language plpgsql as $$
begin
  if coalesce(current_setting('school.retention_purge', true), '') = 'on' and tg_op = 'DELETE' then
    return old;
  end if;
  raise exception 'payment_allocations is append-only';
end;
$$;
create trigger tr_payment_allocations_append_only before update or delete on payment_allocations
  for each row execute function payment_allocations_append_only();
create trigger tr_payment_allocations_no_truncate before truncate on payment_allocations
  for each statement execute function append_only_no_truncate();

-- ---------------------------------------------------------------------------------------------------------------------------
-- Credit on a student's account (an overpayment, a late second success). Append-only; the balance is the sum.
-- ---------------------------------------------------------------------------------------------------------------------------

create table student_fee_credits (
  id                  uuid primary key default uuidv7(),
  school_id           uuid not null references schools,
  student_id          uuid not null references student_profiles,
  currency_code       char(3) not null references currencies,
  amount_minor        bigint not null check (amount_minor <> 0),
  kind                text not null check (kind in ('OVERPAYMENT', 'REVERSAL')),
  payment_id          uuid,
  manual_payment_id   uuid,
  reverses_id         uuid references student_fee_credits,
  created_at          timestamptz not null,
  created_by          uuid references users,          -- null = automatic (an in-app payment)
  foreign key (payment_id, school_id) references payments (id, school_id),
  foreign key (manual_payment_id, school_id) references manual_payments (id, school_id),
  check (num_nonnulls(payment_id, manual_payment_id) = 1),
  check ((kind = 'OVERPAYMENT') = (amount_minor > 0)),
  check ((kind = 'REVERSAL') = (reverses_id is not null))
);
create unique index ux_student_fee_credits_reversal on student_fee_credits (reverses_id) where reverses_id is not null;
create unique index ux_student_fee_credits_payment on student_fee_credits (payment_id) where kind = 'OVERPAYMENT' and payment_id is not null;
create unique index ux_student_fee_credits_manual on student_fee_credits (manual_payment_id)
  where kind = 'OVERPAYMENT' and manual_payment_id is not null;
create index ix_student_fee_credits_student on student_fee_credits (school_id, student_id, currency_code);
create index ix_student_fee_credits_student_fk on student_fee_credits (student_id);
create index ix_student_fee_credits_currency on student_fee_credits (currency_code);

create function student_fee_credits_append_only() returns trigger language plpgsql as $$
begin
  if coalesce(current_setting('school.retention_purge', true), '') = 'on' and tg_op = 'DELETE' then
    return old;
  end if;
  raise exception 'student_fee_credits is append-only';
end;
$$;
create trigger tr_student_fee_credits_append_only before update or delete on student_fee_credits
  for each row execute function student_fee_credits_append_only();
create trigger tr_student_fee_credits_no_truncate before truncate on student_fee_credits
  for each statement execute function append_only_no_truncate();

-- ---------------------------------------------------------------------------------------------------------------------------
-- Receipts: gapless numbers per school and year, an immutable snapshot
-- ---------------------------------------------------------------------------------------------------------------------------

create table receipt_sequences (                 -- a locked counter row, rolled back with a failed receipt: no gaps
  school_id           uuid not null references schools,
  receipt_year        smallint not null check (receipt_year between 2000 and 9999),
  last_no             bigint not null check (last_no >= 1),
  primary key (school_id, receipt_year)
);

-- a counter starts at 1 and only ever counts up by exactly one; it is never deleted
create function receipt_sequences_guard() returns trigger language plpgsql as $$
begin
  if tg_op = 'INSERT' then
    if new.last_no <> 1 then
      raise exception 'receipt_sequences counts up by one: a new counter starts at 1';
    end if;
    return new;
  end if;
  if tg_op = 'DELETE' then
    raise exception 'receipt_sequences counts up by one: a counter is never deleted';
  end if;
  if new.school_id is distinct from old.school_id or new.receipt_year is distinct from old.receipt_year
     or new.last_no <> old.last_no + 1 then
    raise exception 'receipt_sequences counts up by one';
  end if;
  return new;
end;
$$;
create trigger tr_receipt_sequences_guard before insert or update or delete on receipt_sequences
  for each row execute function receipt_sequences_guard();
create trigger tr_receipt_sequences_no_truncate before truncate on receipt_sequences
  for each statement execute function append_only_no_truncate();

create table receipts (
  id                  uuid primary key default uuidv7(),
  school_id           uuid not null references schools,
  receipt_year        smallint not null check (receipt_year between 2000 and 9999),
  receipt_seq         bigint not null check (receipt_seq >= 1),
  receipt_no          text not null check (length(receipt_no) between 1 and 40),
  student_id          uuid not null references student_profiles,
  payment_id          uuid,
  manual_payment_id   uuid,
  payer_user_id       uuid references users,          -- the in-app payer; null for a manual payment
  method              text not null check (method in ('ONLINE', 'CASH', 'CHEQUE', 'BANK_DEPOSIT_SLIP')),
  amount_minor        bigint not null check (amount_minor > 0),
  currency_code       char(3) not null references currencies,
  allocated_minor     bigint not null check (allocated_minor >= 0),
  credit_minor        bigint not null check (credit_minor >= 0),
  lines               jsonb not null check (jsonb_typeof(lines) = 'array'), -- what it paid, as printed (this student's invoices and the credit)
  content_sha256      text not null check (content_sha256 ~ '^[0-9a-f]{64}$'),
  verification_hash   text unique,                    -- HMAC of the QR token (the QR slice); the token is never stored
  media_id            uuid references media,          -- the PDF (a later slice)
  status              text not null default 'ISSUED' check (status in ('ISSUED', 'VOIDED')),
  issued_by           uuid references users,          -- null = issued by the system after a verified in-app payment
  issued_at           timestamptz not null,
  voided_at           timestamptz,
  voided_by           uuid references users,
  void_reason_code    text check (void_reason_code in ('ERROR', 'DUPLICATE', 'WRONG_STUDENT', 'BOUNCED', 'RETURNED', 'OTHER')),
  replaced_by         uuid references receipts,
  foreign key (payment_id, school_id) references payments (id, school_id),
  foreign key (manual_payment_id, school_id) references manual_payments (id, school_id),
  foreign key (school_id, receipt_year) references receipt_sequences (school_id, receipt_year),
  check (num_nonnulls(payment_id, manual_payment_id) = 1),
  check (allocated_minor + credit_minor = amount_minor),
  check ((status = 'VOIDED') = (voided_at is not null and voided_by is not null and void_reason_code is not null)),
  unique (school_id, receipt_no),
  unique (school_id, receipt_year, receipt_seq),
  unique (id, school_id)
);
create unique index ux_receipts_payment on receipts (payment_id) where payment_id is not null;
create unique index ux_receipts_manual_payment on receipts (manual_payment_id) where manual_payment_id is not null;
create index ix_receipts_school on receipts (school_id, id desc);
create index ix_receipts_student on receipts (student_id, id desc);
create index ix_receipts_payer on receipts (payer_user_id) where payer_user_id is not null;
create index ix_receipts_currency on receipts (currency_code);
create index ix_receipts_media on receipts (media_id) where media_id is not null;
create index ix_receipts_issued_by on receipts (issued_by) where issued_by is not null;
create index ix_receipts_voided_by on receipts (voided_by) where voided_by is not null;
create index ix_receipts_replaced_by on receipts (replaced_by) where replaced_by is not null;

-- A receipt is immutable: only the one-time void (ISSUED -> VOIDED with its columns) and the one-time attachment of the PDF and
-- the QR hash may change; DELETE only through the retention hatch.
create function receipts_guard() returns trigger language plpgsql as $$
begin
  if tg_op = 'DELETE' then
    if coalesce(current_setting('school.retention_purge', true), '') = 'on' then
      return old;
    end if;
    raise exception 'receipts is append-only';
  end if;
  if (new.id, new.school_id, new.receipt_year, new.receipt_seq, new.receipt_no, new.student_id, new.payment_id,
      new.manual_payment_id, new.payer_user_id, new.method, new.amount_minor, new.currency_code, new.allocated_minor,
      new.credit_minor, new.lines, new.content_sha256, new.issued_by, new.issued_at)
     is distinct from
     (old.id, old.school_id, old.receipt_year, old.receipt_seq, old.receipt_no, old.student_id, old.payment_id,
      old.manual_payment_id, old.payer_user_id, old.method, old.amount_minor, old.currency_code, old.allocated_minor,
      old.credit_minor, old.lines, old.content_sha256, old.issued_by, old.issued_at) then
    raise exception 'receipts is append-only: a receipt is never edited';
  end if;
  if (old.verification_hash is not null and new.verification_hash is distinct from old.verification_hash)
     or (old.media_id is not null and new.media_id is distinct from old.media_id)
     or (old.replaced_by is not null and new.replaced_by is distinct from old.replaced_by) then
    raise exception 'receipts is append-only: an attachment is set once';
  end if;
  if old.status = 'VOIDED' and (new.status, new.voided_at, new.voided_by, new.void_reason_code)
       is distinct from (old.status, old.voided_at, old.voided_by, old.void_reason_code) then
    raise exception 'receipts is append-only: a void is final';
  end if;
  return new;
end;
$$;
create trigger tr_receipts_guard before update or delete on receipts
  for each row execute function receipts_guard();
create trigger tr_receipts_no_truncate before truncate on receipts
  for each statement execute function append_only_no_truncate();
