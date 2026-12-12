-- M47d · tutor marketplace: HOME group classes, no money (docs/Tutor_Marketplace.md §1 row 13, §4.4, §6.1; Spec_Review D55 to D64, D66;
-- Database_Design "As built (M47d)"). Provisional version number (renumbered in merge order if another migration lands first).
--
-- tutoring_group_classes   delivery_mode may be HOME: an administrative area (public: where the class is held, as an area only) replaces the media
--                          format; the price per session is OPTIONAL and informative (what families pay the tutor directly: the platform
--                          never collects, holds or commissions it).
-- tutoring_group_sections  delivery_mode (copied from the class when the time is created), the sealed venue (an AES-256-GCM envelope of the
--                          address or meeting place, HomeAddressCipher) readable on demand only, and erased when the section ends.
-- tutoring_group_places    a family's request for a place in a HOME weekly time and the tutor's answer. No amount, currency, hold, payment or
--                          commission column: nothing about money exists for a home place. REQUESTED, ACCEPTED (counts a seat), DECLINED,
--                          CANCELLED, COMPLETED. Learner blocks (source GROUP_PLACE) keep a learner out of two things at once while ACCEPTED.
-- Nothing here stores a surname, a phone number, a street or a family's words in the clear: the venue is only ever stored sealed.

-- --- 1. classes ---------------------------------------------------------------------------------------------------------------

do $$
declare
  c record;
begin
  for c in select conname from pg_constraint
           where conrelid = 'tutoring_group_classes'::regclass and contype = 'c' and pg_get_constraintdef(oid) like '%delivery_mode%' loop
    execute format('alter table tutoring_group_classes drop constraint %I', c.conname);
  end loop;
end $$;
alter table tutoring_group_classes alter column price_per_session_minor drop not null;
alter table tutoring_group_classes alter column media_format drop not null;
alter table tutoring_group_classes add column area_id uuid references administrative_areas (id);
alter table tutoring_group_classes add constraint ck_tutoring_group_classes_delivery check (
  (delivery_mode = 'ONLINE' and media_format is not null and price_per_session_minor is not null and area_id is null)
  or (delivery_mode = 'HOME' and media_format is null and area_id is not null));

-- --- 2. sections ---------------------------------------------------------------------------------------------------------------

alter table tutoring_group_sections add column delivery_mode text not null default 'ONLINE' check (delivery_mode in ('ONLINE', 'HOME'));
alter table tutoring_group_sections add column venue_envelope text;      -- v1.<keyId>.<nonce>.<ciphertext+tag>, bound to group-section:<id>:venue
alter table tutoring_group_sections add column venue_set_at timestamptz;
do $$
declare
  c record;
begin
  for c in select conname from pg_constraint
           where conrelid = 'tutoring_group_sections'::regclass and contype = 'c' and pg_get_constraintdef(oid) like '%published_at IS NOT NULL%' loop
    execute format('alter table tutoring_group_sections drop constraint %I', c.conname);
  end loop;
end $$;
alter table tutoring_group_sections add constraint ck_tutoring_group_sections_published check (
  status = 'DRAFT' or (published_at is not null and currency_code is not null and country_code is not null and session_minutes is not null
                       and min_learners is not null and max_learners is not null and age_groups is not null
                       and (delivery_mode = 'HOME' or (price_per_session_minor is not null and media_format is not null))));
alter table tutoring_group_sections add constraint ck_tutoring_group_sections_home check (delivery_mode = 'ONLINE' or media_format is null);
-- the venue exists only for a HOME time that has not ended (the service asks for it before a time is published); its date goes with it
alter table tutoring_group_sections add constraint ck_tutoring_group_sections_venue check (
  (venue_envelope is null) = (venue_set_at is null)
  and (venue_envelope is null or (delivery_mode = 'HOME' and status not in ('COMPLETED', 'CANCELLED'))));

-- --- 3. places ----------------------------------------------------------------------------------------------------------------

