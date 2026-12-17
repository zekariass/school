-- Code-owned roles, permissions and the role -> permission mapping (repeatable, idempotent).
-- ON CONFLICT DO UPDATE keeps the database in step with the code on every deploy, and the
-- mapping of system roles is replaced exactly: a permission removed here is removed from
-- the role. Permission codes must equal common.security.Permissions (RolesAndPermissionsSeedTest).
-- Amharic names are drafts pending native-speaker review.

insert into permissions (code, module, description) values
  ('platform.organizations.manage', 'tenancy',       'Create and update organizations in the covered countries'),
  ('platform.schools.manage',       'tenancy',       'Create schools and change their status in the covered scope'),
  ('platform.subscriptions.manage', 'subscriptions', 'Assign subscription plans to schools'),
  ('platform.features.manage',      'tenancy',       'Enable or disable features at a scope'),
  ('platform.settings.manage',      'tenancy',       'Change behaviour settings at platform, country, organization or school level'),
  ('platform.roles.manage',         'authorization', 'Grant and revoke administrative roles at or below the covered scope'),
  ('school.read',                   'tenancy',       'See a school, its campuses and its configuration'),
  ('school.manage',                 'tenancy',       'Manage a school''s campuses and profile'),
  ('school.settings.manage',        'tenancy',       'Change a school''s own settings'),
  ('audit.read',                    'audit',         'Read the audit log'),
  ('school.academic.manage',        'academic',      'Manage a school''s academic years, periods, grade levels and subjects'),
  ('school.staff.manage',           'people',        'Add, edit and deactivate a school''s staff'),
  ('school.students.manage',        'people',        'Enroll, edit and withdraw a school''s students; manage their sign-in'),
  ('class.manage',                  'academic',      'Create and manage every class of the covered school or campus, rosters included'),
  ('school.import.manage',          'imports',       'Upload, check and commit roster imports (students, staff, classes, subjects, grade levels) of a school'),
  ('school.guardians.manage',       'guardians',     'Invite, verify and revoke guardians of a school''s students; edit their permissions and custody restrictions; record paper consent'),
  ('school.policies.manage',        'consent',       'Write a school''s own policy texts (account participation, media publication)'),
  ('school.points.manage',          'engagement',    'Manage a school''s point categories and badges, award and reverse points school-wide, share activity templates'),
  ('school.points.read',            'engagement',    'Read a school''s points reports (CSV export included) and any student''s points'),
  ('school.attendance.manage',      'attendance',    'Take or correct any class''s roll, edit a locked roll with a reason, decide on absence reports and read their notes'),
  ('school.attendance.read',        'attendance',    'Read a school''s attendance dashboard and summary reports (CSV export included) and any student''s attendance'),
  ('school.staff_attendance.manage', 'attendance',   'Mark staff attendance for a day and correct a staff record with a reason (staff attendance setting on)'),
  ('school.staff_attendance.read',  'attendance',    'Read the school''s staff attendance records and their daily and monthly summaries (CSV export included)'),
  ('school.attendance.credentials.manage', 'attendance', 'Issue, reissue and revoke the QR credentials (cards) of students and staff and see which are live, expired, revoked or suspected of being copied (never the QR itself after issue)'),
  ('school.feed.manage',            'feed',          'Post and pin school-wide posts and stories, approve or reject contributions of any class, moderate any post, story or comment of the school'),
  ('school.announcements.manage',   'communications', 'Compose, publish, edit and withdraw announcements to the whole school, a campus, a grade, any class or chosen people; read every announcement''s delivery report and remind the unacknowledged'),
  ('school.announcements.urgent',   'communications', 'Send URGENT and SAFETY announcements (they bypass quiet hours and cannot be muted)'),
  ('school.messaging.moderate',     'messaging',     'Moderate the school''s group conversations: create school and staff groups, approve student groups, add and remove members, lock, archive and hide messages'),
  ('school.messaging.review',       'messaging',     'Review admin-visible and reported conversations through the audited read endpoint (mandatory reason), list student blocks of adults'),
  ('school.calendar.manage',        'calendar',      'Create, change, cancel and delete school-wide, campus and grade events and any class event of the school'),
  ('school.moderation.manage',       'moderation',    'Work the school''s moderation queue: assign, decide (no action, hide, remove, warn, suspend at school level, escalate) and read reported content through the audited case path. Reporter identities are not included'),
  ('school.safeguarding.read',       'safeguarding',  'Read safeguarding incidents of the school and the identity of reporters of cases (SAFEGUARDING_LEAD roles only, never administrators)'),
  ('school.safeguarding.manage',     'safeguarding',  'Work safeguarding incidents: notes, status, assignment, referral, guardian-informed record, legal hold, priority of cases (SAFEGUARDING_LEAD roles only)'),
  ('platform.moderation.manage',     'moderation',    'Work the platform moderation queue (cases about school administrators and platform-scope targets, escalations) and set a legal hold on cases'),
  ('platform.users.lock',            'identity',      'Lock and unlock an account platform-wide (all sessions end at once)'),
  ('school.portfolios.review',      'portfolio',     'Review, comment on, archive and delete student portfolio items of the school (administrator oversight; class teachers review through their class)'),
  -- t1 grading (M18a)
  ('school.grading.read',           'grading',       'Read every assessment, unpublished result, gradebook and period grade of the school, whatever the class (teachers read their own classes through their class membership)'),
  ('school.grading.manage',         'grading',       'Manage the school''s grading schemes and rubrics, enter and publish results and period grades in any class, and take published results back with a reason'),
  -- t1 marklists (M40)
  ('school.grading.approve',        'grading',       'Approve a submitted marklist and decide an amendment of a published result (never one one submitted or requested oneself)'),
  ('platform.users.search',         'identity',      'Find one account by an exact phone, email or id (masked summary; no listing or partial match; rate limited; every search audited)'),
  ('platform.support.view',         'platformadmin', 'Open a time-boxed, audited, read-only support view of one account with a mandatory reason (never content, children''s names or secrets)'),
  ('platform.health.read',          'platformadmin', 'Read the system health overview: readiness, scheduled jobs, the event outbox, failed notification deliveries and failed imports (no personal data)'),
  ('platform.analytics.read',        'analytics',     'Read the release-gate analytics of any school or of the whole platform: weekly counts and rates per school, never a person, a child or text'),
  -- t4 tutors (M25)
  ('platform.tutors.review',        'tutors',        'Review tutor verification requests and listings: read the identity documents of submitted requests (every read audited), accept or reject documents and qualifications, verify, ask for more, reject, suspend and reinstate a tutor'),
  -- t2 timetable (M37a)
  ('school.timetable.manage',       'timetable',    'Build, publish and override the school''s timetable: bell schedules, rooms, weekly period requirements, versions and lessons, substitutions and cancellations (the published timetable is read through class membership)')
