-- M19 · digital library (Database_Design §4.23; Implementation_Plan M19; spec §33 to §35; Spec_Review R-06, D33, D42).
--
-- Created here: resource_categories, library_resources, resource_access_rules, resource_collections and
-- resource_collection_items. The module ships switched off (feature flag `library`, R__20; entitlement in R__30).
--
-- Deviations from the design doc (also noted there, "As built: M19"):
--   * school_id is NOT NULL on every table and owner_type is SCHOOL or TEACHER: media is read through its owning context and the
--     LIBRARY purpose has only the SCHOOL context, so platform-owned, organization-owned and licensed content (PLATFORM,
--     ORGANIZATION, LICENSED_CONTENT, TUTOR, USER owners) is not built yet; the CHECK is widened by the migration that builds it.
--     organization_id and owner_user_id are therefore not columns (created_by is the owner of a TEACHER resource).
--   * Tenant isolation by composite foreign keys: a rule, a category, a grade level, a subject, a class and a collection item can
--     only name rows of the resource's own school.
--   * moderation_case_id, moderation_hidden_at (and moderation_provisional for a copyright report that hides a resource until it
--     is decided) and deleted_at are the takedown and evidence-hold columns of the U-27 pattern; taken_down_by/at record a school
--     manager's own takedown (status TAKEN_DOWN).
--   * Exactly one of media_id and external_url (a published resource must have it; drafts and withdrawn resources may have none),
--     and there is no hosted video (D33): a VIDEO or LINK resource is a link only.
--   * Licence rules in the database: a published resource carries a rights attestation and a known licence, and only a licence
--     that lets the school hand out copies (OWNED, CC_*, PUBLIC_DOMAIN) can be downloadable.

create table resource_categories (
  id              uuid primary key default uuidv7(),
  school_id       uuid not null references schools,
  parent_id       uuid,
  name_i18n       jsonb not null check (jsonb_typeof(name_i18n) = 'object' and name_i18n <> '{}'::jsonb),
  sort_order      smallint not null default 0,
  -- std
  created_at      timestamptz not null default now(),
  updated_at      timestamptz not null default now(),
  version         int not null default 0,
  unique (id, school_id),
  foreign key (parent_id, school_id) references resource_categories (id, school_id),
  check (parent_id is distinct from id)
);
create index ix_resource_categories_school on resource_categories (school_id, sort_order, id);

create table library_resources (
  id                  uuid primary key default uuidv7(),
  school_id           uuid not null references schools,
  owner_type          text not null check (owner_type in ('SCHOOL', 'TEACHER')),
  title               text not null check (char_length(title) between 1 and 200),
  description         text check (description is null or char_length(description) <= 4000),
  resource_type       text not null check (resource_type in ('BOOK', 'NOTES', 'PDF', 'DOCUMENT', 'PRESENTATION', 'AUDIO', 'VIDEO',
                        'REVISION', 'EXAM_PAPER', 'LINK')),
  media_id            uuid references media,
  external_url        text check (external_url is null or (char_length(external_url) <= 2048 and external_url ~ '^https?://[^\s]+$')),
  language_code       text references languages,
  grade_level_id      uuid,
  subject_id          uuid,
  category_id         uuid,
  author_name         text check (author_name is null or char_length(author_name) <= 200),
  publisher           text check (publisher is null or char_length(publisher) <= 200),
  isbn                text check (isbn is null or char_length(isbn) <= 20),
  license_type        text not null default 'UNKNOWN' check (license_type in ('OWNED', 'CC_BY', 'CC_BY_SA', 'CC_BY_NC', 'PUBLIC_DOMAIN',
                        'LICENSED', 'UNKNOWN')),
  license_details     text check (license_details is null or char_length(license_details) <= 1000),
  rights_confirmed_by uuid references users,              -- the person who attested that they may share it (spec §35)
  rights_confirmed_at timestamptz,
  is_downloadable     boolean not null default false,
  status              text not null default 'DRAFT' check (status in ('DRAFT', 'PENDING_REVIEW', 'PUBLISHED', 'TAKEN_DOWN', 'ARCHIVED')),
  takedown_reason     text check (takedown_reason is null or char_length(takedown_reason) <= 500),
  taken_down_by       uuid references users,
  taken_down_at       timestamptz,
  published_at        timestamptz,
  created_by          uuid not null references users,
  -- moderation (U-27): a case holds the evidence, hiding keeps the original and is honoured by the one visibility predicate
  moderation_case_id      uuid,
  moderation_hidden_at    timestamptz,
  moderation_provisional  boolean not null default false,
  deleted_at          timestamptz,
  -- std
  created_at          timestamptz not null default now(),
  updated_at          timestamptz not null default now(),
  version             int not null default 0,
  unique (id, school_id),
  foreign key (grade_level_id, school_id) references grade_levels (id, school_id),
  foreign key (subject_id, school_id) references subjects (id, school_id),
  foreign key (category_id, school_id) references resource_categories (id, school_id),
  check (num_nonnulls(media_id, external_url) <= 1),
  check (status not in ('PENDING_REVIEW', 'PUBLISHED') or num_nonnulls(media_id, external_url) = 1),
  check (resource_type not in ('LINK', 'VIDEO') or media_id is null),                      -- no hosted video (D33)
  check (status <> 'PUBLISHED' or (rights_confirmed_at is not null and rights_confirmed_by is not null and license_type <> 'UNKNOWN')),
  check (not is_downloadable or license_type in ('OWNED', 'CC_BY', 'CC_BY_SA', 'CC_BY_NC', 'PUBLIC_DOMAIN')),
  check (not is_downloadable or media_id is not null or status in ('DRAFT', 'ARCHIVED', 'TAKEN_DOWN')),
  check (status <> 'TAKEN_DOWN' or taken_down_at is not null)
);
-- one file belongs to one resource
create unique index ux_library_resources_media on library_resources (media_id) where media_id is not null;
create index ix_library_resources_school on library_resources (school_id, id desc) where deleted_at is null;
create index ix_library_resources_creator on library_resources (created_by, id desc) where deleted_at is null;
create index ix_library_resources_grade on library_resources (school_id, grade_level_id, id desc)
  where deleted_at is null and grade_level_id is not null;
