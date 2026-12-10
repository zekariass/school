-- M46 · tutor marketplace: individual online lessons (docs/Tutor_Marketplace.md §4.3, §4.6, §5, §6; Spec_Review D55 to D60;
-- Database_Design "As built (M46)"). Provisional version number (renumbered in merge order if another migration lands first).
--
-- tutor_time_blocks     when a tutor is committed: one row per booking (and, from M47, per group session), the lesson's instants
--                       widened by the buffer of its own service. A GiST exclusion constraint refuses two ACTIVE blocks of one tutor
--                       that overlap: double booking is refused by the database, never by a check in code.
-- tutoring_bookings     an individual online lesson of a learner with a tutor: a price snapshot, the commission copied when paid, the
--                       status of docs §5 (allowed moves enforced by a trigger as well as by the service), and no overlap per learner.
-- tutoring_refunds      money owed back to a payer: a record that platform finance approves and records with the reference of the
--                       return made outside the system (D60; the payment core has no refunds). One per payment.
-- tutoring_disputes     a family's dispute of a completed lesson (reason code and an optional note of at most 1,000 characters, kept
--                       only here and anonymised by the retention job after the decision).
-- tutor_wallet_entries  the tutor's ledger, APPEND-ONLY (trigger; only a retention job could delete, with the transaction-local
--                       school.retention_purge): earnings pending and released, the platform's commission, reversals. Balances are
--                       sums, never a stored column. One row per booking and entry type.
-- payments.tutoring_booking_id  the typed column of the payment core for this payable (TUTORING_BOOKING).
-- Nothing here stores a child's name, a surname, a phone number, an address or any text but the dispute note.

-- --- 1. a tutor's committed times ---------------------------------------------------------------------------------------------

create table tutor_time_blocks (
  id          uuid primary key default uuidv7(),
  tutor_id    uuid not null references users (id),
  -- [starts_at - buffer, ends_at + buffer): the buffer of the service the commitment belongs to
  period      tstzrange not null,
  source_type text not null check (source_type in ('BOOKING', 'GROUP_SESSION')),
  source_id   uuid not null,
  active      boolean not null default true,
  -- a hold's end: after it the block counts as free for the slot computation, and the next hold of the tutor releases it first
  expires_at  timestamptz,
  created_at  timestamptz not null default now(),
  released_at timestamptz,
  constraint ux_tutor_time_blocks_source unique (source_type, source_id),
  check (not isempty(period) and lower_inc(period) and not upper_inc(period) and not lower_inf(period) and not upper_inf(period)),
  check (active or released_at is not null),
  constraint ex_tutor_time_blocks_overlap exclude using gist (tutor_id with =, period with &&) where (active)
);
create index ix_tutor_time_blocks_expiring on tutor_time_blocks (expires_at) where active and expires_at is not null;

-- --- 2. bookings ---------------------------------------------------------------------------------------------------------------