on conflict (code) do update
  set module = excluded.module,
      description = excluded.description;

-- t1 exams (M42): own statement, like the curriculum's below
insert into permissions (code, module, description) values
  ('school.exams.manage',           'grading',       'Manage the school''s online exams and question banks: schedule and change exam sittings of any class one may grade, read a paper before it opens, give extra time, and manage the banks shared with the school or a subject team'),
  ('platform.questionbank.manage',  'grading',       'Write the platform-curated question banks that every school with online exams may read')
on conflict (code) do update
  set module = excluded.module,
      description = excluded.description;

-- t1 curriculum (M16a): the permissions of the curriculum module. Own statement so that other lanes' additions merge cleanly.
insert into permissions (code, module, description) values
  ('platform.curriculum.manage',     'curriculum',    'Manage the national curriculum catalogue (education systems, versions, levels, subjects, topics and objectives) and read every version, whatever its status'),
  ('school.curriculum.manage',       'curriculum',    'Manage how a school uses the curriculum (adoption and mapping of its grades and subjects, M16b) and browse the curriculum of a school that has it switched on')
on conflict (code) do update
  set module = excluded.module,
      description = excluded.description;

-- t1 report cards (M41): own statement so that other lanes' additions merge cleanly.
insert into permissions (code, module, description) values
  ('school.reportcards.issue', 'reportcards', 'Prepare, issue, replace, revoke and print report cards and transcripts, and answer transcript requests (reading issued documents needs school.grading.read or this)'),
  ('school.reportcards.sign',  'reportcards', 'Approve, as the second person, a transcript or report card somebody else prepared (never one''s own)')
on conflict (code) do update set module = excluded.module, description = excluded.description;

-- t2 idcards (M35): own statement so that other lanes' additions merge cleanly.
insert into permissions (code, module, description) values
  ('school.idcards.manage',          'idcards',       'Set the school''s student number format and number existing students, design ID card templates, issue, reissue and revoke student and staff cards, and print card batches (the student and their guardians read their own card without it)')
on conflict (code) do update
  set module = excluded.module,
      description = excluded.description;

-- t5 library (M19): the permission of the digital library. Own statement so that other lanes' additions merge cleanly.
insert into permissions (code, module, description) values
  ('school.library.manage',          'library',       'Manage the school''s digital library: see every resource of the school (drafts and taken-down ones too), edit, publish, take down and delete any of them, share with the whole school or the public, manage categories (school staff contribute and share with their own classes and grades without it)')
on conflict (code) do update
  set module = excluded.module,
      description = excluded.description;

-- t2 lesson planning (M39): own statement so that other lanes' additions merge cleanly.
insert into permissions (code, module, description) values
  ('platform.lesson_plans.manage',   'lessonplans',   'Add and retire the platform, country and education-system lesson-plan templates (formats are data)'),
  ('school.lesson_plans.read',       'lessonplans',   'Read the school''s lesson plans that have been submitted for review at least once (never a teacher''s private draft)'),
  ('school.lesson_plans.review',     'lessonplans',   'Read and review every lesson plan of the school: approve it or ask for changes (never one''s own)'),
  ('school.lesson_plans.manage',     'lessonplans',   'Manage the school''s own lesson-plan templates and appoint reviewers such as heads of department')
on conflict (code) do update
  set module = excluded.module,
      description = excluded.description;

-- t6 governance (M21a): retention policies, legal holds and data-subject requests
insert into permissions (code, module, description) values
  ('platform.data_governance.manage', 'governance', 'Set retention policies (platform, country, school), place and lift legal holds on any person or school, decide data-subject requests nobody''s school decides and resume held ones'),
  ('school.data_governance.manage',   'governance', 'Read the school''s retention policies, place and lift legal holds on the school and its people, approve or refuse erasure requests that touch the school''s records')
