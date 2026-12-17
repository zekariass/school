-- U-34 background reports (provisional number: renumbered at merge). Large reports and CSV exports run as jobs: a row says who asked for
-- which report with which parameters, a lease-based worker (the pattern of import_jobs) writes the file through the media module
-- (purpose REPORT_EXPORT) and the person downloads it until it expires. Report content is never stored in this table: only ids, dates
-- and codes as parameters, counts as progress, and the id of the media row that holds the file.

alter table media drop constraint media_purpose_check;
alter table media add constraint media_purpose_check
  check (purpose in ('AVATAR', 'POST', 'STORY', 'MESSAGE', 'PORTFOLIO', 'SUBMISSION', 'ASSIGNMENT', 'LIBRARY', 'COURSE',
                     'RECORDING', 'TRANSCRIPT', 'VERIFICATION_DOC', 'IMPORT_FILE', 'REPORT', 'BRANDING', 'SAFEGUARDING',
                     'ID_PHOTO', 'GROUP_CLASS', 'REPORT_EXPORT'));

create table report_jobs (
  id               uuid primary key default uuidv7(),
  scope            text not null check (scope in ('SCHOOL', 'PLATFORM')),
  school_id        uuid references schools (id),                      -- null for a platform report
  requested_by     uuid not null references users (id),
  report_type      text not null check (report_type ~ '^[A-Z][A-Z0-9_]{1,63}$'),   -- a code registered by the owning module (ReportSource)
  parameters       jsonb not null default '{}'::jsonb,                -- ids, dates and codes only (validated; never a name or free text)
  locale           text not null default 'en',                        -- the language of the file's headers and codes
  status           text not null default 'QUEUED'
                   check (status in ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED', 'CANCELLED', 'EXPIRED')),
  rows_written     bigint not null default 0,                         -- data rows written so far (the progress when the total is unknown)
  rows_total       bigint,                                            -- the expected number of rows, when the report knows it
  cancel_requested boolean not null default false,
  attempts         integer not null default 0,                        -- how many workers started it (a lost worker's job starts again, at most 3 times)
  lease_owner      text,
  lease_until      timestamptz,
  result_media_id  uuid references media (id) on delete set null,     -- the file, purpose REPORT_EXPORT; null again once it expired
  file_name        text,
  size_bytes       bigint,
  failure_code     text,                                              -- a stable code, never a message or a value
  created_at       timestamptz not null default now(),
  started_at       timestamptz,
  finished_at      timestamptz,
  expires_at       timestamptz,                                       -- set when the file is ready; the file is deleted after it
  updated_at       timestamptz not null default now(),
  check ((scope = 'SCHOOL') = (school_id is not null)),
  check (status <> 'COMPLETED' or (result_media_id is not null and expires_at is not null))
);

-- one running (queued or started) job per person and report type (409 report.already_running)
create unique index ux_report_jobs_active on report_jobs (requested_by, report_type) where status in ('QUEUED', 'RUNNING');
create index ix_report_jobs_owner on report_jobs (requested_by, created_at desc, id desc);
create index ix_report_jobs_school on report_jobs (school_id, requested_by, created_at desc, id desc) where school_id is not null;
-- the worker: queued jobs, and running jobs whose lease ran out
create index ix_report_jobs_work on report_jobs (status, lease_until) where status in ('QUEUED', 'RUNNING');
create index ix_report_jobs_expiry on report_jobs (expires_at) where status = 'COMPLETED';
create index ix_report_jobs_media on report_jobs (result_media_id) where result_media_id is not null;
