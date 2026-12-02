-- M21a · data governance (Database_Design §4.18 "As built (M21a)", spec §131, docs/Safeguarding_Rules.md S6): retention
-- policies per data category and scope, legal holds, data-subject requests (export and erasure) with their school approvals and
-- per-module outcomes. Everything ships switched off: the settings governance.retention.enabled and governance.requests.enabled
-- default to false (R__20), so no purge runs and no request can be filed until counsel has reviewed the periods (U-10, U-59).
--
-- Deviations from the design doc (also noted there):
--   * retention_policies: data_category is a code registered by the owning module's purge (format-checked here, checked against
--     the registered purges by the API, not an enum: a new module adds a category without a migration); action is DELETE or
--     ANONYMIZE (ARCHIVE is not built); retention_days 1..36500; legally_reviewed marks a period counsel confirmed (every seeded
--     default is false); one row per (category, scope); std columns plus updated_by.
--   * legal_holds: target_type USER or SCHOOL only (CONVERSATION, INCIDENT and MEDIA are not built: moderation cases and
--     incidents keep their own legal_hold flags, media its legal_hold column); reason is a closed reason_code plus an optional
--     note of at most 500 characters that lives only here (never in audit metadata, events or logs); school_id names the school
--     that placed the hold (null = the platform).
--   * data_subject_requests: request_type EXPORT or ERASURE (DELETE renamed, RECTIFY not built: a person corrects their own
--     profile); acting_as SELF or GUARDIAN; status AWAITING_APPROVAL, HELD, APPROVED, READY, COMPLETED, PARTIALLY_COMPLETED,
--     REFUSED, CANCELLED, EXPIRED; verified_at and verification_method record the identity check (a recent sign-in);
--     result_media_id and notes are not built: an export is assembled when it is downloaded and never stored, and no free text
--     is kept. Approvals and per-module outcomes are their own tables.
--   * users: an erased account (deleted_at set) may hold neither phone nor e-mail.

create table retention_policies (
  id                uuid primary key default uuidv7(),
  scope_type        text not null check (scope_type in ('PLATFORM', 'COUNTRY', 'SCHOOL')),
  country_code      char(2) references countries,
  school_id         uuid references schools,
  data_category     text not null check (data_category ~ '^[A-Z][A-Z0-9_]{1,63}$'),
  retention_days    int not null check (retention_days between 1 and 36500),
  action            text not null check (action in ('DELETE', 'ANONYMIZE')),
  legally_reviewed  boolean not null default false,
  updated_by        uuid references users,
  -- std
  created_at        timestamptz not null default now(),
  updated_at        timestamptz not null default now(),
  version           int not null default 0,
  check ((scope_type = 'PLATFORM' and country_code is null and school_id is null)
      or (scope_type = 'COUNTRY' and country_code is not null and school_id is null)
      or (scope_type = 'SCHOOL' and school_id is not null and country_code is null))
);
create unique index ux_retention_policies_platform on retention_policies (data_category) where scope_type = 'PLATFORM';
create unique index ux_retention_policies_country on retention_policies (data_category, country_code) where scope_type = 'COUNTRY';
create unique index ux_retention_policies_school on retention_policies (data_category, school_id) where scope_type = 'SCHOOL';
create index ix_retention_policies_school on retention_policies (school_id) where school_id is not null;
create index ix_retention_policies_country on retention_policies (country_code) where country_code is not null;
create index ix_retention_policies_updated_by on retention_policies (updated_by) where updated_by is not null;

create table legal_holds (
  id                uuid primary key default uuidv7(),
  target_type       text not null check (target_type in ('USER', 'SCHOOL')),
  target_id         uuid not null,
  school_id         uuid references schools,
  reason_code       text not null check (reason_code in ('LITIGATION', 'INVESTIGATION', 'REGULATOR_REQUEST', 'SAFEGUARDING',
                                                         'OTHER')),
  note              text check (note is null or char_length(note) between 1 and 500),
  placed_by         uuid not null references users,
  placed_at         timestamptz not null,
  released_by       uuid references users,
  released_at       timestamptz,
  check ((released_by is null) = (released_at is null)),
  check (released_at is null or released_at >= placed_at),
  check (target_type <> 'SCHOOL' or school_id is null or school_id = target_id)
);
create index ix_legal_holds_active on legal_holds (target_type, target_id) where released_at is null;
create index ix_legal_holds_list on legal_holds (placed_at desc, id desc);
create index ix_legal_holds_school on legal_holds (school_id, placed_at desc, id desc) where school_id is not null;
create index ix_legal_holds_placed_by on legal_holds (placed_by);
create index ix_legal_holds_released_by on legal_holds (released_by) where released_by is not null;

