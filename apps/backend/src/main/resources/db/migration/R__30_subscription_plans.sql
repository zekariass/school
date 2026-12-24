-- Subscription plans, prices and entitlements (repeatable, idempotent).
--
-- Plans and prices are commercial data an operator may edit: ON CONFLICT DO NOTHING.
-- Entitlements of the seeded plans are owned by the code: ON CONFLICT DO UPDATE.
-- Runs after R__20_definitions.sql (feature_definitions) by file name order.

insert into subscription_plans (code, audience, name_i18n, billing_period) values
  ('SCHOOL_FREE',     'SCHOOL', '{"en": "Free",       "am": "ነፃ"}',      null),
  ('SCHOOL_BASIC',    'SCHOOL', '{"en": "Basic",      "am": "መሠረታዊ"}',   'YEARLY'),
  ('SCHOOL_STANDARD', 'SCHOOL', '{"en": "Standard",   "am": "መደበኛ"}',    'YEARLY'),
  ('SCHOOL_PREMIUM',  'SCHOOL', '{"en": "Premium",    "am": "ፕሪሚየም"}',   'YEARLY'),
  ('ENTERPRISE',      'SCHOOL', '{"en": "Enterprise", "am": "ኢንተርፕራይዝ"}', null)
on conflict (code) do nothing;

-- m27b tutor listing: the plan a tutor pays for being listed. NO price is seeded: the platform sets it per country (a country without
-- a price cannot be subscribed). The billing period is the plan's (MONTHLY or YEARLY for a tutor) and editable by the platform.
insert into subscription_plans (code, audience, name_i18n, billing_period) values
  ('TUTOR_PRO', 'TUTOR', '{"en": "Tutor listing", "am": "የአስተማሪ ዝርዝር"}', 'MONTHLY')
on conflict (code) do nothing;

