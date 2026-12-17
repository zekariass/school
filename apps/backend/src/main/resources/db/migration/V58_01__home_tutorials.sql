-- M48 · home tutorials: requests of a family for a tutor to come to the child's home (docs/Tutor_Marketplace.md §1 row 13, §4.3, §5;
-- Database_Design §4.27 "As built (M48)"; Spec_Review D55, D57). No money, no commission, no payment of any kind.
--
-- A home request is a conversation about times: the family names 1 to 5 preferred times, the tutor accepts, declines or proposes other
-- times, the family answers a proposal. Only AFTER the tutor accepts does the family give the address, and the address is stored only as an
-- AES-GCM envelope (the key never in the database), readable only by the accepted tutor and the requesting adult, and erased when the
-- arrangement ends or the retention window (tutoring.home_address_retention_days after the last agreed lesson) has passed.
-- The service area is an administrative area (a place, never a coordinate or a street).

create table tutoring_home_requests (
  id                 uuid primary key default uuidv7(),
  learner_id         uuid not null references tutoring_learners (id) on delete cascade,     -- the child (or the adult) the lessons are for; a learner's end ends its requests
  requested_by       uuid not null references users (id),                                  -- the booking adult
  tutor_id           uuid not null references tutor_profiles (user_id) on delete cascade,
  service_id         uuid references tutor_services (id) on delete set null,                -- the HOME service asked for; kept as history when the tutor removes it
  area_id            uuid not null references administrative_areas (id),                    -- where the family is, as an area only (checked against the service's places)
  time_zone          text not null check (char_length(time_zone) between 1 and 64),         -- the tutor's zone when the request was made: the times are shown in it
  buffer_minutes     smallint not null default 0 check (buffer_minutes between 0 and 120), -- the service's buffer then: widens an agreed lesson in the tutor's busy times
  requirements       text check (requirements is null or char_length(requirements) between 1 and 1000),   -- plain text written by the family; erased with the retention
  status             text not null default 'REQUESTED' check (status in ('REQUESTED', 'ACCEPTED', 'DECLINED', 'PROPOSED', 'COMPLETED', 'CANCELLED')),
  expires_at         timestamptz,                                                           -- while REQUESTED or PROPOSED: unanswered by then, the request is cancelled by the system
  closed_by          text check (closed_by in ('FAMILY', 'TUTOR', 'SYSTEM')),
  reason_code        text check (reason_code is null or reason_code ~ '^[A-Z_]{1,40}$'),    -- a code, never text
  closed_at          timestamptz,
  proposed_at        timestamptz,
  accepted_at        timestamptz,
  last_lesson_end_at timestamptz,                                                           -- the end of the last agreed lesson: the retention window of the address starts here
  address_envelope   text check (address_envelope is null or char_length(address_envelope) between 20 and 4000),   -- AES-GCM envelope v1.<keyId>.<nonce>.<ciphertext>; never plaintext
  address_set_at     timestamptz,
  created_at         timestamptz not null default now(),
  updated_at         timestamptz not null default now(),
  version            int not null default 0,
  constraint ck_home_requests_open check ((status in ('REQUESTED', 'PROPOSED')) = (expires_at is not null)),
  constraint ck_home_requests_closed check ((status in ('DECLINED', 'CANCELLED', 'COMPLETED')) = (closed_at is not null)),
  constraint ck_home_requests_closed_by check ((closed_at is not null) = (closed_by is not null)),
  constraint ck_home_requests_agreed check ((accepted_at is null) = (last_lesson_end_at is null)
                                            and (status not in ('ACCEPTED', 'COMPLETED') or accepted_at is not null)
                                            and (status not in ('REQUESTED', 'PROPOSED', 'DECLINED') or accepted_at is null)),
  -- the address exists only while the arrangement is on: given after the acceptance, gone when it ends
  constraint ck_home_requests_address check (address_envelope is null or (status = 'ACCEPTED' and address_set_at is not null)),
  constraint ck_home_requests_proposed check ((proposed_at is not null) or status not in ('PROPOSED'))
);

-- one live request per adult, tutor and learner: a family asks once for a child and waits for the answer (two children may ask the same tutor)
create unique index ux_home_requests_live on tutoring_home_requests (requested_by, tutor_id, learner_id) where status in ('REQUESTED', 'ACCEPTED', 'PROPOSED');
create index ix_home_requests_tutor on tutoring_home_requests (tutor_id, created_at desc, id desc);
create index ix_home_requests_family on tutoring_home_requests (requested_by, created_at desc, id desc);
create index ix_home_requests_learner on tutoring_home_requests (learner_id);
create index ix_home_requests_service on tutoring_home_requests (service_id) where service_id is not null;
create index ix_home_requests_expiry on tutoring_home_requests (expires_at) where expires_at is not null;
create index ix_home_requests_retention on tutoring_home_requests (last_lesson_end_at) where status = 'ACCEPTED';
create index ix_home_requests_closed on tutoring_home_requests (closed_at) where requirements is not null and closed_at is not null;

-- The times of a request: what the family prefers, what the tutor proposes, and what was agreed (the lessons, as instants and a length).
create table tutoring_home_request_times (
  id               uuid not null unique default uuidv7(),              -- an AGREED row is the source of the lesson's block in tutor_time_blocks
  request_id       uuid not null references tutoring_home_requests (id) on delete cascade,
  kind             text not null check (kind in ('PREFERRED', 'PROPOSED', 'AGREED')),
  position         smallint not null check (position between 1 and 5),
  starts_at        timestamptz not null,
  duration_minutes smallint not null check (duration_minutes between 5 and 480),
  primary key (request_id, kind, position)
);
-- the busy times of a tutor are read through the agreed lessons
create index ix_home_request_times_agreed on tutoring_home_request_times (starts_at) where kind = 'AGREED';

-- Forbidden moves are refused by the database as well as by the service: REQUESTED to ACCEPTED, DECLINED, PROPOSED or CANCELLED;
-- PROPOSED to ACCEPTED, DECLINED or CANCELLED; ACCEPTED to COMPLETED or CANCELLED. Nothing leaves DECLINED, COMPLETED or CANCELLED, and who
-- asked, for whom, of whom and where never changes.
create function tutoring_home_requests_guard() returns trigger language plpgsql as $$
begin
  if new.learner_id <> old.learner_id or new.requested_by <> old.requested_by or new.tutor_id <> old.tutor_id or new.area_id <> old.area_id
     or new.created_at <> old.created_at then
    raise exception 'tutoring_home_requests: who, for whom and where cannot change' using errcode = '23514';
  end if;
  if new.status <> old.status and (old.status, new.status) not in (
       ('REQUESTED', 'ACCEPTED'), ('REQUESTED', 'DECLINED'), ('REQUESTED', 'PROPOSED'), ('REQUESTED', 'CANCELLED'),
       ('PROPOSED', 'ACCEPTED'), ('PROPOSED', 'DECLINED'), ('PROPOSED', 'CANCELLED'),
       ('ACCEPTED', 'COMPLETED'), ('ACCEPTED', 'CANCELLED')) then
    raise exception 'tutoring_home_requests: % to % is not a move of a home request', old.status, new.status using errcode = '23514';
  end if;
  return new;
end $$;
create trigger trg_tutoring_home_requests_guard before update on tutoring_home_requests
  for each row execute function tutoring_home_requests_guard();

-- --- the lessons agreed in a home request are commitments of the tutor, like an online booking (M46) ----------------------------------------
-- The block of an agreed lesson is a row of tutor_time_blocks (source HOME_LESSON, source_id = the AGREED row of tutoring_home_request_times), widened
-- by the buffer of the service, so the exclusion constraint of M46 refuses a home lesson that overlaps an online lesson, a group session or another home
-- lesson of the tutor, and the bookable slots never offer the time.
do $$
declare
  c record;
begin
  for c in select conname from pg_constraint
           where conrelid = 'tutor_time_blocks'::regclass and contype = 'c' and pg_get_constraintdef(oid) like '%source_type%' loop
    execute format('alter table tutor_time_blocks drop constraint %I', c.conname);
  end loop;
end $$;
alter table tutor_time_blocks add constraint ck_tutor_time_blocks_source_type check (source_type in ('BOOKING', 'GROUP_SESSION', 'HOME_LESSON'));

-- whatever removes an agreed lesson (the request, the learner, the tutor's profile or an erasure, by cascade) takes its block with it
create function tutoring_home_request_times_release() returns trigger language plpgsql as $$
begin
  if old.kind = 'AGREED' then
    delete from tutor_time_blocks where source_type = 'HOME_LESSON' and source_id = old.id;
  end if;
  return old;
end $$;
create trigger trg_tutoring_home_request_times_release after delete on tutoring_home_request_times
  for each row execute function tutoring_home_request_times_release();
