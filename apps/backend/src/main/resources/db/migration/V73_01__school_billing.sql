-- M31 · school subscription billing (Database_Design §4.20, §4.26 "As built (M31)"; docs/as-built/M31.md).
--
-- What a school pays the platform for its plan: yearly, at a price that depends on the size of the school (its ACTIVE students when
-- the invoice is issued), with volume discounts per size tier and an optional per-school discount set by a platform billing person.
-- Prices stay data per plan and country (D42): nothing here names a country, a currency or an amount. This migration:
--   * gives a school plan's STANDARD price version a pricing mode (FLAT, BAND or PER_STUDENT) and its tiers (plan_price_tiers:
--     size bands with an amount, or per-student tiers with a discount), both as immutable as the version itself;
--   * adds per-school discounts (school_billing_discounts: a percentage with a reason code, revoked never edited);
--   * snapshots on a school's platform invoice the student count and the price breakdown (list, size discount, school discount);
--   * lets a school's billing run keep its grace (PAST_DUE is a live state for schools too) and marks runs that billing manages.
-- Nothing here stores a name, a phone number or a person's text: ids, counts, amounts, dates and codes (a discount's optional note
-- is a platform billing person's text about a school, kept only in its own row, never in audit rows, events or notifications).

-- --- 1. plan_prices: how a version prices a school -------------------------------------------------------------------------

alter table plan_prices
  -- FLAT: amount_minor per period whatever the size (tutor plans, and a school plan priced the same for every size)
  -- BAND: the size band the school's student count falls in gives the amount (plan_price_tiers.amount_minor); amount_minor is 0
  -- PER_STUDENT: amount_minor is the price of one student for one period; tiers give a discount to the students in them (graduated)
  add column pricing_mode text not null default 'FLAT' check (pricing_mode in ('FLAT', 'BAND', 'PER_STUDENT'));
alter table plan_prices
  add constraint ck_plan_prices_mode_standard check (pricing_mode = 'FLAT' or kind = 'STANDARD'),
  add constraint ck_plan_prices_band_amount check (pricing_mode <> 'BAND' or amount_minor = 0);

-- the guard is rebuilt with the new column in what a version says (still: only its retirement may be written, once)
create or replace function plan_prices_guard() returns trigger language plpgsql as $$
begin
  if tg_op = 'DELETE' then
    if coalesce(current_setting('school.retention_purge', true), '') = 'on' then
      return old;
    end if;
    raise exception 'plan_prices is append-only: a price is retired, never deleted';
  end if;
  if (new.id, new.plan_id, new.country_code, new.currency_code, new.amount_minor, new.kind, new.effective_from, new.effective_until,
      new.created_by, new.created_at, new.billing_period, new.pricing_mode)
     is distinct from
     (old.id, old.plan_id, old.country_code, old.currency_code, old.amount_minor, old.kind, old.effective_from, old.effective_until,
      old.created_by, old.created_at, old.billing_period, old.pricing_mode) then
    raise exception 'plan_prices is append-only: a price is never edited, a new version is added';
  end if;
  if old.retired_at is not null and (new.retired_at, new.retired_by) is distinct from (old.retired_at, old.retired_by) then
    raise exception 'plan_prices is append-only: a retirement is not changed';
  end if;
  return new;
end;
$$;

-- The tiers of a BAND or PER_STUDENT version, written with the version and never changed (a change is a new version). They cover
-- every student count: the first starts at 0, each next one right after the previous one's end, the last is open (max_students
-- null); the application checks that before it inserts them.
create table plan_price_tiers (
  price_id       uuid not null references plan_prices (id),
  min_students   int not null check (min_students >= 0),
  max_students   int check (max_students is null or max_students >= min_students),
  amount_minor   bigint check (amount_minor is null or amount_minor >= 0),          -- BAND: the band's price per period; PER_STUDENT: null
  discount_bp    int not null default 0 check (discount_bp between 0 and 10000),   -- percent off in basis points (1000 = 10 %)
  primary key (price_id, min_students)
);

