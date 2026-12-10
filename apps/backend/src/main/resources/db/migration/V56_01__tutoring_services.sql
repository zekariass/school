-- M44 · tutor marketplace: services, learners and discovery (docs/Tutor_Marketplace.md §4.1, §4.2, §6.2; Database_Design §4.28).
--
-- Adds (1) what a tutor offers individually (service per delivery mode, its prices and its time off), (2) the learners of a booking
-- adult (SELF, LINKED to a child through a guardian link, or OWN: first name, birth month and grade), (3) the tutors a family saved,
-- (4) the billing period HALF_YEARLY, and (5) the flag "required for minors" on a country's verification requirements.
-- Nothing here stores a surname, a photo, a school, a phone number, an address or a coordinate of a learner, and no service is
-- created from older data: a tutor who listed before keeps the card they had until they set up services.

-- --- 1. a requirement can be required before a tutor teaches minors (D58) --------------------------------------------------

alter table verification_requirements add column required_for_minors boolean not null default false;
-- owner decision of 10 December 2026 (D58): a tutor needs a police clearance before teaching children, online or at home. On a database
-- that already has the row this sets it once; on a fresh one the seed (R__10) inserts it with the flag. An administrator can change it
-- later (PATCH /platform/tutors/requirements/...); a redeploy never overwrites that.
update verification_requirements set required_for_minors = true where code = 'POLICE_CLEARANCE';

-- --- 2. HALF_YEARLY: one more billing period of a plan, a price version and an invoice ----------------------------------------

do $$
declare
  c record;
  t text;
begin
  foreach t in array array['subscription_plans', 'plan_prices', 'platform_invoices'] loop
    for c in select conname from pg_constraint
             where conrelid = t::regclass and contype = 'c' and pg_get_constraintdef(oid) like '%billing_period%' loop
      execute format('alter table %I drop constraint %I', t, c.conname);
    end loop;
  end loop;
end $$;
alter table subscription_plans add constraint ck_subscription_plans_billing_period
  check (billing_period in ('MONTHLY', 'TERMLY', 'HALF_YEARLY', 'YEARLY'));
alter table plan_prices add constraint ck_plan_prices_billing_period
  check (billing_period in ('MONTHLY', 'TERMLY', 'HALF_YEARLY', 'YEARLY'));
alter table platform_invoices add constraint ck_platform_invoices_billing_period
  check (billing_period in ('MONTHLY', 'TERMLY', 'HALF_YEARLY', 'YEARLY'));

-- --- 3. a tutor whose services are all paused teaches nowhere for the moment --------------------------------------------------

-- the delivery flags of the profile are a summary of the ACTIVE services since M44 (recomputed in the same transaction); a tutor
-- with every service paused has both false. A profile without services keeps the flags the tutor set (the PATCH still refuses both false).
alter table tutor_profiles drop constraint ck_tutor_profiles_delivery;

-- --- 4. services ------------------------------------------------------------------------------------------------------------

create table tutor_services (
  id                   uuid primary key default uuidv7(),
  tutor_id             uuid not null references tutor_profiles (user_id) on delete cascade,
  teaching_type        text not null default 'INDIVIDUAL' check (teaching_type in ('INDIVIDUAL')),   -- group classes are their own tables (M47)
  delivery_mode        text not null check (delivery_mode in ('ONLINE', 'HOME')),
  media_format         text check (media_format in ('VIDEO', 'AUDIO')),                               -- online only
  description          text check (description is null or char_length(description) between 1 and 1000),   -- public text: part of the listing review
  status               text not null default 'ACTIVE' check (status in ('ACTIVE', 'PAUSED')),
  age_groups           text[] check (age_groups is null
                         or (cardinality(age_groups) between 1 and 4 and age_groups <@ array['PRIMARY', 'LOWER_SECONDARY', 'UPPER_SECONDARY', 'ADULT']::text[])),
  min_notice_hours     smallint not null default 12 check (min_notice_hours between 0 and 720),
  booking_horizon_days smallint not null default 30 check (booking_horizon_days between 1 and 180),
  buffer_minutes       smallint not null default 0 check (buffer_minutes between 0 and 120),
  travel_note          text check (travel_note is null or char_length(travel_note) between 1 and 200),   -- public text, home only: part of the listing review
  unreviewed_text      boolean not null default false,        -- words changed while the service was paused: the listing is reviewed again when it resumes
  created_at           timestamptz not null default now(),
  updated_at           timestamptz not null default now(),
  version              int not null default 0,
  check ((delivery_mode = 'ONLINE') = (media_format is not null)),
  check (delivery_mode = 'HOME' or travel_note is null)
);
-- one service per type and delivery mode (a tutor offers online and at home at most once each)
create unique index ux_tutor_services_mode on tutor_services (tutor_id, teaching_type, delivery_mode);
create index ix_tutor_services_active on tutor_services (delivery_mode, media_format, tutor_id) where status = 'ACTIVE';

