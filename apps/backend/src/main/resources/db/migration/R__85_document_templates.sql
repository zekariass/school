-- Report card and transcript templates (repeatable, idempotent; M41). A template is data keyed by country code and template code (D42:
-- no country is named in Java). The layout says how a page is built, never a text in a language: labels come from the message
-- bundles. A country without its own templates uses the generic ones (country_code null).
--
-- The transcript layout of the one seeded country follows docs/formats/Transcript_Ethiopia_Regional_Bureau.md (two academic years per
-- page, the periods and an average per year, total, average, rank and conduct rows, a certification block with empty areas for the
-- signatures and the seal). No passing mark and no promotion rule is stored: the national values are not decided; the completion
-- sentence prints the decision the school recorded.
--
-- Layout keys: calendar (GREGORIAN|ETHIOPIAN, absent = the school's), language (absent = the school's), yearsPerPage, minSubjectRows,
-- averageDecimals (a subject's average of the periods), summaryDecimals (the average rows), markScale, authorityLines
-- ("AREA:<level>" = the name of the school's administrative area of that level, "LABEL:<key>" = reportcard.pdf.authority.<key>),
-- areaLines ("<level>:<label key>" = identification lines for administrative areas), photoBox, showTeacherComments.
--
-- Raise template_version whenever a layout changes: documents keep the version they were issued with. Runs after
-- R__10_reference_data.sql (countries) by file name order. A country that is not in the countries table gets nothing.

insert into report_card_templates (country_code, code, document_type, name, template_version, layout, shows_rank)
select null, t.code, t.document_type, t.name, t.template_version, t.layout::jsonb, t.shows_rank
from (values
  ('GENERIC_REPORT_CARD', 'REPORT_CARD', 'Report card', 1,
   '{"yearsPerPage": 1, "minSubjectRows": 0, "averageDecimals": 1, "summaryDecimals": 2, "markScale": 100, "authorityLines": [], "areaLines": [], "photoBox": false, "showTeacherComments": true}',
   true),
  ('GENERIC_TRANSCRIPT', 'TRANSCRIPT', 'Transcript', 1,
   '{"yearsPerPage": 2, "minSubjectRows": 12, "averageDecimals": 1, "summaryDecimals": 2, "markScale": 100, "authorityLines": [], "areaLines": [], "photoBox": true, "showTeacherComments": false}',
   true)
) as t(code, document_type, name, template_version, layout, shows_rank)
on conflict (coalesce(country_code, '--'), code) do update
  set document_type = excluded.document_type,
      name = excluded.name,
      template_version = excluded.template_version,
      layout = excluded.layout,
      shows_rank = excluded.shows_rank,
      updated_at = now();

insert into report_card_templates (country_code, code, document_type, name, template_version, layout, shows_rank)
select t.country_code, t.code, t.document_type, t.name, t.template_version, t.layout::jsonb, t.shows_rank
from (values
  ('ET', 'NATIONAL_REPORT_CARD', 'REPORT_CARD', 'National report card', 1,
   '{"calendar": "ETHIOPIAN", "language": "en", "yearsPerPage": 1, "minSubjectRows": 12, "averageDecimals": 1, "summaryDecimals": 2, "markScale": 100, "authorityLines": ["AREA:1", "LABEL:bureau_of_education"], "areaLines": ["3:woreda", "2:zone"], "photoBox": false, "showTeacherComments": true}',
   true),
  ('ET', 'NATIONAL_TRANSCRIPT', 'TRANSCRIPT', 'National transcript', 1,
   '{"calendar": "ETHIOPIAN", "language": "en", "yearsPerPage": 2, "minSubjectRows": 12, "averageDecimals": 1, "summaryDecimals": 2, "markScale": 100, "authorityLines": ["AREA:1", "LABEL:bureau_of_education"], "areaLines": ["3:woreda", "2:zone"], "photoBox": true, "showTeacherComments": false}',
   true)
) as t(country_code, code, document_type, name, template_version, layout, shows_rank)
join countries c on c.code = t.country_code
on conflict (coalesce(country_code, '--'), code) do update
  set document_type = excluded.document_type,
      name = excluded.name,
      template_version = excluded.template_version,
      layout = excluded.layout,
      shows_rank = excluded.shows_rank,
      updated_at = now();
