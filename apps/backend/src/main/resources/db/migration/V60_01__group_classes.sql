-- M47 · tutor marketplace: group classes, ONLINE (docs/Tutor_Marketplace.md §1 rows 6, 8, 10, 11, §4.4, §5, §6, §7.2; Spec_Review D55 to D61;
-- Database_Design "As built (M47)"). Provisional version number (renumbered in merge order if another migration lands first).
--
-- tutoring_group_classes     what a tutor offers to a small group: a reviewed title and description (the listing review, like a service's
--                            words), a subject of the tutor's own, age groups, the media format, the price of one session, the length of a
--                            session, the least and most learners and an optional image (media purpose GROUP_CLASS). DRAFT, PENDING_REVIEW,
--                            PUBLISHED, ARCHIVED. Only ONLINE here: a home group class is a later milestone (no money, a venue note).
-- tutoring_group_sections    one weekly time of a class (day, start time and zone, the first date and a fixed number of sessions, D61) with
--                            an enrolment deadline; the price, length and seat numbers are copied from the class when it is published, so
--                            a later change of the class never changes a section families paid for. DRAFT, OPEN, MIN_REACHED, FULL, RUNNING,
--                            COMPLETED, CANCELLED.
-- tutoring_group_sessions    the occurrences of a published section (instants, daylight saving applied in the section's zone); each takes
--                            the tutor's time through a tutor_time_blocks row (GROUP_SESSION), so the GiST exclusion constraint keeps the
--                            tutor's lessons and other sections off it.
-- tutoring_group_enrolments  a learner's seat in a section, paid in full when enrolling (price x sessions, the snapshot), the commission
--                            copied when paid, a hold while the family pays. One live enrolment per learner and section.
-- tutoring_learner_blocks    a learner's committed times (individual lessons, through a trigger on tutoring_bookings, and group sessions):
--                            a GiST exclusion constraint refuses a learner in two things at once, whatever their kind.
-- tutor_wallet_entries, tutoring_refunds, payments    extended for enrolments: the ledger is written per enrolment, session and entry type,
--                            a refund names the enrolment (and the session when only that session's share goes back), and the payment
--                            core gets the typed column of GROUP_ENROLMENT.
-- Nothing here stores a child's name, a surname, a phone number, an address or a family's words.

-- --- 1. classes ---------------------------------------------------------------------------------------------------------------

create table tutoring_group_classes (
  id                       uuid primary key default uuidv7(),
  tutor_id                 uuid not null references users (id),
  title                    text check (title is null or char_length(title) between 3 and 80),               -- public text: listing review
  description              text check (description is null or char_length(description) between 1 and 2000), -- public text: listing review
  tutor_subject_id         uuid references tutor_subjects (id) on delete set null,
  -- D64: a class is EITHER for adults (exactly ADULT) OR for children (children's groups only); never mixed, never "everybody"
  age_groups               text[] not null check (cardinality(age_groups) between 1 and 3
                             and age_groups <@ array['PRIMARY', 'LOWER_SECONDARY', 'UPPER_SECONDARY', 'ADULT']::text[]
                             and (age_groups = array['ADULT']::text[] or not ('ADULT' = any(age_groups)))),
  delivery_mode            text not null default 'ONLINE' check (delivery_mode = 'ONLINE'),  -- HOME: a later milestone (no money, a venue note)
  media_format             text not null check (media_format in ('VIDEO', 'AUDIO')),
  price_per_session_minor  bigint not null check (price_per_session_minor > 0 and price_per_session_minor <= 1000000000000),
  currency_code            char(3) not null references currencies,
  country_code             char(2) not null references countries,                 -- the tutor's: whose providers and settings apply
  session_minutes          smallint not null check (session_minutes between 5 and 480),
  min_learners             smallint not null check (min_learners >= 1),
  max_learners             smallint not null check (max_learners <= 100),
  image_media_id           uuid references media (id) on delete set null,          -- purpose GROUP_CLASS, reviewed like the listing photo
  approved_image_media_id  uuid references media (id) on delete set null,          -- the image the last listing approval saw (what enrolled families read)
  status                   text not null default 'DRAFT' check (status in ('DRAFT', 'PENDING_REVIEW', 'PUBLISHED', 'ARCHIVED')),
  submitted_at             timestamptz,
  published_at             timestamptz,
  archived_at              timestamptz,
  erased_at                timestamptz,                                          -- the tutor's erasure: the words and the image are gone
  created_at               timestamptz not null default now(),
  updated_at               timestamptz not null default now(),
  version                  int not null default 0,
  check (min_learners <= max_learners),
  check (erased_at is not null or (title is not null and description is not null)),
  check (status <> 'ARCHIVED' or archived_at is not null)
);
create index ix_tutoring_group_classes_tutor on tutoring_group_classes (tutor_id, created_at desc, id desc);
create index ix_tutoring_group_classes_published on tutoring_group_classes (country_code, id) where status = 'PUBLISHED';
create index ix_tutoring_group_classes_image on tutoring_group_classes (image_media_id) where image_media_id is not null;
create index ix_tutoring_group_classes_title_trgm on tutoring_group_classes using gin (lower(title) gin_trgm_ops) where status = 'PUBLISHED';

-- --- 2. sections --------------------------------------------------------------------------------------------------------------

create table tutoring_group_sections (
  id                       uuid primary key default uuidv7(),
  class_id                 uuid not null references tutoring_group_classes (id),
  tutor_id                 uuid not null references users (id),
  day_of_week              smallint not null check (day_of_week between 1 and 7),     -- ISO: 1 = Monday, in the section's zone
  start_time               time not null,
  time_zone                text not null check (char_length(time_zone) between 1 and 64),
  first_session_on         date not null,
  session_count            smallint not null check (session_count between 1 and 52),
  enrolment_deadline       timestamptz not null,
  deadline_moved_at        timestamptz,                                              -- the tutor moved the deadline (once, before it passed)
  -- copied from the class when the section is published (null while DRAFT): what families pay for never changes afterwards
  price_per_session_minor  bigint check (price_per_session_minor > 0),
  currency_code            char(3) references currencies,
  country_code             char(2) references countries,
  media_format             text check (media_format in ('VIDEO', 'AUDIO')),
  session_minutes          smallint check (session_minutes between 5 and 480),
  min_learners             smallint check (min_learners >= 1),
  max_learners             smallint,
  age_groups               text[] check (age_groups is null or (cardinality(age_groups) between 1 and 3
                             and age_groups <@ array['PRIMARY', 'LOWER_SECONDARY', 'UPPER_SECONDARY', 'ADULT']::text[]
                             and (age_groups = array['ADULT']::text[] or not ('ADULT' = any(age_groups))))),
  status                   text not null default 'DRAFT'
                             check (status in ('DRAFT', 'OPEN', 'MIN_REACHED', 'FULL', 'RUNNING', 'COMPLETED', 'CANCELLED')),
  published_at             timestamptz,
  completed_at             timestamptz,
  cancelled_at             timestamptz,
  cancelled_by             uuid references users (id),
  cancelled_by_role        text check (cancelled_by_role in ('TUTOR', 'PLATFORM')),
  cancel_reason            text check (cancel_reason ~ '^[A-Z][A-Z0-9_]{1,39}$'),
  below_minimum_noticed_at timestamptz,
  created_at               timestamptz not null default now(),
  updated_at               timestamptz not null default now(),
  version                  int not null default 0,
  check (status = 'DRAFT' or (published_at is not null and price_per_session_minor is not null and currency_code is not null
                              and country_code is not null and media_format is not null and session_minutes is not null
                              and min_learners is not null and max_learners is not null and age_groups is not null)),
  check (min_learners is null or max_learners is null or min_learners <= max_learners),
  check ((status = 'CANCELLED') = (cancelled_at is not null and cancel_reason is not null)),
  check (status <> 'COMPLETED' or completed_at is not null)
);
create index ix_tutoring_group_sections_class on tutoring_group_sections (class_id, first_session_on, id);
create index ix_tutoring_group_sections_tutor on tutoring_group_sections (tutor_id, created_at desc, id desc);
create index ix_tutoring_group_sections_deadline on tutoring_group_sections (enrolment_deadline) where status in ('OPEN', 'MIN_REACHED', 'FULL');
create index ix_tutoring_group_sections_status on tutoring_group_sections (status, created_at desc, id desc);

-- The section moves of docs §5 (OPEN, MIN_REACHED and FULL follow the confirmed seats until the first session); the service checks the
-- same table (GroupMoney.mayMove); this trigger is the backstop.
create function tutoring_group_sections_transition() returns trigger language plpgsql as $$
begin
  if new.status = old.status then
    return new;
  end if;
  if (old.status, new.status) in (
      ('DRAFT', 'OPEN'),
      ('OPEN', 'MIN_REACHED'), ('OPEN', 'FULL'), ('OPEN', 'CANCELLED'),
      ('MIN_REACHED', 'OPEN'), ('MIN_REACHED', 'FULL'), ('MIN_REACHED', 'RUNNING'), ('MIN_REACHED', 'CANCELLED'),
      ('FULL', 'OPEN'), ('FULL', 'MIN_REACHED'), ('FULL', 'RUNNING'), ('FULL', 'CANCELLED'),
      ('RUNNING', 'COMPLETED'), ('RUNNING', 'CANCELLED')) then
    return new;
  end if;
  raise exception 'tutoring_group_sections: % to % is not allowed', old.status, new.status using errcode = 'check_violation';
end;
$$;
create trigger tr_tutoring_group_sections_transition before update of status on tutoring_group_sections
  for each row execute function tutoring_group_sections_transition();

-- --- 3. sessions --------------------------------------------------------------------------------------------------------------

create table tutoring_group_sessions (
  id          uuid primary key default uuidv7(),
  section_id  uuid not null references tutoring_group_sections (id),
  seq         smallint not null check (seq >= 1),
  starts_at   timestamptz not null,
  ends_at     timestamptz not null,
  -- SCHEDULED; COMPLETED (the tutor was present: paid per enrolment); TUTOR_ABSENT (each family's share of it refunded); CANCELLED
  -- (the section was cancelled before it took place: refunded with the rest of the section)
  status      text not null default 'SCHEDULED' check (status in ('SCHEDULED', 'COMPLETED', 'TUTOR_ABSENT', 'CANCELLED')),
  settled_at  timestamptz,
  constraint ux_tutoring_group_sessions_seq unique (section_id, seq),
  check (ends_at > starts_at),
  check (status = 'SCHEDULED' or settled_at is not null)
);
create index ix_tutoring_group_sessions_due on tutoring_group_sessions (ends_at, id) where status = 'SCHEDULED';
create index ix_tutoring_group_sessions_start on tutoring_group_sessions (starts_at) where status = 'SCHEDULED';

-- --- 4. enrolments ------------------------------------------------------------------------------------------------------------

create table tutoring_group_enrolments (
  id                 uuid primary key default uuidv7(),
  section_id         uuid not null references tutoring_group_sections (id),
  learner_id         uuid references tutoring_learners (id) on delete set null,   -- null once the learner was deleted (afterwards) or erased
  booked_by          uuid references users (id),                                  -- the booking adult; null after their erasure (the accounting row stays)
  tutor_id           uuid not null references users (id),
  amount_minor       bigint not null check (amount_minor > 0 and amount_minor <= 1000000000000),   -- price x sessions paid for
  currency_code      char(3) not null references currencies,
  country_code       char(2) not null references countries,
  sessions_paid      smallint not null check (sessions_paid between 1 and 52),
  commission_bps     integer check (commission_bps between 0 and 10000),          -- copied from tutoring.commission_bps when paid
  status             text not null default 'HELD' check (status in ('HELD', 'EXPIRED', 'CONFIRMED', 'COMPLETED', 'CANCELLED', 'REFUNDED')),
  hold_expires_at    timestamptz not null,
  payment_id         uuid references payments (id),
  confirmed_at       timestamptz,
  completed_at       timestamptz,
  cancelled_at       timestamptz,
  cancelled_by       uuid references users (id),
  cancelled_by_role  text check (cancelled_by_role in ('FAMILY', 'TUTOR', 'PLATFORM')),
  cancel_reason      text check (cancel_reason ~ '^[A-Z][A-Z0-9_]{1,39}$'),
  -- after a cancellation: the first sessions (1..kept_sessions) stay paid to the tutor, the rest were refunded
  kept_sessions      smallint check (kept_sessions >= 0),
  created_at         timestamptz not null default now(),
  updated_at         timestamptz not null default now(),
  version            int not null default 0,
  check (status not in ('CONFIRMED', 'COMPLETED', 'CANCELLED')
         or (payment_id is not null and commission_bps is not null and confirmed_at is not null)),
  check ((status = 'CANCELLED') = (cancelled_at is not null and cancel_reason is not null and kept_sessions is not null)),
  check ((cancelled_at is null) = (cancelled_by_role is null)),
  check (kept_sessions is null or kept_sessions <= sessions_paid),
  check (status <> 'COMPLETED' or completed_at is not null)
);
-- one live seat per learner and section (a hold that ran out leaves room for a new one)
create unique index ux_tutoring_group_enrolments_learner on tutoring_group_enrolments (section_id, learner_id)
  where status in ('HELD', 'CONFIRMED', 'COMPLETED') and learner_id is not null;
create index ix_tutoring_group_enrolments_section on tutoring_group_enrolments (section_id, status);
create index ix_tutoring_group_enrolments_family on tutoring_group_enrolments (booked_by, created_at desc, id desc) where booked_by is not null;
create index ix_tutoring_group_enrolments_learner on tutoring_group_enrolments (learner_id) where learner_id is not null;
create index ix_tutoring_group_enrolments_held on tutoring_group_enrolments (hold_expires_at) where status = 'HELD';
create index ix_tutoring_group_enrolments_payment on tutoring_group_enrolments (payment_id) where payment_id is not null;
create index ix_tutoring_group_enrolments_tutor on tutoring_group_enrolments (tutor_id);

create function tutoring_group_enrolments_transition() returns trigger language plpgsql as $$
begin
  if new.status = old.status then
    return new;
  end if;
  if (old.status, new.status) in (
      ('HELD', 'CONFIRMED'), ('HELD', 'EXPIRED'), ('EXPIRED', 'CONFIRMED'), ('EXPIRED', 'REFUNDED'),
      ('CONFIRMED', 'CANCELLED'), ('CONFIRMED', 'COMPLETED')) then
    return new;
  end if;
  raise exception 'tutoring_group_enrolments: % to % is not allowed', old.status, new.status using errcode = 'check_violation';
end;
$$;
create trigger tr_tutoring_group_enrolments_transition before update of status on tutoring_group_enrolments
  for each row execute function tutoring_group_enrolments_transition();

-- --- 5. a learner's committed times: one table for individual lessons and group sessions ------------------------------------

create table tutoring_learner_blocks (
  id           uuid primary key default uuidv7(),
  learner_id   uuid not null references tutoring_learners (id) on delete cascade,
  period       tstzrange not null,
  source_type  text not null check (source_type in ('BOOKING', 'GROUP_ENROLMENT', 'HOME_LESSON')),
  source_id    uuid not null,
  session_id   uuid references tutoring_group_sessions (id),     -- GROUP_ENROLMENT: the session of the enrolment
  active       boolean not null default true,
  check (not isempty(period) and not lower_inf(period) and not upper_inf(period)),
  check ((source_type = 'GROUP_ENROLMENT') = (session_id is not null)),
  constraint ex_tutoring_learner_blocks_overlap exclude using gist (learner_id with =, period with &&) where (active)
);
create unique index ux_tutoring_learner_blocks_source on tutoring_learner_blocks (source_type, source_id, coalesce(session_id, source_id));
create index ix_tutoring_learner_blocks_session on tutoring_learner_blocks (session_id) where session_id is not null;

-- An individual lesson's block follows its booking: written with it and live exactly while the booking is (HELD, CONFIRMED, IN_PROGRESS),
-- the statuses of the bookings' own exclusion constraint. A clash with a group session raises the learner blocks' constraint, which the
-- hold answers as tutoring.learner_busy. The booking code does not need to know.
create function tutoring_bookings_learner_block() returns trigger language plpgsql as $$
declare
  live boolean := new.status in ('HELD', 'CONFIRMED', 'IN_PROGRESS') and new.learner_id is not null;
begin
  if tg_op = 'INSERT' then
    if new.learner_id is not null then
      insert into tutoring_learner_blocks (learner_id, period, source_type, source_id, active)
      values (new.learner_id, tstzrange(new.starts_at, new.ends_at, '[)'), 'BOOKING', new.id, live);
    end if;
    return new;
  end if;
  if new.learner_id is null then
    delete from tutoring_learner_blocks where source_type = 'BOOKING' and source_id = new.id;
    return new;
  end if;
  update tutoring_learner_blocks set active = live where source_type = 'BOOKING' and source_id = new.id and active <> live;
  return new;
end;
$$;
create trigger tr_tutoring_bookings_learner_block after insert or update of status, learner_id on tutoring_bookings
  for each row execute function tutoring_bookings_learner_block();

insert into tutoring_learner_blocks (learner_id, period, source_type, source_id, active)
select learner_id, tstzrange(starts_at, ends_at, '[)'), 'BOOKING', id, status in ('HELD', 'CONFIRMED', 'IN_PROGRESS')
  from tutoring_bookings where learner_id is not null;

-- The lessons agreed in a home request (M48) are the learner's commitments too: an AGREED time writes its learner block (a clash is the
-- constraint's refusal: HomeRequestService answers tutoring.learner_busy), the request's status keeps it live only while ACCEPTED, and
-- whatever removes the time removes the block (the release function of M48, extended).
create function tutoring_home_request_times_learner_block() returns trigger language plpgsql as $$
begin
  insert into tutoring_learner_blocks (learner_id, period, source_type, source_id, active)
  select r.learner_id, tstzrange(new.starts_at, new.starts_at + make_interval(mins => new.duration_minutes), '[)'), 'HOME_LESSON', new.id, true
    from tutoring_home_requests r where r.id = new.request_id;
  return new;
end;
$$;
create trigger tr_tutoring_home_request_times_learner_block after insert on tutoring_home_request_times
  for each row when (new.kind = 'AGREED') execute function tutoring_home_request_times_learner_block();

create or replace function tutoring_home_request_times_release() returns trigger language plpgsql as $$
begin
  if old.kind = 'AGREED' then
    delete from tutor_time_blocks where source_type = 'HOME_LESSON' and source_id = old.id;
    delete from tutoring_learner_blocks where source_type = 'HOME_LESSON' and source_id = old.id;
  end if;
  return old;
end $$;

create function tutoring_home_requests_learner_blocks() returns trigger language plpgsql as $$
begin
  update tutoring_learner_blocks b set active = (new.status = 'ACCEPTED')
    from tutoring_home_request_times t
   where t.request_id = new.id and t.kind = 'AGREED' and b.source_type = 'HOME_LESSON' and b.source_id = t.id
     and b.active <> (new.status = 'ACCEPTED');
  return new;
end;
$$;
create trigger tr_tutoring_home_requests_learner_blocks after update of status on tutoring_home_requests
  for each row when (new.status is distinct from old.status) execute function tutoring_home_requests_learner_blocks();

-- back-fill the agreed lessons of accepted requests; one that overlaps something already written is kept inactive (the data predates the rule)
do $$
declare
  t record;
begin
  for t in select h.id, r.learner_id, h.starts_at, h.duration_minutes, r.status
             from tutoring_home_request_times h join tutoring_home_requests r on r.id = h.request_id
            where h.kind = 'AGREED' order by h.starts_at, h.id loop
    begin
      insert into tutoring_learner_blocks (learner_id, period, source_type, source_id, active)
      values (t.learner_id, tstzrange(t.starts_at, t.starts_at + make_interval(mins => t.duration_minutes), '[)'), 'HOME_LESSON', t.id,
              t.status = 'ACCEPTED');
    exception when exclusion_violation then
      insert into tutoring_learner_blocks (learner_id, period, source_type, source_id, active)
      values (t.learner_id, tstzrange(t.starts_at, t.starts_at + make_interval(mins => t.duration_minutes), '[)'), 'HOME_LESSON', t.id, false);
    end;
  end loop;
end $$;

-- --- 6. money: the ledger, refunds and the typed payment column, for enrolments -------------------------------------------------

alter table tutor_wallet_entries add column group_enrolment_id uuid references tutoring_group_enrolments (id);
alter table tutor_wallet_entries add column group_session_id uuid references tutoring_group_sessions (id);
-- the source CHECK of M46 (a booking unless a payout) is replaced: dropped by its definition, not by a generated name
do $$
declare
  c record;
begin
  for c in select conname from pg_constraint
           where conrelid = 'tutor_wallet_entries'::regclass and contype = 'c' and pg_get_constraintdef(oid) like '%booking_id IS NOT NULL%' loop
    execute format('alter table tutor_wallet_entries drop constraint %I', c.conname);
  end loop;
end $$;
alter table tutor_wallet_entries add constraint ck_tutor_wallet_entries_source check (
  entry_type in ('PAYOUT', 'PAYOUT_RETURNED')
  or (booking_id is not null and group_enrolment_id is null and group_session_id is null)
  or (booking_id is null and group_enrolment_id is not null and group_session_id is not null));
-- each enrolment writes each kind of entry at most once per session: settling and releasing are idempotent
create unique index ux_tutor_wallet_entries_group on tutor_wallet_entries (group_enrolment_id, group_session_id, entry_type)
  where group_enrolment_id is not null;

alter table tutoring_refunds alter column booking_id drop not null;
alter table tutoring_refunds add column group_enrolment_id uuid references tutoring_group_enrolments (id);
alter table tutoring_refunds add column group_session_id uuid references tutoring_group_sessions (id);
alter table tutoring_refunds add constraint ck_tutoring_refunds_owner check (
  (booking_id is not null and group_enrolment_id is null and group_session_id is null)
  or (booking_id is null and group_enrolment_id is not null));
-- one refund of a whole payment (or of what is left of it), and one of a session's share per payment and session
alter table tutoring_refunds drop constraint ux_tutoring_refunds_payment;
create unique index ux_tutoring_refunds_payment on tutoring_refunds (payment_id) where group_session_id is null;
create unique index ux_tutoring_refunds_payment_session on tutoring_refunds (payment_id, group_session_id) where group_session_id is not null;
create index ix_tutoring_refunds_enrolment on tutoring_refunds (group_enrolment_id) where group_enrolment_id is not null;

alter table payments add column group_enrolment_id uuid references tutoring_group_enrolments (id);
alter table payments add constraint ck_payments_group_enrolment_type
  check (group_enrolment_id is null or payable_type = 'GROUP_ENROLMENT');
alter table payments add constraint ck_payments_group_enrolment_payable
  check (payable_type <> 'GROUP_ENROLMENT' or (group_enrolment_id = payable_id and school_id is null));
create index ix_payments_group_enrolment on payments (group_enrolment_id) where group_enrolment_id is not null;

create function payments_group_enrolment() returns trigger language plpgsql as $$
begin
  if new.payable_type = 'GROUP_ENROLMENT' then
    new.group_enrolment_id := new.payable_id;
  elsif tg_op = 'INSERT' then
    new.group_enrolment_id := null;
  end if;
  return new;
end;
$$;
create trigger tr_payments_group_enrolment before insert or update of payable_type, payable_id, group_enrolment_id on payments
  for each row execute function payments_group_enrolment();

-- --- 7. the class image -------------------------------------------------------------------------------------------------------

alter table media drop constraint media_purpose_check;
alter table media add constraint media_purpose_check
  check (purpose in ('AVATAR', 'POST', 'STORY', 'MESSAGE', 'PORTFOLIO', 'SUBMISSION', 'ASSIGNMENT', 'LIBRARY', 'COURSE',
                     'RECORDING', 'TRANSCRIPT', 'VERIFICATION_DOC', 'IMPORT_FILE', 'REPORT', 'BRANDING', 'SAFEGUARDING',
                     'ID_PHOTO', 'GROUP_CLASS'));
