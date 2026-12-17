-- M29 payment reconciliation, the internal side (owner decision of 16 December 2026: start without the providers' settlement report
-- files; add a pluggable import point for them later). Docs: Database_Design §4.26 "As built (M29)", docs/as-built/M29.md. Ships off
-- (setting payments.reconciliation.enabled, default false): the job asks nothing and finance cannot mark a payment reversed.
--
-- payment_reversals             a payment that platform finance marked REVERSED (a refund made outside the system, or a chargeback),
--                               with a reason code and the provider's reference: APPEND-ONLY (trigger, retention hatch only), one per
--                               payment. Always the whole payment (no partial reversal). The payable's owner reversed its own effects in
--                               the same transaction (fees, billing) or had already (tutoring refunds); settlements listens.
-- payment_reconciliation_runs   one pass of the reconciliation (the nightly job or finance's "run now"): which window, what it found.
--                               One REQUESTED or RUNNING run at a time (partial unique index).
-- payment_discrepancies         what a person must look at: our row and the provider's own answer disagree (kind, what we have, what the
--                               provider says). OPEN -> RESOLVED | IGNORED once, by whom and with a reason code (trigger); a
--                               provider-confirmed success we had missed is applied through the payment core's verified path and kept
--                               here as RESOLVED (AUTO_APPLIED, by the system). One OPEN row per payment and kind.
-- payment_settlement_reports    the import point for the providers' settlement report files (no parser exists yet: the owner's sample
-- payment_settlement_lines      files come first). Created now so that the design is reviewed with the rest; nothing writes them.
-- payments                      bookkeeping columns of the reconciliation (when it last asked, when it asks next, failures in a row).
-- payment_transactions          triggered_by RECONCILE (a status the reconciliation applied) and provider_status REVERSED (finance's
--                               reversal row).
-- Nothing here stores a payer, a name or a provider's body; audit rows carry ids and codes, never an amount.

-- --- 1. payments: bookkeeping of the reconciliation ------------------------------------------------------------------------------

alter table payments add column reconciled_at timestamptz;
alter table payments add column next_reconcile_at timestamptz;
alter table payments add column reconcile_failures int not null default 0 check (reconcile_failures >= 0);
create index ix_payments_reconcile on payments (next_reconcile_at) where next_reconcile_at is not null;
create index ix_payments_completed on payments (completed_at) where completed_at is not null;

alter table payment_transactions drop constraint payment_transactions_triggered_by_check;
alter table payment_transactions add constraint ck_payment_transactions_triggered_by
  check (triggered_by in ('INITIATE', 'WEBHOOK', 'CONFIRM', 'POLL', 'FINANCE', 'RECONCILE'));
alter table payment_transactions drop constraint payment_transactions_provider_status_check;
alter table payment_transactions add constraint ck_payment_transactions_provider_status
  check (provider_status in ('CREATED', 'PENDING', 'SUCCEEDED', 'FAILED', 'CANCELLED', 'NOT_FOUND', 'REVERSED'));

-- --- 2. reconciliation runs ------------------------------------------------------------------------------------------------------

create table payment_reconciliation_runs (
  id                  uuid primary key default uuidv7(),
  run_trigger         text not null check (run_trigger in ('SCHEDULED', 'MANUAL')),
  requested_by        uuid references users (id),          -- null: the nightly job
  window_from         timestamptz not null,
  window_to           timestamptz not null,
  status              text not null default 'REQUESTED' check (status in ('REQUESTED', 'RUNNING', 'COMPLETED', 'FAILED')),
  failure_code        text check (failure_code is null or failure_code ~ '^[A-Z_]{1,40}$'),
  checked             int not null default 0 check (checked >= 0),
  applied             int not null default 0 check (applied >= 0),
  discrepancies       int not null default 0 check (discrepancies >= 0),
  provider_errors     int not null default 0 check (provider_errors >= 0),
  deferred            int not null default 0 check (deferred >= 0),
  requested_at        timestamptz not null,
  started_at          timestamptz,
  finished_at         timestamptz,
  constraint ck_payment_reconciliation_runs_window check (window_from < window_to),
  constraint ck_payment_reconciliation_runs_manual check ((run_trigger = 'MANUAL') = (requested_by is not null)),
  constraint ck_payment_reconciliation_runs_started check (status = 'REQUESTED' or started_at is not null),
  constraint ck_payment_reconciliation_runs_finished check ((status in ('COMPLETED', 'FAILED')) = (finished_at is not null))
);
-- one run at a time: a second "run now" while one waits or runs is refused by the database
create unique index ux_payment_reconciliation_runs_open on payment_reconciliation_runs ((true)) where status in ('REQUESTED', 'RUNNING');
create index ix_payment_reconciliation_runs_requested on payment_reconciliation_runs (requested_at desc, id desc);
create index ix_payment_reconciliation_runs_requester on payment_reconciliation_runs (requested_by) where requested_by is not null;

