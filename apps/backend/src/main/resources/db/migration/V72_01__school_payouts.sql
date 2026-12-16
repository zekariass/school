-- D46 school payouts: the platform's merchant account collects the money families pay in the app for a school (fees, M31b), and each
-- school is paid out by platform finance (docs/Spec_Review.md D46; the pattern of the tutor payouts, D60). Ships off (setting
-- settlements.enabled, default false): nothing here moves money. A payout is a RECORD of a bank transfer platform finance made outside the
-- system, approved by two different finance people whatever the amount (owner decision, 16 December 2026).
--
-- school_settlement_entries   the settlement ledger of each school (APPEND-ONLY, trigger): a credit for every verified in-app payment of a
--                             school payable, the platform's processing cost on it (a setting, default 0), the reversal of both when the
--                             payment core marks the payment REVERSED, and PAYOUT / PAYOUT_RETURNED when finance records a transfer. Cash and
--                             other manual payments never enter: the school holds that money already. Signed minor units of the payment's
--                             currency; a credit is available only after the hold period (available_at).
-- school_payout_accounts      the bank account a school is paid to: the number SEALED (AES-GCM, the settlements keys), last four in the clear;
--                             one live account per school; verified by platform finance (never by who registered it).
-- school_payouts              CREATED -> UNDER_REVIEW (first approval) -> APPROVED (second approval) -> PAID; REJECTED; FAILED after PAID (the
--                             money came back). Every payout needs two approvals; the second approver is neither the creator nor the first
--                             approver (a CHECK), so at least two people always decide. One open payout per school. The ledger is
--                             written only at PAID (PAYOUT) and FAILED (PAYOUT_RETURNED).
-- school_payout_lines         the statement of a payout: the ledger entries it covers (an entry is covered by one live payout at most; a
--                             rejected or failed payout releases its lines, which the next payout covers again).
-- Nothing here stores a child's name, a payer, an amount in an audit row or an account number in the clear.

-- --- 1. payout accounts ----------------------------------------------------------------------------------------------------------

create table school_payout_accounts (
  id                  uuid primary key default uuidv7(),
  school_id           uuid not null references schools,
  bank_name           text not null check (char_length(bank_name) between 2 and 80),
  -- erased (with the envelope) when the account is replaced; the bank and the last four stay for the payouts made to it
  holder_name         text check (holder_name is null or char_length(holder_name) between 2 and 100),
  -- AES-GCM envelope v1.<keyId>.<nonce>.<ciphertext> bound to school-payout-account:<id>:number
  account_envelope    text check (account_envelope is null or char_length(account_envelope) between 20 and 4000),
  account_last4       text not null check (account_last4 ~ '^[A-Z0-9]{1,4}$'),
  status              text not null default 'UNVERIFIED' check (status in ('UNVERIFIED', 'VERIFIED', 'REJECTED')),
  reject_reason_code  text check (reject_reason_code is null or reject_reason_code ~ '^[A-Z][A-Z0-9_]{1,39}$'),
  created_by          uuid not null references users (id),
  verified_by         uuid references users (id),
  verified_at         timestamptz,
  rejected_by         uuid references users (id),
  rejected_at         timestamptz,
  replaced_at         timestamptz,
  created_at          timestamptz not null default now(),
  updated_at          timestamptz not null default now(),
  version             int not null default 0,
  unique (id, school_id),
  constraint ck_school_payout_accounts_verified check ((status = 'VERIFIED') = (verified_by is not null and verified_at is not null)),
  constraint ck_school_payout_accounts_rejected
    check ((status = 'REJECTED') = (rejected_by is not null and rejected_at is not null and reject_reason_code is not null)),
  -- nobody checks an account they registered
  constraint ck_school_payout_accounts_not_own check ((verified_by is null or verified_by <> created_by) and (rejected_by is null or rejected_by <> created_by)),
  -- a live account has its number and holder; a replaced one keeps only what accounting needs
  constraint ck_school_payout_accounts_live check ((replaced_at is null) = (account_envelope is not null and holder_name is not null))
);
-- one live account per school: the second of two racing registrations is refused by the database
create unique index ux_school_payout_accounts_live on school_payout_accounts (school_id) where replaced_at is null;
create index ix_school_payout_accounts_status on school_payout_accounts (status, created_at, id) where replaced_at is null;
create index ix_school_payout_accounts_school on school_payout_accounts (school_id, created_at desc);

-- --- 2. payouts ------------------------------------------------------------------------------------------------------------------