on conflict (code) do update
  set module = excluded.module,
      description = excluded.description;

-- t3 payments (M22a): the permission of the reconciliation report. Own statement so that other lanes' additions merge cleanly.
insert into permissions (code, module, description) values
  ('platform.payments.read',         'payments',      'Read the manual payment reconciliation report: payments of a date range with references, status, amount and currency (no payer or name)')
on conflict (code) do update
  set module = excluded.module,
      description = excluded.description;

-- t3 fees (M31a): the fee permissions (recording, verifying, voiding and reports are used from M31b on).
insert into permissions (code, module, description) values
  ('school.fees.read',   'fees', 'Read the school''s fee set-up, invoice runs, invoices and student statements (never the discount reasons of a child to anybody else)'),
  ('school.fees.manage', 'fees', 'Manage fee items, structures, payment plans, assignments, discounts, billing schedules and invoice runs; activate a schedule created by somebody else'),
  ('school.fees.record', 'fees', 'Record cash, cheque and deposit-slip payments (M31b)'),
  ('school.fees.verify', 'fees', 'Verify recorded payments and review payment claims (M31b, M31c)'),
  ('school.fees.void',   'fees', 'Void a recorded payment and its receipt with a reason (M31b)'),
  ('school.fees.report', 'fees', 'See and export the fee reports: arrears, collection, cash book, receipts register, student statements (M31d); at a campus, for its students only')
on conflict (code) do update
  set module = excluded.module,
      description = excluded.description;

-- m27b billing: own statement so that other lanes' additions merge cleanly.
insert into permissions (code, module, description) values
  ('platform.billing.manage', 'subscriptions', 'Set the prices of the platform''s plans per country (a tutor listing, later school plans): new versions with an effective date, promotions, retirement; see the platform invoices and void one (audited; a price change never alters an issued invoice)')
on conflict (code) do update
  set module = excluded.module,
      description = excluded.description;

-- t5 school billing (M31): own statement so that other lanes' additions merge cleanly.
insert into permissions (code, module, description) values
  ('school.plan.manage', 'schoolbilling', 'See the school''s plan with the platform, its price for the school''s size, start the free trial, ask for the yearly invoice and pay it, and read the plan invoices (it commits the school to pay the platform)')
on conflict (code) do update
  set module = excluded.module,
      description = excluded.description;

-- sms production delivery: own statement so that other lanes' additions merge cleanly.
insert into permissions (code, module, description) values
  ('platform.sms.manage', 'sms', 'Configure SMS delivery of sign-in codes: providers (credentials are environment variable names, never values), per-country routing, sender id, limits and budgets; acknowledge alerts; send a test message to one''s own verified number'),
  ('platform.sms.read', 'sms', 'Read the SMS delivery configuration, alerts and delivery summary (counts per provider, country and status; masked numbers only, never a code or text)')
on conflict (code) do update
  set module = excluded.module,
      description = excluded.description;

-- t0 tutor requirements (D51): own statement so that other lanes' additions merge cleanly.
insert into permissions (code, module, description) values
  ('platform.tutor_requirements.manage', 'tutors', 'Set what a country asks of a tutor: whether each verification requirement is mandatory and the order they are listed in (audited; touches no tutor profile or request)')
on conflict (code) do update
  set module = excluded.module,
      description = excluded.description;

-- m44 tutor marketplace: own statement so that other lanes' additions merge cleanly.
insert into permissions (code, module, description) values
  ('platform.tutoring.finance', 'tutoring', 'Money of the tutor marketplace: change the commission, the payout amounts and the classroom cost rates (a setting change needs it at platform scope, whatever endpoint carries it); later refunds, payouts and finance reports'),
  ('platform.tutoring.manage', 'tutoring', 'Operate the tutor marketplace: bookings, classes, cancellations and reschedules with a reason, listing subscription extension and suspension')
on conflict (code) do update
  set module = excluded.module,
      description = excluded.description;

-- d46 school payouts: own statement so that other lanes' additions merge cleanly.
insert into permissions (code, module, description) values
  ('platform.school_payouts.manage', 'settlements', 'Pay schools out of the money families paid in the app: read every school''s settlement balance and payouts, verify or reject a school''s bank account (and read its number while unverified, audited), create, approve, reject and record payouts, export the balances, change the payout settings')
on conflict (code) do update
  set module = excluded.module,
      description = excluded.description;

-- m29 payment reconciliation: own statement so that other lanes' additions merge cleanly.
insert into permissions (code, module, description) values
  ('platform.payments.reconcile', 'payments', 'Reconcile payments with the providers: read and decide discrepancies, start a reconciliation run, mark a verified payment reversed (a refund made outside the system or a chargeback), change the reconciliation settings')
on conflict (code) do update
  set module = excluded.module,
      description = excluded.description;

-- u51 second factor: own statement so that other lanes' additions merge cleanly.
insert into permissions (code, module, description) values
  ('platform.users.mfa_reset', 'identity', 'Remove the second factor of another account (a lost phone): every session of the account ends, the owner is told, audited with a reason code; needs the administrator''s own fresh second factor')
