-- D75 printable certificates of earned badges (rule book docs/Certificate_Rules.md). Each school may configure any number of certificate
-- templates (a closed design vocabulary plus short plain texts per content language) and upload its own art (a background, an emblem,
-- scanned signatures). A certificate itself is never stored: the API returns the data of an earned, not revoked badge and the browser prints.
-- School-owned rows carry school_id with composite foreign keys (Database_Design section 1).

-- the new media purpose: the school's certificate art (the media module also makes a LARGE rendition for it)
alter table media drop constraint media_purpose_check;
alter table media add constraint media_purpose_check
  check (purpose in ('AVATAR', 'POST', 'STORY', 'MESSAGE', 'PORTFOLIO', 'SUBMISSION', 'ASSIGNMENT', 'LIBRARY', 'COURSE',
                     'RECORDING', 'TRANSCRIPT', 'VERIFICATION_DOC', 'IMPORT_FILE', 'REPORT', 'BRANDING', 'SAFEGUARDING',
                     'ID_PHOTO', 'GROUP_CLASS', 'REPORT_EXPORT', 'CERTIFICATE_ART'));

create table certificate_art (                     -- C5: an image the school uploaded for its certificates
  id              uuid primary key default uuidv7(),
  school_id       uuid not null references schools,
  kind            text not null check (kind in ('BACKGROUND', 'EMBLEM', 'SIGNATURE')),
  name            text not null check (char_length(name) between 1 and 80),
  media_id        uuid not null references media,   -- purpose CERTIFICATE_ART, context SCHOOL; read through this row only
  is_active       boolean not null default true,
  created_by      uuid references users,
  unique (id, school_id),
  unique (media_id),
  -- std
  created_at      timestamptz not null default now(),
  updated_at      timestamptz not null default now(),
  version         int not null default 0
);
create index ix_certificate_art_school on certificate_art (school_id, kind, id desc);
create index ix_certificate_art_creator on certificate_art (created_by) where created_by is not null;

create table certificate_templates (               -- C4: a closed vocabulary plus short plain texts
  id                 uuid primary key default uuidv7(),
  school_id          uuid not null references schools,
  name               text not null check (char_length(name) between 1 and 80),
  design             text not null check (design in ('CLASSIC', 'RIBBON', 'STARS', 'MODERN', 'PLAIN')),
  palette            text not null check (palette in ('GRAPE', 'SKY', 'MEADOW', 'SUNSHINE', 'CORAL', 'SLATE')),
  page_size          text not null default 'A4' check (page_size in ('A4', 'LETTER')),
  orientation        text not null default 'LANDSCAPE' check (orientation in ('LANDSCAPE', 'PORTRAIT')),
  texts              jsonb not null default '{}'::jsonb check (jsonb_typeof(texts) = 'object'),     -- language -> {headline, presented, closing}
  options            jsonb not null default '{}'::jsonb check (jsonb_typeof(options) = 'object'),   -- showLogo, showSchoolName, showBadgeIcon, showBadgeDescription, showDate
  background_art_id  uuid,
  emblem_art_id      uuid,
  is_default         boolean not null default false,
  is_active          boolean not null default true,
  created_by         uuid references users,
  foreign key (background_art_id, school_id) references certificate_art (id, school_id),
  foreign key (emblem_art_id, school_id) references certificate_art (id, school_id),
  check (not is_default or is_active),             -- an inactive template is never the default
  unique (id, school_id),
  -- std
  created_at         timestamptz not null default now(),
  updated_at         timestamptz not null default now(),
  version            int not null default 0
);
create unique index ux_certificate_templates_default on certificate_templates (school_id) where is_default and is_active;
create index ix_certificate_templates_school on certificate_templates (school_id, is_active, id desc);
create index ix_certificate_templates_background on certificate_templates (background_art_id, school_id) where background_art_id is not null;
create index ix_certificate_templates_emblem on certificate_templates (emblem_art_id, school_id) where emblem_art_id is not null;
create index ix_certificate_templates_creator on certificate_templates (created_by) where created_by is not null;

create table certificate_template_signatures (     -- C4: up to two signature blocks; the names are typed, not linked to accounts (C7.4)
  template_id     uuid not null,
  school_id       uuid not null references schools,
  position        smallint not null check (position between 1 and 2),
  name            text not null check (char_length(name) between 1 and 80),
  titles          jsonb not null default '{}'::jsonb check (jsonb_typeof(titles) = 'object'),     -- language -> title
  art_id          uuid,
  primary key (template_id, position),
  foreign key (template_id, school_id) references certificate_templates (id, school_id) on delete cascade,
  foreign key (art_id, school_id) references certificate_art (id, school_id)
);
create index ix_certificate_signatures_school on certificate_template_signatures (school_id);
create index ix_certificate_signatures_art on certificate_template_signatures (art_id, school_id) where art_id is not null;

create table certificate_template_badges (         -- C4: a badge has at most one template (assigning it moves it)
  school_id       uuid not null references schools,
  badge_id        uuid primary key,
  template_id     uuid not null,
  foreign key (badge_id, school_id) references badges (id, school_id),
  foreign key (template_id, school_id) references certificate_templates (id, school_id) on delete cascade
);
create index ix_certificate_template_badges_template on certificate_template_badges (template_id, school_id);
create index ix_certificate_template_badges_school on certificate_template_badges (school_id);