create table school_payouts (
  id                        uuid primary key default uuidv7(),
  school_id                 uuid not null references schools,
  account_id                uuid not null,
  -- who registered the account (copied): nobody who registered the account acts on a payout to it
  account_registered_by     uuid not null references users (id),
  country_code              char(2) not null references countries,
  currency_code             char(3) not null references currencies,
  amount_minor              bigint not null check (amount_minor > 0 and amount_minor <= 1000000000000),
  -- the payout covers the school's uncovered ledger entries available at or before this instant
  cutoff_at                 timestamptz not null,
  line_count                int not null check (line_count >= 1),
  status                    text not null default 'CREATED'
                              check (status in ('CREATED', 'UNDER_REVIEW', 'APPROVED', 'PAID', 'REJECTED', 'FAILED')),
  created_by                uuid not null references users (id),
  created_at                timestamptz not null,
  approved_by               uuid references users (id),
  approved_at               timestamptz,
  second_approved_by        uuid references users (id),
  second_approved_at        timestamptz,
  paid_by                   uuid references users (id),
  paid_at                   timestamptz,
  transfer_reference        text check (transfer_reference is null or transfer_reference ~ '^[A-Za-z0-9 ._/#:-]{1,100}$'),
  rejected_by               uuid references users (id),
  rejected_at               timestamptz,
  reject_reason_code        text check (reject_reason_code is null or reject_reason_code ~ '^[A-Z][A-Z0-9_]{1,39}$'),
  failed_by                 uuid references users (id),
  failed_at                 timestamptz,
  fail_reason_code          text check (fail_reason_code is null or fail_reason_code ~ '^[A-Z][A-Z0-9_]{1,39}$'),
  updated_at                timestamptz not null default now(),
  version                   int not null default 0,
  unique (id, school_id),
  foreign key (account_id, school_id) references school_payout_accounts (id, school_id),
  constraint ck_school_payouts_cutoff check (cutoff_at <= created_at),
  -- an approval is a person and an instant together
  constraint ck_school_payouts_approval_pairs check ((approved_by is null) = (approved_at is null)
      and (second_approved_by is null) = (second_approved_at is null)),
  -- two people, always: the second approver follows a first approval and is neither the first approver nor the creator (who may give the first)
  constraint ck_school_payouts_second_person check (second_approved_by is null
      or (approved_by is not null and second_approved_by <> approved_by and second_approved_by <> created_by)),
  -- nobody who registered the school's account creates, approves, pays, rejects or fails a payout to it
  constraint ck_school_payouts_not_own check (account_registered_by not in (
      created_by, coalesce(approved_by, created_by), coalesce(second_approved_by, created_by), coalesce(paid_by, created_by),
      coalesce(rejected_by, created_by), coalesce(failed_by, created_by))),
  -- CREATED has no approval, UNDER_REVIEW exactly the first, APPROVED (and PAID, FAILED) both
  constraint ck_school_payouts_approved check (status <> 'CREATED' or approved_by is null),
  constraint ck_school_payouts_first check (status not in ('UNDER_REVIEW', 'APPROVED', 'PAID', 'FAILED') or approved_by is not null),
  constraint ck_school_payouts_second check (status not in ('CREATED', 'UNDER_REVIEW') or second_approved_by is null),
  constraint ck_school_payouts_both check (status not in ('APPROVED', 'PAID', 'FAILED') or second_approved_by is not null),
  constraint ck_school_payouts_paid check ((status in ('PAID', 'FAILED')) = (paid_by is not null and paid_at is not null and transfer_reference is not null)),
  constraint ck_school_payouts_rejected check ((status = 'REJECTED') = (rejected_by is not null and rejected_at is not null and reject_reason_code is not null)),
  constraint ck_school_payouts_failed check ((status = 'FAILED') = (failed_by is not null and failed_at is not null and fail_reason_code is not null))
);
-- one open payout per school: the second of two racing creations is refused by the database
create unique index ux_school_payouts_open on school_payouts (school_id) where status in ('CREATED', 'UNDER_REVIEW', 'APPROVED');
create index ix_school_payouts_school on school_payouts (school_id, created_at desc, id desc);
create index ix_school_payouts_status on school_payouts (status, created_at, id);
create index ix_school_payouts_account on school_payouts (account_id);

create function school_payouts_transition() returns trigger language plpgsql as $$
begin
  if new.status = old.status then
    return new;
  end if;
  if (old.status, new.status) in (
      -- no CREATED -> APPROVED: every payout passes UNDER_REVIEW (two approvals)
      ('CREATED', 'UNDER_REVIEW'), ('CREATED', 'REJECTED'),
      ('UNDER_REVIEW', 'APPROVED'), ('UNDER_REVIEW', 'REJECTED'),
      ('APPROVED', 'PAID'), ('APPROVED', 'REJECTED'),
      ('PAID', 'FAILED')) then
    return new;
  end if;
  raise exception 'school_payouts: % to % is not allowed', old.status, new.status using errcode = 'check_violation';
end;
$$;
create trigger tr_school_payouts_transition before update of status on school_payouts
  for each row execute function school_payouts_transition();

-- what a payout says it pays never changes once it exists
create function school_payouts_fixed() returns trigger language plpgsql as $$
begin
  if new.school_id <> old.school_id or new.account_id <> old.account_id or new.account_registered_by <> old.account_registered_by
     or new.currency_code <> old.currency_code or new.amount_minor <> old.amount_minor or new.cutoff_at <> old.cutoff_at
     or new.line_count <> old.line_count or new.created_by <> old.created_by or new.created_at <> old.created_at then
    raise exception 'school_payouts: the amount, the account and the cut-off of a payout cannot be changed' using errcode = 'check_violation';
  end if;
  return new;