create table tutoring_bookings (
  id                uuid primary key default uuidv7(),
  learner_id        uuid references tutoring_learners (id) on delete set null,   -- null once the learner was deleted (past lessons only) or erased
  booked_by         uuid references users (id),                                  -- the booking adult; null after their erasure (the accounting row stays)
  tutor_id          uuid not null references users (id),
  service_id        uuid references tutor_services (id) on delete set null,      -- the service as it was offered; the snapshot below is what counts
  delivery_mode     text not null default 'ONLINE' check (delivery_mode = 'ONLINE'),   -- home lessons are requests of their own (M48)
  media_format      text not null check (media_format in ('VIDEO', 'AUDIO')),
  starts_at         timestamptz not null,
  ends_at           timestamptz not null,
  time_zone         text not null check (char_length(time_zone) between 1 and 64),     -- the tutor's zone (the family sees its own too)
  buffer_minutes    smallint not null check (buffer_minutes between 0 and 120),
  duration_minutes  smallint not null check (duration_minutes between 5 and 480),
  price_minor       bigint not null check (price_minor > 0 and price_minor <= 1000000000000),
  currency_code     char(3) not null references currencies,
  country_code      char(2) not null references countries,                       -- the tutor's: whose payment providers collect
  commission_bps    integer check (commission_bps between 0 and 10000),          -- copied from tutoring.commission_bps when paid
  status            text not null default 'HELD'
                      check (status in ('HELD', 'EXPIRED', 'CONFIRMED', 'IN_PROGRESS', 'COMPLETED', 'DISPUTED', 'CANCELLED', 'REFUNDED')),
  hold_expires_at   timestamptz not null,
  payment_id        uuid references payments (id),                               -- the payment that paid for it
  confirmed_at      timestamptz,
  started_at        timestamptz,                                                 -- the first join
  completed_at      timestamptz,                                                 -- settled as COMPLETED (the earnings hold starts here)
  settlement        text check (settlement in ('TUTOR_PRESENT', 'TUTOR_ABSENT')),
  cancelled_at      timestamptz,
  cancelled_by      uuid references users (id),
  cancelled_by_role text check (cancelled_by_role in ('FAMILY', 'TUTOR', 'PLATFORM')),
  cancel_reason     text check (cancel_reason ~ '^[A-Z][A-Z0-9_]{1,39}$'),
  created_at        timestamptz not null default now(),
  updated_at        timestamptz not null default now(),
  version           int not null default 0,
  check (ends_at = starts_at + make_interval(mins => duration_minutes)),
  check (hold_expires_at <= starts_at),
  -- paid lessons carry their payment and the rate that was copied when it was paid
  check (status not in ('CONFIRMED', 'IN_PROGRESS', 'COMPLETED', 'DISPUTED', 'CANCELLED')
         or (payment_id is not null and commission_bps is not null and confirmed_at is not null)),
  check (status not in ('COMPLETED', 'DISPUTED') or completed_at is not null),
  check (status <> 'CANCELLED' or (cancelled_at is not null and cancel_reason is not null)),
  check ((cancelled_at is null) = (cancelled_by_role is null)),
  -- one learner is never in two lessons at once (held ones included)
  constraint ex_tutoring_bookings_learner exclude using gist (learner_id with =, tstzrange(starts_at, ends_at) with &&)
    where (status in ('HELD', 'CONFIRMED', 'IN_PROGRESS'))
);
create index ix_tutoring_bookings_family on tutoring_bookings (booked_by, starts_at, id) where booked_by is not null;
create index ix_tutoring_bookings_tutor on tutoring_bookings (tutor_id, starts_at, id);
create index ix_tutoring_bookings_learner on tutoring_bookings (learner_id) where learner_id is not null;
create index ix_tutoring_bookings_service on tutoring_bookings (service_id) where service_id is not null;
create index ix_tutoring_bookings_held on tutoring_bookings (hold_expires_at) where status = 'HELD';
create index ix_tutoring_bookings_live on tutoring_bookings (ends_at) where status in ('CONFIRMED', 'IN_PROGRESS');
create index ix_tutoring_bookings_completed on tutoring_bookings (completed_at) where status = 'COMPLETED';
create index ix_tutoring_bookings_payment on tutoring_bookings (payment_id) where payment_id is not null;
create index ix_tutoring_bookings_status on tutoring_bookings (status, starts_at desc, id desc);

-- The moves of docs §5 (plus the two of a late payment: EXPIRED to CONFIRMED when the slot is still free, EXPIRED to REFUNDED when it
-- was taken). The service checks the same table (BookingTransitions); this trigger is the backstop.
create function tutoring_bookings_transition() returns trigger language plpgsql as $$
begin
  if new.status = old.status then
    return new;
  end if;
  if (old.status, new.status) in (
      ('HELD', 'CONFIRMED'), ('HELD', 'EXPIRED'), ('EXPIRED', 'CONFIRMED'), ('EXPIRED', 'REFUNDED'),
      ('CONFIRMED', 'IN_PROGRESS'), ('CONFIRMED', 'CANCELLED'), ('CONFIRMED', 'COMPLETED'), ('CONFIRMED', 'REFUNDED'),
      ('IN_PROGRESS', 'CANCELLED'), ('IN_PROGRESS', 'COMPLETED'), ('IN_PROGRESS', 'REFUNDED'),
      ('CANCELLED', 'REFUNDED'), ('COMPLETED', 'DISPUTED'), ('COMPLETED', 'REFUNDED'),
      ('DISPUTED', 'COMPLETED'), ('DISPUTED', 'REFUNDED')) then
    return new;
  end if;
  raise exception 'tutoring_bookings: % to % is not allowed', old.status, new.status using errcode = 'check_violation';
