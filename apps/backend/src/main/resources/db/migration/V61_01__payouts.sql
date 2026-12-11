-- M49 tutor marketplace: wallet payouts, listing administration and marketplace figures (docs/Tutor_Marketplace.md 1 row 14, 4.6, 5,
-- 6.5, 10, 11; Spec_Review D60). Ships off: nothing here moves money. A payout is a RECORD of a transfer that platform finance made
-- outside the system (a bank or wallet transfer), approved first, by a second finance person above a configurable amount.
--
-- tutor_payout_methods        the banks and wallets a tutor of a country may be paid to: DATA kept by platform finance, never a list in code.
-- tutor_payout_accounts       a tutor's payout accounts: the account number is SEALED (AES-GCM, the tutoring keys) and only its last four
--                             characters are kept in the clear for the masked answers; verified by finance.
-- tutor_payout_requests       REQUESTED -> UNDER_REVIEW -> APPROVED -> PAID; REJECTED; FAILED after PAID (the money came back). One open
--                             request per tutor; the ledger is written only at PAID (PAYOUT) and FAILED (PAYOUT_RETURNED).
-- tutor_wallet_entries        a payout entry names its request (one per request and entry type).
-- subscriptions               SUSPENDED: a platform operator's suspension of a tutor's listing run (hidden; history kept).
-- tutor_listing_actions       what operations did to a run (extend, suspend, reinstate), with a reason code and a note kept only here.
-- analytics_marketplace_daily the marketplace's daily counts per COUNTRY (D44 rules: a day, a country, a metric, a code, two numbers).
-- Nothing here stores a child's name, an address, a family's words or an account number in the clear.

-- --- 1. payout methods (data per country) -------------------------------------------------------------------------------------

create table tutor_payout_methods (
  code            text primary key check (code ~ '^[A-Z][A-Z0-9_]{1,39}$'),
  country_code    char(2) not null references countries,
  kind            text not null check (kind in ('BANK', 'MOBILE_WALLET')),
  name            text not null check (char_length(name) between 2 and 80),          -- the institution's own name (a bank, a wallet)
  -- a regular expression the account number must match (digits and the like); null = 4 to 34 letters and digits
  account_pattern text check (account_pattern is null or char_length(account_pattern) between 2 and 200),
  is_enabled      boolean not null default true,
  sort_order      smallint not null default 0,
  created_at      timestamptz not null default now(),
  updated_at      timestamptz not null default now(),
  version         int not null default 0
);
create index ix_tutor_payout_methods_country on tutor_payout_methods (country_code, sort_order, code);

-- --- 2. payout accounts ----------------------------------------------------------------------------------------------------------

create table tutor_payout_accounts (
  id                    uuid primary key default uuidv7(),
  tutor_id              uuid not null references users (id),
  method_code           text not null references tutor_payout_methods (code),
  country_code          char(2) not null references countries,
  holder_name           text check (holder_name is null or char_length(holder_name) between 2 and 100),   -- erased when removed
  -- AES-GCM envelope v1.<keyId>.<nonce>.<ciphertext> bound to payout-account:<id>:number; erased when the account is removed
  account_envelope      text check (account_envelope is null or char_length(account_envelope) between 20 and 4000),
  account_last4         text not null check (account_last4 ~ '^[A-Za-z0-9]{1,4}$'),
  status                text not null default 'UNVERIFIED' check (status in ('UNVERIFIED', 'VERIFIED', 'REJECTED')),
  reject_reason_code    text check (reject_reason_code is null or reject_reason_code ~ '^[A-Z][A-Z0-9_]{1,39}$'),
  verified_by           uuid references users (id),
  verified_at           timestamptz,
  rejected_by           uuid references users (id),
  rejected_at           timestamptz,
  removed_at            timestamptz,
  created_at            timestamptz not null default now(),
  updated_at            timestamptz not null default now(),
  version               int not null default 0,
  check ((status = 'VERIFIED') = (verified_by is not null and verified_at is not null)),
  check ((status = 'REJECTED') = (rejected_by is not null and rejected_at is not null and reject_reason_code is not null)),
  -- nobody verifies their own account
  check (verified_by is null or verified_by <> tutor_id),
  check (rejected_by is null or rejected_by <> tutor_id),
  -- a removed account keeps only what accounting needs (method, last four, who verified it); a live one has its number
  check ((removed_at is null) = (account_envelope is not null and holder_name is not null))
);
create index ix_tutor_payout_accounts_tutor on tutor_payout_accounts (tutor_id, created_at desc) where removed_at is null;
create index ix_tutor_payout_accounts_status on tutor_payout_accounts (status, created_at, id) where removed_at is null;