end;
$$;
create trigger tr_school_payouts_fixed before update on school_payouts
  for each row execute function school_payouts_fixed();

-- --- 3. the settlement ledger (append-only) ----------------------------------------------------------------------------------------

create table school_settlement_entries (
  id               uuid primary key default uuidv7(),
  school_id        uuid not null references schools,
  entry_type       text not null check (entry_type in ('PAYMENT', 'PROCESSING_COST', 'REVERSAL', 'PROCESSING_COST_REVERSAL', 'PAYOUT', 'PAYOUT_RETURNED')),
  -- signed: what the entry adds to (or takes from) what the platform owes the school
  amount_minor     bigint not null check (amount_minor <> 0 and abs(amount_minor) <= 1000000000000),
  currency_code    char(3) not null references currencies,
  payment_id       uuid,
  payout_id        uuid,
  -- the processing cost rate the PROCESSING_COST entry was computed with (basis points)
  cost_bps         smallint check (cost_bps is null or cost_bps between 1 and 2000),
  occurred_at      timestamptz not null,
  -- from when the entry counts as available (a credit: after the hold period; everything else at once or with what it reverses)
  available_at     timestamptz not null,
  created_at       timestamptz not null default now(),
  foreign key (payment_id, school_id) references payments (id, school_id),
  foreign key (payout_id, school_id) references school_payouts (id, school_id),
  constraint ck_school_settlement_entries_sign check (
    (entry_type in ('PAYMENT', 'PROCESSING_COST_REVERSAL', 'PAYOUT_RETURNED') and amount_minor > 0)
    or (entry_type in ('PROCESSING_COST', 'REVERSAL', 'PAYOUT') and amount_minor < 0)),
  constraint ck_school_settlement_entries_source check (
    (entry_type in ('PAYOUT', 'PAYOUT_RETURNED') and payout_id is not null and payment_id is null)
    or (entry_type not in ('PAYOUT', 'PAYOUT_RETURNED') and payment_id is not null and payout_id is null)),
  constraint ck_school_settlement_entries_cost check ((entry_type = 'PROCESSING_COST') = (cost_bps is not null)),
  unique (id, school_id)
);
-- idempotent per payment and per payout: a second delivery of the same event writes nothing
create unique index ux_school_settlement_entries_payment on school_settlement_entries (payment_id, entry_type) where payment_id is not null;
create unique index ux_school_settlement_entries_payout on school_settlement_entries (payout_id, entry_type) where payout_id is not null;
create index ix_school_settlement_entries_school on school_settlement_entries (school_id, currency_code, available_at);
create index ix_school_settlement_entries_listing on school_settlement_entries (school_id, created_at desc, id desc);

create function school_settlement_entries_append_only() returns trigger language plpgsql as $$
begin
  if coalesce(current_setting('school.retention_purge', true), '') = 'on' and tg_op = 'DELETE' then
    return old;
  end if;
  raise exception 'school_settlement_entries is append-only';
end;
$$;
create trigger tr_school_settlement_entries_append_only before update or delete on school_settlement_entries
  for each row execute function school_settlement_entries_append_only();
create trigger tr_school_settlement_entries_no_truncate before truncate on school_settlement_entries
  for each statement execute function append_only_no_truncate();

-- --- 4. the statement of a payout ---------------------------------------------------------------------------------------------------

create table school_payout_lines (
  payout_id    uuid not null,
  entry_id     uuid not null,
  school_id    uuid not null references schools,
  -- set once, when the payout is REJECTED or FAILED: the entry may be covered by a later payout
  released_at  timestamptz,
  primary key (payout_id, entry_id),
  foreign key (payout_id, school_id) references school_payouts (id, school_id),
  foreign key (entry_id, school_id) references school_settlement_entries (id, school_id)
);
-- an entry is covered by one live payout at most
create unique index ux_school_payout_lines_live on school_payout_lines (entry_id) where released_at is null;

create function school_payout_lines_guard() returns trigger language plpgsql as $$
begin
  if tg_op = 'DELETE' then
    if coalesce(current_setting('school.retention_purge', true), '') = 'on' then
      return old;
    end if;
    raise exception 'school_payout_lines is append-only';
  end if;
  -- the only change: a live line is released, once
  if old.released_at is null and new.released_at is not null and new.payout_id = old.payout_id and new.entry_id = old.entry_id
     and new.school_id = old.school_id then
    return new;
  end if;
  raise exception 'school_payout_lines is append-only';
end;
$$;
create trigger tr_school_payout_lines_guard before update or delete on school_payout_lines
  for each row execute function school_payout_lines_guard();
create trigger tr_school_payout_lines_no_truncate before truncate on school_payout_lines
  for each statement execute function append_only_no_truncate();