end;
$$;
create trigger tr_tutoring_bookings_transition before update of status on tutoring_bookings
  for each row execute function tutoring_bookings_transition();

-- --- 3. refunds (recorded returns, D60) ---------------------------------------------------------------------------------------

create table tutoring_refunds (
  id               uuid primary key default uuidv7(),
  booking_id       uuid not null references tutoring_bookings (id),
  payment_id       uuid not null references payments (id),
  amount_minor     bigint not null check (amount_minor > 0),
  currency_code    char(3) not null references currencies,
  reason_code      text not null check (reason_code ~ '^[A-Z][A-Z0-9_]{1,39}$'),
  status           text not null default 'REQUESTED' check (status in ('REQUESTED', 'APPROVED', 'RECORDED')),
  requested_by     uuid references users (id),     -- null: decided by the platform's rules (a tutor's absence, a late payment)
  requested_at     timestamptz not null,
  approved_by      uuid references users (id),
  approved_at      timestamptz,
  recorded_by      uuid references users (id),
  recorded_at      timestamptz,
  return_reference text check (return_reference is null or return_reference ~ '^[A-Za-z0-9 ._/#:-]{1,100}$'),
  version          int not null default 0,
  constraint ux_tutoring_refunds_payment unique (payment_id),
  check (status = 'REQUESTED' or (approved_by is not null and approved_at is not null)),
  check ((status = 'RECORDED') = (recorded_by is not null and recorded_at is not null and return_reference is not null))
);
create index ix_tutoring_refunds_booking on tutoring_refunds (booking_id);
create index ix_tutoring_refunds_status on tutoring_refunds (status, requested_at, id);

-- --- 4. disputes ---------------------------------------------------------------------------------------------------------------

create table tutoring_disputes (
  booking_id      uuid primary key references tutoring_bookings (id),
  opened_by       uuid references users (id),
  reason_code     text not null check (reason_code in ('TUTOR_ABSENT', 'LESSON_CUT_SHORT', 'TECHNICAL_PROBLEM', 'NOT_AS_DESCRIBED', 'CONDUCT', 'OTHER')),
  note            text check (note is null or char_length(note) between 1 and 1000),   -- the family's words: here only, never a log, event or audit row
  opened_at       timestamptz not null,
  status          text not null default 'OPEN' check (status in ('OPEN', 'DECIDED')),
  outcome         text check (outcome in ('COMPLETED', 'REFUNDED')),
  decision_reason text check (decision_reason ~ '^[A-Z][A-Z0-9_]{1,39}$'),
  decided_by      uuid references users (id),
  decided_at      timestamptz,
  note_erased_at  timestamptz,
  check ((status = 'DECIDED') = (outcome is not null and decided_at is not null and decision_reason is not null)),
  check (note_erased_at is null or note is null)
);
create index ix_tutoring_disputes_decided on tutoring_disputes (decided_at) where note is not null and status = 'DECIDED';

-- Data governance (M21a rules): the note of a decided dispute is anonymised after the period. A platform default that is a
-- PLACEHOLDER pending counsel (legally_reviewed stays false), inert while governance.retention.enabled is off.
insert into retention_policies (scope_type, data_category, retention_days, action) values
  ('PLATFORM', 'TUTORING_DISPUTE_NOTES', 365, 'ANONYMIZE')
on conflict do nothing;

-- --- 5. the tutor's wallet: an append-only ledger -----------------------------------------------------------------------------

