-- M16b · curriculum editor, import, adoption and mastery (Database_Design §4.21, Implementation_Plan M16 steps 2, 3 and the mastery part of 5).
--
-- Created here: school_curriculum_adoptions (which version a school follows, over time), mastery_records (a teacher's decision;
-- evidence is not mastery, spec 127) and curriculum_import_runs (provenance of every committed CSV import). Also: the lifecycle
-- timestamps of a version, a unique topic code per version (the CSV import and its parent references need one), and the
-- placeholder retention periods of the two tables that hold children's data (M21a: long, not legally reviewed, nothing is
-- purged while governance.retention.enabled is off).
--
-- Deviations from the design doc (also noted there, "As built: M16b"):
--   * school_curriculum_adoptions: an EXCLUDE constraint refuses two overlapping periods of one version for one school (the
--     doc has no constraint); it also carries adopted_by/ended_by and the std columns.
--   * mastery_records: school_id is NOT NULL and the row is a decision LOG (a new decision is a new row, the current level is the
--     newest row; nothing in the code updates a row). It is deliberately not append-only by trigger: an erasure request and the
--     retention job delete rows.

alter table curriculum_versions add column activated_at timestamptz;
alter table curriculum_versions add column retired_at timestamptz;

create unique index ux_curriculum_topics_code on curriculum_topics (curriculum_version_id, code) where code is not null;

create table school_curriculum_adoptions (
  id                    uuid primary key default uuidv7(),
  school_id             uuid not null references schools,
  curriculum_version_id uuid not null references curriculum_versions,
  adopted_from          date not null,
  adopted_to            date,                   -- inclusive; null = still followed
  adopted_by            uuid references users,
  ended_by              uuid references users,
  check (adopted_to is null or adopted_to >= adopted_from),
  exclude using gist (school_id with =, curriculum_version_id with =, daterange(adopted_from, adopted_to, '[]') with &&),
  -- std
  created_at            timestamptz not null default now(),
  updated_at            timestamptz not null default now(),
  version               int not null default 0
);
create index ix_school_curriculum_adoptions_school on school_curriculum_adoptions (school_id, adopted_from desc, id desc);
create index ix_school_curriculum_adoptions_version on school_curriculum_adoptions (curriculum_version_id);
create index ix_school_curriculum_adoptions_adopted_by on school_curriculum_adoptions (adopted_by) where adopted_by is not null;
create index ix_school_curriculum_adoptions_ended_by on school_curriculum_adoptions (ended_by) where ended_by is not null;

-- A teacher's decision about where a student stands on an objective (spec 127: only a human decides, never automatic).
create table mastery_records (
  id                    uuid primary key default uuidv7(),
  student_id            uuid not null references student_profiles,
  learning_objective_id uuid not null references learning_objectives,
  school_id             uuid not null references schools,
  level                 text not null check (level in ('NOT_STARTED', 'EMERGING', 'DEVELOPING', 'PROFICIENT', 'MASTERED')),
  basis_note            text check (basis_note is null or char_length(basis_note) <= 500),   -- the teacher's reason: children's data
  decided_by            uuid not null references users,
  decided_at            timestamptz not null default now()
);
create index ix_mastery_records_student on mastery_records (school_id, student_id, learning_objective_id, decided_at desc, id desc);
create index ix_mastery_records_objective on mastery_records (learning_objective_id);
create index ix_mastery_records_decided_by on mastery_records (decided_by);
create index ix_mastery_records_decided_at on mastery_records (decided_at);
create index ix_mastery_records_student_only on mastery_records (student_id);

-- One row per committed CSV import: which file (by hash), into which version, how many rows, who. Never the file or its text.
create table curriculum_import_runs (
  id                    uuid primary key default uuidv7(),
  curriculum_version_id uuid not null references curriculum_versions,
  file_sha256           text not null check (file_sha256 ~ '^[0-9a-f]{64}$'),
  row_count             int not null check (row_count >= 0),
  counts                jsonb not null check (jsonb_typeof(counts) = 'object'),
  imported_by           uuid references users,
  created_at            timestamptz not null default now()
);
create index ix_curriculum_import_runs_version on curriculum_import_runs (curriculum_version_id, created_at desc, id desc);
create index ix_curriculum_import_runs_user on curriculum_import_runs (imported_by) where imported_by is not null;

-- Platform defaults: PLACEHOLDERS pending counsel (U-10), long on purpose; the jobs do nothing while governance.retention.enabled
-- is off. Categories are registered by curriculum.application.CurriculumRetention.
insert into retention_policies (scope_type, data_category, retention_days, action) values
  ('PLATFORM', 'LEARNING_EVIDENCE', 1825, 'DELETE'),
  ('PLATFORM', 'MASTERY_RECORDS', 1825, 'DELETE');
