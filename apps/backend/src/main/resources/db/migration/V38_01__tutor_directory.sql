-- M26 · tutor directory: profile details, locations, availability and search (Database_Design §4.27 "As built (M26)").
--
-- tutor_profiles already carries the delivery and rate columns (M25); this migration adds their CHECKs and the activity time that the
-- directory orders by, area-level locations, the weekly availability pattern, the curriculum link and level range of a subject, and
-- the trigram indexes the search uses. Nothing here stores a street address, a coordinate, a phone number or an e-mail address.

-- --- directory columns of the profile --------------------------------------------------------------------------------------

alter table tutor_profiles add column last_active_at timestamptz not null default now();   -- last change the tutor made to the listing; ordering is by its week

alter table tutor_profiles
  add constraint ck_tutor_profiles_radius check (service_radius_km is null or service_radius_km between 1 and 200),
  add constraint ck_tutor_profiles_age_groups check (age_groups is null
        or (cardinality(age_groups) between 1 and 4 and age_groups <@ array['PRIMARY', 'LOWER_SECONDARY', 'UPPER_SECONDARY', 'ADULT']::text[])),
  add constraint ck_tutor_profiles_rate check (
        (rate_from_minor is null and rate_unit is null and currency_code is null)
        or (rate_from_minor is not null and rate_unit in ('HOUR', 'SESSION', 'WEEK', 'MONTH') and currency_code is not null and rate_from_minor >= 0)),
  add constraint ck_tutor_profiles_delivery check (teaches_online or teaches_in_person);

-- the directory query: only verified, approved tutors of a country, most recently active first
create index ix_tutor_profiles_directory on tutor_profiles (country_code, last_active_at desc, user_id)
  where verification_status = 'VERIFIED' and listing_status = 'LISTED';
create index ix_tutor_profiles_headline_trgm on tutor_profiles using gin (lower(headline) gin_trgm_ops) where headline is not null;

-- --- subjects: curriculum link and level range -----------------------------------------------------------------------------

alter table tutor_subjects
  add column curriculum_version_id uuid,
  add column curriculum_subject_id uuid,
  add column level_from_id uuid,
  add column level_to_id uuid,
  -- the subject and both levels belong to the one curriculum version (composite keys), so a range always makes sense
  add constraint fk_tutor_subjects_curriculum_subject foreign key (curriculum_subject_id, curriculum_version_id)
        references curriculum_subjects (id, curriculum_version_id),
  add constraint fk_tutor_subjects_level_from foreign key (level_from_id, curriculum_version_id) references academic_levels (id, curriculum_version_id),
  add constraint fk_tutor_subjects_level_to foreign key (level_to_id, curriculum_version_id) references academic_levels (id, curriculum_version_id),
  add constraint ck_tutor_subjects_curriculum check (
        (curriculum_version_id is null and curriculum_subject_id is null and level_from_id is null and level_to_id is null)
        or (curriculum_version_id is not null and (curriculum_subject_id is not null or level_from_id is not null)
            and (level_to_id is null or level_from_id is not null)));
create index ix_tutor_subjects_curriculum on tutor_subjects (curriculum_subject_id) where curriculum_subject_id is not null;
create index ix_tutor_subjects_name_trgm on tutor_subjects using gin (lower(subject_name) gin_trgm_ops);

-- --- where the tutor teaches: AREA level only, never an address ------------------------------------------------------------

create table tutor_locations (
  id                      uuid primary key default uuidv7(),
  tutor_id                uuid not null references tutor_profiles on delete cascade,
  administrative_area_id  uuid not null references administrative_areas,        -- a city, sub-city or woreda of the tutor's country
  neighbourhood           text check (neighbourhood is null or char_length(neighbourhood) between 1 and 80),   -- public text: part of the listing review
  is_primary              boolean not null default false,
  created_at              timestamptz not null default now()
);
create unique index ux_tutor_location_area on tutor_locations (tutor_id, administrative_area_id);
create unique index ux_tutor_location_primary on tutor_locations (tutor_id) where is_primary;
create index ix_tutor_locations_area on tutor_locations (administrative_area_id);

-- --- the weekly pattern (informational: nothing is reserved) ---------------------------------------------------------------

create table tutor_availability (
  id            uuid primary key default uuidv7(),
  tutor_id      uuid not null references tutor_profiles on delete cascade,
  day_of_week   smallint not null check (day_of_week between 1 and 7),           -- ISO, 1 = Monday
  start_time    time not null,
  end_time      time not null,
  timezone      text not null check (char_length(timezone) between 1 and 64),
  is_active     boolean not null default true,
  created_at    timestamptz not null default now(),
  check (end_time > start_time)
);
create index ix_tutor_availability_tutor on tutor_availability (tutor_id, day_of_week, start_time);
create index ix_tutor_availability_day on tutor_availability (day_of_week, tutor_id) where is_active;
