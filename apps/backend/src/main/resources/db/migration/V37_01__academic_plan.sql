-- M37b · the annual academic plan, backend slice (Database_Design §4.30 "As built (M37b)").
--
-- A plan is the school's (or one campus's) dates for an academic year: term dates, exam windows, holidays, activities, deadlines,
-- meetings and training days. Publishing a plan makes calendar events from its items through the calendar module's own port
-- (calendar.ManagedCalendarEvents: all-day events in the school's zone); the plan stays the source and academic_plan_items.event_id
-- is the link. An event made this way carries events.managed_by, and the calendar API refuses to change or delete it directly
-- (409 event.managed_elsewhere): a change is made in the plan, which updates or removes the event.
--
-- The plan tables hold institutional dates and titles and the ids of the people who acted (created_by, published_by); no
-- child's or guardian's data.

alter table events add column managed_by text check (managed_by is null or char_length(managed_by) between 1 and 40);
create index ix_events_managed on events (managed_by) where managed_by is not null;

create table academic_plans (
  id               uuid primary key default uuidv7(),
  school_id        uuid not null references schools,
  campus_id        uuid,
  academic_year_id uuid not null,
  name             text not null check (char_length(name) between 1 and 200),
  status           text not null default 'DRAFT' check (status in ('DRAFT', 'PUBLISHED', 'ARCHIVED')),
  notify_on_publish boolean not null default false,   -- tell the school's guardians and staff (generic text) when the plan is first published
  created_by       uuid not null references users,
  published_by     uuid references users,
  published_at     timestamptz,
  foreign key (campus_id, school_id) references campuses (id, school_id),
  foreign key (academic_year_id, school_id) references academic_years (id, school_id),
  unique (id, school_id),
  check (status <> 'PUBLISHED' or (published_at is not null and published_by is not null)),
  -- std
  created_at       timestamptz not null default now(),
  updated_at       timestamptz not null default now(),
  version          int not null default 0
);
create index ix_academic_plans_school on academic_plans (school_id, academic_year_id, created_at, id);
-- one PUBLISHED plan per school, academic year and campus (a school-wide plan has no campus)
create unique index ux_academic_plan_one_published on academic_plans
  (school_id, academic_year_id, coalesce(campus_id, '00000000-0000-0000-0000-000000000000')) where status = 'PUBLISHED';

create table academic_plan_items (
  id               uuid primary key default uuidv7(),
  plan_id          uuid not null,
  school_id        uuid not null,
  item_type        text not null check (item_type in ('TERM_START', 'TERM_END', 'EXAM_WINDOW', 'HOLIDAY', 'ACTIVITY', 'DEADLINE', 'MEETING', 'TRAINING')),
  title            text not null check (char_length(title) between 1 and 200),
  description      text check (description is null or char_length(description) <= 2000),
  starts_on        date not null,                     -- Gregorian dates in the school's (campus's) zone, inclusive
  ends_on          date not null,
  academic_period_id uuid,
  grade_level_id   uuid,
  event_id         uuid,                              -- the calendar event published from this item (R-17); null while the plan is a DRAFT
  check (ends_on >= starts_on),
  foreign key (plan_id, school_id) references academic_plans (id, school_id) on delete cascade,
  foreign key (academic_period_id, school_id) references academic_periods (id, school_id),
  foreign key (grade_level_id, school_id) references grade_levels (id, school_id),
  foreign key (event_id, school_id) references events (id, school_id),
  unique (id, school_id),
  -- std
  created_at       timestamptz not null default now(),
  updated_at       timestamptz not null default now(),
  version          int not null default 0
);
create index ix_academic_plan_items_plan on academic_plan_items (plan_id, starts_on, id);
create index ix_academic_plan_items_event on academic_plan_items (event_id) where event_id is not null;
