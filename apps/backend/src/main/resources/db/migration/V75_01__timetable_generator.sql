-- M38 · timetable generator (Database_Design §4.30 "As built (M38)").
--
-- Two tables, nothing else changes: the generator writes ordinary DRAFT lessons, so clash-freedom, the immutability of a published
-- version and `is_pinned` (the "locked" lesson the generator keeps) are the ones of M37a.
--   * teacher_unavailability: the periods a teacher cannot teach (a weekday, and a period number or the whole day).
--   * timetable_generation_jobs: one row per run of the generator on a DRAFT version (status, progress, options, the result summary).
--     At most one QUEUED or RUNNING job per school (partial unique index). Ids and counts only: no names, no text, no child data.

create table teacher_unavailability (
  id          uuid primary key default uuidv7(),
  school_id   uuid not null references schools,
  teacher_id  uuid not null references users,
  weekday     smallint not null check (weekday between 1 and 7),          -- ISO: 1 = Monday
  period_no   smallint check (period_no between 1 and 20),                -- a bell period number; null = the whole day
  created_by  uuid references users,
  -- std
  created_at  timestamptz not null default now(),
  updated_at  timestamptz not null default now(),
  version     int not null default 0
);
create unique index ux_teacher_unavailability on teacher_unavailability
  (school_id, teacher_id, weekday, coalesce(period_no, 0));
create index ix_teacher_unavailability_school on teacher_unavailability (school_id, teacher_id);

create table timetable_generation_jobs (
  id                   uuid primary key default uuidv7(),
  school_id            uuid not null references schools,
  timetable_version_id uuid not null,
  status               text not null default 'QUEUED' check (status in ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED', 'CANCELLED')),
  options              jsonb not null,                       -- existing (KEEP_LOCKED|KEEP_ALL|KEEP_NONE), timeLimitSeconds, seed, weekdays
  phase                text,                                 -- load, construct, improve, save
  progress             smallint not null default 0 check (progress between 0 and 100),
  cancel_requested     boolean not null default false,
  lease_until          timestamptz,                          -- a RUNNING job whose lease passed lost its worker (the sweep fails it)
  summary              jsonb,                                -- the result: counts, the penalty, the unplaced lessons with reason codes (ids)
  failure_code         text,                                 -- generator.* code of a FAILED job
  requested_by         uuid not null references users,
  queued_at            timestamptz not null default now(),
  started_at           timestamptz,
  finished_at          timestamptz,
  foreign key (timetable_version_id, school_id) references timetable_versions (id, school_id) on delete cascade,
  unique (id, school_id),
  -- std
  created_at           timestamptz not null default now(),
  updated_at           timestamptz not null default now(),
  version              int not null default 0
);
-- one live run per school
create unique index ux_timetable_generation_active on timetable_generation_jobs (school_id) where status in ('QUEUED', 'RUNNING');
create index ix_timetable_generation_version on timetable_generation_jobs (timetable_version_id, queued_at desc);
