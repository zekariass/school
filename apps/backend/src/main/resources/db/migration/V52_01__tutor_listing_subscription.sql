-- M27 part B · the tutor listing subscription and its configurable prices (Database_Design §4.20, §4.26, §4.27 "As built (M27b)").
--
-- A tutor pays the platform for being listed in the directory: the TUTOR_PRO plan, a price per country and currency that a
-- platform administrator sets (never a constant), a trial, a grace period and every limit read from settings. This migration:
--   * makes plan_prices a VERSIONED price list (a change is a new row with an effective-from date, a retirement is a date, a
--     promotion is a row with an end; nothing is edited or deleted, so the history stays);
--   * adds the TUTOR arm to subscriptions (tutor_id, grace_ends_at) with one live subscription per tutor;
--   * creates platform_invoices (what the PLATFORM charges: a tutor's listing; school plans in M31), their payment links and a
--     gapless numbering per platform and year, with a guard that refuses to change what an invoice says once it is issued;
--   * gives the payment core its typed column for those invoices (payments.platform_invoice_id).
-- Nothing here stores a name, a phone number or text of a person: ids, amounts, dates and codes.

-- --- 1. plan_prices: a versioned price list ---------------------------------------------------------------------------------

alter table plan_prices drop constraint plan_prices_pkey;
alter table plan_prices
  add column id             uuid not null default uuidv7(),
  add column kind           text not null default 'STANDARD' check (kind in ('STANDARD', 'PROMOTION')),
  add column effective_from timestamptz not null default now(),
  add column effective_until timestamptz,              -- a promotion's end (required); a standard price ends when a newer one starts
  add column retired_at     timestamptz,               -- from this instant the price is not offered any more (a standard price: none applies)
  add column retired_by     uuid references users,
  add column created_by     uuid references users,
  add column created_at     timestamptz not null default now(),
  -- what one period of this price buys: copied from the plan when the version is added and never changed, so changing a plan's period
  -- later cannot make an old price buy more or less; a price whose period is not the plan's current one is not quoted
  add column billing_period text check (billing_period in ('MONTHLY', 'TERMLY', 'YEARLY'));
update plan_prices set billing_period = (select p.billing_period from subscription_plans p where p.id = plan_prices.plan_id);
alter table plan_prices add primary key (id);
alter table plan_prices
  add constraint ck_plan_prices_window check (effective_until is null or effective_until > effective_from),
  add constraint ck_plan_prices_promotion_ends check (kind <> 'PROMOTION' or effective_until is not null),
  add constraint ck_plan_prices_retired check (retired_at is null or retired_at >= effective_from);
-- one standard price per plan and country starts at a given instant; the newest started one is the price in force
create unique index ux_plan_prices_standard_from on plan_prices (plan_id, country_code, effective_from) where kind = 'STANDARD';
create index ix_plan_prices_lookup on plan_prices (plan_id, country_code, kind, effective_from desc);
-- two promotions of one plan and country never overlap (a promotion that was retired early only counts until it was retired)
alter table plan_prices add constraint ex_plan_prices_promotion_overlap exclude using gist (
  plan_id with =, country_code with =,
  tstzrange(effective_from, least(effective_until, coalesce(retired_at, effective_until))) with &&) where (kind = 'PROMOTION');

-- A price row says what it said: only its retirement may be written, once, and no row is ever deleted (the history is the audit
-- of what was offered and invoices keep the price they were issued at).
create function plan_prices_guard() returns trigger language plpgsql as $$
begin
  if tg_op = 'DELETE' then
    if coalesce(current_setting('school.retention_purge', true), '') = 'on' then
      return old;
    end if;
    raise exception 'plan_prices is append-only: a price is retired, never deleted';
  end if;
  if (new.id, new.plan_id, new.country_code, new.currency_code, new.amount_minor, new.kind, new.effective_from, new.effective_until,
      new.created_by, new.created_at, new.billing_period)
     is distinct from
     (old.id, old.plan_id, old.country_code, old.currency_code, old.amount_minor, old.kind, old.effective_from, old.effective_until,
      old.created_by, old.created_at, old.billing_period) then
    raise exception 'plan_prices is append-only: a price is never edited, a new version is added';
  end if;
  if old.retired_at is not null and (new.retired_at, new.retired_by) is distinct from (old.retired_at, old.retired_by) then
    raise exception 'plan_prices is append-only: a retirement is not changed';
  end if;
  return new;
end;
$$;
create trigger tr_plan_prices_guard before update or delete on plan_prices
  for each row execute function plan_prices_guard();
create trigger tr_plan_prices_no_truncate before truncate on plan_prices
  for each statement execute function append_only_no_truncate();

-- --- 2. subscriptions: the TUTOR arm ----------------------------------------------------------------------------------------

alter table subscriptions
  add column tutor_id        uuid references tutor_profiles (user_id) on delete set null,   -- null only after the tutor erased their profile
  add column grace_ends_at   timestamptz;                                                   -- until when the listing still shows (period end + grace); a trial has none

-- the arm check is rebuilt with the TUTOR arm (the old one named no tutor column)
do $$
declare c record;
begin
  for c in select conname from pg_constraint
           where conrelid = 'subscriptions'::regclass and contype = 'c'
             and pg_get_constraintdef(oid) like '%subscriber_type%TUTOR%organization_id IS NULL%' loop
    execute format('alter table subscriptions drop constraint %I', c.conname);
  end loop;
end $$;
alter table subscriptions add constraint ck_subscriptions_subscriber check (
     (subscriber_type = 'SCHOOL'       and school_id is not null and organization_id is null and tutor_id is null)
  or (subscriber_type = 'ORGANIZATION' and organization_id is not null and school_id is null and tutor_id is null)
  or (subscriber_type = 'TUTOR'        and school_id is null and organization_id is null));
alter table subscriptions add constraint ck_subscriptions_grace check (grace_ends_at is null or current_period_end is null or grace_ends_at >= current_period_end);
-- every run of a tutor (live or finished) says until when the listing showed: the directory reads it, a trial's is its end
alter table subscriptions add constraint ck_subscriptions_tutor_grace check (subscriber_type <> 'TUTOR' or tutor_id is null or (grace_ends_at is not null and current_period_end is not null));
-- at most one live subscription per tutor (a trial, a paid period or the grace after one); a lapsed one is a finished row
create unique index ux_subscriptions_live_tutor on subscriptions (tutor_id)
  where subscriber_type = 'TUTOR' and status in ('TRIALING', 'ACTIVE', 'PAST_DUE');
create index ix_subscriptions_tutor on subscriptions (tutor_id, created_at desc) where tutor_id is not null;
-- the lapse job walks live tutor subscriptions by the time they end
create index ix_subscriptions_tutor_lapse on subscriptions (grace_ends_at, id)
  where subscriber_type = 'TUTOR' and status in ('TRIALING', 'ACTIVE', 'PAST_DUE');

-- --- 3. platform invoices ---------------------------------------------------------------------------------------------------

create table platform_invoice_counters (               -- gapless numbering per platform and year (the row lock serialises issuing)
  year        int primary key,
  last_value  bigint not null check (last_value >= 0)
);

create table platform_invoices (
  id                    uuid primary key default uuidv7(),
  invoice_no            text not null unique,
  subscriber_type       text not null check (subscriber_type in ('TUTOR', 'SCHOOL')),
  tutor_id              uuid references tutor_profiles (user_id) on delete set null,   -- null only after the tutor erased their profile
  school_id             uuid references schools,
  subscription_id       uuid references subscriptions,                                -- set when the invoice is paid (a first purchase has none yet)
  plan_id               uuid not null references subscription_plans,
  price_id              uuid not null references plan_prices,                         -- the price version this invoice was issued at
  country_code          char(2) not null references countries,                        -- whose payment providers apply
  billing_period        text not null check (billing_period in ('MONTHLY', 'TERMLY', 'YEARLY')),
  description           text not null check (char_length(description) between 1 and 80),   -- a code ("TUTOR_PRO MONTHLY"), never a person's text
  period_start          date not null,                                                -- provisional until PAID: the real period starts when it takes effect
  period_end            date not null,
  currency_code         char(3) not null references currencies,
  amount_minor          bigint not null check (amount_minor >= 0),
  standard_amount_minor bigint not null check (standard_amount_minor >= 0),           -- the list price when a promotion was applied
  promotional           boolean not null default false,
  status                text not null default 'ISSUED' check (status in ('ISSUED', 'PAID', 'OVERDUE', 'VOID')),
  issued_at             timestamptz not null default now(),
  due_date              date not null,                                                -- an unpaid invoice is void after this day
  paid_at               timestamptz,
  paid_payment_id       uuid references payments (id),
  void_reason_code      text check (void_reason_code is null or void_reason_code ~ '^[A-Z_]{2,40}$'),
  voided_at             timestamptz,
  voided_by             uuid references users,
  created_at            timestamptz not null default now(),
  updated_at            timestamptz not null default now(),
  version               int not null default 0,
  check ((subscriber_type = 'TUTOR' and school_id is null) or (subscriber_type = 'SCHOOL' and school_id is not null and tutor_id is null)),
  check (period_end > period_start),
  check (status <> 'PAID' or (paid_at is not null and paid_payment_id is not null)),
  check (status <> 'VOID' or (void_reason_code is not null and voided_at is not null))
);
create index ix_platform_invoices_tutor on platform_invoices (tutor_id, issued_at desc, id) where tutor_id is not null;
create index ix_platform_invoices_school on platform_invoices (school_id, issued_at desc) where school_id is not null;
create index ix_platform_invoices_subscription on platform_invoices (subscription_id) where subscription_id is not null;
create index ix_platform_invoices_price on platform_invoices (price_id);
create index ix_platform_invoices_plan on platform_invoices (plan_id);
create index ix_platform_invoices_payment on platform_invoices (paid_payment_id) where paid_payment_id is not null;
create index ix_platform_invoices_voided_by on platform_invoices (voided_by) where voided_by is not null;
-- a tutor has one open invoice at a time (asking again answers the open one, at the price it was issued at)
create unique index ux_platform_invoices_open_tutor on platform_invoices (tutor_id)
  where subscriber_type = 'TUTOR' and status in ('ISSUED', 'OVERDUE');
create index ix_platform_invoices_open_due on platform_invoices (due_date, id) where status in ('ISSUED', 'OVERDUE');

-- What an invoice says never changes: who owes what, for which plan and price, and when it was issued. Only its state moves
-- (paid, void), the period it finally covers, and the link to the tutor may go to null when the tutor erases their profile.
-- A price change therefore cannot reach an invoice that was issued, and an invoice is never deleted.
create function platform_invoices_guard() returns trigger language plpgsql as $$
begin
  if tg_op = 'DELETE' then
    if coalesce(current_setting('school.retention_purge', true), '') = 'on' then
      return old;
    end if;
    raise exception 'platform_invoices is append-only: an invoice is voided, never deleted';
  end if;
  if (new.id, new.invoice_no, new.subscriber_type, new.school_id, new.plan_id, new.price_id, new.country_code, new.billing_period,
      new.description, new.currency_code, new.amount_minor, new.standard_amount_minor, new.promotional, new.issued_at, new.due_date,
      new.created_at)
     is distinct from
     (old.id, old.invoice_no, old.subscriber_type, old.school_id, old.plan_id, old.price_id, old.country_code, old.billing_period,
      old.description, old.currency_code, old.amount_minor, old.standard_amount_minor, old.promotional, old.issued_at, old.due_date,
      old.created_at) then
    raise exception 'platform_invoices is append-only: an issued invoice is never edited';
  end if;
  if new.tutor_id is distinct from old.tutor_id and new.tutor_id is not null then
    raise exception 'platform_invoices is append-only: the subscriber of an invoice is never changed';
  end if;
  if new.status is distinct from old.status
     and not ((old.status in ('ISSUED', 'OVERDUE') and new.status in ('PAID', 'VOID', 'OVERDUE'))
           or (old.status = 'VOID' and new.status = 'PAID' and old.void_reason_code = 'EXPIRED')   -- a late verified success of an invoice that expired
           or (old.status = 'PAID' and new.status = 'VOID')) then                                    -- a reversal recorded by the platform
    raise exception 'platform_invoices is append-only: the status % cannot become %', old.status, new.status;
  end if;
  -- what was bought and when it was paid never changes; a reversal only adds that the invoice is void
  if old.status = 'PAID' and (new.paid_at, new.period_start, new.period_end, new.paid_payment_id)
                             is distinct from (old.paid_at, old.period_start, old.period_end, old.paid_payment_id) then
    raise exception 'platform_invoices is append-only: a paid invoice keeps its payment and period';
  end if;
  if old.status = 'PAID' and new.status = 'PAID'
     and (new.void_reason_code, new.voided_at) is distinct from (old.void_reason_code, old.voided_at) then
    raise exception 'platform_invoices is append-only: a paid invoice is not marked void without being voided';
  end if;
  if old.paid_payment_id is not null and new.paid_payment_id is distinct from old.paid_payment_id and new.status <> 'VOID' then
    raise exception 'platform_invoices is append-only: the payment of an invoice is not replaced';
  end if;
  return new;
end;
$$;
create trigger tr_platform_invoices_guard before update or delete on platform_invoices
  for each row execute function platform_invoices_guard();
create trigger tr_platform_invoices_no_truncate before truncate on platform_invoices
  for each statement execute function append_only_no_truncate();

-- which payment settled which invoice (idempotent by payment: the primary key), and whether it was needed. A second verified
-- success for an invoice that is already paid is SURPLUS: recorded so that finance can return it (D37), never applied twice.
create table platform_invoice_payments (
  payment_id    uuid primary key references payments (id),
  invoice_id    uuid not null references platform_invoices (id),
  outcome       text not null check (outcome in ('APPLIED', 'SURPLUS')),
  amount_minor  bigint not null check (amount_minor > 0),
  currency_code char(3) not null references currencies,
  recorded_at   timestamptz not null default now()
);
create index ix_platform_invoice_payments_invoice on platform_invoice_payments (invoice_id);
create index ix_platform_invoice_payments_currency on platform_invoice_payments (currency_code);

-- the ledger of settlements: a row is written once and never changed or deleted (only a named retention job may delete)
create function platform_invoice_payments_guard() returns trigger language plpgsql as $$
begin
  if tg_op = 'DELETE' and coalesce(current_setting('school.retention_purge', true), '') = 'on' then
    return old;
  end if;
  raise exception 'platform_invoice_payments is append-only';
end;
$$;
create trigger tr_platform_invoice_payments_guard before update or delete on platform_invoice_payments
  for each row execute function platform_invoice_payments_guard();
create trigger tr_platform_invoice_payments_no_truncate before truncate on platform_invoice_payments
  for each statement execute function append_only_no_truncate();

-- --- 4. the typed invoice column of the payment core ----------------------------------------------------------------------

alter table payments add column platform_invoice_id uuid references platform_invoices (id);
alter table payments add constraint ck_payments_platform_invoice_type
  check (platform_invoice_id is null or payable_type = 'PLATFORM_INVOICE');
alter table payments add constraint ck_payments_platform_invoice_payable
  check (payable_type <> 'PLATFORM_INVOICE' or (platform_invoice_id = payable_id and school_id is null));
create index ix_payments_platform_invoice on payments (platform_invoice_id) where platform_invoice_id is not null;

create function payments_platform_invoice() returns trigger language plpgsql as $$
begin
  if new.payable_type = 'PLATFORM_INVOICE' then
    new.platform_invoice_id := new.payable_id;
  elsif tg_op = 'INSERT' then
    new.platform_invoice_id := null;
  end if;
  return new;
end;
$$;
create trigger tr_payments_platform_invoice before insert or update of payable_type, payable_id, platform_invoice_id on payments
  for each row execute function payments_platform_invoice();
