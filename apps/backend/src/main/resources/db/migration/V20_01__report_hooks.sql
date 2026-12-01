-- U-27 · report hooks for portfolio items and announcements (docs/Safeguarding_Rules.md S1.1, S2.4, principle 4).
--
-- Two modules become owners of reportable content through the moderation SPIs (ReportTarget and ModerationTarget), exactly
-- like the feed (V13_01): each owner table gets the two nullable columns that carry the moderation state, and the case table
-- accepts the new target type.
--   moderation_case_id    some case concerns this content (evidence hold: a delete by its author keeps its text and files)
--   moderation_hidden_at  a HIDE or REMOVE took it down: nobody but its author (and the moderators, through the case-bound
--                         reader) can read it, and only the case can show it again
-- Nothing is deleted or rewritten: the original stays (principle 4).

alter table portfolio_items add column moderation_case_id uuid, add column moderation_hidden_at timestamptz;
create index ix_portfolio_items_moderation_case on portfolio_items (moderation_case_id) where moderation_case_id is not null;

alter table announcements add column moderation_case_id uuid, add column moderation_hidden_at timestamptz;
create index ix_announcements_moderation_case on announcements (moderation_case_id) where moderation_case_id is not null;

-- content_reports.target_type has no check; it follows its case
alter table moderation_cases drop constraint moderation_cases_target_type_check;
alter table moderation_cases add constraint moderation_cases_target_type_check
  check (target_type in ('POST', 'POST_COMMENT', 'STORY', 'MESSAGE', 'USER', 'PORTFOLIO_ITEM', 'ANNOUNCEMENT', 'TUTOR_PROFILE',
                         'LIBRARY_RESOURCE', 'MEDIA'));
