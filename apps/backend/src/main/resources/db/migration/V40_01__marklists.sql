-- M40 · assessment plans, marklists, period results, ranking and amendments, backend slice (Database_Design §4.32 "As built (M40)").
--
-- Extends the grading tables of M18a: a plan says what counts in a subject's period grade, a marklist finalizes and publishes the marks
-- of one subject, period results carry the per-student totals and the rank, and an amendment is the only way to change a published
-- result (a reason and a second person).
--
-- Guarantees that live in the database, not only in the service:
--   * one plan and one marklist per class, subject and period; a plan is LOCKED exactly when it has a lock time;
--   * a marklist is PUBLISHED exactly when it has a publication time, and its approver is never its submitter;
--   * an amendment request is decided by somebody other than its requester, and result_amendments is append-only (UPDATE and DELETE
--     are refused; only a retention job's own transaction may delete, as for the other ledgers);
--   * tenant isolation: plans, components, marklists and their links are tied together through (id, school_id) foreign keys.

-- The rounding rule of a scheme: how many decimals a computed score keeps and how it is rounded (the default is what M18a did).
alter table grading_schemes
  add column rounding_places smallint not null default 2 check (rounding_places between 0 and 2),
  add column rounding_mode   text not null default 'HALF_UP' check (rounding_mode in ('HALF_UP', 'HALF_EVEN', 'CEILING', 'FLOOR'));

-- The plan of a subject in a class and period: weighted components (a plan is ACTIVE only when its weights add up to 100, a service
-- rule; LOCKED when the first result of one of its assessments is entered).
create table assessment_plans (
  id                 uuid primary key default uuidv7(),
  school_id          uuid not null references schools,
  class_id           uuid not null,
  subject_id         uuid not null,
  academic_period_id uuid not null,
  grading_scheme_id  uuid,                         -- the scheme whose labels and rounding apply; null = the school's default
  status             text not null default 'DRAFT' check (status in ('DRAFT', 'ACTIVE', 'LOCKED')),
  locked_at          timestamptz,
  created_by         uuid not null references users,
  foreign key (class_id, school_id) references classes (id, school_id),
  foreign key (subject_id, school_id) references subjects (id, school_id),
  foreign key (academic_period_id, school_id) references academic_periods (id, school_id),
  foreign key (grading_scheme_id, school_id) references grading_schemes (id, school_id),
  check ((status = 'LOCKED') = (locked_at is not null)),
  constraint ux_assessment_plan_group unique (class_id, subject_id, academic_period_id),
  unique (id, school_id),
  -- std
  created_at         timestamptz not null default now(),
  updated_at         timestamptz not null default now(),
  version            int not null default 0
);
create index ix_assessment_plans_school on assessment_plans (school_id, status);
create index ix_assessment_plans_subject on assessment_plans (subject_id, school_id);
create index ix_assessment_plans_period on assessment_plans (academic_period_id, school_id);
create index ix_assessment_plans_scheme on assessment_plans (grading_scheme_id, school_id) where grading_scheme_id is not null;
create index ix_assessment_plans_creator on assessment_plans (created_by);

create table assessment_plan_components (
  id             uuid primary key default uuidv7(),
  plan_id        uuid not null,
  school_id      uuid not null,
  name           text not null,
  component_type text not null check (component_type in ('QUIZ', 'TEST', 'ASSIGNMENT', 'MIDTERM', 'FINAL', 'PROJECT', 'PARTICIPATION', 'CUSTOM')),
  weight_pct     numeric(5,2) not null check (weight_pct > 0 and weight_pct <= 100),
  max_score      numeric(7,2) not null check (max_score > 0),
  drop_lowest_n  smallint not null default 0 check (drop_lowest_n between 0 and 10),
  sort_order     smallint not null default 0,
  foreign key (plan_id, school_id) references assessment_plans (id, school_id) on delete cascade,
  unique (id, school_id),
  -- std
  created_at     timestamptz not null default now(),
  updated_at     timestamptz not null default now(),
  version        int not null default 0
);
create index ix_plan_components_plan on assessment_plan_components (plan_id, sort_order, id);
create index ix_plan_components_school on assessment_plan_components (school_id);

-- An assessment that belongs to a component feeds the plan's computation; one without a component does not count toward a plan.
alter table assessments add column assessment_plan_component_id uuid;
alter table assessments add foreign key (assessment_plan_component_id, school_id) references assessment_plan_components (id, school_id);
create index ix_assessments_component on assessments (assessment_plan_component_id, school_id) where assessment_plan_component_id is not null;

-- The finalizing workflow of one subject's marks in a class and period.
create table subject_marklists (
  id                 uuid primary key default uuidv7(),
  school_id          uuid not null references schools,
  class_id           uuid not null,
  subject_id         uuid not null,
  academic_period_id uuid not null,
  assessment_plan_id uuid not null,
  status             text not null default 'DRAFT' check (status in ('DRAFT', 'SUBMITTED', 'APPROVED', 'PUBLISHED', 'REOPENED')),
  submitted_by       uuid references users,
  submitted_at       timestamptz,
  approved_by        uuid references users,
  approved_at        timestamptz,
  published_by       uuid references users,
  published_at       timestamptz,
  reopen_reason_code text check (reopen_reason_code is null or reopen_reason_code in ('CORRECTION', 'INCOMPLETE', 'ENTERED_IN_ERROR', 'OTHER')),
  foreign key (class_id, school_id) references classes (id, school_id),
  foreign key (subject_id, school_id) references subjects (id, school_id),
  foreign key (academic_period_id, school_id) references academic_periods (id, school_id),
  foreign key (assessment_plan_id, school_id) references assessment_plans (id, school_id),
  check ((status = 'PUBLISHED') = (published_at is not null)),
  check (approved_by is null or submitted_by is null or approved_by <> submitted_by),
  constraint ux_subject_marklist_group unique (class_id, subject_id, academic_period_id),
  constraint ux_subject_marklist_plan unique (assessment_plan_id),
  unique (id, school_id),
  -- std
  created_at         timestamptz not null default now(),
  updated_at         timestamptz not null default now(),
  version            int not null default 0
);
create index ix_subject_marklists_school on subject_marklists (school_id, status);
create index ix_subject_marklists_subject on subject_marklists (subject_id, school_id);
create index ix_subject_marklists_period on subject_marklists (academic_period_id, school_id);
create index ix_subject_marklists_submitter on subject_marklists (submitted_by) where submitted_by is not null;
create index ix_subject_marklists_approver on subject_marklists (approved_by) where approved_by is not null;
create index ix_subject_marklists_publisher on subject_marklists (published_by) where published_by is not null;

alter table period_grades add column marklist_id uuid;
alter table period_grades add foreign key (marklist_id, school_id) references subject_marklists (id, school_id);
create index ix_period_grades_marklist on period_grades (marklist_id, school_id) where marklist_id is not null;

-- Per student and period, across subjects (computed from the period grades, never by deltas). Rank: competition ranking (1, 2, 2, 4),
-- null unless the school's rank visibility allows it and the student qualifies (grading.rank.requires_all_subjects).
create table period_results (
  id                 uuid primary key default uuidv7(),
  school_id          uuid not null references schools,
  student_id         uuid not null references student_profiles,
  class_id           uuid not null,
  academic_period_id uuid not null,
  total_score        numeric(8,2),
  average_score      numeric(6,2),
  subjects_counted   smallint,
  grade_label        text,
  class_rank         int check (class_rank is null or class_rank > 0),
  class_size         int check (class_size is null or class_size > 0),
  grade_rank         int check (grade_rank is null or grade_rank > 0),
  grade_size         int check (grade_size is null or grade_size > 0),
  conduct_label      text check (conduct_label is null or char_length(conduct_label) <= 40),
  promotion_decision text not null default 'NONE' check (promotion_decision in ('NONE', 'PROMOTED', 'REPEAT', 'CONDITIONAL')),
  homeroom_comment   text check (homeroom_comment is null or char_length(homeroom_comment) <= 1000),
  status             text not null default 'DRAFT' check (status in ('DRAFT', 'FINAL', 'PUBLISHED')),
  computed_at        timestamptz,
  published_at       timestamptz,
  foreign key (class_id, school_id) references classes (id, school_id),
  foreign key (academic_period_id, school_id) references academic_periods (id, school_id),
  check ((status = 'PUBLISHED') = (published_at is not null)),
  check ((class_rank is null) = (class_size is null)),
  check ((grade_rank is null) = (grade_size is null)),
  check (class_rank is null or class_rank <= class_size),
  check (grade_rank is null or grade_rank <= grade_size),
  constraint ux_period_result unique (student_id, class_id, academic_period_id),
  -- std
  created_at         timestamptz not null default now(),
  updated_at         timestamptz not null default now(),
  version            int not null default 0
);
create index ix_period_results_class on period_results (class_id, academic_period_id, status);
create index ix_period_results_student on period_results (student_id, school_id, status);
create index ix_period_results_school on period_results (school_id);
create index ix_period_results_period on period_results (academic_period_id, school_id);

-- A proposed change of a published result: decided by a different person (the DB refuses the same person); on approval the change is
-- applied and an append-only amendment is written. The note is the requester's own words (children's data: never in audit or events).
create table result_amendment_requests (
  id                 uuid primary key default uuidv7(),
  school_id          uuid not null references schools,
  marklist_id        uuid not null,
  student_id         uuid not null references student_profiles,
  target_type        text not null check (target_type in ('RESULT', 'PERIOD_GRADE')),
  assessment_id      uuid,
  period_grade_id    uuid references period_grades on delete cascade,
  new_score          numeric(7,2) not null check (new_score >= 0),
  reason_code        text not null check (reason_code in ('MARKING_ERROR', 'RECHECK', 'ENTRY_ERROR', 'APPEAL', 'OTHER')),
  note               text check (note is null or char_length(note) <= 300),
  status             text not null default 'PENDING' check (status in ('PENDING', 'APPROVED', 'REJECTED')),
  requested_by       uuid not null references users,
  requested_at       timestamptz not null default now(),
  decided_by         uuid references users,
  decided_at         timestamptz,
  foreign key (marklist_id, school_id) references subject_marklists (id, school_id),
  foreign key (assessment_id, school_id) references assessments (id, school_id),
  check ((target_type = 'RESULT') = (assessment_id is not null)),
  check ((target_type = 'PERIOD_GRADE') = (period_grade_id is not null)),
  check ((status = 'PENDING') = (decided_by is null and decided_at is null)),
  check (decided_by is null or decided_by <> requested_by)
);
create index ix_amendment_requests_marklist on result_amendment_requests (marklist_id, status, id);
create index ix_amendment_requests_student on result_amendment_requests (student_id, school_id);
create index ix_amendment_requests_school on result_amendment_requests (school_id);
create index ix_amendment_requests_assessment on result_amendment_requests (assessment_id, school_id) where assessment_id is not null;
create index ix_amendment_requests_period_grade on result_amendment_requests (period_grade_id) where period_grade_id is not null;
create index ix_amendment_requests_requester on result_amendment_requests (requested_by);
create index ix_amendment_requests_decider on result_amendment_requests (decided_by) where decided_by is not null;
create unique index ux_amendment_pending_result on result_amendment_requests (assessment_id, student_id) where status = 'PENDING' and target_type = 'RESULT';
create unique index ux_amendment_pending_period on result_amendment_requests (period_grade_id) where status = 'PENDING' and target_type = 'PERIOD_GRADE';

