-- Grading scheme templates per country (repeatable, idempotent; M18a). Code-owned: ON CONFLICT DO UPDATE. A template is data keyed by
-- country code and template code (D42: no country is named in Java). A school uses one as it is (its labels apply while the school
-- has no scheme of its own) or copies it (POST .../grading/schemes/from-template/{id}) and edits the copy. These bands are STARTING
-- POINTS: a school or ministry that grades differently overrides them with its own scheme; they are to be confirmed with each
-- country's ministry before a school relies on them for report cards (M41).
--
-- Bands are on the scale 0 to the scheme's max_value (100); a score is scaled to it (score / max_score * max_value) and the band
-- with the highest min_value at or below the scaled value applies.

-- Runs after R__10_reference_data.sql (countries) by file name order. A country that is not in the table gets nothing.
insert into grading_schemes (country_code, template_code, name, scheme_type, max_value, is_default)
select t.country_code, t.template_code, t.name, t.scheme_type, 100, t.is_default
from (values
  ('ET', 'PERCENTAGE_LETTERS', 'Percentage with letter grades (A to F)', 'LETTER',     true),
  ('ET', 'PERCENTAGE',         'Percentage',                            'PERCENTAGE', false),
  ('ET', 'PASS_FAIL',          'Pass or fail (50 percent)',             'PASS_FAIL',  false),
  ('KE', 'SECONDARY_LETTERS',  'Secondary letter grades with points',   'GPA',        true),
  ('KE', 'PERCENTAGE',         'Percentage',                            'PERCENTAGE', false),
  ('KE', 'PASS_FAIL',          'Pass or fail (50 percent)',             'PASS_FAIL',  false)
) as t(country_code, template_code, name, scheme_type, is_default)
join countries c on c.code = t.country_code
on conflict (country_code, template_code) where school_id is null do update
  set name = excluded.name,
      scheme_type = excluded.scheme_type,
      max_value = excluded.max_value,
      is_default = excluded.is_default,
      updated_at = now();

create temporary table declared_grading_bands (country_code char(2), template_code text, label text, min_value numeric, max_value numeric,
                                               gpa_value numeric, sort_order smallint) on commit drop;
insert into declared_grading_bands values
  ('ET', 'PERCENTAGE_LETTERS', 'A', 90, 100, null, 1),
  ('ET', 'PERCENTAGE_LETTERS', 'B', 80, 89.99, null, 2),
  ('ET', 'PERCENTAGE_LETTERS', 'C', 70, 79.99, null, 3),
  ('ET', 'PERCENTAGE_LETTERS', 'D', 60, 69.99, null, 4),
  ('ET', 'PERCENTAGE_LETTERS', 'E', 50, 59.99, null, 5),
  ('ET', 'PERCENTAGE_LETTERS', 'F',  0, 49.99, null, 6),
  ('ET', 'PASS_FAIL', 'Pass', 50, 100,   null, 1),
  ('ET', 'PASS_FAIL', 'Fail',  0, 49.99, null, 2),
  ('KE', 'SECONDARY_LETTERS', 'A',  80, 100,   12, 1),
  ('KE', 'SECONDARY_LETTERS', 'A-', 75, 79.99, 11, 2),
  ('KE', 'SECONDARY_LETTERS', 'B+', 70, 74.99, 10, 3),
  ('KE', 'SECONDARY_LETTERS', 'B',  65, 69.99,  9, 4),
  ('KE', 'SECONDARY_LETTERS', 'B-', 60, 64.99,  8, 5),
  ('KE', 'SECONDARY_LETTERS', 'C+', 55, 59.99,  7, 6),
  ('KE', 'SECONDARY_LETTERS', 'C',  50, 54.99,  6, 7),
  ('KE', 'SECONDARY_LETTERS', 'C-', 45, 49.99,  5, 8),
  ('KE', 'SECONDARY_LETTERS', 'D+', 40, 44.99,  4, 9),
  ('KE', 'SECONDARY_LETTERS', 'D',  35, 39.99,  3, 10),
  ('KE', 'SECONDARY_LETTERS', 'D-', 30, 34.99,  2, 11),
  ('KE', 'SECONDARY_LETTERS', 'E',   0, 29.99,  1, 12),
  ('KE', 'PASS_FAIL', 'Pass', 50, 100,   null, 1),
  ('KE', 'PASS_FAIL', 'Fail',  0, 49.99, null, 2);

-- Bands the seed no longer declares go; the rest are updated in place (so a result keeps pointing at its band).
delete from grading_scheme_bands b
using grading_schemes s
where s.id = b.grading_scheme_id and s.school_id is null
  and not exists (select 1 from declared_grading_bands d
                  where d.country_code = s.country_code and d.template_code = s.template_code and d.sort_order = b.sort_order);

insert into grading_scheme_bands (grading_scheme_id, label, min_value, max_value, gpa_value, sort_order)
select s.id, d.label, d.min_value, d.max_value, d.gpa_value, d.sort_order
from declared_grading_bands d
join grading_schemes s on s.school_id is null and s.country_code = d.country_code and s.template_code = d.template_code
on conflict (grading_scheme_id, sort_order) do update
  set label = excluded.label,
      min_value = excluded.min_value,
      max_value = excluded.max_value,
      gpa_value = excluded.gpa_value;

-- t1 marklists (M40, D26): a country's report cards may print the student's rank. Ethiopia's report cards do, so its default is OWN
-- (a student and the guardians see only their own rank and the size of the ranked group, never a list). It is data, a COUNTRY-scope
-- row that a platform administrator can change, and it is written once: an administrator's later choice is never overwritten by this
-- seed. The setting itself defaults to NONE everywhere else, and nothing is ranked until a school computes period results.
insert into settings (key, scope_type, country_code, value)
select 'grading.rank.visibility', 'COUNTRY', c.code, '"OWN"'::jsonb
from countries c
where c.code = 'ET'
on conflict do nothing;