on conflict (code) do update
  set module = excluded.module,
      description = excluded.description;

insert into roles (code, name_i18n, scope_level, is_system, description) values
  ('PLATFORM_ADMIN',     '{"en": "Platform administrator", "am": "የመድረክ አስተዳዳሪ"}',            'PLATFORM',     true, 'Operates the whole platform'),
  ('COUNTRY_ADMIN',      '{"en": "Country administrator", "am": "የአገር አስተዳዳሪ"}',               'COUNTRY',      true, 'Operates organizations and schools of one country'),
  ('ORGANIZATION_ADMIN', '{"en": "Organization administrator", "am": "የድርጅት አስተዳዳሪ"}',         'ORGANIZATION', true, 'Operates the schools of one organization'),
  ('SCHOOL_ADMIN',       '{"en": "School administrator", "am": "የትምህርት ቤት አስተዳዳሪ"}',          'SCHOOL',       true, 'Runs one school'),
  ('CAMPUS_ADMIN',       '{"en": "Campus administrator", "am": "የቅርንጫፍ አስተዳዳሪ"}',             'CAMPUS',       true, 'Runs one campus of a school'),
  ('SCHOOL_STAFF',       '{"en": "School staff", "am": "የትምህርት ቤት ሠራተኛ"}',                    'SCHOOL',       true, 'Non-teaching staff with permissions granted per role (R-34)'),
  ('PLATFORM_MODERATOR', '{"en": "Platform moderator", "am": "የመድረክ ይዘት ተቆጣጣሪ"}',              'PLATFORM',     true, 'Reviews reported content (M13)'),
  ('SUPPORT_AGENT',      '{"en": "Support agent", "am": "የድጋፍ ሠራተኛ"}',                          'PLATFORM',     true, 'Helps schools and families (read-only for now)'),
  ('SAFEGUARDING_LEAD',  '{"en": "Safeguarding lead", "am": "የሕፃናት ደህንነት ኃላፊ"}',                'SCHOOL',       true, 'Handles safeguarding incidents of one school (M13)'),
  ('PLATFORM_SAFEGUARDING_LEAD', '{"en": "Platform safeguarding lead", "am": "የመድረክ የሕፃናት ደህንነት ኃላፊ"}', 'PLATFORM', true, 'Handles safeguarding incidents of every school and of platform-scope targets (M13); granted deliberately, never to administrators by default')
on conflict (code) do update
  set name_i18n = excluded.name_i18n,
      scope_level = excluded.scope_level,
      is_system = excluded.is_system,
      description = excluded.description;

-- t3 fees (M31a): the two finance roles of a school (staff assign them through POST /schools/{id}/fees/roles).
insert into roles (code, name_i18n, scope_level, is_system, description) values
  ('SCHOOL_BURSAR',          '{"en": "Bursar", "am": "ገንዘብ ያዥ"}',                 'SCHOOL', true, 'Records cash, cheques and deposit slips of a school and reads its fees (M31b); never approves its own entries'),
  ('SCHOOL_FINANCE_MANAGER', '{"en": "Finance manager", "am": "የፋይናንስ ሥራ አስኪያጅ"}', 'SCHOOL', true, 'Manages the fee set-up of a school, verifies and voids payments and reads the finance reports (M31)')
on conflict (code) do update
  set name_i18n = excluded.name_i18n,
      scope_level = excluded.scope_level,
      is_system = excluded.is_system,
      description = excluded.description;

