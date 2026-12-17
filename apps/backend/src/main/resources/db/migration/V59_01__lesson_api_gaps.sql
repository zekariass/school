-- M46b: API gaps of individual online lessons.
-- A lesson (a paid tutoring booking) is a reportable target of its own: TUTORING_LESSON. Its case has no school (platform queue), like
-- TUTOR_PROFILE. content_reports.target_type has no check; it follows its case.
alter table moderation_cases drop constraint moderation_cases_target_type_check;
alter table moderation_cases add constraint moderation_cases_target_type_check
  check (target_type in ('POST', 'POST_COMMENT', 'STORY', 'MESSAGE', 'USER', 'PORTFOLIO_ITEM', 'ANNOUNCEMENT', 'TUTOR_PROFILE',
                         'LIBRARY_RESOURCE', 'MEDIA', 'TUTORING_LESSON'));
