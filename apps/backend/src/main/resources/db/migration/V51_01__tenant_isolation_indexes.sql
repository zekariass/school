-- Tenant scoping of cases, reports and attendance cards.
--
--   * One open moderation case per target AND school (a person who belongs to two schools can have one open case in each; the
--     case of one school never receives the reports of another). A case or report without a school (the platform scope) is
--     one more value: NULLS NOT DISTINCT keeps "one open case per platform-scope target" true.
--   * A report belongs to the school of its case: composite foreign key (case_id, school_id). It is added NOT VALID so that
--     the migration cannot fail on existing rows; it is enforced for every new and changed row.
--   * One live attendance card per student and school (a child enrolled in two schools holds one card in each).
--
-- Every statement only loosens a unique index or adds a constraint that is not checked against existing rows, so it is safe on
-- existing data.

drop index ux_open_case_per_target;
create unique index ux_open_case_per_target on moderation_cases (target_type, target_id, school_id) nulls not distinct
  where status in ('OPEN', 'ASSIGNED');

drop index ux_content_report_open_once;
create unique index ux_content_report_open_once on content_reports (reporter_id, target_type, target_id, school_id) nulls not distinct
  where status = 'OPEN';

alter table moderation_cases add constraint uq_moderation_cases_id_school unique (id, school_id);
alter table content_reports add constraint fk_content_reports_case_school
  foreign key (case_id, school_id) references moderation_cases (id, school_id) not valid;

drop index ux_attendance_credential_active_student;
create unique index ux_attendance_credential_active_student on attendance_credentials (school_id, student_id)
  where student_id is not null and revoked_at is null;