create temporary table declared_role_permissions (role_code text, permission_code text) on commit drop;
insert into declared_role_permissions (role_code, permission_code) values
  -- Platform administrators hold every permission EXCEPT the two safeguarding ones: only safeguarding leads read incidents
  -- (docs/Safeguarding_Rules.md S4.2, decision 2).
  ('PLATFORM_ADMIN', 'platform.organizations.manage'),
  ('PLATFORM_ADMIN', 'platform.schools.manage'),
  ('PLATFORM_ADMIN', 'platform.subscriptions.manage'),
  ('PLATFORM_ADMIN', 'platform.features.manage'),
  ('PLATFORM_ADMIN', 'platform.settings.manage'),
  ('PLATFORM_ADMIN', 'platform.roles.manage'),
  ('PLATFORM_ADMIN', 'school.read'),
  ('PLATFORM_ADMIN', 'school.manage'),
  ('PLATFORM_ADMIN', 'school.settings.manage'),
  ('PLATFORM_ADMIN', 'audit.read'),
  ('PLATFORM_ADMIN', 'school.academic.manage'),
  ('PLATFORM_ADMIN', 'school.staff.manage'),
  ('PLATFORM_ADMIN', 'school.students.manage'),
  ('PLATFORM_ADMIN', 'class.manage'),
  ('PLATFORM_ADMIN', 'school.import.manage'),
  ('PLATFORM_ADMIN', 'school.guardians.manage'),
  ('PLATFORM_ADMIN', 'school.policies.manage'),
  ('PLATFORM_ADMIN', 'school.points.manage'),
  ('PLATFORM_ADMIN', 'school.points.read'),
  ('PLATFORM_ADMIN', 'school.attendance.manage'),
  ('PLATFORM_ADMIN', 'school.attendance.read'),
  ('PLATFORM_ADMIN', 'school.staff_attendance.manage'),
  ('PLATFORM_ADMIN', 'school.staff_attendance.read'),
  ('PLATFORM_ADMIN', 'school.attendance.credentials.manage'),
  ('PLATFORM_ADMIN', 'school.feed.manage'),
  ('PLATFORM_ADMIN', 'school.announcements.manage'),
  ('PLATFORM_ADMIN', 'school.announcements.urgent'),
  ('PLATFORM_ADMIN', 'school.messaging.moderate'),
  ('PLATFORM_ADMIN', 'school.messaging.review'),
  ('PLATFORM_ADMIN', 'school.calendar.manage'),
  ('PLATFORM_ADMIN', 'school.moderation.manage'),
  ('PLATFORM_ADMIN', 'platform.moderation.manage'),
  ('PLATFORM_ADMIN', 'platform.users.lock'),
  ('PLATFORM_ADMIN', 'school.portfolios.review'),
  ('PLATFORM_ADMIN', 'platform.users.search'),
  ('PLATFORM_ADMIN', 'platform.support.view'),
  ('PLATFORM_ADMIN', 'platform.health.read'),
  ('PLATFORM_ADMIN', 'platform.analytics.read'),
  -- t3 payments (M22a)
  ('PLATFORM_ADMIN', 'platform.payments.read'),
  -- Country: organizations, schools and settings within the country; no plans or feature flags.
  ('COUNTRY_ADMIN', 'platform.organizations.manage'),
  ('COUNTRY_ADMIN', 'platform.schools.manage'),
  ('COUNTRY_ADMIN', 'platform.settings.manage'),
  ('COUNTRY_ADMIN', 'platform.roles.manage'),
  ('COUNTRY_ADMIN', 'school.read'),
  ('COUNTRY_ADMIN', 'school.manage'),
  ('COUNTRY_ADMIN', 'school.settings.manage'),
  ('COUNTRY_ADMIN', 'school.academic.manage'),
  ('COUNTRY_ADMIN', 'school.staff.manage'),
  ('COUNTRY_ADMIN', 'school.students.manage'),
  ('COUNTRY_ADMIN', 'class.manage'),
  ('COUNTRY_ADMIN', 'school.import.manage'),
  ('COUNTRY_ADMIN', 'school.guardians.manage'),
  ('COUNTRY_ADMIN', 'school.policies.manage'),
  ('COUNTRY_ADMIN', 'school.points.manage'),
  ('COUNTRY_ADMIN', 'school.points.read'),
  ('COUNTRY_ADMIN', 'school.attendance.manage'),
  ('COUNTRY_ADMIN', 'school.attendance.read'),
  ('COUNTRY_ADMIN', 'school.staff_attendance.manage'),
  ('COUNTRY_ADMIN', 'school.staff_attendance.read'),
  ('COUNTRY_ADMIN', 'school.attendance.credentials.manage'),
  ('COUNTRY_ADMIN', 'school.feed.manage'),
  ('COUNTRY_ADMIN', 'school.announcements.manage'),
  ('COUNTRY_ADMIN', 'school.announcements.urgent'),
  ('COUNTRY_ADMIN', 'school.messaging.moderate'),
  ('COUNTRY_ADMIN', 'school.messaging.review'),
  ('COUNTRY_ADMIN', 'school.calendar.manage'),
  ('COUNTRY_ADMIN', 'school.moderation.manage'),
  ('COUNTRY_ADMIN', 'school.portfolios.review'),
  -- Organization: its schools (create, status, campuses, school settings) and their admins.
  ('ORGANIZATION_ADMIN', 'platform.schools.manage'),
  ('ORGANIZATION_ADMIN', 'platform.roles.manage'),
  ('ORGANIZATION_ADMIN', 'school.read'),
  ('ORGANIZATION_ADMIN', 'school.manage'),
  ('ORGANIZATION_ADMIN', 'school.settings.manage'),
  ('ORGANIZATION_ADMIN', 'school.academic.manage'),
  ('ORGANIZATION_ADMIN', 'school.staff.manage'),
  ('ORGANIZATION_ADMIN', 'school.students.manage'),
  ('ORGANIZATION_ADMIN', 'class.manage'),
  ('ORGANIZATION_ADMIN', 'school.import.manage'),
  ('ORGANIZATION_ADMIN', 'school.guardians.manage'),
  ('ORGANIZATION_ADMIN', 'school.policies.manage'),
  ('ORGANIZATION_ADMIN', 'school.points.manage'),
  ('ORGANIZATION_ADMIN', 'school.points.read'),
  ('ORGANIZATION_ADMIN', 'school.attendance.manage'),
  ('ORGANIZATION_ADMIN', 'school.attendance.read'),
  ('ORGANIZATION_ADMIN', 'school.staff_attendance.manage'),
  ('ORGANIZATION_ADMIN', 'school.staff_attendance.read'),
  ('ORGANIZATION_ADMIN', 'school.attendance.credentials.manage'),
  ('ORGANIZATION_ADMIN', 'school.feed.manage'),
  ('ORGANIZATION_ADMIN', 'school.announcements.manage'),
  ('ORGANIZATION_ADMIN', 'school.announcements.urgent'),
  ('ORGANIZATION_ADMIN', 'school.messaging.moderate'),
  ('ORGANIZATION_ADMIN', 'school.messaging.review'),
  ('ORGANIZATION_ADMIN', 'school.calendar.manage'),
  ('ORGANIZATION_ADMIN', 'school.moderation.manage'),
  ('ORGANIZATION_ADMIN', 'school.portfolios.review'),
  -- School: its own school, campuses and school-level settings.
  ('SCHOOL_ADMIN', 'school.read'),
  ('SCHOOL_ADMIN', 'school.manage'),
  ('SCHOOL_ADMIN', 'school.settings.manage'),
  ('SCHOOL_ADMIN', 'school.academic.manage'),
  ('SCHOOL_ADMIN', 'school.staff.manage'),
  ('SCHOOL_ADMIN', 'school.students.manage'),
  ('SCHOOL_ADMIN', 'class.manage'),
  ('SCHOOL_ADMIN', 'school.import.manage'),
  ('SCHOOL_ADMIN', 'school.guardians.manage'),
  ('SCHOOL_ADMIN', 'school.policies.manage'),
  ('SCHOOL_ADMIN', 'school.points.manage'),
  ('SCHOOL_ADMIN', 'school.points.read'),
  ('SCHOOL_ADMIN', 'school.attendance.manage'),
  ('SCHOOL_ADMIN', 'school.attendance.read'),
  ('SCHOOL_ADMIN', 'school.staff_attendance.manage'),
  ('SCHOOL_ADMIN', 'school.staff_attendance.read'),
  ('SCHOOL_ADMIN', 'school.attendance.credentials.manage'),
  ('SCHOOL_ADMIN', 'school.feed.manage'),
  ('SCHOOL_ADMIN', 'school.announcements.manage'),
  ('SCHOOL_ADMIN', 'school.announcements.urgent'),
  ('SCHOOL_ADMIN', 'school.messaging.moderate'),
  ('SCHOOL_ADMIN', 'school.messaging.review'),
  ('SCHOOL_ADMIN', 'school.calendar.manage'),
  ('SCHOOL_ADMIN', 'school.moderation.manage'),
  ('SCHOOL_ADMIN', 'school.portfolios.review'),
  -- The four school-operations permissions (M3a) are held by every administrator who may grant SCHOOL_ADMIN
  -- (platform, country, organization): granting needs every permission of the role (no escalation), so withholding
  -- them would only move the data access to a school administrator they appoint.
  -- t4 tutors (M25): platform reviewers only. Platform administrators hold it like every platform permission (they grant the
  -- moderator role, which needs every permission of the role); no school, campus, organization or country role ever does.
  ('PLATFORM_ADMIN', 'platform.tutors.review'),
  ('PLATFORM_MODERATOR', 'platform.tutors.review'),
  -- t2 timetable (M37a): every administrator who may grant SCHOOL_ADMIN (the same no-escalation rule as above)
  ('PLATFORM_ADMIN', 'school.timetable.manage'),
  ('COUNTRY_ADMIN', 'school.timetable.manage'),
  ('ORGANIZATION_ADMIN', 'school.timetable.manage'),
  ('SCHOOL_ADMIN', 'school.timetable.manage'),
  -- Campus: reads its school and manages the classes (rosters, teachers, login codes) of its own campus.
  -- Staff, student and academic-year management stay school-wide, because those rows are not campus-bound.
  ('CAMPUS_ADMIN', 'school.read'),
  ('CAMPUS_ADMIN', 'class.manage'),
  -- Read-mostly roles until their milestones add more.
  ('SCHOOL_STAFF', 'school.read'),
  ('SUPPORT_AGENT', 'school.read'),
  -- Support agents find an account by an exact phone, email or id and open the audited support view of it (M13d); they
  -- cannot lock accounts, read health or the audit log.
  ('SUPPORT_AGENT', 'platform.users.search'),
  ('SUPPORT_AGENT', 'platform.support.view'),
  -- t1 grading (M18a): every administrator who may grant SCHOOL_ADMIN (the no-escalation rule); teachers act through their class membership
  ('PLATFORM_ADMIN', 'school.grading.read'),
  ('PLATFORM_ADMIN', 'school.grading.manage'),
  ('COUNTRY_ADMIN', 'school.grading.read'),
  ('COUNTRY_ADMIN', 'school.grading.manage'),
  ('ORGANIZATION_ADMIN', 'school.grading.read'),
  ('ORGANIZATION_ADMIN', 'school.grading.manage'),
  ('SCHOOL_ADMIN', 'school.grading.read'),
  ('SCHOOL_ADMIN', 'school.grading.manage'),
  -- t1 marklists (M40): the same administrators approve
  ('PLATFORM_ADMIN', 'school.grading.approve'),
  ('COUNTRY_ADMIN', 'school.grading.approve'),
  ('ORGANIZATION_ADMIN', 'school.grading.approve'),
  ('SCHOOL_ADMIN', 'school.grading.approve'),
  ('SAFEGUARDING_LEAD', 'school.read'),
  ('SAFEGUARDING_LEAD', 'school.messaging.review'),
  ('SAFEGUARDING_LEAD', 'school.moderation.manage'),
  ('SAFEGUARDING_LEAD', 'school.safeguarding.read'),
  ('SAFEGUARDING_LEAD', 'school.safeguarding.manage'),
  -- Platform moderators work the platform queue and may lock accounts; no school data, no incidents.
  ('PLATFORM_MODERATOR', 'platform.moderation.manage'),
  ('PLATFORM_MODERATOR', 'platform.users.lock'),
  ('PLATFORM_MODERATOR', 'platform.users.search'),
  -- Platform safeguarding leads: every school's incidents (granted by hand, never to administrators).
  ('PLATFORM_SAFEGUARDING_LEAD', 'school.read'),
  ('PLATFORM_SAFEGUARDING_LEAD', 'school.messaging.review'),
  ('PLATFORM_SAFEGUARDING_LEAD', 'school.moderation.manage'),
  ('PLATFORM_SAFEGUARDING_LEAD', 'platform.moderation.manage'),
  ('PLATFORM_SAFEGUARDING_LEAD', 'school.safeguarding.read'),
  ('PLATFORM_SAFEGUARDING_LEAD', 'school.safeguarding.manage');