-- --- 3. settlement report import point (no parser yet) ---------------------------------------------------------------------------

create table payment_settlement_reports (
  id                  uuid primary key default uuidv7(),
  provider_code       text not null references payment_providers,
  file_sha256         text not null check (file_sha256 ~ '^[0-9a-f]{64}$'),   -- the same file is imported once
  period_from         date not null,
  period_to           date not null,
  line_count          int not null check (line_count >= 0),
  imported_by         uuid not null references users (id),
  imported_at         timestamptz not null,
  unique (provider_code, file_sha256),
  check (period_from <= period_to)
);
create index ix_payment_settlement_reports_importer on payment_settlement_reports (imported_by);

create table payment_settlement_lines (
  id                       uuid primary key default uuidv7(),
  report_id                uuid not null references payment_settlement_reports,
  line_no                  int not null check (line_no >= 1),
  line_type                text not null check (line_type in ('PAYMENT', 'REFUND', 'CHARGEBACK', 'FEE', 'ADJUSTMENT', 'OTHER')),
  merchant_reference       text check (merchant_reference is null or merchant_reference ~ '^[A-Za-z0-9_-]{16,64}$'),
  provider_reference       text check (provider_reference is null or length(provider_reference) <= 200),
  provider_transaction_ref text check (provider_transaction_ref is null or length(provider_transaction_ref) <= 200),
  amount_minor             bigint not null,                -- signed as the provider reports it (a refund or chargeback is negative)
  fee_minor                bigint,                         -- the provider's own fee on the line, when the file carries one
  currency_code            char(3) not null references currencies,
  settled_at               timestamptz,
  payment_id               uuid references payments,       -- the payment the line was matched to (by our merchant reference)
  match_status             text not null default 'UNMATCHED' check (match_status in ('UNMATCHED', 'MATCHED', 'DISCREPANCY')),
  unique (report_id, line_no)
);
create index ix_payment_settlement_lines_payment on payment_settlement_lines (payment_id) where payment_id is not null;
create index ix_payment_settlement_lines_currency on payment_settlement_lines (currency_code);

-- a file is what the provider said: never edited, never deleted (the retention hatch only); a line's match is set once
create function payment_settlement_reports_append_only() returns trigger language plpgsql as $$
begin
  if coalesce(current_setting('school.retention_purge', true), '') = 'on' and tg_op = 'DELETE' then
    return old;
  end if;
  raise exception 'payment_settlement_reports is append-only';
end;
$$;
create trigger tr_payment_settlement_reports_append_only before update or delete on payment_settlement_reports
  for each row execute function payment_settlement_reports_append_only();
create trigger tr_payment_settlement_reports_no_truncate before truncate on payment_settlement_reports
  for each statement execute function append_only_no_truncate();

create function payment_settlement_lines_guard() returns trigger language plpgsql as $$
begin
  if tg_op = 'DELETE' then
    if coalesce(current_setting('school.retention_purge', true), '') = 'on' then
      return old;
    end if;
    raise exception 'payment_settlement_lines is append-only';
  end if;
  if old.match_status <> 'UNMATCHED'
     or (new.id, new.report_id, new.line_no, new.line_type, new.merchant_reference, new.provider_reference, new.provider_transaction_ref,
         new.amount_minor, new.fee_minor, new.currency_code, new.settled_at)
        is distinct from
        (old.id, old.report_id, old.line_no, old.line_type, old.merchant_reference, old.provider_reference, old.provider_transaction_ref,
         old.amount_minor, old.fee_minor, old.currency_code, old.settled_at) then
    raise exception 'payment_settlement_lines is append-only: only an unmatched line is matched, once';
  end if;
  return new;