create function plan_price_tiers_guard() returns trigger language plpgsql as $$
begin
  if tg_op = 'DELETE' and coalesce(current_setting('school.retention_purge', true), '') = 'on' then
    return old;
  end if;
  raise exception 'plan_price_tiers is append-only: the tiers of a price are part of the version';
end;
$$;
create trigger tr_plan_price_tiers_guard before update or delete on plan_price_tiers
  for each row execute function plan_price_tiers_guard();
create trigger tr_plan_price_tiers_no_truncate before truncate on plan_price_tiers
  for each statement execute function append_only_no_truncate();

-- --- 2. per-school discounts ------------------------------------------------------------------------------------------------

-- A platform billing person gives one school a percentage off its plan (a pilot, a partnership, a non-profit, hardship), from a
-- date and optionally until one. It applies to the invoices issued while it is in force, never to one already issued. At most one
-- discount of a school is in force on any day; a discount is revoked (from a day), never edited or deleted.
create table school_billing_discounts (
  id              uuid primary key default uuidv7(),
  school_id       uuid not null references schools,
  percent_bp      int not null check (percent_bp between 1 and 10000),            -- basis points (1500 = 15 %)
  reason_code     text not null check (reason_code in ('PILOT', 'PARTNERSHIP', 'NON_PROFIT', 'HARDSHIP', 'LOYALTY', 'OTHER')),
  note            text check (note is null or char_length(note) between 1 and 500),
  starts_on       date not null,
  ends_on         date,                                                           -- inclusive; null = until revoked
  created_by      uuid not null references users,
  created_at      timestamptz not null default now(),
  revoked_at      timestamptz,
  revoked_by      uuid references users,
  check (ends_on is null or ends_on >= starts_on),
  check ((revoked_at is null) = (revoked_by is null))
);
create index ix_school_billing_discounts_school on school_billing_discounts (school_id, starts_on desc);
create index ix_school_billing_discounts_created_by on school_billing_discounts (created_by);
create index ix_school_billing_discounts_revoked_by on school_billing_discounts (revoked_by) where revoked_by is not null;
-- two discounts of one school that are not revoked never cover the same day (a revoked one is in force for nothing any more; the
-- invoices issued while it was keep their own copy of it)
alter table school_billing_discounts add constraint ex_school_billing_discounts_overlap exclude using gist (
  school_id with =, daterange(starts_on, ends_on, '[]') with &&) where (revoked_at is null);

create function school_billing_discounts_guard() returns trigger language plpgsql as $$
begin
  if tg_op = 'DELETE' then
    if coalesce(current_setting('school.retention_purge', true), '') = 'on' then
      return old;
    end if;
    raise exception 'school_billing_discounts is append-only: a discount is revoked, never deleted';
  end if;
  if (new.id, new.school_id, new.percent_bp, new.reason_code, new.note, new.starts_on, new.ends_on, new.created_by, new.created_at)
     is distinct from (old.id, old.school_id, old.percent_bp, old.reason_code, old.note, old.starts_on, old.ends_on, old.created_by, old.created_at) then
    raise exception 'school_billing_discounts is append-only: a discount is never edited';
  end if;
  if old.revoked_at is not null then
    raise exception 'school_billing_discounts is append-only: a revoked discount is not changed';
  end if;
  return new;
end;
$$;
create trigger tr_school_billing_discounts_guard before update or delete on school_billing_discounts
  for each row execute function school_billing_discounts_guard();
create trigger tr_school_billing_discounts_no_truncate before truncate on school_billing_discounts
  for each statement execute function append_only_no_truncate();

-- --- 3. platform invoices of schools: the size and the breakdown -----------------------------------------------------------

alter table platform_invoices
  add column student_count          int check (student_count is null or student_count >= 0),       -- ACTIVE school_students when issued
  add column pricing_mode           text check (pricing_mode is null or pricing_mode in ('FLAT', 'BAND', 'PER_STUDENT')),
  add column size_discount_minor    bigint not null default 0 check (size_discount_minor >= 0),    -- the volume discount of the tiers
  add column school_discount_minor  bigint not null default 0 check (school_discount_minor >= 0),  -- the school's own discount
  add column school_discount_bp     int check (school_discount_bp is null or school_discount_bp between 1 and 10000),
  add column school_discount_id     uuid references school_billing_discounts (id);
