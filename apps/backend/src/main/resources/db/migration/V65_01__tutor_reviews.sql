-- M50: reviews and ratings of tutors (module tutoring; docs/Tutor_Marketplace.md section 1 row 10, D32/D55).
-- A review is written by the adult who paid for ONE completed lesson (tutoring_bookings) or ONE completed group enrolment
-- (tutoring_group_enrolments), once per source, inside a window after the completion. It carries the rating (1 to 5), at most 1000
-- characters of plain text, the tutor's one public reply and a display snapshot of the learner's grade or age band and the subject
-- ("6th grade, Maths"): never a name, an age in years, a school, a contact or the author's account in any public answer.
-- Hiding by moderation (a TUTOR_REVIEW case) is a column that every read honours; the original is never destroyed. Reads of a tutor's
-- average and count exist only above a minimum number of PUBLISHED reviews (settings), so a single family cannot be picked out.

create table tutor_reviews (
  id                    uuid primary key default uuidv7(),
  tutor_id              uuid references users (id),                           -- null only after the tutor's erasure, for a review a case holds as evidence
  author_id             uuid not null references users (id),                  -- the booking adult; the review goes with their erasure
  booking_id            uuid references tutoring_bookings (id),
  enrolment_id          uuid references tutoring_group_enrolments (id),
  country_code          char(2) not null references countries,                 -- the booking's country: whose settings apply
  rating                smallint not null check (rating between 1 and 5),
  body                  text check (body is null or char_length(body) between 1 and 1000),   -- plain text (PlainText.clean); null after a withdrawal
  author_role           text not null check (author_role in ('PARENT', 'LEARNER')),         -- the only label of the author
  age_band              text check (age_band in ('UNDER_6', 'AGE_6_TO_9', 'AGE_10_TO_12', 'AGE_13_TO_15', 'AGE_16_TO_17', 'MINOR', 'ADULT')),
  grade                 jsonb,                                                 -- the curriculum level's names by language code (an added child); never a school's own free text
  subject_label         text check (subject_label is null or char_length(subject_label) between 1 and 80),
  status                text not null default 'PUBLISHED' check (status in ('PUBLISHED', 'HIDDEN_BY_MODERATION', 'WITHDRAWN')),
  source_completed_at   timestamptz not null,                                  -- when the lesson or enrolment completed: where the window starts
  edited_at             timestamptz,                                           -- the one edit the author has
  withdrawn_at          timestamptz,
  reply_body            text check (reply_body is null or char_length(reply_body) between 1 and 1000),
  replied_at            timestamptz,
  moderation_case_id    uuid,
  moderation_hidden_at  timestamptz,
  created_at            timestamptz not null default now(),
  updated_at            timestamptz not null default now(),
  version               int not null default 0,
  check ((booking_id is null) <> (enrolment_id is null)),
  check (author_id <> tutor_id),
  check ((reply_body is null) = (replied_at is null)),
  check (status <> 'WITHDRAWN' or (withdrawn_at is not null and body is null)),
  check (status <> 'HIDDEN_BY_MODERATION' or moderation_hidden_at is not null)
);
-- once per booking and once per enrolment, whatever became of the review (a withdrawn one still uses the place)
create unique index ux_tutor_reviews_booking on tutor_reviews (booking_id) where booking_id is not null;
create unique index ux_tutor_reviews_enrolment on tutor_reviews (enrolment_id) where enrolment_id is not null;
create index ix_tutor_reviews_tutor on tutor_reviews (tutor_id, created_at desc, id desc) where status = 'PUBLISHED';
create index ix_tutor_reviews_author on tutor_reviews (author_id);

-- "recently booked" counts read the completed bookings and enrolments of a tutor by their completion instant
create index ix_tutoring_bookings_tutor_completed on tutoring_bookings (tutor_id, completed_at) where status = 'COMPLETED';
create index ix_tutoring_group_enrolments_tutor_completed on tutoring_group_enrolments (tutor_id, completed_at) where status = 'COMPLETED';

-- TUTOR_REVIEW is a reportable target (platform queue, like TUTOR_PROFILE); content_reports.target_type has no check and follows its case.
alter table moderation_cases drop constraint moderation_cases_target_type_check;
alter table moderation_cases add constraint moderation_cases_target_type_check
  check (target_type in ('POST', 'POST_COMMENT', 'STORY', 'MESSAGE', 'USER', 'PORTFOLIO_ITEM', 'ANNOUNCEMENT', 'TUTOR_PROFILE',
                         'LIBRARY_RESOURCE', 'MEDIA', 'TUTORING_LESSON', 'TUTORING_GROUP_SESSION', 'TUTOR_REVIEW'));