end;
$$;
create trigger tr_payment_settlement_lines_guard before update or delete on payment_settlement_lines
  for each row execute function payment_settlement_lines_guard();
create trigger tr_payment_settlement_lines_no_truncate before truncate on payment_settlement_lines
  for each statement execute function append_only_no_truncate();

-- --- 4. discrepancies ------------------------------------------------------------------------------------------------------------

create table payment_discrepancies (
  id                      uuid primary key default uuidv7(),
  payment_id              uuid not null references payments,
  provider_code           text not null references payment_providers,
  school_id               uuid references schools,         -- the payment's (null for a platform charge): a filter, never shown to a school
  kind                    text not null check (kind in ('MISSED_SUCCESS', 'AMOUNT_MISMATCH', 'CURRENCY_MISMATCH', 'REFERENCE_MISMATCH',
                                                        'STATUS_MISMATCH', 'UNKNOWN_AT_PROVIDER')),
  source                  text not null check (source in ('STATUS_QUERY', 'SETTLEMENT_REPORT')),
  -- what we had when it was found
  our_status              text not null check (our_status in ('INITIATED', 'PENDING', 'SUCCEEDED', 'FAILED', 'CANCELLED', 'REVERSED')),
  our_verification        text not null check (our_verification in ('PENDING', 'VERIFIED', 'MISMATCH')),
  our_amount_minor        bigint not null,
  our_currency_code       char(3) not null references currencies,
  -- what the provider said (its own status query, or a settlement line); null when it reported none
  provider_status         text check (provider_status in ('PENDING', 'SUCCEEDED', 'FAILED', 'CANCELLED', 'NOT_FOUND')),
  provider_amount_minor   bigint,
  provider_currency_code  char(3),
  run_id                  uuid references payment_reconciliation_runs,
  settlement_line_id      uuid references payment_settlement_lines,
  detected_at             timestamptz not null,
  last_seen_at            timestamptz not null,
  seen_count              int not null default 1 check (seen_count >= 1),
  status                  text not null default 'OPEN' check (status in ('OPEN', 'RESOLVED', 'IGNORED')),
  resolution_code         text check (resolution_code is null or resolution_code ~ '^[A-Z][A-Z0-9_]{1,39}$'),
  resolution_reference    text check (resolution_reference is null or resolution_reference ~ '^[A-Za-z0-9 ._/#:-]{1,100}$'),
  resolved_by             uuid references users (id),      -- null only for AUTO_APPLIED (the system applied a verified success)
  resolved_at             timestamptz,
  version                 int not null default 0,
  constraint ck_payment_discrepancies_decided
    check ((status = 'OPEN') = (resolved_at is null and resolution_code is null)),
  constraint ck_payment_discrepancies_decider
    check (status = 'OPEN' or resolved_by is not null or (status = 'RESOLVED' and resolution_code = 'AUTO_APPLIED')),
  constraint ck_payment_discrepancies_auto check (resolution_code is distinct from 'AUTO_APPLIED' or kind = 'MISSED_SUCCESS'),
  constraint ck_payment_discrepancies_source check ((source = 'SETTLEMENT_REPORT') = (settlement_line_id is not null))
);
create unique index ux_payment_discrepancies_open on payment_discrepancies (payment_id, kind) where status = 'OPEN';
create index ix_payment_discrepancies_queue on payment_discrepancies (status, detected_at desc, id desc);
create index ix_payment_discrepancies_payment on payment_discrepancies (payment_id, detected_at desc);
create index ix_payment_discrepancies_school on payment_discrepancies (school_id) where school_id is not null;
create index ix_payment_discrepancies_run on payment_discrepancies (run_id) where run_id is not null;
create index ix_payment_discrepancies_line on payment_discrepancies (settlement_line_id) where settlement_line_id is not null;
create index ix_payment_discrepancies_resolver on payment_discrepancies (resolved_by) where resolved_by is not null;
create index ix_payment_discrepancies_currency on payment_discrepancies (our_currency_code);
create index ix_payment_discrepancies_provider on payment_discrepancies (provider_code);

