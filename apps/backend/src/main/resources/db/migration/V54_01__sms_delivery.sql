-- SMS production delivery (module sms): sign-in codes (and invitation and notice texts) sent through country-selected providers.
--
-- sms_providers        one row per provider the platform administrators configure. config holds NO secret: a credential is the NAME
--                      of an environment variable (SCHOOL_SMS_SECRET_...), resolved at send time (sms.application.SmsSecrets).
-- sms_country_config   per country: whether sign-in codes are sent, the providers in order (the next one is tried after a
--                      transient failure, never after a clear rejection) and the sender id. The numbers (budgets, rates, caps) are
--                      platform and country settings (sms.* in R__20_definitions.sql).
-- sms_delivery_attempts  the ledger: one SEND row per provider call or per message that never reached a provider, and RECEIPT rows
--                      from signed delivery-receipt webhooks. Append-only (a trigger refuses UPDATE and DELETE; only the retention job
--                      deletes, with the transaction-local school.retention_purge). NEVER the code, the text or the full number: a
--                      masked number, the number prefix, the country and a short error code.
-- sms_alerts           open and acknowledged alerts (a budget used up, a provider circuit opened, no provider for a country); shown in
--                      the platform health overview. Not append-only; acknowledged ones are purged by the retention job.

create table sms_providers (
  id                  text primary key check (id ~ '^[a-z][a-z0-9-]{1,39}$'),
  kind                text not null check (kind in ('HTTP_GATEWAY', 'AFRICASTALKING')),
  display_name        text not null check (char_length(display_name) between 1 and 80),
  enabled             boolean not null default false,
  -- no secret values: references are environment variable NAMES (validated by the application as well)
  config              jsonb not null,
  webhook_mode        text not null default 'NONE' check (webhook_mode in ('NONE', 'HMAC_SHA256', 'TOKEN_HEADER')),
  webhook_header      text check (webhook_header is null or webhook_header ~ '^[A-Za-z][A-Za-z0-9-]{1,63}$'),
  webhook_secret_ref  text check (webhook_secret_ref is null or webhook_secret_ref ~ '^SCHOOL_SMS_SECRET_[A-Z0-9_]{1,40}$'),
  created_at          timestamptz not null default now(),
  updated_at          timestamptz not null default now(),
  updated_by          uuid references users on delete set null,
  check ((webhook_mode = 'NONE') = (webhook_secret_ref is null))
);

create table sms_country_config (
  country_code    text primary key references countries,
  signin_enabled  boolean not null default false,
  provider_ids    text[] not null default '{}',
  sender_id       text check (sender_id is null or sender_id ~ '^([A-Za-z0-9]{3,11}|\+?[0-9]{3,15})$'),
  updated_at      timestamptz not null default now(),
  updated_by      uuid references users on delete set null
);

create table sms_delivery_attempts (
  id            uuid primary key default uuidv7(),
  event_type    text not null check (event_type in ('SEND', 'RECEIPT')),
  -- a RECEIPT row names the SEND row it reports on (no foreign key: the retention job purges old rows in any order)
  attempt_id    uuid,
  occurred_at   timestamptz not null default now(),
  country_code  text check (country_code is null or country_code ~ '^[A-Z]{2}$'),
  provider_id   text check (provider_id is null or provider_id ~ '^[a-z][a-z0-9-]{1,39}$'),
  purpose       text check (purpose in ('SIGN_IN_CODE', 'INVITE_CODE', 'INVITATION', 'NOTICE', 'TEST')),
  phone_masked  text check (phone_masked is null or char_length(phone_masked) <= 24),
  number_prefix text check (number_prefix is null or number_prefix ~ '^\+[0-9]{1,8}$'),
  status        text not null check (status in ('ACCEPTED', 'REJECTED', 'FAILED_TRANSIENT', 'FAILED_PROVIDER', 'SKIPPED', 'THROTTLED',
                                                'DELIVERED', 'UNDELIVERED')),
  provider_ref  text check (provider_ref is null or char_length(provider_ref) <= 128),
  error_code    text check (error_code is null or error_code ~ '^[a-z0-9_.:-]{1,64}$'),
  cost_text     text check (cost_text is null or char_length(cost_text) <= 32),
  attempt_no    smallint check (attempt_no is null or attempt_no between 1 and 20),
  check ((event_type = 'RECEIPT') = (attempt_id is not null)),
  check ((event_type = 'RECEIPT') = (status in ('DELIVERED', 'UNDELIVERED')))
);
create index ix_sms_attempts_time on sms_delivery_attempts (occurred_at);
create index ix_sms_attempts_country_time on sms_delivery_attempts (country_code, occurred_at) where event_type = 'SEND';
create index ix_sms_attempts_provider_ref on sms_delivery_attempts (provider_id, provider_ref) where provider_ref is not null;
-- a receipt is applied once: a replay of the same webhook is a no-op
create unique index ux_sms_attempts_receipt on sms_delivery_attempts (attempt_id, status) where event_type = 'RECEIPT';

create function sms_delivery_attempts_append_only() returns trigger language plpgsql as $$
begin
  if coalesce(current_setting('school.retention_purge', true), '') = 'on' and tg_op = 'DELETE' then
    return old;
  end if;
  raise exception 'sms_delivery_attempts is append-only';
end;
$$;
create trigger tr_sms_delivery_attempts_append_only before update or delete on sms_delivery_attempts
  for each row execute function sms_delivery_attempts_append_only();

create table sms_alerts (
  id               uuid primary key default uuidv7(),
  kind             text not null check (kind in ('BUDGET_HOURLY', 'BUDGET_DAILY', 'PROVIDER_CIRCUIT_OPEN', 'NO_PROVIDER',
                                                  'LIMITER_UNAVAILABLE', 'NOT_CONFIGURED', 'DEFERRAL_STILL_SET')),
  country_code     text check (country_code is null or country_code ~ '^[A-Z]{2}$'),
  provider_id      text check (provider_id is null or provider_id ~ '^[a-z][a-z0-9-]{1,39}$'),
  -- the hour or day a budget alert is about; one alert per window
  window_start     timestamptz,
  first_seen_at    timestamptz not null default now(),
  last_seen_at     timestamptz not null default now(),
  occurrences      integer not null default 1 check (occurrences >= 1),
  acknowledged_at  timestamptz,
  acknowledged_by  uuid references users on delete set null
);
-- one open alert per kind, country, provider and window
create unique index ux_sms_alerts_open on sms_alerts (kind, coalesce(country_code, ''), coalesce(provider_id, ''),
  coalesce(window_start, 'epoch'::timestamptz)) where acknowledged_at is null;
create index ix_sms_alerts_time on sms_alerts (last_seen_at);

-- The announcement channel offers a text that a country's limits held back again later (and gives it up after six hours): the six
-- hours count from its first attempt, which is kept here (a text held until the end of quiet hours must still get its retries).
alter table announcement_recipients add column sms_first_attempt_at timestamptz;
