-- E-mail delivery through the ZeptoMail HTTP API (docs/as-built/email-zeptomail.md).
--
-- email_outbox: the durable queue of every e-mail that is NOT a secret. Sign-in codes, invitation codes and invitation links are
-- sent at once and never reach this table (system.EmailOutbox refuses a template that is flagged secret). A row holds the
-- recipient address and the template arguments (a school name, a title, a link path) only while it is PENDING: when it reaches
-- a final state (SENT, DEAD, EXPIRED, SUPPRESSED) the address and the arguments are cleared, so nothing lingers; the row is
-- purged after school.mail.outbox.retention. Workers claim rows with FOR UPDATE SKIP LOCKED and a lease in next_attempt_at.
-- email_suppressions: addresses that must not be mailed again (a hard bounce or a spam complaint reported by the provider, or
-- an address the provider refused as invalid). The address is lower case, as stored in users.email.
-- notification_types.email_offered: false for the types that never go by e-mail (announcements have their own channel; moderation,
-- safeguarding and messaging notices stay in the app). notification_deliveries gets the suppression reasons of the EMAIL channel.

create table email_outbox (
  id                  uuid primary key default uuidv7(),
  dedupe_key          text not null,
  template            text not null,
  args                jsonb not null default '[]',
  locale              text not null,
  user_id             uuid references users on delete set null,
  to_address          text,
  source_type         text,
  source_id           uuid,
  status              text not null default 'PENDING'
                        check (status in ('PENDING', 'SENT', 'DEAD', 'EXPIRED', 'SUPPRESSED')),
  attempts            smallint not null default 0,
  next_attempt_at     timestamptz not null,
  expires_at          timestamptz not null,
  last_error          text,
  provider_message_id text,
  created_at          timestamptz not null default now(),
  finished_at         timestamptz,
  check (status <> 'PENDING' or to_address is not null)
);
create unique index ux_email_outbox_dedupe on email_outbox (dedupe_key);
create index ix_email_outbox_due on email_outbox (next_attempt_at) where status = 'PENDING';
create index ix_email_outbox_user on email_outbox (user_id, template, created_at) where user_id is not null;
create index ix_email_outbox_finished on email_outbox (finished_at) where finished_at is not null;

create table email_suppressions (
  address             text primary key check (address = lower(address)),
  reason              text not null check (reason in ('HARD_BOUNCE', 'COMPLAINT', 'INVALID_ADDRESS')),
  source              text not null check (source in ('WEBHOOK', 'SEND')),
  event_count         integer not null default 1,
  created_at          timestamptz not null default now(),
  last_event_at       timestamptz not null default now()
);
create index ix_email_suppressions_last on email_suppressions (last_event_at);

alter table notification_types add column email_offered boolean not null default true;

alter table notification_deliveries drop constraint notification_deliveries_suppressed_reason_check;
alter table notification_deliveries add constraint notification_deliveries_suppressed_reason_check
  check (suppressed_reason is null or suppressed_reason in ('QUIET_HOURS', 'PREFERENCE', 'NO_DEVICE', 'BLOCKED',
                                                           'NO_EMAIL', 'UNDELIVERABLE', 'RATE_CAP'));
