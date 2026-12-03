-- M39 · lesson planning (Database_Design §4.31; Implementation_Plan M39; spec §134.2; Spec_Review D28, D42, D45).
--
-- Created here: lesson_plan_templates, lesson_plans, lesson_plan_revisions, lesson_plan_reviews, lesson_plan_reviewers and
-- lesson_plan_resources. The module ships switched off (feature flag `lesson_planning`, R__20; entitlement in R__30).
--
-- The templates seeded at the end are SAMPLES: no official lesson-plan format is available yet (owner decision). A format is
-- data (a template row), so an official one is added later through the platform API or a seed, without a code change.
--
-- Deviations from the design doc (also noted there, "As built: M39"):
--   * No lesson_plan_objectives table: objective tags live in curriculum_mappings (target LESSON_PLAN) through the curriculum
--     tagging port, as for every other tagged object. A revision keeps the ids it was submitted with.
--   * Templates have a stable `code` and a version per scope, i18n names, an `is_sample` mark, and an immutable content.
--   * Class and subject are required on every level (the class decides who reviews).
--   * lesson_plan_reviewers (heads of department: the platform has no department model) and lesson_plan_resources (links to
--     the digital library) are new.
--   * Revisions and reviews are append-only by trigger. Reviews carry the owner, so that "the reviewer is never the author" is
--     a CHECK and not only a service rule.

create table lesson_plan_templates (
  id                  uuid primary key default uuidv7(),
  school_id           uuid references schools,              -- null = a platform, country or education-system template
  country_code        char(2) references countries,
  education_system_id uuid references education_systems,
  code                text not null check (code ~ '^[A-Z][A-Z0-9_]{1,63}$'),
  plan_level          text not null check (plan_level in ('ANNUAL', 'TERM', 'WEEKLY', 'DAILY')),
  name_i18n           jsonb not null check (jsonb_typeof(name_i18n) = 'object' and name_i18n <> '{}'::jsonb),
  source              text not null check (source in ('MOE', 'PLATFORM', 'SCHOOL')),
  is_sample           boolean not null default false,
  template_version    int not null default 1 check (template_version > 0),
  -- ordered: [{"key", "type": TEXT|LONG_TEXT|ACTIVITIES, "required", "maxLength", "label": {language: text}}]
  fields              jsonb not null check (jsonb_typeof(fields) = 'array' and jsonb_array_length(fields) between 1 and 30),
  is_active           boolean not null default true,
  created_by          uuid references users,
  -- std
  created_at          timestamptz not null default now(),
  updated_at          timestamptz not null default now(),
  version             int not null default 0,
  constraint ux_lesson_plan_template_version unique nulls not distinct (school_id, code, template_version),
  check ((school_id is not null) = (source = 'SCHOOL')),
  check (school_id is null or (country_code is null and education_system_id is null)),
  check (not is_sample or source = 'PLATFORM')
);
create index ix_lesson_plan_templates_level on lesson_plan_templates (plan_level, school_id) where is_active;

-- A template's content never changes (plans were written against it); a change is a new version. Only is_active moves.
create or replace function lesson_plan_templates_frozen() returns trigger language plpgsql as $$
begin
  if (new.school_id, new.country_code, new.education_system_id, new.code, new.plan_level, new.name_i18n, new.source, new.is_sample,
      new.template_version, new.fields)
     is distinct from
     (old.school_id, old.country_code, old.education_system_id, old.code, old.plan_level, old.name_i18n, old.source, old.is_sample,
      old.template_version, old.fields) then
    raise exception 'lesson_plan_templates content is immutable';
  end if;
  return new;
end;
$$;
create trigger tr_lesson_plan_templates_frozen before update on lesson_plan_templates
  for each row execute function lesson_plan_templates_frozen();

