-- M17c · assignments: group work and individual deadlines (extensions), backend slice (Database_Design §4.22, "As built (M17c)").
--
-- Group work: a teacher forms groups of the class's students for one assignment; a group hands in ONE shared piece of work (a
-- submission owned by the group), any member may contribute (the contributions are recorded: which member, which action, when),
-- the teacher gives one feedback and one mark for the group with an optional adjustment per member.
-- Extensions: a new due date (and last day for late work) for ONE student, or for ONE group of a group assignment, with a reason
-- code only the teacher reads. Every reader of "the deadline of this student" asks the SQL functions at the end of this file.
--
-- Deviations from the plain M17a model:
--   * assignment_submissions.student_id becomes nullable and gains group_id: a submission belongs to a student OR to a group.
--   * Nothing here is append-only by trigger: the two history tables are written only by the services (and the audit log, which is
--     append-only, records every change as ids and counts), and a person's rows leave them on an erasure request (M21a hook).
--   * No name, free text or reason is stored in a history row: a group's label (at most 40 characters) lives only on the group,
--     a reason is a code.

alter table assignments add column group_work boolean not null default false;

-- --- groups ----------------------------------------------------------------------------------------------------------------

create table assignment_groups (
  id            uuid primary key default uuidv7(),
  assignment_id uuid not null,
  school_id     uuid not null,
  name          text not null check (char_length(name) between 1 and 40),   -- a label such as "Team 1"
  created_by    uuid not null references users,
  foreign key (assignment_id, school_id) references assignments (id, school_id) on delete cascade,
  unique (id, assignment_id, school_id),
  -- std
  created_at    timestamptz not null default now(),
  updated_at    timestamptz not null default now(),
  version       int not null default 0
);
create unique index ux_assignment_groups_name on assignment_groups (assignment_id, lower(name));

create table assignment_group_members (
  group_id      uuid not null,
  assignment_id uuid not null,
  school_id     uuid not null,
  student_id    uuid not null references student_profiles,
  added_by      uuid references users,
  added_at      timestamptz not null default now(),
  primary key (group_id, student_id),
  unique (assignment_id, student_id),                       -- one group per student per assignment
  foreign key (group_id, assignment_id, school_id) references assignment_groups (id, assignment_id, school_id) on delete cascade
);
create index ix_assignment_group_members_student on assignment_group_members (student_id);

-- Who was added to and removed from a group, and when (the groups can change after the first hand-in: only the teacher does it, and it is kept).
create table assignment_group_history (
  id             uuid primary key default uuidv7(),
  assignment_id  uuid not null,
  school_id      uuid not null,
  group_id       uuid not null,                              -- no foreign key: the group may be deleted later
  student_id     uuid references student_profiles,           -- null for an action on the group itself
  action         text not null check (action in ('GROUP_CREATED', 'GROUP_RENAMED', 'GROUP_DELETED', 'MEMBER_ADDED', 'MEMBER_REMOVED')),
  after_hand_in  boolean not null default false,             -- the group already had a hand-in when this happened
  actor_id       uuid references users,
  at             timestamptz not null default now(),
  foreign key (assignment_id, school_id) references assignments (id, school_id) on delete cascade
);
create index ix_assignment_group_history_assignment on assignment_group_history (assignment_id, id);
create index ix_assignment_group_history_student on assignment_group_history (student_id) where student_id is not null;

-- --- the shared hand-in ----------------------------------------------------------------------------------------------------

alter table assignment_submissions alter column student_id drop not null;
alter table assignment_submissions add column group_id uuid;
alter table assignment_submissions add foreign key (group_id, assignment_id, school_id)
  references assignment_groups (id, assignment_id, school_id);
alter table assignment_submissions add constraint submission_owner_check check ((student_id is null) <> (group_id is null));
alter table assignment_submissions add constraint submission_group_attempt_key unique (assignment_id, group_id, attempt_number);
create unique index ux_submission_group_client_op on assignment_submissions (assignment_id, group_id, client_op_id)
  where client_op_id is not null and group_id is not null;
create index ix_submissions_group on assignment_submissions (group_id) where group_id is not null;

-- Who contributed which version of a group's hand-in. student_id is the member the action counts for (on_behalf: a guardian acted for them).
create table submission_contributions (
  id            uuid primary key default uuidv7(),
  submission_id uuid not null,
  school_id     uuid not null,
  student_id    uuid not null references student_profiles,
  on_behalf     boolean not null default false,
  action        text not null check (action in ('CREATE', 'EDIT', 'SUBMIT')),
  version       int not null,                                -- the submission's version after the action
  at            timestamptz not null default now(),
  foreign key (submission_id, school_id) references assignment_submissions (id, school_id) on delete cascade
);
create index ix_submission_contributions_submission on submission_contributions (submission_id, at, id);
create index ix_submission_contributions_student on submission_contributions (student_id);

-- --- one mark for the group, adjustable per member ---------------------------------------------------------------------------
-- Marks are plain numbers: the scale (the maximum) belongs to the gradebook link of M18, which receives one result per student
-- through the assignments.AssignmentMarks port. Students and guardians never read them from here.

create table assignment_group_marks (
  group_id      uuid primary key,
  assignment_id uuid not null,
  school_id     uuid not null,
  score         numeric(7, 2) not null check (score >= 0),
  marked_by     uuid not null references users,
  marked_at     timestamptz not null default now(),
  foreign key (group_id, assignment_id, school_id) references assignment_groups (id, assignment_id, school_id) on delete cascade
);