create table tutor_service_subjects (
  service_id       uuid not null references tutor_services (id) on delete cascade,
  tutor_subject_id uuid not null references tutor_subjects (id) on delete cascade,
  primary key (service_id, tutor_subject_id)
);
create index ix_tutor_service_subjects_subject on tutor_service_subjects (tutor_subject_id);

create table tutor_service_locations (
  service_id        uuid not null references tutor_services (id) on delete cascade,
  tutor_location_id uuid not null references tutor_locations (id) on delete cascade,
  primary key (service_id, tutor_location_id)
);
create index ix_tutor_service_locations_location on tutor_service_locations (tutor_location_id);

create table tutor_service_prices (
  service_id       uuid not null references tutor_services (id) on delete cascade,
  duration_minutes smallint not null check (duration_minutes between 5 and 480),     -- from the setting tutoring.durations
  price_minor      bigint not null check (price_minor >= 0 and price_minor <= 1000000000000),
  currency_code    char(3) not null references currencies,                           -- the currency of the tutor's country
  primary key (service_id, duration_minutes)
);
create index ix_tutor_service_prices_currency on tutor_service_prices (currency_code);
create index ix_tutor_service_prices_price on tutor_service_prices (price_minor);

-- Time off: whole days (an inclusive range) or, for one day, a time window; all in the zone of the exception. No text: a tutor's
-- reason for a day off is nobody's business and never stored.
create table tutor_availability_exceptions (
  id          uuid primary key default uuidv7(),
  tutor_id    uuid not null references tutor_profiles (user_id) on delete cascade,
  starts_on   date not null,
  ends_on     date not null,
  start_time  time,
  end_time    time,
  time_zone   text not null check (char_length(time_zone) between 1 and 64),
  created_at  timestamptz not null default now(),
  check (ends_on >= starts_on),
  check (ends_on <= starts_on + 366),
  check ((start_time is null) = (end_time is null)),
  check (start_time is null or (starts_on = ends_on and end_time > start_time))
);
create index ix_tutor_availability_exceptions_tutor on tutor_availability_exceptions (tutor_id, starts_on, ends_on);

-- --- 5. learners of a booking adult (module tutoring) -------------------------------------------------------------------------

create table tutoring_learners (
  id             uuid primary key default uuidv7(),
  owner_user_id  uuid not null references users (id),
  kind           text not null check (kind in ('SELF', 'LINKED', 'OWN')),
  student_id     uuid references student_profiles (user_id),            -- LINKED only: the child; name and grade are read through the guardian link, never copied
  first_name     text check (first_name is null or char_length(first_name) between 1 and 40),   -- OWN only
  birth_year     smallint check (birth_year is null or birth_year between 1900 and 2200),       -- OWN only
  birth_month    smallint check (birth_month is null or birth_month between 1 and 12),
  grade_level_id uuid references academic_levels (id),                  -- OWN only, optional: a level of the curriculum catalog
  created_at     timestamptz not null default now(),
  updated_at     timestamptz not null default now(),
  version        int not null default 0,
  check (kind <> 'SELF'   or (student_id is null and first_name is null and birth_year is null and birth_month is null and grade_level_id is null)),
  check (kind <> 'LINKED' or (student_id is not null and first_name is null and birth_year is null and birth_month is null and grade_level_id is null)),
  check (kind <> 'OWN'    or (student_id is null and first_name is not null and birth_year is not null and birth_month is not null))
);
-- one SELF per adult and one learner per adult and linked child
create unique index ux_tutoring_learners_self on tutoring_learners (owner_user_id) where kind = 'SELF';
create unique index ux_tutoring_learners_linked on tutoring_learners (owner_user_id, student_id) where kind = 'LINKED';
-- the same added child twice (a retried request) is refused; the service answers 409 first
create unique index ux_tutoring_learners_own on tutoring_learners (owner_user_id, lower(first_name), birth_year, birth_month) where kind = 'OWN';
create index ix_tutoring_learners_owner on tutoring_learners (owner_user_id, created_at, id);
create index ix_tutoring_learners_student on tutoring_learners (student_id) where student_id is not null;
create index ix_tutoring_learners_grade on tutoring_learners (grade_level_id) where grade_level_id is not null;

-- --- 6. the tutors a family saved (the heart on a card) ----------------------------------------------------------------------

create table tutor_saves (
  user_id    uuid not null references users (id),
  tutor_id   uuid not null references tutor_profiles (user_id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (user_id, tutor_id)
);
create index ix_tutor_saves_tutor on tutor_saves (tutor_id);
create index ix_tutor_saves_user_time on tutor_saves (user_id, created_at desc, tutor_id);