-- t1 curriculum (M16a): platform administrators hold both; the administrators who may grant SCHOOL_ADMIN hold the school one (no escalation).
insert into declared_role_permissions (role_code, permission_code) values
  ('PLATFORM_ADMIN', 'platform.curriculum.manage'),
  ('PLATFORM_ADMIN', 'school.curriculum.manage'),
  ('COUNTRY_ADMIN', 'school.curriculum.manage'),
  ('ORGANIZATION_ADMIN', 'school.curriculum.manage'),
  ('SCHOOL_ADMIN', 'school.curriculum.manage');

-- t6 governance (M21a): the platform's data governance stays with platform administrators; a school's with its administrators
-- (and every administrator who may grant SCHOOL_ADMIN: no escalation). Campus administrators, staff and safeguarding leads do not
-- hold it (safeguarding leads keep their own case and incident holds).
insert into declared_role_permissions (role_code, permission_code) values
  ('PLATFORM_ADMIN', 'platform.data_governance.manage'),
  ('PLATFORM_ADMIN', 'school.data_governance.manage'),
  ('COUNTRY_ADMIN', 'school.data_governance.manage'),
  ('ORGANIZATION_ADMIN', 'school.data_governance.manage'),
  ('SCHOOL_ADMIN', 'school.data_governance.manage');

