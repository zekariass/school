-- M14a · first-party release-gate analytics (docs/Spec_Review.md D44, Database_Design §4.38).
--
-- ONE table of daily aggregates per school. The analytics store is our own Postgres: no third-party service, no client SDK,
-- no tracking of individuals. The nightly job (analytics.application.AnalyticsJob) computes every figure from the platform's
-- own tables with aggregate SQL (distinct people are COUNTED inside the database and never leave it) and overwrites the day's
-- rows, so a re-run, a redelivery or a late correction can never double-count.
--
-- PRIVACY (tested by analytics.AnalyticsSchemaTest):
--   * the table holds a day, a school, a metric name, an optional dimension and two numbers, nothing else;
--   * no user, student, child, guardian, name, note, free text, device, session or address column exists, and none may be added
--     without changing that test and the decision record;
--   * `metric` and `dimension` are closed vocabularies enforced by the CHECK constraints below (a dimension is an upper-case code
--     such as a role, an import type or a sync operation type; a UUID, an e-mail address or a sentence cannot be stored in it).

create table analytics_daily (
  day        date   not null,                          -- the school-local calendar date the figures are about
  school_id  uuid   not null references schools,
  metric     text   not null check (metric ~ '^[a-z][a-z0-9_.]{0,63}$'),
  dimension  text   not null default '' check (dimension ~ '^[A-Z0-9_]{0,40}$'),   -- '' = none
  count      bigint not null check (count >= 0),
  sum        bigint check (sum is null or sum >= 0),   -- only for metrics that carry a total (seconds)
  primary key (day, school_id, metric, dimension)
);
create index ix_analytics_daily_school on analytics_daily (school_id, day);
create index ix_analytics_daily_metric on analytics_daily (metric, day);
