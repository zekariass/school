-- M18a · grading, assessments, results, gradebook and publication, backend slice (Database_Design §4.22 "As built (M18a)").
--
-- Grading schemes with bands (country templates and each school's own), rubrics, assessments, results and their rubric scores, and
-- period grades. The assignment tables (M17) and the quiz tables (M18b) are not here: assessments.assignment_id and
-- assessments.quiz_id are plain columns whose foreign keys the slices that create those tables add.
--
-- Guarantees that live in the database, not only in the service:
--   * a scheme is a country template (school_id null, country_code and template_code set, written by the seed only) or a school's
--     own (school_id set): never both, never neither. One default per school and one default template per country.
--   * the bands of a scheme never overlap (exclusion constraint on the value range).
--   * one result per assessment and student; an absent or excused result has no score; scores are never negative.
--   * an assessment (and a period grade) is PUBLISHED exactly when it has a publication time.
--   * tenant isolation: assessments, rubrics and their scheme are linked through (id, school_id) foreign keys.

create table grading_schemes (
  id               uuid primary key default uuidv7(),
  school_id        uuid references schools,       -- null = a country template
  country_code     char(2) references countries,  -- templates only
  template_code    text,                          -- stable key of a template (the seed's upsert key)
  name             text not null,
  scheme_type      text not null check (scheme_type in ('PERCENTAGE', 'NUMERIC', 'LETTER', 'GPA', 'PASS_FAIL', 'CUSTOM')),
  max_value        numeric(7,2) not null default 100 check (max_value > 0), -- the scale of the bands: a score is scaled to it
  is_default       boolean not null default false,
  copied_from_id   uuid references grading_schemes,
  created_by       uuid references users,
  check ((school_id is null) = (country_code is not null and template_code is not null)),
  check (school_id is not null or created_by is null),
  unique (id, school_id),
  -- std
  created_at       timestamptz not null default now(),
  updated_at       timestamptz not null default now(),
  version          int not null default 0
);
create unique index ux_grading_template on grading_schemes (country_code, template_code) where school_id is null;
create unique index ux_grading_scheme_default on grading_schemes (school_id) where is_default and school_id is not null;
create unique index ux_grading_template_default on grading_schemes (country_code) where is_default and school_id is null;
create unique index ux_grading_scheme_name on grading_schemes (school_id, lower(name)) where school_id is not null;
create index ix_grading_schemes_school on grading_schemes (school_id, name, id) where school_id is not null;
create index ix_grading_schemes_copied on grading_schemes (copied_from_id) where copied_from_id is not null;
create index ix_grading_schemes_creator on grading_schemes (created_by) where created_by is not null;

create table grading_scheme_bands (
  id                uuid primary key default uuidv7(),
  grading_scheme_id uuid not null references grading_schemes on delete cascade,
  label             text not null,                -- A, B+, "Excellent"
  min_value         numeric(7,2) not null check (min_value >= 0),
  max_value         numeric(7,2) not null,
  gpa_value         numeric(4,2) check (gpa_value is null or gpa_value >= 0),
  sort_order        smallint not null,
  check (max_value >= min_value),
  constraint ux_grading_band_order unique (grading_scheme_id, sort_order),
  constraint ux_grading_band_min unique (grading_scheme_id, min_value),
  constraint ex_grading_band_no_overlap exclude using gist
    (grading_scheme_id with =, numrange(min_value, max_value, '[]') with &&)
);

create table assessment_rubrics (
  id               uuid primary key default uuidv7(),
  school_id        uuid not null references schools,
  owner_id         uuid not null references users,
  title            text not null,
  description      text,
  visibility       text not null default 'PRIVATE' check (visibility in ('PRIVATE', 'SCHOOL')),
  unique (id, school_id),
  -- std
  created_at       timestamptz not null default now(),
  updated_at       timestamptz not null default now(),
  version          int not null default 0
);
create index ix_assessment_rubrics_school on assessment_rubrics (school_id, id);
create index ix_assessment_rubrics_owner on assessment_rubrics (owner_id);

create table rubric_criteria (
  id               uuid primary key default uuidv7(),
  rubric_id        uuid not null references assessment_rubrics on delete cascade,
  title            text not null,
  description      text,
  weight           numeric(5,2) not null default 1 check (weight > 0),
  sort_order       smallint not null,
  constraint ux_rubric_criterion_order unique (rubric_id, sort_order)
);

create table rubric_levels (
  id               uuid primary key default uuidv7(),
  criterion_id     uuid not null references rubric_criteria on delete cascade,
  label            text not null,
  points           numeric(6,2) not null check (points >= 0),
  description      text,
  sort_order       smallint not null,
  constraint ux_rubric_level_order unique (criterion_id, sort_order)
);

-- Gradable record (R-15): an offline exam, a project, participation or a custom task. assignment_id (M17) and quiz_id (M18b) link
-- the online sources; their foreign keys are added by those slices.
create table assessments (
  id                  uuid primary key default uuidv7(),
  school_id           uuid not null references schools,
  class_id            uuid not null,
  subject_id          uuid,
  academic_period_id  uuid,
  assessment_type     text not null check (assessment_type in ('QUIZ', 'EXAM', 'ASSIGNMENT', 'PROJECT', 'PARTICIPATION', 'CUSTOM')),
  title               text not null,
  assignment_id       uuid,
  quiz_id             uuid,
  grading_scheme_id   uuid,
  rubric_id           uuid,
  max_score           numeric(7,2) check (max_score is null or max_score > 0),
  weight              numeric(5,2) check (weight is null or weight >= 0),   -- contribution to the period grade; null = not counted
  assessed_on         date,
  status              text not null default 'DRAFT' check (status in ('DRAFT', 'OPEN', 'GRADING', 'PUBLISHED')),
  results_published_at timestamptz,
  created_by          uuid not null references users,
  foreign key (class_id, school_id) references classes (id, school_id),
  foreign key (subject_id, school_id) references subjects (id, school_id),
  foreign key (academic_period_id, school_id) references academic_periods (id, school_id),
  foreign key (grading_scheme_id, school_id) references grading_schemes (id, school_id),
  foreign key (rubric_id, school_id) references assessment_rubrics (id, school_id),
  check ((status = 'PUBLISHED') = (results_published_at is not null)),
  check (quiz_id is null or assessment_type = 'QUIZ'),
  check (assignment_id is null or assessment_type = 'ASSIGNMENT'),
  unique (id, school_id),
  -- std
  created_at          timestamptz not null default now(),
  updated_at          timestamptz not null default now(),
  version             int not null default 0
);
create index ix_assessments_class on assessments (class_id, assessed_on desc, id desc);
create index ix_assessments_school on assessments (school_id, status);
create index ix_assessments_period on assessments (class_id, subject_id, academic_period_id);
create index ix_assessments_subject on assessments (subject_id, school_id) where subject_id is not null;
create index ix_assessments_academic_period on assessments (academic_period_id, school_id) where academic_period_id is not null;
create index ix_assessments_scheme on assessments (grading_scheme_id, school_id) where grading_scheme_id is not null;
create index ix_assessments_rubric on assessments (rubric_id, school_id) where rubric_id is not null;
create index ix_assessments_creator on assessments (created_by);
create unique index ux_assessments_quiz on assessments (quiz_id) where quiz_id is not null;
create unique index ux_assessments_assignment on assessments (assignment_id) where assignment_id is not null;

create table assessment_results (
  id                  uuid primary key default uuidv7(),
  assessment_id       uuid not null,
  student_id          uuid not null references student_profiles,
  school_id           uuid not null,
  score               numeric(7,2) check (score is null or score >= 0),
  grade_band_id       uuid references grading_scheme_bands on delete set null,
  grade_label         text,                      -- denormalized: what the family reads, whatever happens to the scheme later
  is_absent           boolean not null default false,
  is_excused          boolean not null default false,
  feedback            text,
  status              text not null default 'DRAFT' check (status in ('DRAFT', 'FINAL', 'PUBLISHED')),
  graded_by           uuid references users,
  graded_at           timestamptz,
  foreign key (assessment_id, school_id) references assessments (id, school_id) on delete cascade,
  check (not (is_absent and is_excused)),
  check (score is null or not (is_absent or is_excused)),
  constraint ux_assessment_result unique (assessment_id, student_id),
  -- std
  created_at          timestamptz not null default now(),
  updated_at          timestamptz not null default now(),
  version             int not null default 0
);
create index ix_assessment_results_student on assessment_results (student_id, school_id, status);
create index ix_assessment_results_school on assessment_results (school_id);
create index ix_assessment_results_band on assessment_results (grade_band_id) where grade_band_id is not null;
create index ix_assessment_results_grader on assessment_results (graded_by) where graded_by is not null;

create table assessment_result_rubric_scores (
  result_id        uuid not null references assessment_results on delete cascade,
  criterion_id     uuid not null references rubric_criteria,
  level_id         uuid not null references rubric_levels,
  points           numeric(6,2) not null check (points >= 0),     -- the level's points when it was chosen
  comment          text,
  primary key (result_id, criterion_id)
);
create index ix_result_rubric_scores_criterion on assessment_result_rubric_scores (criterion_id);
create index ix_result_rubric_scores_level on assessment_result_rubric_scores (level_id);

-- The report-card line of one student, subject and period (computed from the weights, never by deltas; the teacher may override).
create table period_grades (
  id                  uuid primary key default uuidv7(),
  school_id           uuid not null,
  student_id          uuid not null references student_profiles,
  class_id            uuid not null,
  subject_id          uuid not null,
  academic_period_id  uuid not null,
  computed_score      numeric(7,2),              -- a percentage, 0 to 100
  final_score         numeric(7,2) check (final_score is null or (final_score >= 0 and final_score <= 100)), -- the teacher's override
  grade_label         text,                      -- of the score that counts (the override, else the computed one)
  teacher_comment     text,
  override_reason_code text check (override_reason_code is null or override_reason_code in
                        ('CORRECTION', 'MODERATION', 'EXTRA_WORK', 'POLICY', 'OTHER')),
  overridden_by       uuid references users,
  overridden_at       timestamptz,
  computed_at         timestamptz,
  status              text not null default 'DRAFT' check (status in ('DRAFT', 'FINAL', 'PUBLISHED')),
  published_at        timestamptz,
  foreign key (class_id, school_id) references classes (id, school_id),
  foreign key (subject_id, school_id) references subjects (id, school_id),
  foreign key (academic_period_id, school_id) references academic_periods (id, school_id),
  check ((status = 'PUBLISHED') = (published_at is not null)),
  check ((final_score is null) = (override_reason_code is null)),
  constraint ux_period_grade unique (student_id, subject_id, academic_period_id, class_id),
  -- std
  created_at          timestamptz not null default now(),
  updated_at          timestamptz not null default now(),
  version             int not null default 0
);
create index ix_period_grades_class on period_grades (class_id, subject_id, academic_period_id);
create index ix_period_grades_student on period_grades (student_id, school_id, status);
create index ix_period_grades_school on period_grades (school_id);
create index ix_period_grades_subject on period_grades (subject_id, school_id);
create index ix_period_grades_period on period_grades (academic_period_id, school_id);
create index ix_period_grades_overrider on period_grades (overridden_by) where overridden_by is not null;

-- Retention (M21a, docs governance README): the marks and period grades of a student whose record in a school ended. A PLACEHOLDER
-- default (10 years, not legally reviewed, long on purpose: nothing is deleted before counsel confirms, and the purge does nothing while
-- governance.retention.enabled is off). The owning module registers the category (GradingRetention).
insert into retention_policies (scope_type, data_category, retention_days, action) values
  ('PLATFORM', 'GRADING_RECORDS', 3650, 'DELETE')
on conflict (data_category) where scope_type = 'PLATFORM' do nothing;
