-- t1 portfolio (M20) · portfolios, full: collections, formal teacher feedback with rubrics, featured work at class and school level
-- (Database_Design §4.16 "As built (M20)"; rule book: docs/Portfolio_Rules.md, P10 to P13). Objective tags need no table: they are
-- curriculum_mappings rows with target_type PORTFOLIO_ITEM (M16a port). Everything here ships switched off (the school setting
-- portfolio.full.enabled, default false).
--
-- Deviations from the design doc (also noted there):
--   * portfolio_collections: school_id, student_id, class_id (review rights, like an item's), a status workflow like an item's
--     (DRAFT to APPROVED by a teacher), visibility limited to STUDENT_TEACHER or GUARDIANS (a collection never reaches classmates:
--     there is no report path for a collection's text), soft delete (text erased, row kept as a tombstone). The design's
--     portfolio_items.collection_id is replaced by the join table portfolio_collection_items (an item may be in several collections).
--   * portfolio_collection_approvals (new): the append-only history of a collection, like portfolio_approvals.
--   * portfolio_feedback: author_id references users (teachers are users), school_id, status PUBLISHED|RETRACTED, the rubric's title and
--     the totals are snapshots; rubric_id is set null when the rubric is deleted. portfolio_feedback_scores (new) holds one chosen
--     level per criterion as a snapshot (the rubric may change or go).
--   * portfolio_items.featured_scope: CLASS or SCHOOL (meaningful while is_featured; a feature is a mark, never an audience).

-- featured work at class and school level: the existing is_featured mark gets a scope (every existing mark is a class mark)
alter table portfolio_items add column featured_scope text not null default 'CLASS' check (featured_scope in ('CLASS', 'SCHOOL'));

create table portfolio_collections (
  id               uuid primary key default uuidv7(),
  portfolio_id     uuid not null,
  school_id        uuid not null,
  student_id       uuid not null references student_profiles,
  class_id         uuid,                          -- context; drives teacher review rights
  subject_id       uuid references subjects,
  created_by       uuid not null references users, -- always the student
  title            text check (title is null or char_length(title) between 1 and 120),
  description      text check (description is null or char_length(description) <= 1000),
  collection_type  text not null default 'CUSTOM' check (collection_type in ('SUBJECT', 'PROJECT', 'LEARNING_GOAL', 'CUSTOM')),
  status           text not null default 'DRAFT'
                     check (status in ('DRAFT', 'SUBMITTED', 'CHANGES_REQUESTED', 'APPROVED', 'REJECTED', 'ARCHIVED')),
  visibility       text not null default 'GUARDIANS' check (visibility in ('STUDENT_TEACHER', 'GUARDIANS')),
  sort_order       smallint not null default 0,
  submitted_at     timestamptz,
  reviewed_by      uuid references users,
  reviewed_at      timestamptz,
  archived_by      uuid references users,
  archived_at      timestamptz,
  deleted_at       timestamptz,
  deleted_by       uuid references users,
  foreign key (portfolio_id, school_id) references portfolios (id, school_id),
  foreign key (class_id, school_id) references classes (id, school_id),
  check (deleted_at is not null or title is not null),
  unique (id, school_id),
  -- std
  created_at       timestamptz not null default now(),
  updated_at       timestamptz not null default now(),
  version          int not null default 0
);
create index ix_portfolio_collections_student on portfolio_collections (student_id, school_id, id desc) where deleted_at is null;
create index ix_portfolio_collections_portfolio on portfolio_collections (portfolio_id, school_id);
create index ix_portfolio_collections_queue on portfolio_collections (class_id, submitted_at, id)
  where status = 'SUBMITTED' and deleted_at is null;
create index ix_portfolio_collections_class_fk on portfolio_collections (class_id, school_id) where class_id is not null;
create index ix_portfolio_collections_subject on portfolio_collections (subject_id) where subject_id is not null;
create index ix_portfolio_collections_created_by on portfolio_collections (created_by);
create index ix_portfolio_collections_reviewed_by on portfolio_collections (reviewed_by) where reviewed_by is not null;
create index ix_portfolio_collections_archived_by on portfolio_collections (archived_by) where archived_by is not null;
create index ix_portfolio_collections_deleted_by on portfolio_collections (deleted_by) where deleted_by is not null;

-- the items of a collection, in the student's order (what a viewer sees of them is decided by the item's own rules)
create table portfolio_collection_items (
  collection_id    uuid not null,
  item_id          uuid not null,
  school_id        uuid not null,
  sort_order       smallint not null default 0,
  primary key (collection_id, item_id),
  foreign key (collection_id, school_id) references portfolio_collections (id, school_id),
  foreign key (item_id, school_id) references portfolio_items (id, school_id)
);
create index ix_portfolio_collection_items_item on portfolio_collection_items (item_id, school_id);

create table portfolio_collection_approvals (    -- status history of a collection (append-only)
  id               uuid primary key default uuidv7(),
  collection_id    uuid not null references portfolio_collections,
  action           text not null check (action in ('SUBMITTED', 'APPROVED', 'CHANGES_REQUESTED', 'REJECTED', 'ARCHIVED', 'UNARCHIVED',
                                                   'REOPENED', 'DELETED')),
  from_status      text,
  to_status        text,
  actor_id         uuid not null references users,
  note             text check (note is null or char_length(note) <= 500),
  created_at       timestamptz not null default now()
);
create index ix_portfolio_collection_approvals_collection on portfolio_collection_approvals (collection_id, id);
create index ix_portfolio_collection_approvals_actor on portfolio_collection_approvals (actor_id);

create function portfolio_collection_approvals_append_only() returns trigger language plpgsql as $$
begin
  -- the retention job's own transaction may delete history rows (transaction-local escape hatch); an UPDATE is always refused
  if coalesce(current_setting('school.retention_purge', true), '') = 'on' and tg_op = 'DELETE' then
    return old;
  end if;
  raise exception 'portfolio_collection_approvals is append-only';
end;
$$;
create trigger tr_portfolio_collection_approvals_append_only before update or delete on portfolio_collection_approvals
  for each row execute function portfolio_collection_approvals_append_only();

-- formal feedback of a reviewing teacher on one item, optionally scored with a rubric of the school (M18a)
create table portfolio_feedback (
  id               uuid primary key default uuidv7(),
  item_id          uuid not null,
  school_id        uuid not null,
  author_id        uuid not null references users,
  body             text check (body is null or char_length(body) between 1 and 2000),
  rubric_id        uuid,
  rubric_title     text,                          -- snapshot: the rubric may be edited or deleted later
  score            numeric(8,2),                  -- snapshot of the weighted total, null without a rubric
  max_score        numeric(8,2),
  status           text not null default 'PUBLISHED' check (status in ('PUBLISHED', 'RETRACTED')),
  edited_at        timestamptz,
  retracted_at     timestamptz,
  foreign key (item_id, school_id) references portfolio_items (id, school_id),
  foreign key (rubric_id, school_id) references assessment_rubrics (id, school_id) on delete set null (rubric_id),
  check (status = 'RETRACTED' or body is not null or rubric_id is not null or rubric_title is not null),
  check ((score is null) = (max_score is null)),
  -- std
  created_at       timestamptz not null default now(),
  updated_at       timestamptz not null default now(),
  version          int not null default 0
);
create index ix_portfolio_feedback_item on portfolio_feedback (item_id, id);
create index ix_portfolio_feedback_school on portfolio_feedback (school_id);
create index ix_portfolio_feedback_author on portfolio_feedback (author_id);
create index ix_portfolio_feedback_rubric on portfolio_feedback (rubric_id, school_id) where rubric_id is not null;

create table portfolio_feedback_scores (         -- one chosen level per criterion, as it was when chosen
  feedback_id      uuid not null references portfolio_feedback on delete cascade,
  criterion_id     uuid not null,                 -- no foreign key: a snapshot
  level_id         uuid not null,
  criterion_title  text not null,
  level_label      text not null,
  weight           numeric(5,2) not null check (weight > 0),
  points           numeric(6,2) not null check (points >= 0),
  max_points       numeric(6,2) not null check (max_points >= 0),
  comment          text check (comment is null or char_length(comment) <= 500),
  sort_order       smallint not null,
  primary key (feedback_id, criterion_id)
);
