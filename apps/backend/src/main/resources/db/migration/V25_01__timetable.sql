-- M37a · timetable, backend slice (Database_Design §4.30 "As built (M37a)").
--
-- Bell schedules and periods, rooms, subject period requirements, timetable versions, entries, the teachers of an entry and
-- the per-date overrides. The academic plan tables (academic_plans, academic_plan_items) are M37b; the two changes to existing
-- tables (attendance_sessions.timetable_entry_id, classes.home_room_id) are the attendance link and a later slice.
--
-- Guarantees that live in the database, not only in the service:
--   * clash-freedom per version: a class, a teacher and a room are in one place per weekday and period (three unique
--     indexes; NULL rooms never clash). The teacher index sits on timetable_entry_teachers, whose weekday, period and version
--     are copied from the entry through a composite foreign key with ON UPDATE CASCADE, so they can never disagree with it.
--   * a version that is not a DRAFT is immutable: entries and their teachers refuse insert, update and delete, the version
--     itself changes only its status (PUBLISHED to SUPERSEDED or ARCHIVED) and its effective_to, a non-DRAFT version cannot be
--     deleted, and the periods of a bell schedule that a non-DRAFT version uses are frozen.
--   * one PUBLISHED version per school, academic year and campus.

create table bell_schedules (
  id               uuid primary key default uuidv7(),
  school_id        uuid not null references schools,
  campus_id        uuid,
  academic_year_id uuid,
  name             text not null,
  is_default       boolean not null default false,
  status           text not null default 'ACTIVE' check (status in ('ACTIVE', 'ARCHIVED')),
  foreign key (campus_id, school_id) references campuses (id, school_id),
  foreign key (academic_year_id, school_id) references academic_years (id, school_id),
  unique (id, school_id),
  -- std
  created_at       timestamptz not null default now(),
  updated_at       timestamptz not null default now(),
  version          int not null default 0
);
-- at most one default per school and campus (a school-wide default has no campus)
create unique index ux_bell_schedule_default on bell_schedules
  (school_id, coalesce(campus_id, '00000000-0000-0000-0000-000000000000')) where is_default and status = 'ACTIVE';
create index ix_bell_schedules_school on bell_schedules (school_id, name, id);

create table bell_periods (
  id               uuid primary key default uuidv7(),
  bell_schedule_id uuid not null,
  school_id        uuid not null,
  period_no        smallint not null check (period_no between 1 and 20),
  label_i18n       jsonb not null default '{}',
  kind             text not null default 'LESSON' check (kind in ('LESSON', 'BREAK', 'LUNCH', 'ASSEMBLY')),
  starts_at        time not null,                  -- wall clock in the campus or school zone
  ends_at          time not null,
  check (ends_at > starts_at),
  foreign key (bell_schedule_id, school_id) references bell_schedules (id, school_id) on delete cascade,
  constraint ux_bell_period_no unique (bell_schedule_id, period_no),
  unique (id, school_id),
  -- std
  created_at       timestamptz not null default now(),
  updated_at       timestamptz not null default now(),
  version          int not null default 0
);

create table rooms (
  id               uuid primary key default uuidv7(),
  school_id        uuid not null references schools,
  campus_id        uuid,
  name             text not null,
  room_type        text not null default 'CLASSROOM' check (room_type in ('CLASSROOM', 'LAB', 'LIBRARY', 'HALL', 'SPORTS', 'OTHER')),
  capacity         smallint check (capacity is null or capacity > 0),
  is_active        boolean not null default true,
  foreign key (campus_id, school_id) references campuses (id, school_id),
  unique (id, school_id),
  -- std
  created_at       timestamptz not null default now(),
  updated_at       timestamptz not null default now(),
  version          int not null default 0
);
create unique index ux_rooms_name on rooms (school_id, lower(name)) where is_active;

create table subject_period_requirements (        -- weekly period targets, used by the coverage check of the builder
  id               uuid primary key default uuidv7(),
  school_id        uuid not null references schools,
  class_id         uuid not null,
  subject_id       uuid not null,
  teacher_id       uuid references users,
  periods_per_week smallint not null check (periods_per_week between 1 and 20),
  max_per_day      smallint not null default 2 check (max_per_day between 1 and 8),
  needs_double     boolean not null default false,
  room_type        text check (room_type is null or room_type in ('CLASSROOM', 'LAB', 'LIBRARY', 'HALL', 'SPORTS', 'OTHER')),
  foreign key (class_id, school_id) references classes (id, school_id),
  foreign key (subject_id, school_id) references subjects (id, school_id),
  unique (class_id, subject_id),
  -- std
  created_at       timestamptz not null default now(),
  updated_at       timestamptz not null default now(),
  version          int not null default 0
);
create index ix_requirements_school on subject_period_requirements (school_id, class_id);