create table lesson_plans (
  id                  uuid primary key default uuidv7(),
  school_id           uuid not null references schools,
  plan_level          text not null check (plan_level in ('ANNUAL', 'TERM', 'WEEKLY', 'DAILY')),
  template_id         uuid not null references lesson_plan_templates,
  owner_id            uuid not null references users,
  class_id            uuid not null,
  subject_id          uuid not null,
  academic_year_id    uuid not null,
  academic_period_id  uuid,
  parent_plan_id      uuid,                                  -- the plan one level up
  week_start          date,                                  -- WEEKLY (a Monday)
  plan_date           date,                                  -- DAILY
  timetable_entry_id  uuid,                                  -- DAILY, made from the timetable
  title               text not null check (char_length(title) between 1 and 200),
  content             jsonb not null default '{}'::jsonb check (jsonb_typeof(content) = 'object'),
  status              text not null default 'DRAFT'
                        check (status in ('DRAFT', 'SUBMITTED', 'CHANGES_REQUESTED', 'APPROVED', 'ARCHIVED')),
  current_revision    int not null default 1 check (current_revision > 0),
  first_submitted_at  timestamptz,                           -- null = a private draft
  submitted_at        timestamptz,
  approved_at         timestamptz,
  -- std
  created_at          timestamptz not null default now(),
  updated_at          timestamptz not null default now(),
  version             int not null default 0,
  unique (id, school_id),
  unique (id, owner_id),
  foreign key (class_id, school_id) references classes (id, school_id),
  foreign key (subject_id, school_id) references subjects (id, school_id),
  foreign key (academic_year_id, school_id) references academic_years (id, school_id),
  -- a school may delete a term: the plan stays, without it (so "a term plan names its term" is a rule of the service only)
  foreign key (academic_period_id, school_id) references academic_periods (id, school_id) on delete set null (academic_period_id),
  foreign key (timetable_entry_id, school_id) references timetable_entries (id, school_id),
  foreign key (parent_plan_id, school_id) references lesson_plans (id, school_id) on delete set null (parent_plan_id),
  check (parent_plan_id is distinct from id),
  check ((plan_level = 'WEEKLY') = (week_start is not null)),
  check (week_start is null or extract(isodow from week_start) = 1),
  check ((plan_level = 'DAILY') = (plan_date is not null)),
  check (timetable_entry_id is null or plan_level = 'DAILY')
);
-- one live daily plan per timetable lesson and date: what makes "plan this week" idempotent
create unique index ux_lesson_plan_daily_entry on lesson_plans (timetable_entry_id, plan_date)
  where plan_level = 'DAILY' and timetable_entry_id is not null and status <> 'ARCHIVED';
create index ix_lesson_plans_school on lesson_plans (school_id, id desc);
create index ix_lesson_plans_owner on lesson_plans (owner_id, school_id, id desc);
create index ix_lesson_plans_class on lesson_plans (class_id, id desc);

create table lesson_plan_revisions (                         -- append-only: what was submitted
  lesson_plan_id  uuid not null,
  school_id       uuid not null,
  revision        int not null check (revision > 0),
  title           text not null,
  content         jsonb not null,
  objective_ids   uuid[] not null default '{}',
  resource_ids    uuid[] not null default '{}',
  created_by      uuid not null references users,
  created_at      timestamptz not null default now(),
  primary key (lesson_plan_id, revision),
  foreign key (lesson_plan_id, school_id) references lesson_plans (id, school_id) on delete cascade
);

create table lesson_plan_reviews (                           -- append-only: one decision per submitted revision
  id              uuid primary key default uuidv7(),
  lesson_plan_id  uuid not null,
  school_id       uuid not null,
  revision        int not null,
  owner_id        uuid not null,
  reviewer_id     uuid not null references users,
  decision        text not null check (decision in ('APPROVED', 'CHANGES_REQUESTED')),
  comment         text check (comment is null or char_length(comment) between 1 and 2000),
  decided_at      timestamptz not null default now(),
  constraint ux_lesson_plan_review_revision unique (lesson_plan_id, revision),
  foreign key (lesson_plan_id, revision) references lesson_plan_revisions (lesson_plan_id, revision) on delete cascade,
  foreign key (lesson_plan_id, owner_id) references lesson_plans (id, owner_id) on delete cascade,
  foreign key (lesson_plan_id, school_id) references lesson_plans (id, school_id) on delete cascade,
  constraint ck_lesson_plan_review_not_author check (reviewer_id <> owner_id),
  check (decision = 'APPROVED' or comment is not null)
);
create index ix_lesson_plan_reviews_reviewer on lesson_plan_reviews (reviewer_id);

-- History of submissions and decisions: never edited. A DELETE passes only through the retention escape hatch (the module's
-- retention job and erasure); a plan that was never submitted has no rows here, so its author can delete it.
create or replace function lesson_plan_history_append_only() returns trigger language plpgsql as $$
begin
  if coalesce(current_setting('school.retention_purge', true), '') = 'on' and tg_op = 'DELETE' then
    return old;
  end if;
  raise exception '% is append-only', tg_table_name;
end;
$$;
create trigger tr_lesson_plan_revisions_append_only before update or delete on lesson_plan_revisions
  for each row execute function lesson_plan_history_append_only();
create trigger tr_lesson_plan_revisions_no_truncate before truncate on lesson_plan_revisions
  for each statement execute function lesson_plan_history_append_only();
create trigger tr_lesson_plan_reviews_append_only before update or delete on lesson_plan_reviews
  for each row execute function lesson_plan_history_append_only();
create trigger tr_lesson_plan_reviews_no_truncate before truncate on lesson_plan_reviews
  for each statement execute function lesson_plan_history_append_only();

