-- M16a · curriculum contract (Database_Design §4.21; Implementation_Plan M16 steps 1 and 4 and the evidence table of step 5).
--
-- Created here: education_systems, curriculum_versions, academic_levels, curriculum_subjects, curriculum_topics,
-- learning_objectives, curriculum_mappings and learning_evidence, plus the three P2 columns on schools, grade_levels and
-- subjects. NOT created (M16b): school_curriculum_adoptions (a school adopts a version) and mastery_records (a teacher's
-- decision). No curriculum content is seeded: a national syllabus needs a confirmed source and licence (an owner decision).
--
-- Deviations from the design doc (also noted there, "As built: M16a"):
--   * Every content table carries the std columns (updated_at, version) so that the platform editor of M16b can lock
--     optimistically; the design listed them on curriculum_versions only. curriculum_mappings and learning_evidence do not.
--   * curriculum_topics and learning_objectives carry curriculum_version_id (denormalised) with composite foreign keys, so a
--     topic's subject, level and parent, and an objective's topic, always belong to the one version (a CHECK cannot span
--     tables). It also gives a per-version unique objective code and cheap per-version browsing and search.
--   * learning_evidence.school_id is NOT NULL (every row is a school's) and the row is unique per (student, objective, source):
--     a listener that runs twice, or a quiz attempt that is graded again, updates one row instead of adding a duplicate.
--   * CHECKs on the enumerations and on the shape of the jsonb labels.

create table education_systems (
  id              uuid primary key default uuidv7(),
  country_code    char(2) references countries,  -- null = international (IGCSE, IB); the country is data, never code (D42)
  code            text not null unique check (code ~ '^[A-Z0-9_]{2,40}$'),
  name            text not null check (char_length(name) between 1 and 200),
  description     text check (description is null or char_length(description) <= 2000),
  is_active       boolean not null default true,
  -- std
  created_at      timestamptz not null default now(),
  updated_at      timestamptz not null default now(),
  version         int not null default 0
);
create index ix_education_systems_country on education_systems (country_code) where country_code is not null;

create table curriculum_versions (
  id                  uuid primary key default uuidv7(),
  education_system_id uuid not null references education_systems,
  name                text not null check (char_length(name) between 1 and 200),
  version_label       text not null check (char_length(version_label) between 1 and 60),
  effective_from      date not null,
  effective_to        date,                      -- inclusive; null = open ended
  status              text not null default 'DRAFT' check (status in ('DRAFT', 'ACTIVE', 'RETIRED')),
  source              text check (source is null or char_length(source) <= 500),
  owner               text check (owner is null or char_length(owner) <= 300),
  license             text check (license is null or char_length(license) <= 300),
  source_document_media_id uuid references media,
  check (effective_to is null or effective_to >= effective_from),
  unique (education_system_id, version_label),
  -- std
  created_at          timestamptz not null default now(),
  updated_at          timestamptz not null default now(),
  version             int not null default 0
);
create index ix_curriculum_versions_system on curriculum_versions (education_system_id, effective_from desc);
create index ix_curriculum_versions_status on curriculum_versions (status, id desc);

create table academic_levels (                   -- national grade / level
  id                    uuid primary key default uuidv7(),
  curriculum_version_id uuid not null references curriculum_versions,
  code                  text not null check (char_length(code) between 1 and 40),
  name_i18n             jsonb not null check (jsonb_typeof(name_i18n) = 'object' and name_i18n <> '{}'::jsonb),
  sequence              smallint not null,
  typical_age_min       smallint check (typical_age_min is null or typical_age_min between 0 and 30),
  typical_age_max       smallint check (typical_age_max is null or typical_age_max between 0 and 30),
  check (typical_age_min is null or typical_age_max is null or typical_age_min <= typical_age_max),
  unique (curriculum_version_id, code),
  unique (id, curriculum_version_id),
  -- std
  created_at            timestamptz not null default now(),
  updated_at            timestamptz not null default now(),
  version               int not null default 0
);
create index ix_academic_levels_version on academic_levels (curriculum_version_id, sequence, id);

create table curriculum_subjects (
  id                    uuid primary key default uuidv7(),
  curriculum_version_id uuid not null references curriculum_versions,
  code                  text not null check (char_length(code) between 1 and 40),
  name_i18n             jsonb not null check (jsonb_typeof(name_i18n) = 'object' and name_i18n <> '{}'::jsonb),
  unique (curriculum_version_id, code),
  unique (id, curriculum_version_id),
  -- std
  created_at            timestamptz not null default now(),
  updated_at            timestamptz not null default now(),
  version               int not null default 0
);

create table curriculum_topics (                 -- unit > topic hierarchy
  id                    uuid primary key default uuidv7(),
  curriculum_version_id uuid not null,           -- denormalised: the one version of the subject, level and parent
  curriculum_subject_id uuid not null,
  academic_level_id     uuid not null,
  parent_topic_id       uuid,
  code                  text check (code is null or char_length(code) between 1 and 60),
  title_i18n            jsonb not null check (jsonb_typeof(title_i18n) = 'object' and title_i18n <> '{}'::jsonb),
  sequence              smallint not null,
  foreign key (curriculum_version_id) references curriculum_versions,
  foreign key (curriculum_subject_id, curriculum_version_id) references curriculum_subjects (id, curriculum_version_id),
  foreign key (academic_level_id, curriculum_version_id) references academic_levels (id, curriculum_version_id),
  foreign key (parent_topic_id, curriculum_version_id) references curriculum_topics (id, curriculum_version_id),
  check (parent_topic_id is null or parent_topic_id <> id),
  unique (id, curriculum_version_id),
  -- std
  created_at            timestamptz not null default now(),
  updated_at            timestamptz not null default now(),
  version               int not null default 0
);
create index ix_curriculum_topics_browse on curriculum_topics (curriculum_version_id, curriculum_subject_id, academic_level_id,
  parent_topic_id, sequence, id);
create index ix_curriculum_topics_parent on curriculum_topics (parent_topic_id, sequence, id) where parent_topic_id is not null;
create index ix_curriculum_topics_level on curriculum_topics (academic_level_id);

create table learning_objectives (
  id                    uuid primary key default uuidv7(),
  curriculum_version_id uuid not null,           -- denormalised: always the topic's version
  curriculum_topic_id   uuid not null,
  code                  text check (code is null or char_length(code) between 1 and 60),
  description_i18n      jsonb not null check (jsonb_typeof(description_i18n) = 'object' and description_i18n <> '{}'::jsonb),
  objective_type        text not null default 'OBJECTIVE' check (objective_type in ('OBJECTIVE', 'COMPETENCY', 'STANDARD')),
  standard_reference    text check (standard_reference is null or char_length(standard_reference) <= 200),
  sequence              smallint not null,
  foreign key (curriculum_version_id) references curriculum_versions,
  foreign key (curriculum_topic_id, curriculum_version_id) references curriculum_topics (id, curriculum_version_id),
  -- std
  created_at            timestamptz not null default now(),
  updated_at            timestamptz not null default now(),
  version               int not null default 0
);
create unique index ux_learning_objectives_code on learning_objectives (curriculum_version_id, code) where code is not null;
create index ix_learning_objectives_topic on learning_objectives (curriculum_topic_id, sequence, id);
create index ix_learning_objectives_version on learning_objectives (curriculum_version_id, id);

-- Tag any learning artifact with objectives (§127). The owning module authorizes every tag (curriculum.CurriculumTargetPolicy);
-- target_id is deliberately a plain uuid: the target lives in another module's table.
create table curriculum_mappings (
  id                    uuid primary key default uuidv7(),
  learning_objective_id uuid not null references learning_objectives,
  target_type           text not null check (target_type in ('ASSIGNMENT', 'ASSESSMENT', 'QUIZ_QUESTION', 'BANK_QUESTION',
                          'LESSON_PLAN', 'PORTFOLIO_ITEM', 'LIBRARY_RESOURCE', 'ACTIVITY_TEMPLATE')),
  target_id             uuid not null,
  tagged_by             uuid references users,
  created_at            timestamptz not null default now(),
  unique (learning_objective_id, target_type, target_id)
);
create index ix_curriculum_mappings_target on curriculum_mappings (target_type, target_id);

-- Evidence is not mastery (§127): a result or an attempt that touches an objective. Only a teacher decides mastery (M16b).
-- Never shown to classmates; there is no read endpoint in M16a.
create table learning_evidence (
  id                    uuid primary key default uuidv7(),
  student_id            uuid not null references student_profiles,
  learning_objective_id uuid not null references learning_objectives,
  school_id             uuid not null references schools,
  source_type           text not null check (source_type in ('ASSESSMENT_RESULT', 'QUIZ_ATTEMPT', 'PORTFOLIO_ITEM')),
  source_id             uuid not null,
  score_normalized      numeric(5,4) check (score_normalized is null or score_normalized between 0 and 1),
  observed_at           timestamptz not null,
  recorded_by           uuid references users,
  created_at            timestamptz not null default now(),
  updated_at            timestamptz not null default now(),
  unique (student_id, learning_objective_id, source_type, source_id)
);
create index ix_learning_evidence_student on learning_evidence (school_id, student_id, observed_at desc);
create index ix_learning_evidence_objective on learning_evidence (learning_objective_id);
create index ix_learning_evidence_source on learning_evidence (source_type, source_id);

-- The P2 columns of other modules' tables (nullable, global reference data: no tenant FK needed).
alter table schools add column education_system_id uuid references education_systems;
create index ix_schools_education_system on schools (education_system_id) where education_system_id is not null;

alter table grade_levels add column academic_level_id uuid references academic_levels;
create index ix_grade_levels_academic_level on grade_levels (academic_level_id) where academic_level_id is not null;

alter table subjects add column curriculum_subject_id uuid references curriculum_subjects;
create index ix_subjects_curriculum_subject on subjects (curriculum_subject_id) where curriculum_subject_id is not null;