create table data_subject_requests (
  id                  uuid primary key default uuidv7(),
  subject_user_id     uuid not null references users,
  requested_by        uuid not null references users,
  acting_as           text not null check (acting_as in ('SELF', 'GUARDIAN')),
  request_type        text not null check (request_type in ('EXPORT', 'ERASURE')),
  status              text not null check (status in ('AWAITING_APPROVAL', 'HELD', 'APPROVED', 'READY', 'COMPLETED',
                                                      'PARTIALLY_COMPLETED', 'REFUSED', 'CANCELLED', 'EXPIRED')),
  refusal_code        text check (refusal_code is null or refusal_code in ('SCHOOL_RECORD_REQUIRED', 'LEGAL_OBLIGATION',
                                                                          'IDENTITY_NOT_CONFIRMED', 'OTHER')),
  verification_method text not null check (verification_method in ('RECENT_SIGN_IN')),
  verified_at         timestamptz not null,
  expires_at          timestamptz,
  download_count      smallint not null default 0 check (download_count >= 0),
  attempts            smallint not null default 0 check (attempts >= 0),
  completed_at        timestamptz,
  -- std
  created_at          timestamptz not null default now(),
  updated_at          timestamptz not null default now(),
  version             int not null default 0,
  check ((acting_as = 'SELF') = (subject_user_id = requested_by)),
  check ((status = 'REFUSED') = (refusal_code is not null)),
  check (request_type = 'EXPORT' or expires_at is null)
);
create index ix_dsr_subject on data_subject_requests (subject_user_id, created_at desc);
create index ix_dsr_requested_by on data_subject_requests (requested_by, created_at desc, id desc);
create index ix_dsr_list on data_subject_requests (created_at desc, id desc);
create index ix_dsr_work on data_subject_requests (status, created_at) where status in ('APPROVED', 'READY');
create unique index ux_dsr_one_open on data_subject_requests (subject_user_id, request_type)
  where status in ('AWAITING_APPROVAL', 'HELD', 'APPROVED', 'READY');

create table data_subject_request_approvals (
  request_id          uuid not null references data_subject_requests on delete cascade,
  school_id           uuid references schools,         -- null = the platform decides (nobody holds a school record)
  decision            text not null default 'PENDING' check (decision in ('PENDING', 'APPROVED', 'REFUSED')),
  reason_code         text check (reason_code is null or reason_code in ('SCHOOL_RECORD_REQUIRED', 'LEGAL_OBLIGATION',
                                                                        'IDENTITY_NOT_CONFIRMED', 'OTHER')),
  decided_by          uuid references users,
  decided_at          timestamptz,
  check ((decision = 'PENDING') = (decided_at is null)),
  check ((decided_by is null) = (decided_at is null)),
  check ((decision = 'REFUSED') = (reason_code is not null))
);
create unique index ux_dsr_approvals on data_subject_request_approvals (request_id, school_id) nulls not distinct;
create index ix_dsr_approvals_school on data_subject_request_approvals (school_id, request_id) where school_id is not null;
create index ix_dsr_approvals_decided_by on data_subject_request_approvals (decided_by) where decided_by is not null;

create table data_subject_request_outcomes (
  request_id          uuid not null references data_subject_requests on delete cascade,
  module              text not null check (module ~ '^[a-z][a-z0-9]{1,40}$'),
  outcome             text not null check (outcome in ('ERASED', 'PARTLY_RETAINED', 'RETAINED', 'NOTHING_HELD', 'NOT_SUPPORTED',
                                                       'FAILED')),
  retained_reasons    text[] not null default '{}',
  updated_at          timestamptz not null default now(),
  primary key (request_id, module)
);

-- An erased account keeps its row (every module references users) but no phone, e-mail or name.
alter table users drop constraint users_check;
alter table users add constraint users_contact_check
  check (account_type = 'MANAGED' or deleted_at is not null or email is not null or phone_e164 is not null);

-- portfolio_approvals: the deleted-item retention purge and data-subject erasure of the portfolio module may delete history rows
-- through the transaction-local escape hatch, like the other append-only tables; an UPDATE is still always refused.
create or replace function portfolio_approvals_append_only() returns trigger language plpgsql as $$
begin
  if coalesce(current_setting('school.retention_purge', true), '') = 'on' and tg_op = 'DELETE' then
    return old;
  end if;
  raise exception 'portfolio_approvals is append-only';
end;
$$;

-- Platform defaults: PLACEHOLDERS pending counsel (U-10). Long periods on purpose: nothing is deleted before the review, and the
-- jobs do nothing while governance.retention.enabled is off.
insert into retention_policies (scope_type, data_category, retention_days, action) values
  ('PLATFORM', 'NOTIFICATIONS', 365, 'DELETE'),
  ('PLATFORM', 'PORTFOLIO_DELETED_ITEMS', 365, 'DELETE'),
  ('PLATFORM', 'GUARDIAN_INVITATIONS', 365, 'ANONYMIZE'),
  ('PLATFORM', 'DATA_SUBJECT_REQUESTS', 1095, 'DELETE');