alter table platform_invoices
  add constraint ck_platform_invoices_school_size check (subscriber_type <> 'SCHOOL' or (student_count is not null and pricing_mode is not null)),
  -- what is charged is the list amount less both discounts (standard_amount_minor is the list amount)
  add constraint ck_platform_invoices_breakdown check (amount_minor = standard_amount_minor - size_discount_minor - school_discount_minor
                                                       or subscriber_type = 'TUTOR'),
  add constraint ck_platform_invoices_school_discount check ((school_discount_id is null) = (school_discount_bp is null));
create index ix_platform_invoices_school_discount on platform_invoices (school_discount_id) where school_discount_id is not null;
-- a school has one open invoice at a time (asking again answers the open one, at the price it was issued at)
create unique index ux_platform_invoices_open_school on platform_invoices (school_id)
  where subscriber_type = 'SCHOOL' and status in ('ISSUED', 'OVERDUE');

-- the guard is rebuilt with the new columns in what an invoice says (otherwise unchanged)
create or replace function platform_invoices_guard() returns trigger language plpgsql as $$
begin
  if tg_op = 'DELETE' then
    if coalesce(current_setting('school.retention_purge', true), '') = 'on' then
      return old;
    end if;
    raise exception 'platform_invoices is append-only: an invoice is voided, never deleted';
  end if;
  if (new.id, new.invoice_no, new.subscriber_type, new.school_id, new.plan_id, new.price_id, new.country_code, new.billing_period,
      new.description, new.currency_code, new.amount_minor, new.standard_amount_minor, new.promotional, new.issued_at, new.due_date,
      new.created_at, new.student_count, new.pricing_mode, new.size_discount_minor, new.school_discount_minor, new.school_discount_bp,
      new.school_discount_id)
     is distinct from
     (old.id, old.invoice_no, old.subscriber_type, old.school_id, old.plan_id, old.price_id, old.country_code, old.billing_period,
      old.description, old.currency_code, old.amount_minor, old.standard_amount_minor, old.promotional, old.issued_at, old.due_date,
      old.created_at, old.student_count, old.pricing_mode, old.size_discount_minor, old.school_discount_minor, old.school_discount_bp,
      old.school_discount_id) then
    raise exception 'platform_invoices is append-only: an issued invoice is never edited';
  end if;
  if new.tutor_id is distinct from old.tutor_id and new.tutor_id is not null then
    raise exception 'platform_invoices is append-only: the subscriber of an invoice is never changed';
  end if;
  if new.status is distinct from old.status
     and not ((old.status in ('ISSUED', 'OVERDUE') and new.status in ('PAID', 'VOID', 'OVERDUE'))
           or (old.status = 'VOID' and new.status = 'PAID' and old.void_reason_code = 'EXPIRED')
           or (old.status = 'PAID' and new.status = 'VOID')) then
    raise exception 'platform_invoices is append-only: the status % cannot become %', old.status, new.status;
  end if;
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

-- --- 4. subscriptions: the school's billing runs -----------------------------------------------------------------------------

-- a run that school billing manages (a trial or a paid period): its grace is read against the clock like a tutor's, and only billing
-- changes it; a plan a platform administrator assigned by hand (billing_managed false) keeps the P1 rules
alter table subscriptions add column billing_managed boolean not null default false;
alter table subscriptions add constraint ck_subscriptions_billing_managed check (
  not billing_managed or (subscriber_type = 'SCHOOL' and grace_ends_at is not null and current_period_start is not null and current_period_end is not null));

-- one live run per school, the grace after a missed payment (PAST_DUE) included: a school never has two runs at once
drop index ux_subscriptions_live_school;
create unique index ux_subscriptions_live_school on subscriptions (school_id)
  where subscriber_type = 'SCHOOL' and status in ('TRIALING', 'ACTIVE', 'PAST_DUE');
-- the lifecycle job walks the live billing runs of schools by the time they end
create index ix_subscriptions_school_lapse on subscriptions (grace_ends_at, id)
  where subscriber_type = 'SCHOOL' and billing_managed and status in ('TRIALING', 'ACTIVE', 'PAST_DUE');