-- --- 3. payout requests ----------------------------------------------------------------------------------------------------------

create table tutor_payout_requests (
  id                        uuid primary key default uuidv7(),
  tutor_id                  uuid not null references users (id),
  account_id                uuid not null references tutor_payout_accounts (id),
  country_code              char(2) not null references countries,
  amount_minor              bigint not null check (amount_minor > 0 and amount_minor <= 1000000000000),
  currency_code             char(3) not null references currencies,
  -- whether a second finance person must approve (the amount was above tutoring.payout_second_approval_minor when requested)
  second_approval_required  boolean not null,
  status                    text not null default 'REQUESTED'
                              check (status in ('REQUESTED', 'UNDER_REVIEW', 'APPROVED', 'PAID', 'REJECTED', 'FAILED')),
  requested_at              timestamptz not null,
  reviewed_by               uuid references users (id),
  reviewed_at               timestamptz,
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
  version                   int not null default 0,
  -- the second person differs from the first, and nobody acts on their own payout
  check (second_approved_by is null or (approved_by is not null and second_approved_by <> approved_by)),
  check (tutor_id not in (coalesce(reviewed_by, '00000000-0000-0000-0000-000000000000'), coalesce(approved_by, '00000000-0000-0000-0000-000000000000'),
                          coalesce(second_approved_by, '00000000-0000-0000-0000-000000000000'), coalesce(paid_by, '00000000-0000-0000-0000-000000000000'),
                          coalesce(rejected_by, '00000000-0000-0000-0000-000000000000'), coalesce(failed_by, '00000000-0000-0000-0000-000000000000'))),
  check (status not in ('APPROVED', 'PAID', 'FAILED') or (approved_by is not null and approved_at is not null)),
  check (status not in ('APPROVED', 'PAID', 'FAILED') or not second_approval_required or second_approved_by is not null),
  check ((status in ('PAID', 'FAILED')) = (paid_by is not null and paid_at is not null and transfer_reference is not null)),
  -- rejected_by is null only when the system rejected it (the tutor's erasure: ACCOUNT_ERASED)
  check ((status = 'REJECTED') = (rejected_at is not null and reject_reason_code is not null)),
  check ((status = 'FAILED') = (failed_by is not null and failed_at is not null and fail_reason_code is not null))
);
-- one open request per tutor: the second of two racing requests is refused by the database
create unique index ux_tutor_payout_requests_open on tutor_payout_requests (tutor_id) where status in ('REQUESTED', 'UNDER_REVIEW', 'APPROVED');
create index ix_tutor_payout_requests_tutor on tutor_payout_requests (tutor_id, requested_at desc, id desc);
create index ix_tutor_payout_requests_status on tutor_payout_requests (status, requested_at, id);

create function tutor_payout_requests_transition() returns trigger language plpgsql as $$
begin
  if new.status = old.status then
    return new;
  end if;
  if (old.status, new.status) in (
      ('REQUESTED', 'UNDER_REVIEW'), ('REQUESTED', 'APPROVED'), ('REQUESTED', 'REJECTED'),
      ('UNDER_REVIEW', 'APPROVED'), ('UNDER_REVIEW', 'REJECTED'),
      ('APPROVED', 'PAID'), ('APPROVED', 'REJECTED'),
      ('PAID', 'FAILED')) then
    return new;
  end if;
  raise exception 'tutor_payout_requests: % to % is not allowed', old.status, new.status using errcode = 'check_violation';
end;
$$;
create trigger tr_tutor_payout_requests_transition before update of status on tutor_payout_requests
  for each row execute function tutor_payout_requests_transition();

-- --- 4. the ledger names the payout --------------------------------------------------------------------------------------------

alter table tutor_wallet_entries add column payout_request_id uuid references tutor_payout_requests (id);
alter table tutor_wallet_entries drop constraint ck_tutor_wallet_entries_source;
alter table tutor_wallet_entries add constraint ck_tutor_wallet_entries_source check (
  (entry_type in ('PAYOUT', 'PAYOUT_RETURNED') and payout_request_id is not null and booking_id is null and group_enrolment_id is null)
  or (entry_type not in ('PAYOUT', 'PAYOUT_RETURNED') and payout_request_id is null
      and ((booking_id is not null and group_enrolment_id is null and group_session_id is null)
           or (booking_id is null and group_enrolment_id is not null and group_session_id is not null))));
create unique index ux_tutor_wallet_entries_payout on tutor_wallet_entries (payout_request_id, entry_type) where payout_request_id is not null;

-- --- 5. listing runs: a platform operator's suspension, and what operations did ---------------------------------------------------

do $$
declare
  c record;
begin
  for c in select conname from pg_constraint
           where conrelid = 'subscriptions'::regclass and contype = 'c' and pg_get_constraintdef(oid) like '%TRIALING%' loop
    execute format('alter table subscriptions drop constraint %I', c.conname);
  end loop;
end $$;
alter table subscriptions add constraint ck_subscriptions_status
  check (status in ('TRIALING', 'ACTIVE', 'PAST_DUE', 'CANCELLED', 'EXPIRED', 'SUSPENDED'));
alter table subscriptions add constraint ck_subscriptions_suspended_tutor check (status <> 'SUSPENDED' or subscriber_type = 'TUTOR');
-- a suspended run still counts as the tutor's one live run: paying cannot start a second run beside it
drop index ux_subscriptions_live_tutor;
create unique index ux_subscriptions_live_tutor on subscriptions (tutor_id)
  where subscriber_type = 'TUTOR' and status in ('TRIALING', 'ACTIVE', 'PAST_DUE', 'SUSPENDED');

create table tutor_listing_actions (
  id               uuid primary key default uuidv7(),
  subscription_id  uuid not null references subscriptions (id),
  tutor_id         uuid references users (id),                    -- null after the tutor's erasure (the action stays as a record)
  action           text not null check (action in ('EXTEND', 'SUSPEND', 'REINSTATE')),
  reason_code      text not null check (reason_code ~ '^[A-Z][A-Z0-9_]{1,39}$'),
  note             text check (note is null or char_length(note) between 1 and 500),   -- the operator's words: here only, never audit or logs
  days             int check (days is null or days between 1 and 366),
  status_before    text not null,
  status_after     text not null,
  period_end_before timestamptz,
  period_end_after  timestamptz,
  acted_by         uuid references users (id),
  acted_at         timestamptz not null,
  check ((action = 'EXTEND') = (days is not null))
);
create index ix_tutor_listing_actions_subscription on tutor_listing_actions (subscription_id, acted_at desc);
create index ix_tutor_listing_actions_tutor on tutor_listing_actions (tutor_id) where tutor_id is not null;

-- --- 6. marketplace figures (D44): daily aggregates per country, nothing about a person ----------------------------------------------

create table analytics_marketplace_daily (
  day           date   not null,                         -- the country-local calendar date the figures are about
  country_code  char(2) not null references countries,
  metric        text   not null check (metric ~ '^marketplace\.[a-z][a-z0-9_.]{0,52}$'),
  dimension     text   not null default '' check (dimension ~ '^[A-Z0-9_]{0,40}$'),   -- '' = none
  count         bigint not null check (count >= 0),
  sum           bigint check (sum is null or sum >= 0),
  primary key (day, country_code, metric, dimension)
);
create index ix_analytics_marketplace_daily_metric on analytics_marketplace_daily (metric, day);