-- t3 fees (M31a, Database_Design 4.36): administrators read, manage and report; recording, verifying and voiding belong to the two
-- finance roles, so that the two-person rules of M31b have two real people. The platform administrator holds every permission.
insert into declared_role_permissions (role_code, permission_code) values
  ('PLATFORM_ADMIN', 'school.fees.read'),
  ('PLATFORM_ADMIN', 'school.fees.manage'),
  ('PLATFORM_ADMIN', 'school.fees.record'),
  ('PLATFORM_ADMIN', 'school.fees.verify'),
  ('PLATFORM_ADMIN', 'school.fees.void'),
  ('PLATFORM_ADMIN', 'school.fees.report'),
  ('COUNTRY_ADMIN', 'school.fees.read'),
  ('COUNTRY_ADMIN', 'school.fees.manage'),
  ('COUNTRY_ADMIN', 'school.fees.report'),
  ('ORGANIZATION_ADMIN', 'school.fees.read'),
  ('ORGANIZATION_ADMIN', 'school.fees.manage'),
  ('ORGANIZATION_ADMIN', 'school.fees.report'),
  ('SCHOOL_ADMIN', 'school.fees.read'),
  ('SCHOOL_ADMIN', 'school.fees.manage'),
  ('SCHOOL_ADMIN', 'school.fees.report'),
  ('SCHOOL_BURSAR', 'school.fees.read'),
  ('SCHOOL_BURSAR', 'school.fees.record'),
  ('SCHOOL_FINANCE_MANAGER', 'school.fees.read'),
  ('SCHOOL_FINANCE_MANAGER', 'school.fees.manage'),
  ('SCHOOL_FINANCE_MANAGER', 'school.fees.verify'),
  ('SCHOOL_FINANCE_MANAGER', 'school.fees.void'),
  ('SCHOOL_FINANCE_MANAGER', 'school.fees.report'),
  -- M31d: a campus administrator reads the fee reports of the students of their campus only (no other fee permission)
  ('CAMPUS_ADMIN', 'school.fees.report');

-- t5 library (M19): every administrator who may grant SCHOOL_ADMIN (the same no-escalation rule as above)
insert into declared_role_permissions (role_code, permission_code) values
  ('PLATFORM_ADMIN', 'school.library.manage'),
  ('COUNTRY_ADMIN', 'school.library.manage'),
  ('ORGANIZATION_ADMIN', 'school.library.manage'),
  ('SCHOOL_ADMIN', 'school.library.manage');

-- t2 idcards (M35): every administrator who may grant SCHOOL_ADMIN (the same no-escalation rule as above)
insert into declared_role_permissions (role_code, permission_code) values
  ('PLATFORM_ADMIN', 'school.idcards.manage'),
  ('COUNTRY_ADMIN', 'school.idcards.manage'),
  ('ORGANIZATION_ADMIN', 'school.idcards.manage'),
  ('SCHOOL_ADMIN', 'school.idcards.manage');

