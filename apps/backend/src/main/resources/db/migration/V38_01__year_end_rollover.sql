-- U-13 · year-end rollover (docs/Implementation_Plan.md part C, U-13): promote the classes and students of a school from one
-- academic year to the next. A rollover is a job (preview, then commit); the class memberships it ends keep their history.
--
-- t0 rollover
--   * class_students.left_reason gains GRADUATED (a student of the final grade, who also ends the school enrollment) and
--     HELD_BACK (a student who repeats the grade in the next year's class); PROMOTED already existed.
--   * rollover_jobs: one row per preview. options holds the request (held-back student ids, copy-lead flag, per-class
--     overrides); the held-back ids are cleared when the job completes. plan_fingerprint is a hash over the planned moves: the
--     first commit refuses to run when the school's data no longer produces the same plan.
--   * classes.rollover_job_id marks a class that a rollover created (a reused class keeps it null), so the job's result can tell
--     created from reused classes.
--   * rollover_steps: one row per source class that has been fully processed, written in the same transaction as its moves; it
--     is what makes a commit resumable and its counters exact. No names, notes or text anywhere: ids and counts only.

alter table class_students drop constraint class_students_left_reason_check;
alter table class_students add constraint class_students_left_reason_check
  check (left_reason is null
    or left_reason in ('TRANSFERRED_CLASS', 'LEFT_SCHOOL', 'PROMOTED', 'REMOVED', 'GRADUATED', 'HELD_BACK'));

create table rollover_jobs (
  id               uuid primary key default uuidv7(),
  school_id        uuid not null references schools,
  from_year_id     uuid not null,
  to_year_id       uuid not null,
  status           text not null default 'PREVIEWED'
                     check (status in ('PREVIEWED', 'COMMITTING', 'COMPLETED', 'CANCELLED')),
  options          jsonb not null check (jsonb_typeof(options) = 'object'),
  plan_fingerprint text not null check (plan_fingerprint ~ '^[0-9a-f]{64}$'),
  plan_summary     jsonb not null check (jsonb_typeof(plan_summary) = 'object'),
  created_by       uuid not null references users,
  committed_by     uuid references users,
  started_at       timestamptz,
  completed_at     timestamptz,
  last_error_code  text,
  foreign key (from_year_id, school_id) references academic_years (id, school_id),
  foreign key (to_year_id, school_id) references academic_years (id, school_id),
  check (from_year_id <> to_year_id),
  unique (id, school_id),
  -- std
  created_at       timestamptz not null default now(),
  updated_at       timestamptz not null default now(),
  version          int not null default 0
);
-- one job per pair of years may be in progress; a new preview cancels an older PREVIEWED one
create unique index ux_rollover_jobs_in_progress on rollover_jobs (school_id, from_year_id, to_year_id)
  where status in ('PREVIEWED', 'COMMITTING');
create index ix_rollover_jobs_school on rollover_jobs (school_id, created_at desc, id);
create index ix_rollover_jobs_from_year on rollover_jobs (from_year_id, school_id);
create index ix_rollover_jobs_to_year on rollover_jobs (to_year_id, school_id);
create index ix_rollover_jobs_created_by on rollover_jobs (created_by);
create index ix_rollover_jobs_committed_by on rollover_jobs (committed_by) where committed_by is not null;

-- the class a job created (null for every other class): tells a class made by the rollover from one that was already there
alter table classes add column rollover_job_id uuid;
alter table classes add constraint fk_classes_rollover_job foreign key (rollover_job_id, school_id)
  references rollover_jobs (id, school_id);
create index ix_classes_rollover_job on classes (rollover_job_id) where rollover_job_id is not null;

create table rollover_steps (
  job_id             uuid not null,
  source_class_id    uuid not null,
  school_id          uuid not null,
  students_promoted  int not null default 0 check (students_promoted >= 0),
  students_held_back int not null default 0 check (students_held_back >= 0),
  students_graduated int not null default 0 check (students_graduated >= 0),
  target_class_ids   uuid[] not null default '{}',   -- the next year's classes this source class fed (created or reused)
  completed_at       timestamptz not null default now(),
  primary key (job_id, source_class_id),
  foreign key (job_id, school_id) references rollover_jobs (id, school_id),
  foreign key (source_class_id, school_id) references classes (id, school_id)
);
create index ix_rollover_steps_class on rollover_steps (source_class_id, school_id);
-- /t0 rollover