-- Placeholder prices for Ethiopia: SCHOOL_FREE is genuinely free; the paid amounts are
-- 0 until the commercial team sets them (amount_minor is in ETB cents).
-- (plan_prices is a versioned list since M27b: a price is inserted only when the plan has no standard price for the country yet,
-- so an operator's new version or retirement is never overwritten.)
insert into plan_prices (plan_id, country_code, currency_code, amount_minor, billing_period)
select p.id, 'ET', 'ETB', 0, p.billing_period
from subscription_plans p
where p.code in ('SCHOOL_FREE', 'SCHOOL_BASIC', 'SCHOOL_STANDARD', 'SCHOOL_PREMIUM', 'ENTERPRISE')
  and not exists (select 1 from plan_prices x where x.plan_id = p.id and x.country_code = 'ET' and x.kind = 'STANDARD');

-- Entitlement matrix: one row per plan x feature definition. A feature missing from a
-- plan's list below is disabled for that plan, so new feature definitions default to
-- "not entitled" until a plan lists them. limit_value null = unlimited.
insert into plan_entitlements (plan_id, feature_key, enabled, limit_value)
select p.id, f.key, f.key = any (m.features), l.limit_value
from (values
  ('SCHOOL_FREE', array['attendance', 'points', 'feed', 'messaging', 'announcements', 'calendar', 'moderation',
                        'max_students', 'storage_bytes']),
  ('SCHOOL_BASIC', array['attendance', 'points', 'feed', 'messaging', 'announcements', 'calendar', 'moderation',
                         'portfolio', 'library', 'assignments', 'max_students', 'storage_bytes']),
  ('SCHOOL_STANDARD', array['attendance', 'points', 'feed', 'messaging', 'announcements', 'calendar', 'moderation',
                            'portfolio', 'library', 'assignments', 'max_students', 'storage_bytes']),
  ('SCHOOL_PREMIUM', array['attendance', 'points', 'feed', 'messaging', 'announcements', 'calendar', 'moderation',
                           'portfolio', 'library', 'assignments', 'payments', 'max_students', 'storage_bytes']),
  ('ENTERPRISE', array['attendance', 'points', 'feed', 'messaging', 'announcements', 'calendar', 'moderation',
                       'portfolio', 'library', 'assignments', 'payments', 'max_students', 'storage_bytes'])
) as m(plan_code, features)
join subscription_plans p on p.code = m.plan_code
cross join feature_definitions f
left join (values
  ('SCHOOL_FREE',     'max_students',  100::bigint),
  ('SCHOOL_FREE',     'storage_bytes', 1073741824),       -- 1 GiB
  ('SCHOOL_BASIC',    'max_students',  500),
  ('SCHOOL_BASIC',    'storage_bytes', 10737418240),      -- 10 GiB
  ('SCHOOL_STANDARD', 'max_students',  2000),
  ('SCHOOL_STANDARD', 'storage_bytes', 53687091200),      -- 50 GiB
  ('SCHOOL_PREMIUM',  'max_students',  10000),
  ('SCHOOL_PREMIUM',  'storage_bytes', 268435456000)      -- 250 GiB
  -- ENTERPRISE: unlimited (null)
) as l(plan_code, feature_key, limit_value) on l.plan_code = m.plan_code and l.feature_key = f.key
on conflict (plan_id, feature_key) do update
  set enabled = excluded.enabled,
      limit_value = excluded.limit_value;

-- t2 timetable (M37a): the timetable is entitled from SCHOOL_BASIC up (the flag itself ships off, R__20). Its own statement, so
-- that the lines of the matrix above stay untouched: the matrix wrote one row per plan x feature, this switches four on.
update plan_entitlements e set enabled = true
from subscription_plans p
where p.id = e.plan_id and e.feature_key = 'timetable'
  and p.code in ('SCHOOL_BASIC', 'SCHOOL_STANDARD', 'SCHOOL_PREMIUM', 'ENTERPRISE');

-- t1 grading (M18a): grading is entitled from SCHOOL_BASIC up (the flag itself ships off, R__20). Its own statement, like the timetable's.
update plan_entitlements e set enabled = true
from subscription_plans p
where p.id = e.plan_id and e.feature_key = 'grading'
  and p.code in ('SCHOOL_BASIC', 'SCHOOL_STANDARD', 'SCHOOL_PREMIUM', 'ENTERPRISE');

-- t1 curriculum (M16a): SCHOOL_BASIC and up are entitled (the main statement above inserted every plan x feature row with
-- enabled = false for the new feature; this one switches the paid plans on). The feature itself is still off by default.
update plan_entitlements e
set enabled = true
from subscription_plans p
where p.id = e.plan_id
  and e.feature_key = 'curriculum'
  and p.code in ('SCHOOL_BASIC', 'SCHOOL_STANDARD', 'SCHOOL_PREMIUM', 'ENTERPRISE');

-- t3 fees (M31a): fees are entitled to the plans that already entitle payments (SCHOOL_PREMIUM and ENTERPRISE). The statement
-- above gives every feature definition a row per plan, disabled unless listed; this one enables 'fees' for those two plans.
update plan_entitlements pe
set enabled = true
from subscription_plans p
where pe.plan_id = p.id and p.code in ('SCHOOL_PREMIUM', 'ENTERPRISE') and pe.feature_key = 'fees';

-- t2 idcards (M35): student numbers and ID cards are entitled from SCHOOL_BASIC up (the flag itself ships off, R__20).
update plan_entitlements e set enabled = true
from subscription_plans p
where p.id = e.plan_id and e.feature_key = 'idcards'
  and p.code in ('SCHOOL_BASIC', 'SCHOOL_STANDARD', 'SCHOOL_PREMIUM', 'ENTERPRISE');

-- t1 exams (M42): question banks and online exams are entitled from SCHOOL_BASIC up (the flag itself ships off, R__20).
update plan_entitlements e set enabled = true
from subscription_plans p
where p.id = e.plan_id and e.feature_key = 'exams'
  and p.code in ('SCHOOL_BASIC', 'SCHOOL_STANDARD', 'SCHOOL_PREMIUM', 'ENTERPRISE');

-- t2 lesson planning (M39): entitled from SCHOOL_BASIC up (the flag itself ships off, R__20).
update plan_entitlements e set enabled = true
from subscription_plans p
where p.id = e.plan_id and e.feature_key = 'lesson_planning'
  and p.code in ('SCHOOL_BASIC', 'SCHOOL_STANDARD', 'SCHOOL_PREMIUM', 'ENTERPRISE');

-- t1 report cards (M41): entitled from SCHOOL_BASIC up (the flag itself ships off, R__20).
update plan_entitlements e set enabled = true
from subscription_plans p
where p.id = e.plan_id and e.feature_key = 'reportcards'
  and p.code in ('SCHOOL_BASIC', 'SCHOOL_STANDARD', 'SCHOOL_PREMIUM', 'ENTERPRISE');

-- t2 certificates (D75): printable badge certificates are entitled on every plan that has points, which is every plan (the flag itself
-- ships off, R__20). Its own statement, like the others.
update plan_entitlements e set enabled = true
from subscription_plans p
where p.id = e.plan_id and e.feature_key = 'certificates'
  and p.code in ('SCHOOL_FREE', 'SCHOOL_BASIC', 'SCHOOL_STANDARD', 'SCHOOL_PREMIUM', 'ENTERPRISE');
