-- M22a · provider-neutral payment core (Database_Design §4.26, the provider and method tables of §4.36; spec §61; D30, D37,
-- D42). A payment is what one payer pays for one PAYABLE (a school fee invoice, later a platform invoice) through one provider.
-- Nothing here is visible to a school: no country has an enabled provider (country_payment_providers is empty), the only
-- adapter that exists is the SIMULATED one, which runs only in the local and test profiles, and the deployed profiles refuse
-- to start with it (DeploymentConfigValidator).
--
-- Deviations from the design doc (also noted there, "As built (M22a)"):
--   * payments: the payable is `payable_type` + `payable_id` (the module that owns it registers a PayableSource bean) instead of
--     the typed `invoice_id` / `platform_invoice_id`, whose tables do not exist yet; the owning milestones (M31b, M31) add the
--     typed column with its foreign key and a check that it equals payable_id. Added: `school_id` (tenant column, null for a
--     platform charge), `country_code` (whose providers apply), `merchant_reference` (the reference WE give the provider:
--     128 random bits, what the status query and the webhook name), `expires_at` and the polling columns. `failure_reason`
--     is a code, never a provider's text. A CHECK makes SUCCEEDED impossible without verification_status VERIFIED (D30).
--   * payment_transactions: append-only (trigger, like point_transactions) and without `raw_payload`: only the normalized
--     answer (status, amount, currency, the provider's transaction reference) is kept; a provider's body is never stored.
--   * payment_webhook_events: only webhooks with a valid signature are stored (no side effect before verification), so there
--     is no `signature_valid`; `payload` holds the normalized notice (event id, references), never the body. Added
--     `payment_id` and `failure_code`.
--   * platform_invoices is not created: it needs subscriptions billing (M31) and tutor profiles (M25); the core does not.

create table payment_providers (
  code            text primary key check (code ~ '^[A-Z][A-Z0-9_]{1,39}$'), -- one adapter per provider (an adapter bean with this code)
  name            text not null,
  provider_type   text not null check (provider_type in ('CARD', 'MOBILE_MONEY', 'BANK', 'WALLET', 'AGGREGATOR'))
);

create table country_payment_providers (         -- §61: which adapters a country may use, in which order. Credentials never live here
  country_code    char(2) not null references countries,
  provider_code   text not null references payment_providers,
  is_enabled      boolean not null default true,
  config          jsonb check (config is null or jsonb_typeof(config) = 'object'), -- non-secret
  sort_order      smallint not null default 0,
  primary key (country_code, provider_code)
);
create index ix_country_payment_providers_provider on country_payment_providers (provider_code);

create table payment_methods (                   -- D42: the banks and wallets of a country are DATA (seeded by M31c), never a list in code
  code            text primary key check (code ~ '^[A-Z][A-Z0-9_]{1,39}$'),
  country_code    char(2) not null references countries,
  name_i18n       jsonb not null check (jsonb_typeof(name_i18n) = 'object'),
  kind            text not null check (kind in ('BANK', 'WALLET', 'CARD', 'CASH', 'OTHER')),
  secondary_identifier text not null default 'NONE' check (secondary_identifier in ('NONE', 'ACCOUNT_SUFFIX', 'PAYER_PHONE')),
  reference_pattern text,                        -- regular expression a normalized reference must match before a lookup; null = no check
  is_enabled      boolean not null default true,
  sort_order      smallint not null default 0,
  -- std
  created_at      timestamptz not null default now(),
  updated_at      timestamptz not null default now(),
  version         int not null default 0
);
create index ix_payment_methods_country on payment_methods (country_code, sort_order) where is_enabled;

create table payments (
  id                  uuid primary key default uuidv7(),
  payable_type        text not null check (payable_type ~ '^[A-Z][A-Z0-9_]{1,39}$'),
  payable_id          uuid not null,
  school_id           uuid references schools,   -- the school the money goes to; null for a platform charge
  country_code        char(2) not null references countries,
  payer_id            uuid not null references users,
  provider_code       text not null references payment_providers,
  amount_minor        bigint not null check (amount_minor > 0),
  currency_code       char(3) not null references currencies,
  status              text not null default 'INITIATED'
                        check (status in ('INITIATED', 'PENDING', 'SUCCEEDED', 'FAILED', 'CANCELLED', 'REVERSED')),
  verification_status text not null default 'PENDING' check (verification_status in ('PENDING', 'VERIFIED', 'MISMATCH')),
  merchant_reference  text not null unique check (merchant_reference ~ '^[A-Za-z0-9_-]{16,64}$'),
  provider_reference  text check (provider_reference is null or length(provider_reference) <= 200),
  checkout_url        text check (checkout_url is null or length(checkout_url) <= 2048),
  idempotency_key     text not null unique,
  failure_reason      text check (failure_reason is null or failure_reason ~ '^[A-Z_]{1,40}$'),
  initiated_at        timestamptz not null,
  expires_at          timestamptz not null,
  completed_at        timestamptz,
  last_checked_at     timestamptz,
  next_check_at       timestamptz,
  check_attempts      int not null default 0 check (check_attempts >= 0),
  -- std
  created_at          timestamptz not null default now(),
  updated_at          timestamptz not null default now(),
  version             int not null default 0,
  -- D30: never SUCCEEDED (or later REVERSED) without a verified match of signature, status query, amount, currency and reference
  constraint ck_payments_success_verified
    check (status not in ('SUCCEEDED', 'REVERSED') or (verification_status = 'VERIFIED' and completed_at is not null)),
  constraint ck_payments_verified_success check (verification_status <> 'VERIFIED' or status in ('SUCCEEDED', 'REVERSED')),
  constraint ck_payments_expiry check (expires_at > initiated_at)
);
-- One live attempt per payable: a second payer (or a second tab) cannot open a parallel checkout for the same thing.
create unique index ux_payments_live_payable on payments (payable_type, payable_id) where status in ('INITIATED', 'PENDING');
create unique index ux_payments_provider_reference on payments (provider_code, provider_reference) where provider_reference is not null;
create index ix_payments_payable on payments (payable_type, payable_id, initiated_at desc);
create index ix_payments_payer on payments (payer_id, initiated_at desc);
create index ix_payments_school on payments (school_id, initiated_at desc) where school_id is not null;
create index ix_payments_country on payments (country_code);
create index ix_payments_currency on payments (currency_code);
create index ix_payments_initiated on payments (initiated_at, id);
create index ix_payments_poll on payments (next_check_at)
  where status in ('INITIATED', 'PENDING') and verification_status = 'PENDING';

create table payment_transactions (              -- what the provider said, when it changed a payment (append-only)
  id                  uuid primary key default uuidv7(),
  payment_id          uuid not null references payments,
  transaction_type    text not null check (transaction_type in ('CHARGE', 'VERIFY', 'RECONCILE', 'REVERSAL')),
  triggered_by        text not null check (triggered_by in ('INITIATE', 'WEBHOOK', 'CONFIRM', 'POLL', 'FINANCE')),
  provider_transaction_ref text check (provider_transaction_ref is null or length(provider_transaction_ref) <= 200),
  provider_status     text not null check (provider_status in ('CREATED', 'PENDING', 'SUCCEEDED', 'FAILED', 'CANCELLED', 'NOT_FOUND')),
  amount_minor        bigint,                    -- as the provider reported it (never what a client or a webhook body said)
  currency_code       char(3),
  outcome             text not null check (outcome ~ '^[A-Z_]{1,40}$'), -- what the core decided: SUCCEEDED, AMOUNT_MISMATCH, FAILED ...
  created_at          timestamptz not null default now()
);
create index ix_payment_transactions_payment on payment_transactions (payment_id, created_at);

create function payment_transactions_append_only() returns trigger language plpgsql as $$
begin
  if coalesce(current_setting('school.retention_purge', true), '') = 'on' and tg_op = 'DELETE' then
    return old;
  end if;
  raise exception 'payment_transactions is append-only';
end;
$$;
create trigger tr_payment_transactions_append_only before update or delete on payment_transactions
  for each row execute function payment_transactions_append_only();
create trigger tr_payment_transactions_no_truncate before truncate on payment_transactions
  for each statement execute function append_only_no_truncate();

create table payment_webhook_events (            -- idempotent intake: one row per provider event id, stored only after its signature verified
  id                  uuid primary key default uuidv7(),
  provider_code       text not null references payment_providers,
  provider_event_id   text not null check (length(provider_event_id) between 1 and 200),
  payment_id          uuid references payments,
  payload             jsonb not null check (jsonb_typeof(payload) = 'object'), -- the normalized notice, never the body
  verified_amount_minor bigint,                  -- from the provider's status query, not from the payload
  status              text not null default 'RECEIVED' check (status in ('RECEIVED', 'PROCESSED', 'IGNORED', 'FAILED')),
  failure_code        text check (failure_code is null or failure_code ~ '^[A-Z_]{1,40}$'),
  attempts            int not null default 0 check (attempts >= 0),
  received_at         timestamptz not null default now(),
  processed_at        timestamptz,
  unique (provider_code, provider_event_id)
);
create index ix_payment_webhook_events_payment on payment_webhook_events (payment_id) where payment_id is not null;
create index ix_payment_webhook_events_received on payment_webhook_events (received_at);

-- The simulated provider (payments.infrastructure.SimulatedPaymentProvider): local development and tests only. The row is data;
-- the adapter bean exists only in the local and test profiles, and no country enables it.
insert into payment_providers (code, name, provider_type)
values ('SIMULATED', 'Simulated provider (local development and tests only)', 'AGGREGATOR');