create table timetable_versions (
  id                 uuid primary key default uuidv7(),
  school_id          uuid not null references schools,
  campus_id          uuid,
  academic_year_id   uuid not null,
  academic_period_id uuid references academic_periods,
  bell_schedule_id   uuid not null,
  version_no         int not null,
  name               text not null,
  status             text not null default 'DRAFT' check (status in ('DRAFT', 'PUBLISHED', 'SUPERSEDED', 'ARCHIVED')),
  effective_from     date,
  effective_to       date,
  published_by       uuid references users,
  published_at       timestamptz,
  foreign key (campus_id, school_id) references campuses (id, school_id),
  foreign key (academic_year_id, school_id) references academic_years (id, school_id),
  foreign key (bell_schedule_id, school_id) references bell_schedules (id, school_id),
  check (effective_to is null or (effective_from is not null and effective_to >= effective_from)),
  check (status in ('DRAFT', 'ARCHIVED') or (effective_from is not null and published_at is not null)),
  constraint ux_timetable_version_no unique (school_id, academic_year_id, version_no),
  unique (id, school_id),
  -- std
  created_at         timestamptz not null default now(),
  updated_at         timestamptz not null default now(),
  version            int not null default 0
);
-- one live (PUBLISHED) version per school, academic year and campus; older ones are SUPERSEDED
create unique index ux_timetable_one_published on timetable_versions
  (school_id, academic_year_id, coalesce(campus_id, '00000000-0000-0000-0000-000000000000')) where status = 'PUBLISHED';
create index ix_timetable_versions_school on timetable_versions (school_id, status, effective_from);
create index ix_timetable_versions_bell on timetable_versions (bell_schedule_id);

create table timetable_entries (
  id                   uuid primary key default uuidv7(),
  timetable_version_id uuid not null,
  school_id            uuid not null,
  class_id             uuid not null,
  subject_id           uuid not null,
  room_id              uuid,
  weekday              smallint not null check (weekday between 1 and 7),   -- ISO: 1 = Monday
  period_id            uuid not null,
  is_pinned            boolean not null default false,                       -- reserved for a later generator (D40)
  foreign key (timetable_version_id, school_id) references timetable_versions (id, school_id) on delete cascade,
  foreign key (class_id, school_id) references classes (id, school_id),
  foreign key (subject_id, school_id) references subjects (id, school_id),
  foreign key (period_id, school_id) references bell_periods (id, school_id),
  foreign key (room_id, school_id) references rooms (id, school_id),
  unique (id, school_id),
  unique (id, school_id, timetable_version_id, weekday, period_id),          -- the target of the teacher rows' copy
  constraint ux_timetable_entry_class_slot unique (timetable_version_id, class_id, weekday, period_id),   -- a class is in one place
  constraint ux_timetable_entry_room_slot unique (timetable_version_id, room_id, weekday, period_id),     -- a room hosts one lesson (NULL rooms never clash)
  -- std
  created_at           timestamptz not null default now(),
  updated_at           timestamptz not null default now(),
  version              int not null default 0
);
create index ix_timetable_entries_class on timetable_entries (school_id, class_id);
create index ix_timetable_entries_period on timetable_entries (period_id);
create index ix_timetable_entries_subject on timetable_entries (subject_id);
create index ix_timetable_entries_room on timetable_entries (room_id) where room_id is not null;

create table timetable_entry_teachers (            -- one row per teacher of a lesson (LEAD, CO)
  entry_id             uuid not null,
  school_id            uuid not null,
  timetable_version_id uuid not null,              -- copied from the entry (composite foreign key), so the teacher clash is a unique index
  teacher_id           uuid not null references users,
  weekday              smallint not null,
  period_id            uuid not null,
  role                 text not null default 'LEAD' check (role in ('LEAD', 'CO')),
  primary key (entry_id, teacher_id),
  foreign key (entry_id, school_id, timetable_version_id, weekday, period_id)
    references timetable_entries (id, school_id, timetable_version_id, weekday, period_id) on update cascade on delete cascade,
  constraint ux_timetable_entry_teacher_slot unique (timetable_version_id, teacher_id, weekday, period_id),   -- a teacher is in one place
  -- std
  created_at           timestamptz not null default now()
);
create unique index ux_timetable_entry_one_lead on timetable_entry_teachers (entry_id) where role = 'LEAD';
create index ix_timetable_entry_teachers_teacher on timetable_entry_teachers (teacher_id, timetable_version_id);