create table tutor_wallet_entries (
  id            uuid primary key default uuidv7(),
  tutor_id      uuid not null references users (id),
  booking_id    uuid references tutoring_bookings (id),
  entry_type    text not null check (entry_type in ('EARNING_PENDING', 'COMMISSION', 'EARNING_RELEASED', 'REVERSAL', 'COMMISSION_REVERSAL',
                                                    'PAYOUT', 'PAYOUT_RETURNED')),
  amount_minor  bigint not null check (amount_minor > 0),        -- always positive: the type says which way it counts
  currency_code char(3) not null references currencies,
  -- REVERSAL only: whether it takes the earning back from what was released (available) or from what was still pending
  from_released boolean,
  created_at    timestamptz not null,
  check ((entry_type = 'REVERSAL') = (from_released is not null)),
  check (entry_type in ('PAYOUT', 'PAYOUT_RETURNED') or booking_id is not null)
);
-- each booking writes each kind of entry at most once: settling, releasing and reversing are idempotent
create unique index ux_tutor_wallet_entries_booking on tutor_wallet_entries (booking_id, entry_type) where booking_id is not null;
create index ix_tutor_wallet_entries_tutor on tutor_wallet_entries (tutor_id, created_at desc, id desc);

create function tutor_wallet_entries_append_only() returns trigger language plpgsql as $$
begin
  if coalesce(current_setting('school.retention_purge', true), '') = 'on' and tg_op = 'DELETE' then
    return old;
  end if;
  raise exception 'tutor_wallet_entries is append-only';
end;
$$;
create trigger tr_tutor_wallet_entries_append_only before update or delete on tutor_wallet_entries
  for each row execute function tutor_wallet_entries_append_only();
create trigger tr_tutor_wallet_entries_no_truncate before truncate on tutor_wallet_entries
  for each statement execute function tutor_wallet_entries_append_only();

-- --- 6. the family notice before the first online lesson (docs 7.2 rule 8; texts in R__60, DRAFT: legal review) ------------

alter table policy_documents drop constraint policy_documents_policy_type_check;
alter table policy_documents add constraint policy_documents_policy_type_check
  check (policy_type in ('TERMS', 'PRIVACY', 'ACCOUNT_PARTICIPATION', 'MEDIA_PUBLICATION', 'AI_PROCESSING',
                         'RESEARCH_ANALYTICS', 'TUTOR_TERMS', 'TUTOR_FAMILY_NOTICE', 'TUTORING_FAMILY_NOTICE'));
alter table consent_records drop constraint consent_records_consent_type_check;
alter table consent_records add constraint consent_records_consent_type_check
  check (consent_type in ('TERMS', 'PRIVACY', 'ACCOUNT_PARTICIPATION', 'MEDIA_PUBLICATION', 'AI_PROCESSING',
                          'RESEARCH_ANALYTICS', 'TUTOR_TERMS', 'TUTOR_FAMILY_NOTICE', 'TUTORING_FAMILY_NOTICE'));

-- --- 7. the typed column of the payment core ----------------------------------------------------------------------------------

alter table payments add column tutoring_booking_id uuid references tutoring_bookings (id);
alter table payments add constraint ck_payments_tutoring_booking_type
  check (tutoring_booking_id is null or payable_type = 'TUTORING_BOOKING');
alter table payments add constraint ck_payments_tutoring_booking_payable
  check (payable_type <> 'TUTORING_BOOKING' or (tutoring_booking_id = payable_id and school_id is null));
create index ix_payments_tutoring_booking on payments (tutoring_booking_id) where tutoring_booking_id is not null;

create function payments_tutoring_booking() returns trigger language plpgsql as $$
begin
  if new.payable_type = 'TUTORING_BOOKING' then
    new.tutoring_booking_id := new.payable_id;
  elsif tg_op = 'INSERT' then
    new.tutoring_booking_id := null;
  end if;
  return new;
end;
$$;
create trigger tr_payments_tutoring_booking before insert or update of payable_type, payable_id, tutoring_booking_id on payments
  for each row execute function payments_tutoring_booking();