create table tutoring_group_places (
  id             uuid primary key default uuidv7(),
  section_id     uuid not null references tutoring_group_sections (id),
  learner_id     uuid not null references tutoring_learners (id) on delete cascade,
  requested_by   uuid references users (id),                       -- the adult; the rows of an erased person are deleted
  tutor_id       uuid not null references users (id),
  country_code   char(2) not null references countries,
  status         text not null default 'REQUESTED' check (status in ('REQUESTED', 'ACCEPTED', 'DECLINED', 'CANCELLED', 'COMPLETED')),
  answer_by      timestamptz not null,                             -- an unanswered request ends here (the earlier of the expiry hours and the deadline)
  accepted_at    timestamptz,
  closed_at      timestamptz,
  closed_by_role text check (closed_by_role in ('FAMILY', 'TUTOR', 'PLATFORM', 'SYSTEM')),
  reason_code    text check (reason_code ~ '^[A-Z][A-Z0-9_]{1,39}$'),
  created_at     timestamptz not null default now(),
  updated_at     timestamptz not null default now(),
  version        int not null default 0,
  check ((status in ('ACCEPTED', 'COMPLETED')) <= (accepted_at is not null)),
  check ((status in ('DECLINED', 'CANCELLED', 'COMPLETED')) = (closed_at is not null and closed_by_role is not null and reason_code is not null))
);
-- one live place (a request, an accepted place) per learner and weekly time
create unique index ux_tutoring_group_places_live on tutoring_group_places (section_id, learner_id) where status in ('REQUESTED', 'ACCEPTED', 'COMPLETED');
create index ix_tutoring_group_places_section on tutoring_group_places (section_id, status);
create index ix_tutoring_group_places_family on tutoring_group_places (requested_by, created_at desc, id desc) where requested_by is not null;
create index ix_tutoring_group_places_learner on tutoring_group_places (learner_id);
create index ix_tutoring_group_places_tutor on tutoring_group_places (tutor_id);
create index ix_tutoring_group_places_due on tutoring_group_places (answer_by) where status = 'REQUESTED';

create function tutoring_group_places_transition() returns trigger language plpgsql as $$
begin
  if new.status = old.status then
    return new;
  end if;
  if (old.status, new.status) in (
      ('REQUESTED', 'ACCEPTED'), ('REQUESTED', 'DECLINED'), ('REQUESTED', 'CANCELLED'),
      ('ACCEPTED', 'CANCELLED'), ('ACCEPTED', 'COMPLETED')) then
    return new;
  end if;
  raise exception 'tutoring_group_places: % to % is not allowed', old.status, new.status using errcode = 'check_violation';
end;
$$;
create trigger tr_tutoring_group_places_transition before update of status on tutoring_group_places
  for each row execute function tutoring_group_places_transition();

-- a place may only belong to a weekly time of the home kind (the service checks it first; this is the backstop)
create function tutoring_group_places_home_only() returns trigger language plpgsql as $$
begin
  if not exists (select 1 from tutoring_group_sections where id = new.section_id and delivery_mode = 'HOME') then
    raise exception 'tutoring_group_places: the weekly time is not a home class' using errcode = 'check_violation';
  end if;
  return new;
end;
$$;
create trigger tr_tutoring_group_places_home_only before insert on tutoring_group_places
  for each row execute function tutoring_group_places_home_only();

-- an enrolment (money, a hold) may never belong to a HOME weekly time (the service refuses it first with 404; this is the backstop)
create function tutoring_group_enrolments_online_only() returns trigger language plpgsql as $$
begin
  if exists (select 1 from tutoring_group_sections where id = new.section_id and delivery_mode = 'HOME') then
    raise exception 'tutoring_group_enrolments: the weekly time is a home class' using errcode = 'check_violation';
  end if;
  return new;
end;
$$;
create trigger tr_tutoring_group_enrolments_online_only before insert on tutoring_group_enrolments
  for each row execute function tutoring_group_enrolments_online_only();

-- --- 4. a learner's committed times: places join the lessons, enrolments and home lessons ---------------------------------------

do $$
declare
  c record;
begin
  for c in select conname from pg_constraint
           where conrelid = 'tutoring_learner_blocks'::regclass and contype = 'c' and pg_get_constraintdef(oid) like '%source_type%' loop
    execute format('alter table tutoring_learner_blocks drop constraint %I', c.conname);
  end loop;
end $$;
alter table tutoring_learner_blocks add constraint ck_tutoring_learner_blocks_source
  check (source_type in ('BOOKING', 'GROUP_ENROLMENT', 'HOME_LESSON', 'GROUP_PLACE'));
alter table tutoring_learner_blocks add constraint ck_tutoring_learner_blocks_session
  check ((source_type in ('GROUP_ENROLMENT', 'GROUP_PLACE')) = (session_id is not null));