-- The ledger of applied amendments (append-only). It points at the result and the period grade by id only, without a foreign key, so
-- that erasing a student's marks never has to touch it; what the platform must keep to show a published result was changed lawfully
-- is kept until the school's retention period for grading records has passed (GradingRetention, in its own transaction).
create table result_amendments (
  id                   uuid primary key default uuidv7(),
  school_id            uuid not null references schools,
  marklist_id          uuid not null,
  student_id           uuid not null references student_profiles,
  request_id           uuid not null,
  target_type          text not null check (target_type in ('RESULT', 'PERIOD_GRADE')),
  assessment_id         uuid,
  assessment_result_id uuid,
  period_grade_id      uuid,
  old_score            numeric(7,2),
  new_score            numeric(7,2),
  old_label            text,
  new_label            text,
  reason_code          text not null,
  note                 text,
  amended_by           uuid not null references users,
  approved_by          uuid not null references users,
  amended_at           timestamptz not null default now(),
  foreign key (marklist_id, school_id) references subject_marklists (id, school_id),
  check (num_nonnulls(assessment_result_id, period_grade_id) = 1),
  check (amended_by <> approved_by)
);
create index ix_result_amendments_marklist on result_amendments (marklist_id, amended_at, id);
create index ix_result_amendments_student on result_amendments (student_id, school_id);
create index ix_result_amendments_school on result_amendments (school_id);
create index ix_result_amendments_amender on result_amendments (amended_by);
create index ix_result_amendments_approver on result_amendments (approved_by);

create function result_amendments_append_only() returns trigger language plpgsql as $$
begin
  if coalesce(current_setting('school.retention_purge', true), '') = 'on' and tg_op = 'DELETE' then
    return old;
  end if;
  raise exception 'result_amendments is append-only';
end;
$$;
create trigger tr_result_amendments_append_only before update or delete on result_amendments
  for each row execute function result_amendments_append_only();
