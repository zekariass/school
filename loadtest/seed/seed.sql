-- Load-test tenant: schools, classes, teachers, managed students, guardians. LOCAL OR STAGING DATABASES ONLY.
-- Run through seed.sh (it checks the target and passes the variables); never run this file by hand against a shared database.
--
-- Variables (psql -v): schools, classes, students (per class), tag, country, pwhash, export_classes, export_guardians, fixture_out.
-- Shape (docs/ops/Load_Testing.md): per school one administrator, `classes` classes each with one LEAD teacher and `students`
-- managed students, one SUBJECT teacher per four classes, and 1.5 guardians per student: every student has one guardian of their
-- own and shares a second guardian with the neighbour (students 1+2, 3+4, ...), i.e. 3 guardians per 2 students.
-- Rows are inserted with plain SQL, the way support/Personas does in the tests; nothing goes through the application, so none
-- of its events, notifications or audit rows exist for them. Everything is tagged: schools are `lt-<tag>-<n>`, e-mails are
-- `lt-<tag>-...@loadtest.example.com`.

\set ON_ERROR_STOP on
\pset pager off
begin;

create temp table lt_school (n int primary key, id uuid not null, year_id uuid not null, admin_id uuid not null);
insert into lt_school select n, uuidv7(), uuidv7(), uuidv7() from generate_series(1, :schools) n;

create temp table lt_class (sn int, cn int, id uuid not null, lead_id uuid not null, primary key (sn, cn));
insert into lt_class select s.n, c.n, uuidv7(), uuidv7() from lt_school s cross join generate_series(1, :classes) c(n);

-- one maths-style subject teacher per group of four classes
create temp table lt_subject (sn int, g int, id uuid not null, subject_id uuid not null, primary key (sn, g));
insert into lt_subject select s.n, g.n, uuidv7(), uuidv7() from lt_school s cross join generate_series(1, ((:classes + 3) / 4)) g(n);

create temp table lt_student (sn int, cn int, i int, id uuid not null, class_id uuid not null, primary key (sn, cn, i));
insert into lt_student select c.sn, c.cn, i.n, uuidv7(), c.id from lt_class c cross join generate_series(1, :students) i(n);

create temp table lt_own_g (sn int, cn int, i int, id uuid not null, student_id uuid not null, primary key (sn, cn, i));
insert into lt_own_g select sn, cn, i, uuidv7(), id from lt_student;

create temp table lt_pair_g (sn int, cn int, k int, id uuid not null, primary key (sn, cn, k));
insert into lt_pair_g select sn, cn, (i + 1) / 2, uuidv7() from lt_student where i % 2 = 1;

-- schools -----------------------------------------------------------------------------------------------------------
insert into schools (id, country_code, name, slug, default_language_code, timezone, default_calendar_code, currency_code, status)
select s.id, c.code, 'LT ' || :'tag' || ' school ' || s.n, 'lt-' || :'tag' || '-' || s.n, c.default_language_code, c.default_timezone,
       c.default_calendar_code, c.default_currency_code, 'ACTIVE'
from lt_school s cross join countries c where c.code = :'country';

insert into school_languages (school_id, language_code, is_default)
select s.id, c.default_language_code, true from lt_school s cross join countries c where c.code = :'country';

insert into academic_years (id, school_id, name, starts_on, ends_on, status, is_current)
select s.year_id, s.id, 'LT year', date_trunc('year', current_date)::date,
       (date_trunc('year', current_date) + interval '1 year' - interval '1 day')::date, 'ACTIVE', true
from lt_school s;

insert into classes (id, school_id, academic_year_id, name)
select c.id, s.id, s.year_id, 'LT class ' || c.cn from lt_class c join lt_school s on s.n = c.sn;

insert into subjects (id, school_id, name, code)
select b.subject_id, s.id, 'Mathematics', 'MATH' from lt_subject b join lt_school s on s.n = b.sn where b.g = 1;

-- every school gets all eleven roll slots and the ENTERPRISE plan (no student cap)
insert into settings (key, scope_type, school_id, value)
select 'attendance.slots', 'SCHOOL', id, '["DAY","AM","PM","P1","P2","P3","P4","P5","P6","P7","P8"]'::jsonb from lt_school;
insert into subscriptions (plan_id, subscriber_type, school_id, status)
select p.id, 'SCHOOL', s.id, 'ACTIVE' from lt_school s cross join subscription_plans p where p.code = 'ENTERPRISE';

-- people ------------------------------------------------------------------------------------------------------------
-- administrators
insert into users (id, given_name, family_name, display_name, email, email_verified_at, home_country_code)
select s.admin_id, 'Admin', 'LT', 'LT admin ' || s.n, 'lt-' || :'tag' || '-a-' || s.n || '@loadtest.example.com', now(), :'country'
from lt_school s;
insert into role_assignments (user_id, role_code, scope_type, school_id)
select admin_id, 'SCHOOL_ADMIN', 'SCHOOL', id from lt_school;

-- lead teachers and subject teachers
insert into users (id, given_name, family_name, display_name, email, email_verified_at, home_country_code)
select c.lead_id, 'Teacher', 'LT', 'LT teacher ' || c.sn || '-' || c.cn, 'lt-' || :'tag' || '-t-' || c.sn || '-' || c.cn || '@loadtest.example.com',
       now(), :'country'
from lt_class c;
insert into users (id, given_name, family_name, display_name, email, email_verified_at, home_country_code)
select b.id, 'Subject', 'LT', 'LT subject teacher ' || b.sn || '-' || b.g, 'lt-' || :'tag' || '-s-' || b.sn || '-' || b.g || '@loadtest.example.com',
       now(), :'country'