create table assignment_group_mark_adjustments (
  group_id      uuid not null references assignment_group_marks (group_id) on delete cascade,
  student_id    uuid not null references student_profiles,
  score         numeric(7, 2) not null check (score >= 0),
  primary key (group_id, student_id),
  foreign key (group_id, student_id) references assignment_group_members (group_id, student_id) on delete cascade
);

-- --- extensions --------------------------------------------------------------------------------------------------------------

create table assignment_extensions (
  id                   uuid primary key default uuidv7(),
  assignment_id        uuid not null,
  school_id            uuid not null,
  student_id           uuid references student_profiles,
  group_id             uuid,
  due_at               timestamptz not null,
  late_until           timestamptz,
  reason_code          text not null check (reason_code in ('ILLNESS', 'ABSENCE', 'SUPPORT_NEEDS', 'TECHNICAL_PROBLEM', 'OTHER')),
  set_by               uuid not null references users,
  due_soon_notified_at timestamptz,
  foreign key (assignment_id, school_id) references assignments (id, school_id) on delete cascade,
  foreign key (group_id, assignment_id, school_id) references assignment_groups (id, assignment_id, school_id) on delete cascade,
  check ((student_id is null) <> (group_id is null)),
  check (late_until is null or late_until > due_at),
  unique (id, school_id),
  -- std
  created_at           timestamptz not null default now(),
  updated_at           timestamptz not null default now(),
  version              int not null default 0
);
create unique index ux_assignment_extension_student on assignment_extensions (assignment_id, student_id) where student_id is not null;
create unique index ux_assignment_extension_group on assignment_extensions (assignment_id, group_id) where group_id is not null;
create index ix_assignment_extension_due_soon on assignment_extensions (due_at) where due_soon_notified_at is null;

create table assignment_extension_history (
  id             uuid primary key default uuidv7(),
  assignment_id  uuid not null,
  school_id      uuid not null,
  student_id     uuid references student_profiles,
  group_id       uuid,                                        -- no foreign key: the group may be deleted later
  action         text not null check (action in ('SET', 'CHANGED', 'REMOVED')),
  old_due_at     timestamptz,
  new_due_at     timestamptz,
  old_late_until timestamptz,
  new_late_until timestamptz,
  reason_code    text,
  actor_id       uuid references users,
  at             timestamptz not null default now(),
  check ((student_id is null) <> (group_id is null)),
  foreign key (assignment_id, school_id) references assignments (id, school_id) on delete cascade
);
create index ix_assignment_extension_history_assignment on assignment_extension_history (assignment_id, id);
create index ix_assignment_extension_history_student on assignment_extension_history (student_id) where student_id is not null;

-- --- the effective deadline: ONE definition, used by every reader --------------------------------------------------------------
-- The late rule at a hand-in, the "due" state a student sees, the calendar source, the reminders, the guardian view and the
-- notifications all ask these functions (directly in SQL or through assignments.application.EffectiveDeadlines); no reader
-- computes a deadline of its own.
--   * Group assignment: the extension is the group's (an extension of a single member is refused by the service); other
--     assignments: the student's own.
--   * An extension can only widen: the due date is the later of the assignment's and the extension's, the last day for late work
--     the later of the assignment's and the extension's (open-ended late work stays open-ended; an extension without a last day
--     keeps the assignment's).

create function assignment_group_of(p_assignment uuid, p_student uuid) returns uuid
language sql stable as $$
  select gm.group_id from assignment_group_members gm where gm.assignment_id = p_assignment and gm.student_id = p_student
$$;

create function assignment_extension_id(p_assignment uuid, p_student uuid) returns uuid
language sql stable as $$
  select x.id
  from assignment_extensions x join assignments a on a.id = x.assignment_id
  where x.assignment_id = p_assignment
    and ((not a.group_work and x.student_id = p_student)
      or (a.group_work and x.group_id = assignment_group_of(p_assignment, p_student)))
  limit 1
$$;

-- The deadline given an extension (null: none), the formula itself.
create function assignment_due_with(p_assignment uuid, p_extension uuid) returns timestamptz
language sql stable as $$
  select case when x.id is null or a.due_at is null then a.due_at else greatest(a.due_at, x.due_at) end
  from assignments a left join assignment_extensions x on x.id = p_extension
  where a.id = p_assignment
$$;

create function assignment_late_until_with(p_assignment uuid, p_extension uuid) returns timestamptz
language sql stable as $$
  select case when x.id is null or not a.allow_late then a.late_until
              when a.late_until is null then null
              else greatest(a.late_until, coalesce(x.late_until, a.late_until)) end
  from assignments a left join assignment_extensions x on x.id = p_extension
  where a.id = p_assignment
$$;

create function assignment_effective_due(p_assignment uuid, p_student uuid) returns timestamptz
language sql stable as $$
  select assignment_due_with(p_assignment, assignment_extension_id(p_assignment, p_student))
$$;

create function assignment_effective_late_until(p_assignment uuid, p_student uuid) returns timestamptz
language sql stable as $$
  select assignment_late_until_with(p_assignment, assignment_extension_id(p_assignment, p_student))
$$;
