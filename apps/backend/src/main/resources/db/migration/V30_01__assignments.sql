-- M17a · assignments and submissions, backend slice (Database_Design §4.22, assignments part; "As built (M17a)" there).
--
-- Work a teacher sets for a class (assignments, their files, an optional subset of students) and what students hand in
-- (submissions with text and files). The assessment, grading and quiz tables of §4.22 belong to M18; the curriculum tags to M16a.
--
-- Deviations from the DDL (also noted in Database_Design):
--   * school_id is NOT NULL and every reference to a school-owned row is a composite foreign key (class, subject, academic
--     period, assignment), so a row can never point into another tenant.
--   * assignment_attachments has no library_resource_id: the digital library (M19) does not exist yet; it adds the column.
--     A file belongs to one assignment (unique media_id), like portfolio_attachments.
--   * assignments gets published_at, closed_at and due_soon_notified_at (the job that sends ASSIGNMENT_DUE_SOON writes it once);
--     assignment_submissions gets created_by (who started the attempt: the student or a helping guardian), returned_by and
--     marked_by. submitted_by is set when the attempt is submitted.
--   * Idempotency: a submission attempt is created once per (assignment, student, client_op_id); a retry finds the same row.
--   * Statuses and lengths are CHECKed. Nothing here is append-only.

create table assignments (
  id                  uuid primary key default uuidv7(),
  scope_type          text not null default 'CLASS' check (scope_type = 'CLASS'),
  school_id           uuid not null references schools,
  class_id            uuid not null,
  subject_id          uuid,
  academic_period_id  uuid,
  created_by          uuid not null references users,
  assignment_type     text not null check (assignment_type in ('HOMEWORK', 'CLASSWORK', 'PROJECT', 'REVISION', 'OTHER')),
  title               text not null check (char_length(title) between 1 and 200),
  instructions        text check (instructions is null or char_length(instructions) <= 8000),
  submission_types    text[] not null default '{TEXT,PHOTO,FILE}'
                        check (cardinality(submission_types) between 1 and 3 and submission_types <@ array['TEXT', 'PHOTO', 'FILE']),
  publish_at          timestamptz,
  due_at              timestamptz,
  allow_late          boolean not null default true,
  late_until          timestamptz,
  max_attempts        smallint not null default 1 check (max_attempts between 1 and 10),
  assigned_to_all     boolean not null default true,
  status              text not null default 'DRAFT' check (status in ('DRAFT', 'SCHEDULED', 'PUBLISHED', 'CLOSED', 'ARCHIVED')),
  published_at        timestamptz,
  closed_at           timestamptz,
  due_soon_notified_at timestamptz,
  foreign key (class_id, school_id) references classes (id, school_id),
  foreign key (subject_id, school_id) references subjects (id, school_id),
  foreign key (academic_period_id, school_id) references academic_periods (id, school_id),
  check (late_until is null or (due_at is not null and late_until > due_at)),
  check (status <> 'SCHEDULED' or publish_at is not null),
  check (status in ('DRAFT', 'SCHEDULED') or published_at is not null),
  unique (id, school_id),
  -- std
  created_at          timestamptz not null default now(),
  updated_at          timestamptz not null default now(),
  version             int not null default 0
);
create index ix_assignments_class on assignments (class_id, status, due_at, id);
create index ix_assignments_school_due on assignments (school_id, due_at) where status in ('PUBLISHED', 'CLOSED');
create index ix_assignments_scheduled on assignments (publish_at) where status = 'SCHEDULED';
create index ix_assignments_due_soon on assignments (due_at) where status = 'PUBLISHED' and due_soon_notified_at is null;
create index ix_assignments_created_by on assignments (created_by);
create index ix_assignments_subject on assignments (subject_id) where subject_id is not null;

create table assignment_attachments (
  assignment_id   uuid not null,
  school_id       uuid not null,
  media_id        uuid not null references media,
  sort_order      smallint not null default 0,
  primary key (assignment_id, media_id),
  unique (media_id),                               -- a file belongs to one assignment
  foreign key (assignment_id, school_id) references assignments (id, school_id) on delete cascade
);

-- The subset of students an assignment goes to (assigned_to_all = false); differentiation.
create table assignment_targets (
  assignment_id   uuid not null,
  student_id      uuid not null references student_profiles,
  school_id       uuid not null,
  primary key (assignment_id, student_id),
  foreign key (assignment_id, school_id) references assignments (id, school_id) on delete cascade
);
create index ix_assignment_targets_student on assignment_targets (student_id);

create table assignment_submissions (
  id                  uuid primary key default uuidv7(),
  assignment_id       uuid not null,
  school_id           uuid not null,
  student_id          uuid not null references student_profiles,
  attempt_number      smallint not null default 1 check (attempt_number >= 1),
  status              text not null default 'DRAFT'
                        check (status in ('DRAFT', 'SUBMITTED', 'RETURNED', 'RESUBMIT_REQUESTED', 'EXCUSED', 'MISSING')),
  is_late             boolean not null default false,
  text_content        text check (text_content is null or char_length(text_content) <= 20000),
  created_by          uuid references users,       -- who started the attempt: the student, or a guardian helping a young child
  submitted_by        uuid references users,       -- who handed it in (the same two)
  submitted_at        timestamptz,
  returned_at         timestamptz,
  returned_by         uuid references users,
  feedback            text check (feedback is null or char_length(feedback) <= 8000),
  marked_by           uuid references users,       -- EXCUSED and MISSING are marked by a teacher
  client_op_id        uuid,
  foreign key (assignment_id, school_id) references assignments (id, school_id),
  unique (assignment_id, student_id, attempt_number),
  unique (id, school_id),
  check (status not in ('SUBMITTED', 'RETURNED', 'RESUBMIT_REQUESTED') or submitted_at is not null),
  check (status not in ('RETURNED', 'RESUBMIT_REQUESTED') or returned_at is not null),
  check (status not in ('EXCUSED', 'MISSING') or marked_by is not null),
  -- std
  created_at          timestamptz not null default now(),
  updated_at          timestamptz not null default now(),
  version             int not null default 0
);
create unique index ux_submission_client_op on assignment_submissions (assignment_id, student_id, client_op_id) where client_op_id is not null;
create index ix_submissions_student on assignment_submissions (student_id, assignment_id);
create index ix_submissions_assignment on assignment_submissions (assignment_id, status);

create table submission_attachments (
  submission_id   uuid not null,
  school_id       uuid not null,
  media_id        uuid not null references media,
  sort_order      smallint not null default 0,
  primary key (submission_id, media_id),
  unique (media_id),                               -- a file belongs to one submission
  foreign key (submission_id, school_id) references assignment_submissions (id, school_id) on delete cascade
);

-- Retention (M21a checklist): what children handed in goes after a long placeholder period once its assignment is CLOSED or
-- ARCHIVED. Pending counsel (U-10); the purge does nothing while governance.retention.enabled is off.
insert into retention_policies (scope_type, data_category, retention_days, action) values
  ('PLATFORM', 'ASSIGNMENT_SUBMISSIONS', 1095, 'DELETE')
on conflict do nothing;