create table lesson_plan_reviewers (                         -- appointed reviewers: heads of department
  id          uuid primary key default uuidv7(),
  school_id   uuid not null references schools,
  user_id     uuid not null references users,
  subject_id  uuid,                                          -- null = every subject
  created_by  uuid references users,
  created_at  timestamptz not null default now(),
  foreign key (subject_id, school_id) references subjects (id, school_id),
  constraint ux_lesson_plan_reviewer unique nulls not distinct (school_id, user_id, subject_id)
);
create index ix_lesson_plan_reviewers_user on lesson_plan_reviewers (user_id, school_id);

create table lesson_plan_resources (
  lesson_plan_id  uuid not null,
  school_id       uuid not null,
  resource_id     uuid not null,
  position        smallint not null,
  primary key (lesson_plan_id, resource_id),
  foreign key (lesson_plan_id, school_id) references lesson_plans (id, school_id) on delete cascade,
  foreign key (resource_id, school_id) references library_resources (id, school_id) on delete cascade
);
create index ix_lesson_plan_resources_resource on lesson_plan_resources (resource_id);

-- Platform default: a PLACEHOLDER pending counsel (U-10), long on purpose; the job does nothing while
-- governance.retention.enabled is off. Category registered by lessonplans.application.LessonPlanRetention.
insert into retention_policies (scope_type, data_category, retention_days, action) values
  ('PLATFORM', 'LESSON_PLANS', 1825, 'DELETE');

-- ---------------------------------------------------------------------------------------------------------------------------
-- SAMPLE templates (not an official format). The Amharic texts are a draft pending native-speaker review.
-- ---------------------------------------------------------------------------------------------------------------------------
insert into lesson_plan_templates (code, plan_level, name_i18n, source, is_sample, fields)
select t.code, t.plan_level,
       jsonb_build_object('en', t.name_en, 'am', t.name_am), 'PLATFORM', true,
       (select jsonb_agg(jsonb_build_object('key', f.key, 'type', f.type, 'required', f.key = any (t.required),
                                            'maxLength', case f.type when 'ACTIVITIES' then 500 else 4000 end,
                                            'label', jsonb_build_object('en', f.label_en, 'am', f.label_am)) order by f.pos)
        from (values
          (1, 'objectives',       'LONG_TEXT',  'Objectives',                    'ዓላማዎች'),
          (2, 'lesson_content',   'LONG_TEXT',  'Lesson content',                'የትምህርቱ ይዘት'),
          (3, 'teaching_methods', 'LONG_TEXT',  'Teaching methods',              'የማስተማሪያ ዘዴዎች'),
          (4, 'teaching_aids',    'LONG_TEXT',  'Teaching aids',                 'የማስተማሪያ መሣሪያዎች'),
          (5, 'activities',       'ACTIVITIES', 'Activities and their timing',   'ተግባራትና የሚወስዱት ጊዜ'),
          (6, 'assessment',       'LONG_TEXT',  'Assessment',                    'ምዘና'),
          (7, 'homework',         'LONG_TEXT',  'Homework',                      'የቤት ሥራ'),
          (8, 'reflection',       'LONG_TEXT',  'Teacher''s reflection',         'የመምህሩ ግምገማ')
        ) as f(pos, key, type, label_en, label_am)
        where f.key = any (t.sections))
from (values
  ('SAMPLE_DAILY', 'DAILY', 'Sample daily lesson plan (not an official format)', 'ናሙና ዕለታዊ የትምህርት ዕቅድ (ይፋዊ ቅርጽ አይደለም)',
   array['objectives', 'lesson_content', 'teaching_methods', 'teaching_aids', 'activities', 'assessment', 'homework', 'reflection'],
   array['objectives', 'lesson_content', 'activities', 'assessment']),
  ('SAMPLE_WEEKLY', 'WEEKLY', 'Sample weekly lesson plan (not an official format)', 'ናሙና ሳምንታዊ የትምህርት ዕቅድ (ይፋዊ ቅርጽ አይደለም)',
   array['objectives', 'lesson_content', 'teaching_methods', 'teaching_aids', 'assessment', 'homework', 'reflection'],
   array['objectives', 'lesson_content']),
  ('SAMPLE_TERM', 'TERM', 'Sample term plan, scheme of work (not an official format)', 'ናሙና የትምህርት ወቅት ዕቅድ (ይፋዊ ቅርጽ አይደለም)',
   array['objectives', 'lesson_content', 'teaching_methods', 'teaching_aids', 'assessment', 'reflection'],
   array['objectives', 'lesson_content']),
  ('SAMPLE_ANNUAL', 'ANNUAL', 'Sample annual lesson plan (not an official format)', 'ናሙና ዓመታዊ የትምህርት ዕቅድ (ይፋዊ ቅርጽ አይደለም)',
   array['objectives', 'lesson_content', 'teaching_methods', 'teaching_aids', 'assessment', 'reflection'],
   array['objectives', 'lesson_content'])
) as t(code, plan_level, name_en, name_am, sections, required);
