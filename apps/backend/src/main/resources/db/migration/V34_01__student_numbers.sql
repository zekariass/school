-- M35 · student numbers, ID cards and transferred status, backend slice (Database_Design §4.35 "As built (M35)").
--
-- Deviations from the design document (also noted there):
--   * student_number_counters.scope_key is '<campus id or SCHOOL>:<ALL or the four-digit year>' (so two campuses with their own
--     format never share a sequence) and 'CARD' for the card numbers of a school. The primary key is the one of the design.
--   * student_number_formats: a format is never edited, a new one replaces the active one (the old stays as history), so the
--     sequence of a campus (and school) continues across prefixes; created_by records who set it.
--   * id_cards: staff cards get their own live-card unique index; status EXPIRED is stamped when an expired card is replaced
--     (the state EXPIRED shown to clients is computed from valid_until); revoked_at and revoked_reason go together with the
--     status; revoked_by; the tenant is tied to templates, staff and credentials by composite keys.
--   * attendance_credentials.id_card_id (Database_Design §4.34 "the card it is printed on"): added here with the card table.
--   * media purpose ID_PHOTO (school-record photo of a card: never served outside the card, never attachable to a post).

alter table media drop constraint media_purpose_check;
alter table media add constraint media_purpose_check
  check (purpose in ('AVATAR', 'POST', 'STORY', 'MESSAGE', 'PORTFOLIO', 'SUBMISSION', 'ASSIGNMENT', 'LIBRARY', 'COURSE',
                     'RECORDING', 'TRANSCRIPT', 'VERIFICATION_DOC', 'IMPORT_FILE', 'REPORT', 'BRANDING', 'SAFEGUARDING',
                     'ID_PHOTO'));

create table student_number_formats (
  id              uuid primary key default uuidv7(),
  school_id       uuid not null references schools,
  campus_id       uuid,
  prefix          text not null default '' check (prefix ~ '^[A-Za-z0-9]{0,12}$'),
  include_year    boolean not null default true,        -- two-digit admission year
  seq_width       smallint not null default 5 check (seq_width between 3 and 9),
  check_digit     boolean not null default true,        -- Luhn digit over the year and the sequence: catches typos
  reset_policy    text not null default 'NEVER' check (reset_policy in ('NEVER', 'YEARLY')),
  is_active       boolean not null default true,
  created_by      uuid not null references users,
  foreign key (campus_id, school_id) references campuses (id, school_id),
  unique (id, school_id),
  -- std
  created_at      timestamptz not null default now(),
  updated_at      timestamptz not null default now(),
  version         int not null default 0,
  check (reset_policy = 'NEVER' or include_year)        -- a yearly sequence is told apart by the year in the number
);
create unique index ux_student_number_format_active on student_number_formats
  (school_id, coalesce(campus_id, '00000000-0000-0000-0000-000000000000'::uuid)) where is_active;
create index ix_student_number_formats_campus on student_number_formats (campus_id, school_id) where campus_id is not null;
create index ix_student_number_formats_created_by on student_number_formats (created_by);

create table student_number_counters (                  -- one row locked per allocation
  school_id       uuid not null references schools,
  scope_key       text not null,
  next_value      bigint not null default 1 check (next_value >= 1),
  primary key (school_id, scope_key)
);

create table id_card_templates (
  id              uuid primary key default uuidv7(),
  school_id       uuid not null references schools,
  subject_type    text not null default 'STUDENT' check (subject_type in ('STUDENT', 'STAFF')),
  name            text not null check (char_length(name) between 1 and 100),
  layout          jsonb not null check (jsonb_typeof(layout) = 'object'),
  shows_photo     boolean not null default true,
  shows_qr        boolean not null default true,
  validity_months smallint not null default 12 check (validity_months between 1 and 36),
  is_active       boolean not null default true,
  unique (id, school_id),
  -- std
  created_at      timestamptz not null default now(),
  updated_at      timestamptz not null default now(),
  version         int not null default 0
);
create index ix_id_card_templates_school on id_card_templates (school_id, subject_type) where is_active;

create table id_cards (
  id              uuid primary key default uuidv7(),
  school_id       uuid not null references schools,
  subject_type    text not null default 'STUDENT' check (subject_type in ('STUDENT', 'STAFF')),
  student_id      uuid references student_profiles,
  staff_id        uuid,
  template_id     uuid not null,
  card_no         text not null,
  photo_media_id  uuid references media,                -- purpose ID_PHOTO
  credential_id   uuid,                                 -- the QR printed on the card (the M7e attendance credential)
  status          text not null default 'ACTIVE' check (status in ('ACTIVE', 'REPLACED', 'REVOKED', 'EXPIRED')),
  issued_by       uuid not null references users,
  issued_at       timestamptz not null default now(),
  valid_until     date,
  printed_at      timestamptz,
  revoked_at      timestamptz,
  revoked_by      uuid references users,
  revoked_reason  text check (revoked_reason in ('LOST', 'DAMAGED', 'REPLACED', 'LEFT_SCHOOL', 'TRANSFERRED', 'SUSPECTED_COPY',
                                                 'OTHER')),
  check (num_nonnulls(student_id, staff_id) = 1),
  check ((subject_type = 'STUDENT') = (student_id is not null)),
  check ((status in ('REPLACED', 'REVOKED')) = (revoked_at is not null)),
  check ((revoked_at is null) = (revoked_reason is null)),
  foreign key (template_id, school_id) references id_card_templates (id, school_id),
  foreign key (staff_id, school_id) references school_staff (id, school_id),
  foreign key (credential_id, school_id) references attendance_credentials (id, school_id),
  unique (id, school_id),
  unique (school_id, card_no),
  -- std
  created_at      timestamptz not null default now(),
  updated_at      timestamptz not null default now(),
  version         int not null default 0
);
create unique index ux_id_card_active on id_cards (student_id) where student_id is not null and status = 'ACTIVE';
create unique index ux_id_card_active_staff on id_cards (staff_id) where staff_id is not null and status = 'ACTIVE';
create index ix_id_cards_school on id_cards (school_id, issued_at desc, id desc);
create index ix_id_cards_student on id_cards (student_id, issued_at desc) where student_id is not null;
create index ix_id_cards_staff on id_cards (staff_id, issued_at desc) where staff_id is not null;
create index ix_id_cards_template on id_cards (template_id, school_id);
create index ix_id_cards_photo on id_cards (photo_media_id) where photo_media_id is not null;
create index ix_id_cards_credential on id_cards (credential_id, school_id) where credential_id is not null;
create index ix_id_cards_issued_by on id_cards (issued_by);
create index ix_id_cards_revoked_by on id_cards (revoked_by) where revoked_by is not null;

-- The card an attendance credential is printed on (Database_Design §4.34). A card that a retention purge removes leaves its
-- credential (already revoked) standing: only the link goes.
alter table attendance_credentials add column id_card_id uuid;
alter table attendance_credentials add constraint fk_attendance_credentials_card
  foreign key (id_card_id, school_id) references id_cards (id, school_id) on delete set null (id_card_id);
create index ix_attendance_credentials_card on attendance_credentials (id_card_id, school_id) where id_card_id is not null;

-- Retention (M21a checklist): a placeholder platform default, long on purpose, nothing is purged while governance.retention.enabled
-- is off. The period runs from the day a card was revoked, replaced or expired.
insert into retention_policies (scope_type, data_category, retention_days, action) values
  ('PLATFORM', 'ID_CARDS', 1095, 'DELETE');
