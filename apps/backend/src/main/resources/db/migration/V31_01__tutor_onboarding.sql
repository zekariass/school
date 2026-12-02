-- M25 · tutor onboarding and verification, backend slice (Database_Design §4.4 tutor_profiles and §4.27 "As built (M25)").
--
-- The tutor's own profile (identity and the text of the listing), subjects, languages, qualifications, the verification
-- requirements of each country, the verification requests with their documents, and the state of the listing review.
-- Not here: the directory profile details of M26 (locations, availability, search; tutor_profiles already carries their
-- columns so that M26 adds none), the inquiries and the listing subscription of M27, curriculum links of subjects and levels
-- (M16/M26).
--
-- Guarantees that live in the database, not only in the service:
--   * a tutor has one open verification request at a time (DRAFT, PENDING_REVIEW or NEEDS_INFO);
--   * every status, reason code, type and length is a CHECK;
--   * a VERIFIED profile has a verified_at.
-- Documents are identity documents: their media (purpose VERIFICATION_DOC) is read only through the policy of this module
-- (the tutor, and platform reviewers once the request is submitted).

create table tutor_profiles (
  user_id                 uuid primary key references users,
  country_code            char(2) not null references countries,
  headline                text check (headline is null or char_length(headline) <= 120),
  bio                     text check (bio is null or char_length(bio) <= 2000),
  years_experience        smallint check (years_experience is null or years_experience between 0 and 70),
  photo_media_id          uuid references media,            -- the listing photo (purpose AVATAR, context: the tutor's account)
  -- columns of M26 (directory profile); defined here because the table is defined once (§4.4)
  teaches_online          boolean not null default false,
  teaches_in_person       boolean not null default true,
  service_radius_km       smallint,
  age_groups              text[],
  rate_from_minor         bigint,
  rate_unit               text,
  currency_code           char(3) references currencies,
  accepting_learners      boolean not null default true,
  -- verification (§88)
  adult_confirmed_at      timestamptz not null,             -- the tutor's declaration that they are 18 or over (checked at the review)
  verification_status     text not null default 'UNVERIFIED'
                            check (verification_status in ('UNVERIFIED', 'PENDING_REVIEW', 'VERIFIED', 'SUSPENDED', 'REJECTED')),
  verified_at             timestamptz,
  -- listing review (text and photo): LISTED is "approved for listing"; being found also needs VERIFIED and (M27) a subscription
  listing_status          text not null default 'DRAFT'
                            check (listing_status in ('DRAFT', 'PENDING_REVIEW', 'LISTED', 'PAUSED', 'EXPIRED', 'SUSPENDED')),
  listing_reason_code     text check (listing_reason_code is null or listing_reason_code ~ '^[A-Z_]{2,40}$'),
  listing_submitted_at    timestamptz,
  listing_reviewed_by     uuid references users,
  listing_reviewed_at     timestamptz,
  listed_at               timestamptz,
  listing_content_rev     int not null default 0,           -- raised by every change of headline, bio or photo
  listing_approved_rev    int,                              -- the revision a reviewer approved (M27: relist without review when equal)
  -- std
  created_at              timestamptz not null default now(),
  updated_at              timestamptz not null default now(),
  version                 int not null default 0,
  check (verification_status <> 'VERIFIED' or verified_at is not null)
);
create index ix_tutor_profiles_listing_queue on tutor_profiles (listing_submitted_at, user_id) where listing_status = 'PENDING_REVIEW';
create index ix_tutor_profiles_country on tutor_profiles (country_code);
create index ix_tutor_profiles_photo on tutor_profiles (photo_media_id) where photo_media_id is not null;

create table tutor_subjects (
  id              uuid primary key default uuidv7(),
  tutor_id        uuid not null references tutor_profiles on delete cascade,
  subject_name    text not null check (char_length(subject_name) between 1 and 80),
  created_at      timestamptz not null default now()
);
create unique index ux_tutor_subject_name on tutor_subjects (tutor_id, lower(subject_name));

create table tutor_languages (
  tutor_id        uuid not null references tutor_profiles on delete cascade,
  language_code   text not null references languages,
  proficiency     text not null check (proficiency in ('NATIVE', 'FLUENT', 'CONVERSATIONAL')),
  primary key (tutor_id, language_code)
);

create table tutor_qualifications (
  id                  uuid primary key default uuidv7(),
  tutor_id            uuid not null references tutor_profiles on delete cascade,
  qualification_type  text not null check (qualification_type in ('DEGREE', 'DIPLOMA', 'CERTIFICATE', 'TEACHING_LICENSE', 'EXPERIENCE')),
  title               text not null check (char_length(title) between 1 and 160),
  institution         text check (institution is null or char_length(institution) <= 160),
  year_awarded        smallint check (year_awarded is null or year_awarded between 1900 and 2100),
  document_media_id   uuid references media,               -- private (VERIFICATION_DOC); never shown publicly
  verification_status text not null default 'PENDING' check (verification_status in ('PENDING', 'VERIFIED', 'REJECTED')),
  reason_code         text check (reason_code is null or reason_code ~ '^[A-Z_]{2,40}$'),
  verified_by         uuid references users,
  verified_at         timestamptz,
  created_at          timestamptz not null default now(),
  updated_at          timestamptz not null default now()
);
create index ix_tutor_qualifications_tutor on tutor_qualifications (tutor_id, created_at, id);
create index ix_tutor_qualifications_media on tutor_qualifications (document_media_id) where document_media_id is not null;

create table verification_requirements (                   -- per-country rules (§88); edited by operators, seeded in R__10
  id                uuid primary key default uuidv7(),
  country_code      char(2) not null references countries,
  code              text not null check (code ~ '^[A-Z][A-Z0-9_]{1,39}$'),
  name_i18n         jsonb not null check (jsonb_typeof(name_i18n) = 'object'),
  is_mandatory      boolean not null default true,
  requires_document boolean not null default true,
  sort_order        smallint not null default 0,
  unique (country_code, code)
);

create table tutor_verification_requests (
  id              uuid primary key default uuidv7(),
  tutor_id        uuid not null references tutor_profiles,
  country_code    char(2) not null references countries,
  status          text not null default 'DRAFT'
                    check (status in ('DRAFT', 'PENDING_REVIEW', 'NEEDS_INFO', 'VERIFIED', 'REJECTED')),
  origin          text not null default 'NEW' check (origin in ('NEW', 'CHANGE')),   -- CHANGE: a verified tutor changed a qualification or a document
  submitted_at    timestamptz,
  reviewed_by     uuid references users,
  reviewed_at     timestamptz,
  reason_code     text check (reason_code is null or reason_code ~ '^[A-Z_]{2,40}$'),  -- what the tutor is told
  reviewer_notes  text check (reviewer_notes is null or char_length(reviewer_notes) <= 500), -- internal; never shown to the tutor
  created_at      timestamptz not null default now(),
  updated_at      timestamptz not null default now(),
  version         int not null default 0,
  check (status = 'DRAFT' or submitted_at is not null)
);
create unique index ux_tutor_verification_open on tutor_verification_requests (tutor_id)
  where status in ('DRAFT', 'PENDING_REVIEW', 'NEEDS_INFO');
create index ix_tutor_verification_queue on tutor_verification_requests (status, submitted_at, id)
  where status in ('PENDING_REVIEW', 'NEEDS_INFO');
create index ix_tutor_verification_tutor on tutor_verification_requests (tutor_id, created_at desc);

create table tutor_verification_documents (
  request_id      uuid not null references tutor_verification_requests on delete cascade,
  requirement_id  uuid not null references verification_requirements,
  media_id        uuid not null references media,           -- purpose VERIFICATION_DOC: the tutor and platform reviewers only
  status          text not null default 'PENDING' check (status in ('PENDING', 'ACCEPTED', 'REJECTED')),
  reason_code     text check (reason_code is null or reason_code ~ '^[A-Z_]{2,40}$'),
  created_at      timestamptz not null default now(),
  updated_at      timestamptz not null default now(),
  primary key (request_id, requirement_id)
);
create index ix_tutor_verification_doc_media on tutor_verification_documents (media_id);

-- Data governance (M21a rules): the retention of rejected verification requests. A platform default that is a PLACEHOLDER pending
-- counsel (legally_reviewed stays false), long on purpose, and inert while governance.retention.enabled is off.
insert into retention_policies (scope_type, data_category, retention_days, action) values
  ('PLATFORM', 'TUTOR_REJECTED_REQUESTS', 365, 'DELETE')
on conflict do nothing;