-- sms production delivery: platform administrators only (cost and sign-in delivery)
insert into declared_role_permissions (role_code, permission_code) values
  ('PLATFORM_ADMIN', 'platform.sms.manage'),
  ('PLATFORM_ADMIN', 'platform.sms.read');

-- m27b billing: platform administrators only (money: prices and invoices)
insert into declared_role_permissions (role_code, permission_code) values
  ('PLATFORM_ADMIN', 'platform.billing.manage');

-- t0 tutor requirements (D51): platform administrators only; moderators review tutors but do not set the rules.
insert into declared_role_permissions (role_code, permission_code) values
  ('PLATFORM_ADMIN', 'platform.tutor_requirements.manage');

-- m44 tutor marketplace: platform administrators only (money and operations of the marketplace)
insert into declared_role_permissions (role_code, permission_code) values
  ('PLATFORM_ADMIN', 'platform.tutoring.finance'),
  ('PLATFORM_ADMIN', 'platform.tutoring.manage');

-- t2 lesson planning (M39): every administrator who may grant SCHOOL_ADMIN (the same no-escalation rule as above)
insert into declared_role_permissions (role_code, permission_code) values
  ('PLATFORM_ADMIN', 'platform.lesson_plans.manage'),
  ('PLATFORM_ADMIN', 'school.lesson_plans.read'),
  ('PLATFORM_ADMIN', 'school.lesson_plans.review'),
  ('PLATFORM_ADMIN', 'school.lesson_plans.manage'),
  ('COUNTRY_ADMIN', 'school.lesson_plans.read'),
  ('COUNTRY_ADMIN', 'school.lesson_plans.review'),
  ('COUNTRY_ADMIN', 'school.lesson_plans.manage'),
  ('ORGANIZATION_ADMIN', 'school.lesson_plans.read'),
  ('ORGANIZATION_ADMIN', 'school.lesson_plans.review'),
  ('ORGANIZATION_ADMIN', 'school.lesson_plans.manage'),
  ('SCHOOL_ADMIN', 'school.lesson_plans.read'),
  ('SCHOOL_ADMIN', 'school.lesson_plans.review'),
  ('SCHOOL_ADMIN', 'school.lesson_plans.manage');

-- t1 exams (M42): every administrator who may grant SCHOOL_ADMIN holds the school permission (the same no-escalation rule as above);
-- platform banks are written by platform administrators only
insert into declared_role_permissions (role_code, permission_code) values
  ('PLATFORM_ADMIN', 'school.exams.manage'),
  ('PLATFORM_ADMIN', 'platform.questionbank.manage'),
  ('COUNTRY_ADMIN', 'school.exams.manage'),
  ('ORGANIZATION_ADMIN', 'school.exams.manage'),
  ('SCHOOL_ADMIN', 'school.exams.manage');

-- t1 report cards (M41): every administrator who may grant SCHOOL_ADMIN (the same no-escalation rule as above)
insert into declared_role_permissions (role_code, permission_code) values
  ('PLATFORM_ADMIN', 'school.reportcards.issue'),
  ('PLATFORM_ADMIN', 'school.reportcards.sign'),
  ('COUNTRY_ADMIN', 'school.reportcards.issue'),
  ('COUNTRY_ADMIN', 'school.reportcards.sign'),
  ('ORGANIZATION_ADMIN', 'school.reportcards.issue'),
  ('ORGANIZATION_ADMIN', 'school.reportcards.sign'),
  ('SCHOOL_ADMIN', 'school.reportcards.issue'),
  ('SCHOOL_ADMIN', 'school.reportcards.sign');

-- d46 school payouts: platform administrators only (money of the platform's merchant account)
insert into declared_role_permissions (role_code, permission_code) values
  ('PLATFORM_ADMIN', 'platform.school_payouts.manage');
-- t5 school billing (M31): every administrator who may grant SCHOOL_ADMIN (the same no-escalation rule as above). Not the finance
-- roles by default: paying the platform is a contract of the school, not a fee of a family (a school may give it to a person
-- through a custom role).
insert into declared_role_permissions (role_code, permission_code) values
  ('PLATFORM_ADMIN', 'school.plan.manage'),
  ('COUNTRY_ADMIN', 'school.plan.manage'),
  ('ORGANIZATION_ADMIN', 'school.plan.manage'),
  ('SCHOOL_ADMIN', 'school.plan.manage');

-- m29 payment reconciliation: platform administrators only (money of the platform's merchant account)
insert into declared_role_permissions (role_code, permission_code) values
  ('PLATFORM_ADMIN', 'platform.payments.reconcile');

-- u51 second factor: only platform administrators reset another account's second factor (never moderators or support agents)
insert into declared_role_permissions (role_code, permission_code) values
  ('PLATFORM_ADMIN', 'platform.users.mfa_reset');

insert into role_permissions (role_code, permission_code)
select role_code, permission_code from declared_role_permissions
on conflict do nothing;

-- System roles hold exactly the declared permissions.
delete from role_permissions rp
using roles r
where r.code = rp.role_code
  and r.is_system
  and not exists (select 1 from declared_role_permissions d
                  where d.role_code = rp.role_code and d.permission_code = rp.permission_code);