-- What was found never changes; an OPEN row only counts how often it was seen again, and is decided once (OPEN -> RESOLVED | IGNORED).
create function payment_discrepancies_guard() returns trigger language plpgsql as $$
begin
  if tg_op = 'DELETE' then
    if coalesce(current_setting('school.retention_purge', true), '') = 'on' then
      return old;
    end if;
    raise exception 'payment_discrepancies is append-only';
  end if;
  if (new.id, new.payment_id, new.provider_code, new.school_id, new.kind, new.source, new.our_status, new.our_verification,
      new.our_amount_minor, new.our_currency_code, new.provider_status, new.provider_amount_minor, new.provider_currency_code,
      new.run_id, new.settlement_line_id, new.detected_at)
     is distinct from
     (old.id, old.payment_id, old.provider_code, old.school_id, old.kind, old.source, old.our_status, old.our_verification,
      old.our_amount_minor, old.our_currency_code, old.provider_status, old.provider_amount_minor, old.provider_currency_code,
      old.run_id, old.settlement_line_id, old.detected_at) then
    raise exception 'payment_discrepancies is append-only: what was found never changes';
  end if;
  if old.status <> 'OPEN' then
    raise exception 'payment_discrepancies is append-only: a decision is final';
  end if;
  return new;
end;
$$;
create trigger tr_payment_discrepancies_guard before update or delete on payment_discrepancies
  for each row execute function payment_discrepancies_guard();
create trigger tr_payment_discrepancies_no_truncate before truncate on payment_discrepancies
  for each statement execute function append_only_no_truncate();

-- --- 5. reversals ----------------------------------------------------------------------------------------------------------------

create table payment_reversals (
  id                  uuid primary key default uuidv7(),
  payment_id          uuid not null unique references payments,
  school_id           uuid references schools,             -- the payment's (null for a platform charge)
  payable_type        text not null check (payable_type ~ '^[A-Z][A-Z0-9_]{1,39}$'),
  reason_code         text not null check (reason_code in ('REFUND_OUTSIDE', 'CHARGEBACK', 'PROVIDER_REVERSED', 'OTHER')),
  provider_reference  text not null check (provider_reference ~ '^[A-Za-z0-9 ._/#:-]{1,100}$'),
  amount_minor        bigint not null check (amount_minor > 0),   -- always the whole payment
  currency_code       char(3) not null references currencies,
  discrepancy_id      uuid references payment_discrepancies,
  reversed_by         uuid not null references users (id),
  reversed_at         timestamptz not null
);
create index ix_payment_reversals_school on payment_reversals (school_id) where school_id is not null;
create index ix_payment_reversals_discrepancy on payment_reversals (discrepancy_id) where discrepancy_id is not null;
create index ix_payment_reversals_actor on payment_reversals (reversed_by);
create index ix_payment_reversals_currency on payment_reversals (currency_code);
create index ix_payment_reversals_at on payment_reversals (reversed_at desc, id desc);

create function payment_reversals_append_only() returns trigger language plpgsql as $$
begin
  if coalesce(current_setting('school.retention_purge', true), '') = 'on' and tg_op = 'DELETE' then
    return old;
  end if;
  raise exception 'payment_reversals is append-only';
end;
$$;
create trigger tr_payment_reversals_append_only before update or delete on payment_reversals
  for each row execute function payment_reversals_append_only();
create trigger tr_payment_reversals_no_truncate before truncate on payment_reversals
  for each statement execute function append_only_no_truncate();

-- a REVERSED payment always has its reversal row (written in the same transaction; the CHECK cannot see another table, so a deferred
-- constraint trigger does it at commit)
create function payments_reversal_recorded() returns trigger language plpgsql as $$
begin
  if new.status = 'REVERSED' and not exists (select 1 from payment_reversals r where r.payment_id = new.id) then
    raise exception 'payments: a REVERSED payment needs its payment_reversals row';
  end if;
  return null;
end;
$$;
create constraint trigger tr_payments_reversal_recorded after insert or update of status on payments
  deferrable initially deferred for each row when (new.status = 'REVERSED') execute function payments_reversal_recorded();