create index ix_library_resources_subject on library_resources (school_id, subject_id, id desc)
  where deleted_at is null and subject_id is not null;
create index ix_library_resources_category on library_resources (category_id) where category_id is not null;
create index ix_library_resources_moderation_case on library_resources (moderation_case_id) where moderation_case_id is not null;
-- title search (ILIKE '%text%' and similarity)
create index ix_library_resources_title_trgm on library_resources using gin (title gin_trgm_ops) where deleted_at is null;

-- Any matching rule grants access; no rules = the owner and the school's library managers only (R-06).
create table resource_access_rules (
  id              uuid primary key default uuidv7(),
  resource_id     uuid not null,
  school_id       uuid not null,
  rule_type       text not null check (rule_type in ('PUBLIC', 'SCHOOL', 'GRADE_LEVEL', 'CLASS', 'USER')),
  grade_level_id  uuid,
  class_id        uuid,
  user_id         uuid references users,
  audience_roles  text[] not null default '{STUDENT,TEACHER,GUARDIAN}'
                    check (cardinality(audience_roles) between 1 and 3 and audience_roles <@ array['STUDENT', 'TEACHER', 'GUARDIAN']),
  created_at      timestamptz not null default now(),
  foreign key (resource_id, school_id) references library_resources (id, school_id) on delete cascade,
  foreign key (grade_level_id, school_id) references grade_levels (id, school_id),
  foreign key (class_id, school_id) references classes (id, school_id),
  check ((rule_type in ('PUBLIC', 'SCHOOL') and num_nonnulls(grade_level_id, class_id, user_id) = 0)
      or (rule_type = 'GRADE_LEVEL' and grade_level_id is not null and num_nonnulls(class_id, user_id) = 0)
      or (rule_type = 'CLASS' and class_id is not null and num_nonnulls(grade_level_id, user_id) = 0)
      or (rule_type = 'USER' and user_id is not null and num_nonnulls(grade_level_id, class_id) = 0))
);
create index ix_resource_access_rules_resource on resource_access_rules (resource_id);
create index ix_resource_access_rules_class on resource_access_rules (class_id) where class_id is not null;
create index ix_resource_access_rules_grade on resource_access_rules (grade_level_id) where grade_level_id is not null;
create index ix_resource_access_rules_user on resource_access_rules (user_id) where user_id is not null;
create index ix_resource_access_rules_public on resource_access_rules (resource_id) where rule_type = 'PUBLIC';

create table resource_collections (
  id              uuid primary key default uuidv7(),
  school_id       uuid not null references schools,
  owner_id        uuid not null references users,
  title           text not null check (char_length(title) between 1 and 200),
  description     text check (description is null or char_length(description) <= 2000),
  visibility      text not null default 'PRIVATE' check (visibility in ('PRIVATE', 'SCHOOL')),
  deleted_at      timestamptz,
  -- std
  created_at      timestamptz not null default now(),
  updated_at      timestamptz not null default now(),
  version         int not null default 0,
  unique (id, school_id)
);
create index ix_resource_collections_school on resource_collections (school_id, id desc) where deleted_at is null;
create index ix_resource_collections_owner on resource_collections (owner_id, id desc) where deleted_at is null;

create table resource_collection_items (
  collection_id   uuid not null,
  school_id       uuid not null,
  resource_id     uuid not null,
  sort_order      int not null default 0,
  created_at      timestamptz not null default now(),
  primary key (collection_id, resource_id),
  foreign key (collection_id, school_id) references resource_collections (id, school_id) on delete cascade,
  foreign key (resource_id, school_id) references library_resources (id, school_id)
);
create index ix_resource_collection_items_resource on resource_collection_items (resource_id);

-- Retention (M21a checklist, governance README): deleted resources are tombstones that the library's own retention job removes for
-- good once their school's period has passed. A PLACEHOLDER pending counsel (U-10), long on purpose; the job does nothing while
-- governance.retention.enabled is off.
insert into retention_policies (scope_type, data_category, retention_days, action) values
  ('PLATFORM', 'LIBRARY_DELETED_RESOURCES', 365, 'DELETE');
