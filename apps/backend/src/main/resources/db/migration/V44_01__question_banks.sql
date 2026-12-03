-- M42 · question banks and secure online exams, backend slice (Database_Design §4.33 "As built (M42)", decisions D23 and D24).
--
-- A bank is a reusable pool of questions; a quiz COPIES the questions it uses, so a later bank edit never changes an exam. A sitting
-- turns a quiz into a scheduled online exam (window, duration, access code, school-network allowlist, one device, shuffles, release
-- rule); accommodations give a learner extra time; integrity signals are a timeline for a conversation, never a verdict. Nothing here
-- records a camera, a microphone, a screen or a location.
--
-- Guarantees that live in the database, not only in the service:
--   * a question belongs to the same school as its bank (or both to the platform);
--   * a question of any type but ESSAY has a stored solution; an ESSAY has none; an APPROVED question names its approver;
--   * a quiz has at most one sitting that is not cancelled; a sitting's window is a window;
--   * one accommodation per sitting and student; signals only of the closed list;
--   * tenant isolation: sittings, accommodations and signals are tied together through (id, school_id) foreign keys.

create table question_banks (
  id              uuid primary key default uuidv7(),
  school_id       uuid references schools,          -- null = a platform-curated bank, read-only for schools
  owner_id        uuid not null references users,
  name            text not null check (char_length(name) between 1 and 200),
  subject_id      uuid,
  grade_level_id  uuid,
  visibility      text not null default 'PRIVATE' check (visibility in ('PRIVATE', 'SUBJECT_TEAM', 'SCHOOL')),
  status          text not null default 'ACTIVE' check (status in ('ACTIVE', 'ARCHIVED')),
  copied_from_id  uuid references question_banks on delete set null,
  scope_key       uuid not null generated always as (coalesce(school_id, '00000000-0000-0000-0000-000000000000'::uuid)) stored,
  foreign key (subject_id, school_id) references subjects (id, school_id),
  foreign key (grade_level_id, school_id) references grade_levels (id, school_id),
  check (school_id is not null or (subject_id is null and grade_level_id is null and visibility = 'SCHOOL')),
  check (visibility <> 'SUBJECT_TEAM' or subject_id is not null),
  unique (id, scope_key),
  -- std
  created_at      timestamptz not null default now(),
  updated_at      timestamptz not null default now(),
  version         int not null default 0
);
create index ix_question_banks_school on question_banks (school_id, id);
create index ix_question_banks_owner on question_banks (owner_id);
create index ix_question_banks_subject on question_banks (subject_id, school_id) where subject_id is not null;
create index ix_question_banks_grade on question_banks (grade_level_id, school_id) where grade_level_id is not null;
create index ix_question_banks_copied on question_banks (copied_from_id) where copied_from_id is not null;

create table bank_questions (
  id               uuid primary key default uuidv7(),
  bank_id          uuid not null,
  school_id        uuid references schools,
  scope_key        uuid not null generated always as (coalesce(school_id, '00000000-0000-0000-0000-000000000000'::uuid)) stored,
  question_type    text not null check (question_type in
                     ('SINGLE_CHOICE', 'MULTI_CHOICE', 'TRUE_FALSE', 'SHORT_TEXT', 'NUMERIC', 'ESSAY', 'MATCHING', 'ORDERING')),
  prompt           text not null check (char_length(prompt) between 1 and 4000),
  options          jsonb,                            -- ids and texts only, as quiz_questions.options
  correct_answer   jsonb,                            -- never sent to student or guardian clients
  points           numeric(6,2) not null default 1 check (points > 0),
  explanation      text check (explanation is null or char_length(explanation) <= 4000),
  difficulty       smallint check (difficulty between 1 and 5),
  language         text references languages,
  status           text not null default 'DRAFT' check (status in ('DRAFT', 'APPROVED', 'RETIRED')),
  question_version int not null default 1 check (question_version >= 1),
  approved_by      uuid references users,
  approved_at      timestamptz,
  created_by       uuid not null references users,
  updated_by       uuid not null references users,   -- who last wrote the content (an approver must differ when review is required)
  foreign key (bank_id, scope_key) references question_banks (id, scope_key) on delete cascade,
  check ((question_type = 'ESSAY') = (correct_answer is null)),
  check (status <> 'APPROVED' or (approved_by is not null and approved_at is not null)),
  -- std
  created_at       timestamptz not null default now(),
  updated_at       timestamptz not null default now(),
  version          int not null default 0
);
create index ix_bank_questions_bank on bank_questions (bank_id, id);
create index ix_bank_questions_bank_status on bank_questions (bank_id, status, difficulty);
create index ix_bank_questions_school on bank_questions (school_id) where school_id is not null;
create index ix_bank_questions_creator on bank_questions (created_by);
create index ix_bank_questions_updater on bank_questions (updated_by);
create index ix_bank_questions_approver on bank_questions (approved_by) where approved_by is not null;

-- The snapshot link of a copied question: which bank question and which version of it.
alter table quiz_questions
  add column bank_question_id      uuid references bank_questions,
  add column bank_question_version int,
  add constraint ck_quiz_question_bank_link check ((bank_question_id is null) = (bank_question_version is null));
