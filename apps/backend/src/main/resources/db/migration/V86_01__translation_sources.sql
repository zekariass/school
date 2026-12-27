-- Machine translation of more teacher- and school-written text (docs/as-built/translation.md, proposed decision D76):
-- cached translations of calendar events (title, description) and assignments (title, instructions), besides posts,
-- comments, stories, messages and announcements. The table is written only by the translation module (ContentTranslator).
alter table content_translations drop constraint content_translations_source_type_check;
alter table content_translations add constraint content_translations_source_type_check
  check (source_type in ('POST', 'POST_COMMENT', 'STORY', 'MESSAGE', 'ANNOUNCEMENT', 'CALENDAR_EVENT', 'ASSIGNMENT',
                         'PORTFOLIO_COMMENT'));
alter table content_translations add constraint content_translations_source_field_check
  check (source_field in ('body', 'caption', 'title', 'description', 'instructions'));

-- the daily purge of machine translations older than the cache retention (translation.cache-purge)
create index ix_content_translations_machine_created on content_translations (created_at) where is_machine;