create table timetable_overrides (                 -- one date: substitution, cancellation, room change
  id                    uuid primary key default uuidv7(),
  school_id             uuid not null references schools,
  entry_id              uuid not null,
  on_date               date not null,
  override_type         text not null check (override_type in ('SUBSTITUTE', 'CANCELLED', 'ROOM_CHANGE')),
  substitute_teacher_id uuid references users,
  room_id               uuid,
  reason_code           text check (reason_code is null or reason_code in ('ABSENCE', 'EVENT', 'EXAM', 'OTHER')),
  created_by            uuid not null references users,
  foreign key (entry_id, school_id) references timetable_entries (id, school_id),
  foreign key (room_id, school_id) references rooms (id, school_id),
  check ((override_type = 'SUBSTITUTE') = (substitute_teacher_id is not null)),
  check ((override_type = 'ROOM_CHANGE') = (room_id is not null)),
  constraint ux_timetable_override_entry_date unique (entry_id, on_date),
  unique (id, school_id),
  -- std
  created_at            timestamptz not null default now(),
  updated_at            timestamptz not null default now(),
  version               int not null default 0
);
create index ix_timetable_overrides_date on timetable_overrides (school_id, on_date);
create index ix_timetable_overrides_substitute on timetable_overrides (substitute_teacher_id, on_date)
  where substitute_teacher_id is not null;

-- --- a published version is immutable ------------------------------------------------------------------------

create function timetable_entry_rows_guard() returns trigger language plpgsql as $$
declare
  v_status text;
begin
  select status into v_status from timetable_versions
    where id = case when tg_op = 'DELETE' then old.timetable_version_id else new.timetable_version_id end;
  -- no row: the version itself is being deleted (only a DRAFT can be, see timetable_versions_guard)
  if v_status is not null and v_status <> 'DRAFT' then
    raise exception 'timetable.published_immutable: the lessons of a version that is not a draft cannot change'
      using errcode = '23514', constraint = 'timetable_published_immutable';
  end if;
  if tg_op = 'UPDATE' and new.timetable_version_id <> old.timetable_version_id then
    raise exception 'timetable.published_immutable: a lesson cannot move to another version'
      using errcode = '23514', constraint = 'timetable_published_immutable';
  end if;
  return case when tg_op = 'DELETE' then old else new end;
end $$;
create trigger tr_timetable_entries_guard before insert or update or delete on timetable_entries
  for each row execute function timetable_entry_rows_guard();
create trigger tr_timetable_entry_teachers_guard before insert or update or delete on timetable_entry_teachers
  for each row execute function timetable_entry_rows_guard();

create function timetable_versions_guard() returns trigger language plpgsql as $$
begin
  if tg_op = 'DELETE' then
    if old.status <> 'DRAFT' then
      raise exception 'timetable.published_immutable: only a draft version can be deleted'
        using errcode = '23514', constraint = 'timetable_published_immutable';
    end if;
    return old;
  end if;
  if old.status <> 'DRAFT' then
    if (new.school_id, new.campus_id, new.academic_year_id, new.academic_period_id, new.bell_schedule_id, new.version_no,
        new.name, new.effective_from, new.published_by, new.published_at)
       is distinct from
       (old.school_id, old.campus_id, old.academic_year_id, old.academic_period_id, old.bell_schedule_id, old.version_no,
        old.name, old.effective_from, old.published_by, old.published_at) then
      raise exception 'timetable.published_immutable: a published version cannot be changed'
        using errcode = '23514', constraint = 'timetable_published_immutable';
    end if;
    if new.status <> old.status and not ((old.status = 'PUBLISHED' and new.status in ('SUPERSEDED', 'ARCHIVED'))
                                         or (old.status = 'SUPERSEDED' and new.status = 'ARCHIVED')) then
      raise exception 'timetable.published_immutable: a published version cannot go back to a draft'
        using errcode = '23514', constraint = 'timetable_published_immutable';
    end if;
  end if;
  return new;
end $$;
create trigger tr_timetable_versions_guard before update or delete on timetable_versions
  for each row execute function timetable_versions_guard();

-- the periods of a bell schedule that a published (or superseded) version uses are the published timetable's clock
create function bell_periods_guard() returns trigger language plpgsql as $$
declare
  v_schedule uuid := case when tg_op = 'DELETE' then old.bell_schedule_id else new.bell_schedule_id end;
begin
  if exists (select 1 from timetable_versions v where v.bell_schedule_id = v_schedule and v.status <> 'DRAFT') then
    raise exception 'timetable.bell_schedule_in_use: the periods of a bell schedule used by a published timetable cannot change'
      using errcode = '23514', constraint = 'timetable_bell_schedule_in_use';
  end if;
  return case when tg_op = 'DELETE' then old else new end;
end $$;
create trigger tr_bell_periods_guard before insert or update or delete on bell_periods
  for each row execute function bell_periods_guard();