from lt_subject b;
insert into teacher_profiles (user_id) select lead_id from lt_class union all select id from lt_subject;
insert into school_staff (id, school_id, user_id, staff_type, status, started_on)
select uuidv7(), s.id, c.lead_id, 'TEACHER', 'ACTIVE', current_date from lt_class c join lt_school s on s.n = c.sn
union all
select uuidv7(), s.id, b.id, 'TEACHER', 'ACTIVE', current_date from lt_subject b join lt_school s on s.n = b.sn;
insert into class_teachers (id, class_id, school_id, teacher_id, role, subject_id, status)
select uuidv7(), c.id, s.id, c.lead_id, 'LEAD', null, 'ACTIVE' from lt_class c join lt_school s on s.n = c.sn
union all
select uuidv7(), c.id, s.id, b.id, 'SUBJECT_TEACHER', (select subject_id from lt_subject where sn = c.sn and g = 1), 'ACTIVE'
from lt_class c join lt_school s on s.n = c.sn join lt_subject b on b.sn = c.sn and b.g = (c.cn + 3) / 4;

-- managed students (no phone, no e-mail; they sign in with a class code issued through the API)
insert into users (id, account_type, given_name, family_name, display_name, home_country_code)
select st.id, 'MANAGED', 'Student', 'LT' || st.sn || '-' || st.cn || '-' || st.i, 'LT student ' || st.sn || '-' || st.cn || '-' || st.i, :'country'
from lt_student st;
insert into student_profiles (user_id) select id from lt_student;
insert into school_students (id, school_id, student_id, status, admission_on)
select uuidv7(), s.id, st.id, 'ACTIVE', current_date - 30 from lt_student st join lt_school s on s.n = st.sn;
-- joined a month ago, so that the rolls of today and yesterday list them (membership is checked on the roll's date)
insert into class_students (id, class_id, school_id, student_id, status, joined_at)
select uuidv7(), st.class_id, s.id, st.id, 'ACTIVE', now() - interval '30 days' from lt_student st join lt_school s on s.n = st.sn;

-- guardians: one of their own per student, one shared per pair of neighbours
insert into users (id, given_name, family_name, display_name, email, email_verified_at, home_country_code)
select g.id, 'Parent', 'LT', 'LT parent ' || g.sn || '-' || g.cn || '-' || g.i,
       'lt-' || :'tag' || '-g-' || g.sn || '-' || g.cn || '-' || g.i || '@loadtest.example.com', now(), :'country'
from lt_own_g g;
insert into users (id, given_name, family_name, display_name, email, email_verified_at, home_country_code)
select g.id, 'Parent', 'LT', 'LT shared parent ' || g.sn || '-' || g.cn || '-' || g.k,
       'lt-' || :'tag' || '-p-' || g.sn || '-' || g.cn || '-' || g.k || '@loadtest.example.com', now(), :'country'
from lt_pair_g g;
insert into guardian_profiles (user_id) select id from lt_own_g union all select id from lt_pair_g;
insert into student_guardians (id, student_id, guardian_id, relationship_type, status, requested_via, verification_method, verified_at,
                               custody_restricted)
select uuidv7(), g.student_id, g.id, 'MOTHER', 'ACTIVE', 'ADMIN', 'SCHOOL_VERIFIED', now(), false from lt_own_g g
union all
select uuidv7(), st.id, g.id, 'FATHER', 'ACTIVE', 'ADMIN', 'SCHOOL_VERIFIED', now(), false
from lt_student st join lt_pair_g g on g.sn = st.sn and g.cn = st.cn and g.k = (st.i + 1) / 2;

-- one shared throw-away password (the hash is computed once by seed.sh) for every account that can sign in with one
insert into password_credentials (user_id, password_hash)
select id, :'pwhash' from (
  select admin_id as id from lt_school union all select lead_id from lt_class union all select id from lt_subject
  union all select id from lt_own_g union all select id from lt_pair_g) accounts;

commit;
analyze;

-- the fixture the k6 scripts read: ids and e-mails of a sample (the whole tenant stays in the database) ---------------------
\pset format unaligned
\pset tuples_only on
\o :fixture_out
select json_build_object(
  'tag', :'tag',
  'country', :'country',
  'password', :'pw',
  'counts', json_build_object('schools', :schools, 'classesPerSchool', :classes, 'studentsPerClass', :students,
                              'students', :schools * :classes * :students,
                              'guardians', (select count(*) from lt_own_g) + (select count(*) from lt_pair_g),
                              'teachers', (select count(*) from lt_class) + (select count(*) from lt_subject)),
  'schools', (
    select json_agg(json_build_object(
      'id', s.id, 'slug', 'lt-' || :'tag' || '-' || s.n,
      'adminEmail', 'lt-' || :'tag' || '-a-' || s.n || '@loadtest.example.com',
      'classes', (
        select json_agg(json_build_object(
          'id', c.id, 'name', 'LT class ' || c.cn, 'leadUserId', c.lead_id,
          'leadEmail', 'lt-' || :'tag' || '-t-' || c.sn || '-' || c.cn || '@loadtest.example.com',
          'studentIds', (select json_agg(st.id order by st.i) from lt_student st where st.sn = c.sn and st.cn = c.cn),
          'guardians', (
            select json_agg(json_build_object('email', 'lt-' || :'tag' || '-g-' || g.sn || '-' || g.cn || '-' || g.i || '@loadtest.example.com',
                                              'studentId', g.student_id) order by g.i)
            from lt_own_g g where g.sn = c.sn and g.cn = c.cn and g.i <= :export_guardians)
        ) order by c.cn)
        from lt_class c where c.sn = s.n and c.cn <= :export_classes)
    ) order by s.n)
    from lt_school s)
);
\o