create index ix_quiz_questions_bank on quiz_questions (bank_question_id) where bank_question_id is not null;

create table exam_sittings (
  id                   uuid primary key default uuidv7(),
  school_id            uuid not null references schools,
  class_id             uuid not null,
  assessment_id        uuid not null,
  quiz_id              uuid not null,
  opens_at             timestamptz not null,
  closes_at            timestamptz not null,
  duration_s           int not null check (duration_s between 60 and 28800),
  grace_s              int not null default 10 check (grace_s between 0 and 60),
  access_code_hash     text,                          -- the digest of the code read out in the room; the code is never stored
  ip_allowlist         cidr[],                        -- optional: only from these networks
  single_device        boolean not null default true,
  shuffle_questions    boolean not null default true,
  shuffle_options      boolean not null default true,
  results_release      text not null default 'MANUAL' check (results_release in ('NEVER', 'MANUAL', 'AFTER_CLOSE')),
  questions_per_page   smallint not null default 5 check (questions_per_page between 1 and 50),
  status               text not null default 'SCHEDULED' check (status in ('SCHEDULED', 'CANCELLED')),
  cancelled_at         timestamptz,
  created_by           uuid not null references users,
  foreign key (class_id, school_id) references classes (id, school_id),
  foreign key (quiz_id, school_id) references quizzes (id, school_id) on delete cascade,
  foreign key (assessment_id, school_id) references assessments (id, school_id) on delete cascade,
  check (closes_at > opens_at),
  check ((status = 'CANCELLED') = (cancelled_at is not null)),
  unique (id, school_id),
  -- std
  created_at           timestamptz not null default now(),
  updated_at           timestamptz not null default now(),
  version              int not null default 0
);
create unique index ux_exam_sitting_quiz on exam_sittings (quiz_id) where status = 'SCHEDULED';
create index ix_exam_sittings_quiz on exam_sittings (quiz_id, school_id);
create index ix_exam_sittings_assessment on exam_sittings (assessment_id, school_id);
create index ix_exam_sittings_class on exam_sittings (class_id, school_id);
create index ix_exam_sittings_school on exam_sittings (school_id, opens_at);
create index ix_exam_sittings_creator on exam_sittings (created_by);

create table exam_accommodations (
  id              uuid primary key default uuidv7(),
  exam_sitting_id uuid not null,
  student_id      uuid not null references student_profiles,
  school_id       uuid not null,
  extra_time_pct  smallint not null check (extra_time_pct between 1 and 100),
  reason_code     text not null check (reason_code in ('LEARNING_SUPPORT', 'LANGUAGE_SUPPORT', 'ACCESS_NEED', 'OTHER')), -- a code only, never a diagnosis
  granted_by      uuid not null references users,
  foreign key (exam_sitting_id, school_id) references exam_sittings (id, school_id) on delete cascade,
  unique (exam_sitting_id, student_id),
  -- std
  created_at      timestamptz not null default now(),
  updated_at      timestamptz not null default now(),
  version         int not null default 0
);
create index ix_exam_accommodations_student on exam_accommodations (student_id, school_id);
create index ix_exam_accommodations_school on exam_accommodations (school_id);
create index ix_exam_accommodations_granter on exam_accommodations (granted_by);

alter table quiz_attempts
  add column exam_sitting_id uuid,
  add column device_hash     text,                    -- the digest of the device's own random key (single-device rule)
  add column last_save_seq   int not null default 0 check (last_save_seq >= 0),
  add foreign key (exam_sitting_id, school_id) references exam_sittings (id, school_id);
create index ix_quiz_attempts_sitting on quiz_attempts (exam_sitting_id, school_id) where exam_sitting_id is not null;

create table quiz_attempt_events (                    -- integrity SIGNALS; never content, never a verdict
  id          bigint generated always as identity primary key,
  attempt_id  uuid not null references quiz_attempts on delete cascade,
  school_id   uuid not null references schools,
  event_type  text not null check (event_type in
                ('FOCUS_LOST', 'FOCUS_RETURNED', 'OFFLINE', 'RECONNECTED', 'DEVICE_CHANGED', 'LATE_SUBMIT_REFUSED')),
  occurred_at timestamptz not null,                   -- the server's clock
  client_ts   timestamptz                             -- what the device said, for context only
);
create index ix_quiz_attempt_events_attempt on quiz_attempt_events (attempt_id, id);
create index ix_quiz_attempt_events_school on quiz_attempt_events (school_id, occurred_at);

-- Retention (M21a checklist): integrity signals and accommodations are kept for a shorter period than the marks. A PLACEHOLDER default
-- pending counsel (U-10); the purge does nothing while governance.retention.enabled is off. The owning module registers the category.
insert into retention_policies (scope_type, data_category, retention_days, action) values
  ('PLATFORM', 'EXAM_INTEGRITY_RECORDS', 365, 'DELETE')
on conflict (data_category) where scope_type = 'PLATFORM' do nothing;
