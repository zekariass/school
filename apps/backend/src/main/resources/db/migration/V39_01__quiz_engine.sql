-- M18b · the shared quiz engine, backend slice (Database_Design §4.22 "As built (M18b)").
--
-- Quizzes with their questions, a student's attempts at them and the answers of each attempt. A quiz of a class is the online source of
-- one QUIZ assessment (assessments.quiz_id); its scores reach the gradebook only when the teacher transfers them, and families read
-- them only when the assessment is published (M18a). The question types and the answer keys live here; the keys are read by exactly
-- three classes of the grading module (the staff views, the auto-grader and the released review) and never by a student-facing query.
--
-- Guarantees that live in the database, not only in the service:
--   * a quiz of a school (owner_type SCHOOL) names its school; one of the platform (practice quizzes, later) does not.
--   * a question of any type but ESSAY has an answer key; an ESSAY has none (it is graded by a teacher).
--   * one attempt number per student and quiz, at most one attempt in progress per student and quiz, a client operation id used once.
--   * an attempt is in progress exactly while it has no submission time; GRADED attempts have a score.
--   * tenant isolation: questions, attempts and answers are linked through (id, school_id) foreign keys.

create table quizzes (
  id                  uuid primary key default uuidv7(),
  owner_type          text not null check (owner_type in ('SCHOOL', 'PLATFORM')),
  school_id           uuid references schools,
  created_by          uuid not null references users,
  title               text not null check (char_length(title) between 1 and 200),
  instructions        text check (instructions is null or char_length(instructions) <= 4000),
  status              text not null default 'DRAFT' check (status in ('DRAFT', 'PUBLISHED', 'ARCHIVED')),
  -- settings (columns instead of the DDL's jsonb: they are constrained and queried)
  time_limit_seconds  int check (time_limit_seconds is null or time_limit_seconds between 60 and 28800),
  attempts_allowed    smallint not null default 1 check (attempts_allowed between 1 and 10),
  shuffle_questions   boolean not null default false,
  shuffle_options     boolean not null default false,
  scoring_policy      text not null default 'BEST' check (scoring_policy in ('BEST', 'LAST', 'FIRST')),
  answers_release     text not null default 'MANUAL' check (answers_release in ('NEVER', 'MANUAL', 'AT_CLOSE')),
  -- the window; closed_at is the teacher closing it early
  opens_at            timestamptz,
  closes_at           timestamptz,
  closed_at           timestamptz,
  answers_released_at timestamptz,
  published_at        timestamptz,
  check ((owner_type = 'SCHOOL') = (school_id is not null)),
  check (closes_at is null or opens_at is null or closes_at > opens_at),
  check ((status = 'DRAFT') = (published_at is null and closed_at is null and answers_released_at is null) or status = 'ARCHIVED'),
  check (status <> 'PUBLISHED' or published_at is not null),
  unique (id, school_id),
  -- std
  created_at          timestamptz not null default now(),
  updated_at          timestamptz not null default now(),
  version             int not null default 0
);
create index ix_quizzes_school on quizzes (school_id, status) where school_id is not null;
create index ix_quizzes_creator on quizzes (created_by);

create table quiz_questions (
  id              uuid primary key default uuidv7(),
  quiz_id         uuid not null,
  school_id       uuid not null,
  question_type   text not null check (question_type in
                    ('SINGLE_CHOICE', 'MULTI_CHOICE', 'TRUE_FALSE', 'SHORT_TEXT', 'NUMERIC', 'ESSAY', 'MATCHING', 'ORDERING')),
  prompt          text not null check (char_length(prompt) between 1 and 4000),
  options         jsonb,                          -- {"options":[{id,text}],"targets":[{id,text}]}: ids and texts only, never correctness
  correct_answer  jsonb,                          -- the answer key; never sent to student clients before release
  points          numeric(6,2) not null default 1 check (points > 0),
  explanation     text check (explanation is null or char_length(explanation) <= 4000),
  sort_order      smallint not null,
  foreign key (quiz_id, school_id) references quizzes (id, school_id) on delete cascade,
  check ((question_type = 'ESSAY') = (correct_answer is null)),
  unique (id, school_id),
  constraint ux_quiz_question_order unique (quiz_id, sort_order) deferrable initially deferred
);
create index ix_quiz_questions_school on quiz_questions (school_id);

create table quiz_attempts (
  id                  uuid primary key default uuidv7(),
  school_id           uuid not null,
  quiz_id             uuid not null,
  student_id          uuid not null references student_profiles,
  context_type        text not null default 'ASSESSMENT' check (context_type in ('ASSESSMENT', 'PRACTICE')),
  assessment_id       uuid,
  attempt_number      smallint not null check (attempt_number >= 1),
  status              text not null default 'IN_PROGRESS' check (status in ('IN_PROGRESS', 'SUBMITTED', 'GRADED')),
  client_op_id        uuid,                       -- the start request: a retry returns this attempt
  last_op_id          uuid,                       -- the last save that was applied: a retry of it changes nothing
  shuffle_seed        int not null,               -- the order of questions and options of this attempt
  started_at          timestamptz not null,
  deadline_at         timestamptz,                -- computed by the server: min(started + limit, closes_at)
  submitted_at        timestamptz,
  auto_submitted      boolean not null default false,
  score               numeric(7,2) check (score is null or score >= 0),
  max_score           numeric(7,2),
  graded_by           uuid references users,      -- the last teacher who changed a grade; null when only the machine graded
  graded_at           timestamptz,
  foreign key (quiz_id, school_id) references quizzes (id, school_id),
  foreign key (assessment_id, school_id) references assessments (id, school_id),
  check ((status = 'IN_PROGRESS') = (submitted_at is null)),
  check (status <> 'GRADED' or (score is not null and max_score is not null)),
  check (context_type <> 'ASSESSMENT' or assessment_id is not null),
  constraint ux_quiz_attempt_number unique (quiz_id, student_id, attempt_number),
  -- std
  created_at          timestamptz not null default now(),
  updated_at          timestamptz not null default now(),
  version             int not null default 0
);
create unique index ux_quiz_attempt_in_progress on quiz_attempts (quiz_id, student_id) where status = 'IN_PROGRESS';
create unique index ux_quiz_attempt_client_op on quiz_attempts (quiz_id, student_id, client_op_id) where client_op_id is not null;
create index ix_quiz_attempts_student on quiz_attempts (student_id, school_id);
create index ix_quiz_attempts_quiz on quiz_attempts (quiz_id, status);
create index ix_quiz_attempts_assessment on quiz_attempts (assessment_id, school_id) where assessment_id is not null;
create index ix_quiz_attempts_school on quiz_attempts (school_id);
create index ix_quiz_attempts_deadline on quiz_attempts (deadline_at) where status = 'IN_PROGRESS';
create index ix_quiz_attempts_grader on quiz_attempts (graded_by) where graded_by is not null;

create table quiz_attempt_answers (
  attempt_id      uuid not null references quiz_attempts on delete cascade,
  question_id     uuid not null,
  school_id       uuid not null,
  answer          jsonb,                          -- the student's own answer, typed (QuizAnswer); null = not answered
  answered_at     timestamptz,                    -- the server's time of the last save
  is_correct      boolean,                        -- the machine's verdict; null for an essay and while ungraded
  points_awarded  numeric(6,2) check (points_awarded is null or points_awarded >= 0), -- null = waiting for a teacher
  feedback        text check (feedback is null or char_length(feedback) <= 2000),
  graded_by       uuid references users,          -- set when a teacher decided the points
  graded_at       timestamptz,
  primary key (attempt_id, question_id),
  foreign key (question_id, school_id) references quiz_questions (id, school_id)
);
create index ix_quiz_attempt_answers_question on quiz_attempt_answers (question_id, school_id);
create index ix_quiz_attempt_answers_grader on quiz_attempt_answers (graded_by) where graded_by is not null;

-- The foreign key M18a left open: an assessment of type QUIZ points at its quiz.
alter table assessments add constraint fk_assessments_quiz foreign key (quiz_id, school_id) references quizzes (id, school_id);
