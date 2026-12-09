-- M31b follow-up · cashier sessions with a second person's sign-off (Database_Design §4.36 and its "As built: M31b follow-up,
-- cash sessions" block; spec §134.7; decisions D15, D30, D37). Ships off with the `fees` feature.
--
-- A cashier opens a session with an opening float; the cash they record while it is open belongs to it; they close it with the
-- amount they counted (an absent cashier's session may be counted by a holder of the verify permission, with a reason code); the
-- server computes what was expected and the difference, which needs a reason code; a person who neither is the cashier nor
-- counted signs the count off or sends it back to be counted again. With the school's `fees.cash.approval_threshold_minor` and
-- `fees.cash.session_at_once_limit_minor` (both 0 = off, the default) small cash that joins a session opened today is verified
-- at once, up to that total per session, and covered by the sign-off.
--
-- Nothing recorded is edited: a session changes only its status (OPEN -> CLOSED -> SIGNED_OFF | REJECTED, REJECTED -> CLOSED),
-- every closing is a row of its own whose figures never change and whose decision is made once, and manual_payments never
-- changes its session. DELETE passes only through the retention hatch, which no job uses yet.
--
-- Deviations from the design doc (also noted there): campus_id, currency_code (one currency per session, never mixed),
-- opening_float_minor, the status REJECTED, and the closings as their own table (cash_session_counts) instead of columns of
-- the session, so that a recount after a rejection keeps the earlier count; the sign-off check allows the cashier only when the
-- row says SINGLE_PERSON (D30, as for every other money decision).

create table cash_sessions (
  id                  uuid primary key default uuidv7(),
  school_id           uuid not null references schools,
  campus_id           uuid,                          -- null = the school as a whole
  cashier_id          uuid not null references users,
  currency_code       char(3) not null references currencies,
  opening_float_minor bigint not null check (opening_float_minor >= 0),
  status              text not null default 'OPEN' check (status in ('OPEN', 'CLOSED', 'SIGNED_OFF', 'REJECTED')),
  opened_at           timestamptz not null,
  -- std
  created_at          timestamptz not null default now(),
  updated_at          timestamptz not null default now(),
  version             int not null default 0,
  foreign key (campus_id, school_id) references campuses (id, school_id),
  unique (id, school_id),
  unique (id, school_id, cashier_id)
);
-- one open session per cashier at a school
create unique index ux_cash_sessions_open on cash_sessions (school_id, cashier_id) where status = 'OPEN';
create index ix_cash_sessions_school on cash_sessions (school_id, status, id desc);
create index ix_cash_sessions_cashier on cash_sessions (cashier_id);
create index ix_cash_sessions_campus on cash_sessions (campus_id) where campus_id is not null;
create index ix_cash_sessions_currency on cash_sessions (currency_code);

create table cash_session_counts (                  -- one row per closing of a session
  id                     uuid primary key default uuidv7(),
  school_id              uuid not null references schools,
  session_id             uuid not null,
  cashier_id             uuid not null,             -- the session's cashier
  counted_by             uuid not null references users, -- who counted: the cashier, or somebody else for an absent one
  absence_reason_code    text check (absence_reason_code in ('CASHIER_UNAVAILABLE', 'CASHIER_LEFT', 'ACCESS_REMOVED', 'OTHER')),
  attempt                int not null check (attempt >= 1),
  expected_minor         bigint not null check (expected_minor >= 0),
  counted_minor          bigint not null check (counted_minor >= 0),
  difference_minor       bigint generated always as (counted_minor - expected_minor) stored,
  difference_reason_code text check (difference_reason_code in
    ('WRONG_CHANGE', 'ENTRY_ERROR', 'UNRECORDED_MONEY', 'CASH_PAID_OUT', 'MISSING_CASH', 'OTHER')),
  counted_at             timestamptz not null,
  decision               text check (decision in ('SIGNED_OFF', 'REJECTED')),
  decided_by             uuid references users,
  decided_at             timestamptz,
  decision_mode          text check (decision_mode in ('SECOND_PERSON', 'SINGLE_PERSON')),
  rejection_code         text check (rejection_code in
    ('RECOUNT_NEEDED', 'ENTRY_WRONG', 'DIFFERENCE_UNEXPLAINED', 'MONEY_NOT_HANDED_OVER', 'OTHER')),
  foreign key (session_id, school_id, cashier_id) references cash_sessions (id, school_id, cashier_id),
  unique (session_id, attempt),
  -- a difference always has its reason, and only a difference has one
  constraint ck_cash_session_counts_reason check ((difference_reason_code is not null) = (counted_minor <> expected_minor)),
  constraint ck_cash_session_counts_decided check (
    (decision is null and decided_by is null and decided_at is null and decision_mode is null)
    or (decision is not null and decided_by is not null and decided_at is not null and decision_mode is not null)),
  constraint ck_cash_session_counts_rejection check ((decision is not distinct from 'REJECTED') = (rejection_code is not null)),
  -- a count made for the cashier says why, and only such a count does
  constraint ck_cash_session_counts_absence check ((counted_by <> cashier_id) = (absence_reason_code is not null)),
  -- two people: whoever signs off or rejects is neither the cashier nor the counter, unless single-person mode allowed it
  constraint ck_cash_session_counts_signer check (
    decided_by is null or (decided_by <> cashier_id and decided_by <> counted_by) or decision_mode = 'SINGLE_PERSON')
);
-- at most one closing waits for its decision
create unique index ux_cash_session_counts_waiting on cash_session_counts (session_id) where decision is null;
create index ix_cash_session_counts_school on cash_session_counts (school_id);
create index ix_cash_session_counts_decider on cash_session_counts (decided_by) where decided_by is not null;
create index ix_cash_session_counts_counter on cash_session_counts (counted_by);

-- A session starts OPEN; only its status moves, and only as far as its closings say.
create function cash_sessions_guard() returns trigger language plpgsql as $$
begin
  if tg_op = 'INSERT' then
    if new.status <> 'OPEN' then
      raise exception 'cash_sessions is append-only: a session starts open';
    end if;
    return new;
  end if;
  if tg_op = 'DELETE' then
    if coalesce(current_setting('school.retention_purge', true), '') = 'on' then
      return old;
    end if;
    raise exception 'cash_sessions is append-only';
  end if;
  if (new.id, new.school_id, new.campus_id, new.cashier_id, new.currency_code, new.opening_float_minor, new.opened_at, new.created_at)
     is distinct from
     (old.id, old.school_id, old.campus_id, old.cashier_id, old.currency_code, old.opening_float_minor, old.opened_at, old.created_at) then
    raise exception 'cash_sessions is append-only: a session is never edited';
  end if;
  if new.status is distinct from old.status then
    if not ((old.status = 'OPEN' and new.status = 'CLOSED')
         or (old.status = 'CLOSED' and new.status in ('SIGNED_OFF', 'REJECTED'))
         or (old.status = 'REJECTED' and new.status = 'CLOSED')) then
      raise exception 'cash_sessions is append-only: the status % cannot become %', old.status, new.status;
    end if;
    if not exists (select 1 from cash_session_counts c
                   where c.session_id = new.id
                     and c.attempt = (select max(m.attempt) from cash_session_counts m where m.session_id = new.id)
                     and c.decision is not distinct from case when new.status = 'CLOSED' then null else new.status end) then
      raise exception 'cash_sessions is append-only: the status % needs its closing', new.status;
    end if;
  end if;
  return new;
end;
$$;
create trigger tr_cash_sessions_guard before insert or update or delete on cash_sessions
  for each row execute function cash_sessions_guard();
create trigger tr_cash_sessions_no_truncate before truncate on cash_sessions
  for each statement execute function append_only_no_truncate();

-- What was counted never changes; the decision is made once. A count is written only for a session that is open or was sent
-- back, and decided only while the session is closed (the row lock serialises it with the status moves).
create function cash_session_counts_guard() returns trigger language plpgsql as $$
declare
  session_status text;
begin
  if tg_op = 'INSERT' then
    if new.decision is not null then
      raise exception 'cash_session_counts is append-only: a closing starts undecided';
    end if;
    select status into session_status from cash_sessions where id = new.session_id for update;
    if session_status is null or session_status not in ('OPEN', 'REJECTED') then
      raise exception 'cash_session_counts is append-only: only an open or sent-back session is counted';
    end if;
    return new;
  end if;
  if tg_op = 'DELETE' then
    if coalesce(current_setting('school.retention_purge', true), '') = 'on' then
      return old;
    end if;
    raise exception 'cash_session_counts is append-only';
  end if;
  if (new.id, new.school_id, new.session_id, new.cashier_id, new.attempt, new.expected_minor, new.counted_minor,
      new.difference_reason_code, new.counted_at, new.counted_by, new.absence_reason_code)
     is distinct from
     (old.id, old.school_id, old.session_id, old.cashier_id, old.attempt, old.expected_minor, old.counted_minor,
      old.difference_reason_code, old.counted_at, old.counted_by, old.absence_reason_code) then
    raise exception 'cash_session_counts is append-only: a count is never edited';
  end if;
  if old.decision is not null then
    raise exception 'cash_session_counts is append-only: a decision is never changed';
  end if;
  if new.decision is not null then
    select status into session_status from cash_sessions where id = new.session_id for update;
    if session_status is distinct from 'CLOSED' then
      raise exception 'cash_session_counts is append-only: only a closed session is decided';
    end if;
  end if;
  return new;
end;
$$;
create trigger tr_cash_session_counts_guard before insert or update or delete on cash_session_counts
  for each row execute function cash_session_counts_guard();
create trigger tr_cash_session_counts_no_truncate before truncate on cash_session_counts
  for each statement execute function append_only_no_truncate();

-- ---------------------------------------------------------------------------------------------------------------------------
-- The cash of a session, and cash accepted at once under the school's threshold
-- ---------------------------------------------------------------------------------------------------------------------------

alter table manual_payments add column cash_session_id uuid;
alter table manual_payments add constraint fk_manual_payments_cash_session
  foreign key (cash_session_id, school_id) references cash_sessions (id, school_id);
create index ix_manual_payments_cash_session on manual_payments (cash_session_id, id desc) where cash_session_id is not null;
alter table manual_payments add constraint ck_manual_payments_session_cash check (cash_session_id is null or method = 'CASH');
-- only cash that a session covers may ever count without a second person
alter table manual_payments add constraint ck_manual_payments_second_approval
  check (requires_second_approval or (method = 'CASH' and cash_session_id is not null));
alter table manual_payments drop constraint manual_payments_verification_mode_check;
alter table manual_payments add constraint manual_payments_verification_mode_check
  check (verification_mode in ('SECOND_PERSON', 'SINGLE_PERSON', 'CASH_SESSION'));
alter table manual_payments drop constraint ck_manual_payments_verifier;
alter table manual_payments add constraint ck_manual_payments_verifier check (
  verified_by is null
  or (verification_mode = 'CASH_SESSION' and not requires_second_approval and verified_by = recorded_by)
  or (verification_mode = 'SECOND_PERSON' and verified_by <> recorded_by)
  or verification_mode = 'SINGLE_PERSON');

-- Cash joins only the recorder's own open session of the same school and currency. The share lock makes a closing wait for the
-- payment (and a payment that waited for a closing is refused), whatever the application does.
create function manual_payments_session() returns trigger language plpgsql as $$
declare
  s cash_sessions%rowtype;
begin
  if new.cash_session_id is not null then
    select * into s from cash_sessions where id = new.cash_session_id and school_id = new.school_id for share;
    if not found or s.status <> 'OPEN' or s.cashier_id <> new.recorded_by or s.currency_code <> new.currency_code then
      raise exception 'manual_payments: cash joins only the recorder''s open session of the same currency';
    end if;
  end if;
  return new;
end;
$$;
create trigger tr_manual_payments_session before insert on manual_payments
  for each row execute function manual_payments_session();

-- the session of a payment is part of what was recorded: never changed
create function manual_payments_session_fixed() returns trigger language plpgsql as $$
begin
  if new.cash_session_id is distinct from old.cash_session_id then
    raise exception 'manual_payments is append-only: a recorded payment is never edited';
  end if;
  return new;
end;
$$;
create trigger tr_manual_payments_session_fixed before update of cash_session_id on manual_payments
  for each row execute function manual_payments_session_fixed();

-- cash counts without a second person only while its session is still open: afterwards it would be in no count
create function manual_payments_at_once() returns trigger language plpgsql as $$
declare
  session_status text;
begin
  if new.verification_mode = 'CASH_SESSION' and old.verification_mode is distinct from new.verification_mode then
    select status into session_status from cash_sessions where id = new.cash_session_id and school_id = new.school_id for share;
    if session_status is distinct from 'OPEN' then
      raise exception 'manual_payments: cash is accepted at once only into an open session';
    end if;
  end if;
  return new;
end;
$$;
create trigger tr_manual_payments_at_once before update of verification_mode on manual_payments
  for each row execute function manual_payments_at_once();
