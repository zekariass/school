-- Code-owned definitions (repeatable, idempotent). Unlike reference data, these are
-- owned by the codebase: ON CONFLICT DO UPDATE keeps the database in step with the code
-- on every deploy. Operators change behaviour through settings / feature_overrides rows,
-- never by editing definitions.

-- Feature flags (§80). default_enabled is the bottom of the precedence chain
-- school > organization > country > platform > default; a feature is only on when the
-- school's plan also entitles it (R-33, see R__30_subscription_plans.sql).
-- max_students and storage_bytes are capacity entitlements, not switchable features: they
-- exist so plan_entitlements.limit_value has a feature key to hang on (§105).
insert into feature_definitions (key, description, default_enabled) values
  ('attendance',      'Daily and per-period attendance (offline capable)', true),
  ('points',          'Classroom points and badges', true),
  ('feed',            'Class Story, School Story and feed', true),
  ('messaging',       'Direct, group and class conversations', true),
  ('announcements',   'School communications centre', true),
  ('calendar',        'School and class calendar', true),
  ('moderation',      'Reports, moderation cases and safeguarding incidents (never paywalled: every plan entitles it)', true),
  ('portfolio',       'Student portfolios', true),
  ('library',         'Digital library (P2)', false),
  ('assignments',     'Assignments, assessment and grading (P2)', false),
  ('payments',        'Payments and school fees (P3, P5)', false),
  -- t1 grading (M18a): ships off, entitled from SCHOOL_BASIC (R__30)
  ('grading',         'Grading: schemes, rubrics, assessments, results, the gradebook and period grades (P2)', false),
  -- t2 timetable (M37a): ships off, entitled from SCHOOL_BASIC (R__30)
  ('timetable',       'School timetable: bell schedules, rooms, weekly lessons, substitutions (P2)', false),
  -- t2 idcards (M35): student numbers and ID cards; ships off, entitled from SCHOOL_BASIC (R__30)
  ('idcards',         'Student numbers and ID cards: a number format, bulk numbering, card templates, cards with a QR credential (P2)', false),
  -- t2 lesson planning (M39): ships off, entitled from SCHOOL_BASIC (R__30)
  ('lesson_planning', 'Lesson planning: staff-only annual, term, weekly and daily plans with review (P2)', false),
  -- t1 report cards (M41): ships off, entitled from SCHOOL_BASIC (R__30)
  ('reportcards',     'Report cards and transcripts: issued documents with a verification code (P2)', false),
  -- t2 certificates (D75): printable certificates of earned badges; ships off, entitled on every plan that has points (R__30)
  ('certificates',    'Printable certificates of earned badges: school templates, the school''s own art, print by the browser', false),
  ('max_students',    'Capacity entitlement: maximum active students (limit_value)', true),
  ('storage_bytes',   'Capacity entitlement: media storage in bytes (limit_value)', true)
on conflict (key) do update
  set description = excluded.description,
      default_enabled = excluded.default_enabled;

-- Behaviour settings (R-33). value_schema uses the JSON Schema subset understood by
-- tenancy.application.ValueSchemaValidator: type (incl. "null" unions), enum, minimum,
-- maximum, minLength, maxLength, pattern, minItems, maxItems, items, properties,
-- required, additionalProperties (boolean).
insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
select d.key, d.module, d.value_schema::jsonb, d.default_value::jsonb,
       array['PLATFORM', 'COUNTRY', 'ORGANIZATION', 'SCHOOL'], d.description
from (values
  ('engagement.badges.enabled', 'engagement',
   '{"type": "boolean"}', 'true',
   'Badges are awarded and shown'),
  ('engagement.leaderboard.enabled', 'engagement',
   '{"type": "boolean"}', 'false',
   'Class leaderboards are shown (off by default: rankings are not right for every school)'),
  ('engagement.public_rankings.enabled', 'engagement',
   '{"type": "boolean"}', 'false',
   'Rankings are visible beyond the class and teachers'),
  ('engagement.needs_work.enabled', 'engagement',
   '{"type": "boolean"}', 'true',
   'Teachers may award needs-work points (decision D2: on by default, schools can switch it off)'),
  ('engagement.certificates.families_enabled', 'engagement',
   '{"type": "boolean"}', 'false',
   'A student and their guardians may open and print their own badge certificates (default false, the school opts in: owner, 23 December 2026; the school''s staff always may, while the feature is on)'),
  ('engagement.points.undo_window_seconds', 'engagement',
   '{"type": "integer", "minimum": 0, "maximum": 3600}', '120',
   'Seconds in which whoever awarded points may undo them (0 turns the quick undo off; lead teachers and administrators can always reverse)'),
  ('attendance.slots', 'attendance',
   '{"type": "array", "items": {"type": "string", "enum": ["DAY", "AM", "PM", "P1", "P2", "P3", "P4", "P5", "P6", "P7", "P8"]}, "minItems": 1, "maxItems": 11}',
   '["DAY"]',
   'The roll calls a class takes per day: DAY (one roll), AM and PM, or periods P1 to P8'),
  ('attendance.assistants_can_take', 'attendance',
   '{"type": "boolean"}', 'true',
   'Assistant teachers may take and correct a class''s roll'),
  ('attendance.lock_after_hours', 'attendance',
   '{"type": "integer", "minimum": 0, "maximum": 720}', '24',
   'Hours after the end of the attendance date (school time) at which a roll locks; after that only the lead teacher and school attendance managers may edit it, with a reason'),
  ('attendance.notify_guardians.statuses', 'attendance',
   '{"type": "array", "items": {"type": "string", "enum": ["PRESENT", "ABSENT", "LATE", "EXCUSED", "LEFT_EARLY"]}, "maxItems": 5}',
   '["ABSENT", "LATE"]',
   'The marks that notify the child''s guardians (an empty list turns the notifications off)'),
  ('attendance.staff.enabled', 'attendance',
   '{"type": "boolean"}', 'false',
   'Staff attendance is on: managers mark staff for a day and staff read their own records (never any colleague''s). No leave, pay or HR data'),
  ('attendance.methods.enabled', 'attendance',
   '{"type": "array", "items": {"type": "string", "enum": ["MANUAL", "QR_ROTATING", "QR_STATIC"]}, "minItems": 1, "maxItems": 3}',
   '["MANUAL"]',
   'How attendance is taken besides by hand: QR_ROTATING (the teacher shows a code that changes every few seconds and the students scan it with their own app) and QR_STATIC (the teacher scans the student''s printed card). MANUAL marking is always available, whatever is listed'),
  ('attendance.qr.rotation_seconds', 'attendance',
   '{"type": "integer", "minimum": 10, "maximum": 120}', '30',
   'Seconds a rotating attendance code stays the same (the current and the previous code are accepted)'),
  ('attendance.staff.late_after_minutes', 'attendance',
   '{"type": "integer", "minimum": 0, "maximum": 480}', '0',
   'A staff member who checks in by the rotating code more than this many minutes after the manager opened it is LATE (0: nobody is marked late by a check-in)'),
  ('guardians.auto_verify_invite', 'guardians',
   '{"type": "boolean"}', 'false',
   'A guardian accepting a school invite counts as verification (otherwise school staff verify)'),
  ('guardians.teachers_can_verify', 'guardians',
   '{"type": "boolean"}', 'true',
   'Lead teachers may approve or reject guardian link requests for students of their classes'),
  ('guardians.teachers_can_invite', 'guardians',
   '{"type": "boolean"}', 'true',
   'Teachers (not assistants) may invite guardians and print parent codes for students of their classes'),
  ('guardians.parent_code.ttl_days', 'guardians',
   '{"type": "integer", "minimum": 1, "maximum": 90}', '30',
   'Days a printed parent code stays valid'),
  ('guardians.parent_code.max_uses', 'guardians',
   '{"type": "integer", "minimum": 1, "maximum": 6}', '4',
   'How many adults can link with one printed parent code'),
  ('classes.former_member_history_access', 'classes',
   '{"type": "boolean"}', 'false',
   'FORMER class members keep read access to content from their membership period'),
  ('feed.parent_contributions.enabled', 'feed',
   '{"type": "boolean"}', 'false',
   'Parents may contribute photos and videos to the class feed'),
  ('feed.parent_contributions.approval_required', 'feed',
   '{"type": "boolean"}', 'true',
   'Parent contributions need teacher approval before publishing'),
  ('feed.parent_contributions.allowed_media', 'feed',
   '{"type": "array", "items": {"type": "string", "enum": ["IMAGE", "VIDEO"]}, "minItems": 1, "maxItems": 2}',
   '["IMAGE"]',
   'Media kinds parents may contribute'),
  ('feed.student_contributions.enabled', 'feed',
   '{"type": "boolean"}', 'false',
   'Students (class-code accounts) may contribute text and images to their own class feed; always approved by a teacher first'),
  ('feed.comments.default_enabled', 'feed',
   '{"type": "boolean"}', 'true',
   'New posts start with comments switched on (the author can change it per post)'),
  ('feed.comments.guardians_can_comment', 'feed',
   '{"type": "boolean"}', 'true',
   'Guardians may comment on posts they can see (needs their link''s message-staff flag)'),
  ('feed.comments.students_can_comment', 'feed',
   '{"type": "boolean"}', 'false',
   'Students may comment on posts of their class (off by default: child-to-child interaction)'),
  ('feed.pin_limit', 'feed',
   '{"type": "integer", "minimum": 0, "maximum": 10}', '3',
   'At most this many pinned posts per class (and for the school feed); 0 turns pinning off'),
  ('feed.assistants_can_post', 'feed',
   '{"type": "boolean"}', 'true',
   'Assistant teachers may post to the classes they assist'),
  ('feed.notify_class_members', 'feed',
   '{"type": "boolean"}', 'false',
   'Notify the guardians and students of the class about every new post (otherwise only the guardians of tagged students hear about it)'),
  ('feed.translation.enabled', 'feed',
   '{"type": "boolean"}', 'false',
   'Offer "Translate" on posts, comments and story captions through the machine-translation provider (off until a provider is chosen and its quality checked, decisions D5 and D76)'),
  ('announcements.teachers_can_announce', 'announcements',
   '{"type": "boolean"}', 'true',
   'Lead and co-teachers may announce to the guardians and students of their own classes (school announcement managers always may)'),
  ('announcements.students_enabled', 'announcements',
   '{"type": "boolean"}', 'false',
   'Announcements may also be addressed to students (off by default: children read what the school sends their families)'),
  ('announcements.channel.email.enabled', 'announcements',
   '{"type": "boolean"}', 'true',
   'Announcements may also go out by email (only where the platform has outbound email configured)'),
  ('announcements.channel.sms.enabled', 'announcements',
   '{"type": "boolean"}', 'false',
   'Announcements may also go out by SMS (off by default: it costs money and needs an SMS provider adapter)'),
  ('announcements.sms.types', 'announcements',
   '{"type": "array", "items": {"type": "string", "enum": ["NORMAL", "IMPORTANT", "URGENT", "SAFETY"]}, "maxItems": 4}',
   '["URGENT", "SAFETY"]',
   'Announcement types that may use SMS when SMS is on (default: urgent and safety only)'),
  ('announcements.sms.max_per_announcement', 'announcements',
   '{"type": "integer", "minimum": 0, "maximum": 100000}', '500',
   'At most this many SMS for one announcement (the rest get the app and push only)'),
  ('announcements.sms.max_per_day', 'announcements',
   '{"type": "integer", "minimum": 0, "maximum": 100000}', '1000',
   'At most this many announcement SMS per school per day (school time)'),
  ('announcements.email.include_body', 'announcements',
   '{"type": "boolean"}', 'false',
   'Announcement emails carry the full text (off by default: email leaves the platform, so it only names the announcement and sends people to the app)'),
  ('announcements.reminder.min_hours', 'announcements',
   '{"type": "integer", "minimum": 1, "maximum": 168}', '24',
   'Hours that must pass between two reminders to the people who have not acknowledged an announcement'),
  ('calendar.teachers_can_create_class_events', 'calendar',
   '{"type": "boolean"}', 'true',
   'Lead and co-teachers may create events for their own classes (school calendar managers and class managers always may)'),
  ('calendar.notify.new_events', 'calendar',
   '{"type": "boolean"}', 'false',
   'Tell the audience (guardians and staff) when a school, campus, grade or class event is created. Off by default: ordinary events appear in the calendar without a push. Parent-meeting invitations are always sent'),
  ('calendar.notify.changes', 'calendar',
   '{"type": "boolean"}', 'true',
   'Tell the audience when an event is cancelled or moved (time or place changed). Parent meetings always tell their participants'),
  ('calendar.reminder.event_minutes', 'calendar',
   '{"type": "integer", "minimum": 0, "maximum": 10080}', '1440',
   'How long before an event starts the reminder goes out, in minutes (0 turns reminders off; default one day). Also used for personal events'),
  ('calendar.reminder.parent_meeting_minutes', 'calendar',
   '{"type": "integer", "minimum": 0, "maximum": 10080}', '60',
   'How long before a parent meeting starts its participants are reminded, in minutes (0 turns reminders off; default one hour)'),
  ('calendar.reminder.audience', 'calendar',
   '{"type": "string", "enum": ["PARTICIPANTS", "EVERYONE"]}', '"PARTICIPANTS"',
   'Who is reminded of school, campus, grade and class events: only the people who answered YES or MAYBE (PARTICIPANTS), or everybody in the audience (EVERYONE: guardians and staff)'),
  ('notifications.quiet_hours', 'notifications',
   '{"type": "object", "properties": {"start": {"type": "string", "pattern": "^([01][0-9]|2[0-3]):[0-5][0-9]$"}, "end": {"type": "string", "pattern": "^([01][0-9]|2[0-3]):[0-5][0-9]$"}}, "required": ["start", "end"], "additionalProperties": false}',
   '{"start": "21:00", "end": "06:00"}',
   'School-local window in which non-urgent notifications are held back'),
  ('messaging.parent_teacher.enabled', 'messaging',
   '{"type": "boolean"}', 'true',
   'Guardians can message teachers of their child''s classes'),
  ('messaging.parent_parent.enabled', 'messaging',
   '{"type": "boolean"}', 'false',
   'Guardians can message other guardians directly'),
  ('messaging.student.enabled', 'messaging',
   '{"type": "boolean"}', 'false',
   'Students can use messaging at all (class and group conversations). Off by default: a school switches it on after designating a safeguarding lead (Safeguarding_Rules decision 3)'),
  ('messaging.student.min_age', 'messaging',
   '{"type": ["integer", "null"], "minimum": 0, "maximum": 25}', 'null',
   'Minimum age for student messaging; null means no minimum'),
  ('messaging.student.teacher_direct.enabled', 'messaging',
   '{"type": "boolean"}', 'false',
   'Teacher to student direct messages are allowed'),
  ('messaging.student.teacher_direct.initiator', 'messaging',
   '{"type": "string", "enum": ["TEACHER_ONLY", "EITHER"]}', '"TEACHER_ONLY"',
   'Who may start a teacher to student direct conversation'),
  ('messaging.student.student_direct.enabled', 'messaging',
   '{"type": "boolean"}', 'false',
   'Student to student direct messages are allowed'),
  ('messaging.student.group_create', 'messaging',
   '{"type": "string", "enum": ["TEACHER_ONLY", "STUDENTS_WITH_APPROVAL"]}', '"TEACHER_ONLY"',
   'Who can create student groups'),
  ('messaging.group_create.roles', 'messaging',
   '{"type": "array", "items": {"type": "string", "minLength": 1, "maxLength": 64}, "minItems": 0, "maxItems": 20}',
   '["TEACHER", "SCHOOL_ADMIN"]',
   'Role codes that may create groups'),
  ('messaging.teacher_hours', 'messaging',
   '{"type": ["object", "null"], "properties": {"days": {"type": "array", "items": {"type": "integer", "minimum": 1, "maximum": 7}, "minItems": 1, "maxItems": 7}, "start": {"type": "string", "pattern": "^([01][0-9]|2[0-3]):[0-5][0-9]$"}, "end": {"type": "string", "pattern": "^([01][0-9]|2[0-3]):[0-5][0-9]$"}}, "required": ["days", "start", "end"], "additionalProperties": false}',
   'null',
   'Optional office hours (ISO weekdays 1-7, school-local times); messages outside them are delivered silently'),
  ('messaging.edit_window_minutes', 'messaging',
   '{"type": "integer", "minimum": 0, "maximum": 1440}', '15',
   'Minutes after sending in which the author may edit a message (0 switches editing off); earlier versions are kept'),
  ('messaging.student.media_enabled', 'messaging',
   '{"type": "boolean"}', 'false',
   'Students may send images in conversations'),
  ('messaging.translation.enabled', 'messaging',
   '{"type": "boolean"}', 'false',
   'Messages may be machine translated on request (never in direct conversations between an adult and a student)'),
  ('portfolio.student_create.enabled', 'portfolio',
   '{"type": "boolean"}', 'false',
   'Students may add items about their own work to their portfolio (off until a school turns it on, like the other student-facing features; a teacher may always capture for a student)'),
  ('portfolio.max_visibility', 'portfolio',
   '{"type": "string", "enum": ["STUDENT_TEACHER", "GUARDIANS", "CLASS", "SCHOOL"]}', '"GUARDIANS"',
   'The widest audience a portfolio item may reach: the student and teachers, plus their guardians, plus the class, plus the whole school (CLASS and SCHOOL stay off until a school raises it; media consent still applies)'),
  ('portfolio.assistants_can_capture', 'portfolio',
   '{"type": "boolean"}', 'false',
   'Assistant teachers may quick-capture portfolio items for the students of the classes they assist'),
  ('portfolio.notify_guardians', 'portfolio',
   '{"type": "boolean"}', 'true',
   'Tell a student''s guardians (once) when a guardian-visible portfolio item is approved'),
  ('portfolio.share_to_story.enabled', 'portfolio',
   '{"type": "boolean"}', 'false',
   'Teachers who lead or manage a class may share an approved portfolio item of CLASS or SCHOOL audience to the class story (a post in the class feed with copies of the pictures; needs the feed and the media-publication consent of every child shown)'),
  ('portfolio.comments.guardians_enabled', 'portfolio',
   '{"type": "boolean"}', 'true',
   'Guardians may leave encouraging comments on their child''s approved portfolio items'),
  -- t1 portfolio (M20)
  ('portfolio.full.enabled', 'portfolio',
   '{"type": "boolean"}', 'false',
   'The full portfolio: students curate collections that a teacher approves, teachers give formal feedback with rubrics and tag items with learning objectives, and featured work is shown in the class and school showcases (off until a school turns it on; students still need portfolio.student_create.enabled to curate)'),
  -- t0 portfolio work of students who left (owner decision, December 2026)
  ('portfolio.showcase.include_withdrawn', 'portfolio',
   '{"type": "boolean"}', 'false',
   'Keep the approved class and school work of students who are no longer enrolled (withdrawn, transferred, graduated or suspended) in the galleries and showcases. Off (the default) hides it from classmates, other students and staff who do not review it'),
  -- t2 timetable (M37a)
  ('timetable.notify_guardians', 'timetable',
   '{"type": "boolean"}', 'true',
   'Tell the guardians of a class (once per change) when one of its lessons is cancelled, given to a substitute or moved to another room for a date; the text only says that a lesson changed, never why'),
  -- t2 timetable generator (M38): ships off
  ('timetable.generator.enabled', 'timetable',
   '{"type": "boolean"}', 'false',
   'Offer the timetable generator: from the school''s weekly period requirements, bell schedule, rooms and teachers'' unavailable periods it fills a DRAFT timetable (keeping the lessons the school locked) and lists what it could not place and why. The draft is reviewed and published like a hand-made one'),
  ('classes.teachers_can_create', 'classes',
   '{"type": "boolean"}', 'true',
   'Teachers of the school may create their own classes (they become the lead teacher)'),
  -- t1 grading (M18a)
  ('grading.absent_counts_as_zero', 'grading',
   '{"type": "boolean"}', 'true',
   'An absent student scores zero in the period grade; when off an absent result is left out like an excused one and its weight is shared by the other assessments'),
  ('grading.notify_on_publish', 'grading',
   '{"type": "boolean"}', 'true',
   'Tell the students and their guardians (once per publication) when results of their class are published; the text only says that new results are available, never the subject, the title or a mark'),
  -- t1 marklists (M40): plans, marklists, period results, ranking. Ranking ships off (NONE); the Ethiopia default OWN is a country row in R__80.
  ('grading.marklist_approval_required', 'grading',
   '{"type": "boolean"}', 'false',
   'A submitted marklist must be approved by somebody other than its submitter (a holder of school.grading.approve) before it can be published'),
  ('grading.rank.visibility', 'grading',
   '{"type": "string", "enum": ["NONE", "STAFF", "OWN"]}', '"NONE"',
   'Who sees a student''s rank in the class: NONE (nobody; ranks are not even computed), STAFF (the class''s lead teachers and grading readers) or OWN (staff, and a student and their guardians see only their own rank and the size of the ranked group, never a list)'),
  ('grading.rank.requires_all_subjects', 'grading',
   '{"type": "boolean"}', 'true',
   'A student is ranked only when every subject graded in the class and period has a finished mark for them; when off, the students with at least one finished subject are ranked by their average'),
  ('grading.rank.grade_enabled', 'grading',
   '{"type": "boolean"}', 'false',
   'Also rank the students across the classes of the same grade level and academic year (under the same visibility rule)'),
  ('grading.pass_percent', 'grading',
   '{"type": "integer", "minimum": 1, "maximum": 100}', '50',
   'The percentage from which a student passes a subject (the pass rate of the subject statistics)'),
  ('students.login_code.ttl_days', 'students',
   '{"type": "integer", "minimum": 1, "maximum": 730}', '365',
   'Days a student QR or text login code stays valid when the issuer does not choose'),
  ('students.password_login.enabled', 'students',
   '{"type": "boolean"}', 'false',
   'Managed students may sign in with a username and password (older students); otherwise only login codes work')
) as d(key, module, value_schema, default_value, description)
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;

-- Safeguarding and moderation (M13a, docs/Safeguarding_Rules.md). Settable at platform and country level only, NOT per
-- school or organization: a school cannot loosen its own safeguarding (the lead requirement in particular).
-- Retention periods are PLACEHOLDERS pending counsel (decision 4).
insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
select d.key, d.module, d.value_schema::jsonb, d.default_value::jsonb, array['PLATFORM', 'COUNTRY'], d.description
from (values
  ('safeguarding.report.daily_limit', 'safeguarding',
   '{"type": "integer", "minimum": 1, "maximum": 500}', '20',
   'Reports one person can file a day'),
  ('safeguarding.report.student_daily_limit', 'safeguarding',
   '{"type": "integer", "minimum": 1, "maximum": 500}', '10',
   'Reports one student can file a day'),
  ('safeguarding.case.priority_threshold', 'safeguarding',
   '{"type": "integer", "minimum": 2, "maximum": 50}', '3',
   'Distinct reporters of one target after which its case becomes HIGH priority'),
  ('safeguarding.retention.case_years', 'safeguarding',
   '{"type": "integer", "minimum": 1, "maximum": 50}', '2',
   'Years a resolved moderation case, its reports and history are kept (PLACEHOLDER pending counsel)'),
  ('safeguarding.retention.incident_years', 'safeguarding',
   '{"type": "integer", "minimum": 1, "maximum": 50}', '7',
   'Years a closed safeguarding incident is kept (PLACEHOLDER pending counsel)'),
  ('safeguarding.require_lead_for_student_messaging', 'safeguarding',
   '{"type": "boolean"}', 'true',
   'A school needs at least one safeguarding lead before it can switch on student messaging or student contributions'),
  ('safeguarding.emergency_info.per_minute', 'safeguarding',
   '{"type": "integer", "minimum": 1, "maximum": 6000}', '60',
   'Reads of the public emergency-information endpoint one client address may make a minute (it needs no sign-in)')
) as d(key, module, value_schema, default_value, description)
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;

-- t4 tutors (M25): the tutor directory ships OFF. Settable at platform and country level only (a school has no say in a product
-- line that is not about a school); a country's value wins over the platform's, so the directory can be opened country by country.
insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
select d.key, d.module, d.value_schema::jsonb, d.default_value::jsonb, array['PLATFORM', 'COUNTRY'], d.description
from (values
  ('tutor_directory.enabled', 'tutors',
   '{"type": "boolean"}', 'false',
   'The tutor directory is open: people may create a tutor profile, upload verification documents and submit their listing for review (off by default; nothing about tutors is visible while it is off)')
) as d(key, module, value_schema, default_value, description)
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;

-- t4 tutor inquiries (M27a, docs/Messaging_Rules.md R14): the safety limits of the conversation between a family and a tutor.
-- Settable at platform scope only (a platform administrator, PUT /platform/settings, audited). The value_schema is the range a
-- value may take; messaging.application.TutorInquirySettingsGuard also refuses anything weaker than the safety floor of R14
-- (409 tutor_inquiry.setting_unsafe): more inquiries, people or characters than the floor, links in a first message, a student
-- sender, a later automatic close, a less sensitive flag.
insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
select d.key, d.module, d.value_schema::jsonb, d.default_value::jsonb, array['PLATFORM'], d.description
from (values
  ('tutor_inquiry.daily_new_per_user', 'messaging',
   '{"type": "integer", "minimum": 1, "maximum": 100}', '5',
   'New tutor inquiries one person may start in any 24 hours (R14; the safety floor allows at most 5)'),
  ('tutor_inquiry.live_per_tutor_and_user', 'messaging',
   '{"type": "integer", "minimum": 1, "maximum": 5}', '1',
   'Open inquiries one person may have with one tutor at a time (R14; the safety floor allows exactly 1)'),
  ('tutor_inquiry.weekly_new_people_per_tutor', 'messaging',
   '{"type": "integer", "minimum": 1, "maximum": 500}', '30',
   'Different people who may start an inquiry with one tutor in any 7 days (R14; the safety floor allows at most 30)'),
  ('tutor_inquiry.first_message_max_chars', 'messaging',
   '{"type": "integer", "minimum": 50, "maximum": 2000}', '1000',
   'The longest first message of an inquiry, in characters (R14; the safety floor allows at most 1,000)'),
  ('tutor_inquiry.first_message_links_allowed', 'messaging',
   '{"type": "boolean"}', 'false',
   'Whether a first message may contain a link (R14: never; the safety floor refuses true)'),
  ('tutor_inquiry.students_allowed', 'messaging',
   '{"type": "boolean"}', 'false',
   'Whether a student account may contact a tutor (R14 and the owner decision of 26 November 2026: never; the safety floor refuses true)'),
  ('tutor_inquiry.auto_close_days', 'messaging',
   '{"type": "integer", "minimum": 1, "maximum": 365}', '30',
   'An inquiry without a message for this many days closes by itself (R14.8; the safety floor allows at most 30)'),
  ('tutor_inquiry.flag.minor_first_replies_per_week', 'messaging',
   '{"type": "integer", "minimum": 1, "maximum": 500}', '15',
   'A tutor who sends first replies to this many parents of children within 7 days is flagged to the platform moderation queue (the safety floor allows at most 20)'),
  ('tutor_listing.ban_marker_retention_days', 'tutors',
   '{"type": "integer", "minimum": 365, "maximum": 7300}', '3650',
   'Days a ban marker of a tutor removed by a moderation case is kept (keyed hashes of the phone and documents; a placeholder until counsel decides)'),
  ('tutor_inquiry.adult_relationships', 'messaging',
   '{"type": "array", "minItems": 1, "maxItems": 7, "items": {"type": "string", "enum": ["MOTHER", "FATHER", "GRANDPARENT", "SIBLING", "AUNT_UNCLE", "LEGAL_GUARDIAN", "OTHER"]}}',
   '["MOTHER", "FATHER", "LEGAL_GUARDIAN"]',
   'The guardian relationships that confirm an adult for the tutor directory and inquiries (a school verified the link); the safety floor allows only MOTHER, FATHER, LEGAL_GUARDIAN and GRANDPARENT, never a sibling or other relative who may be a minor'),
  ('tutor_inquiry.flag.contact_notices_per_week', 'messaging',
   '{"type": "integer", "minimum": 1, "maximum": 100}', '3',
   'A tutor whose messages to parents of children look like contact details or an off-platform payment request in this many inquiries within 7 days is flagged to the platform moderation queue (the safety floor allows at most 5)')
) as d(key, module, value_schema, default_value, description)
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;

-- m27b tutor listing subscription and directory limits: configuration, never constants. Settable at platform and country level (a
-- country's value wins). Each has a floor and a ceiling (value_schema) so that a typo cannot switch the product off or give it away.
insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
select d.key, d.module, d.value_schema::jsonb, d.default_value::jsonb, array['PLATFORM', 'COUNTRY'], d.description
from (values
  ('tutor_listing.trial_days', 'tutors',
   '{"type": "integer", "minimum": 0, "maximum": 90}', '14',
   'Days of the free trial of a tutor''s listing, once per tutor (0 = no trial)'),
  ('tutor_listing.grace_days', 'tutors',
   '{"type": "integer", "minimum": 1, "maximum": 30}', '7',
   'Days after a missed payment during which a tutor''s listing still shows, before it is hidden (the data is kept)'),
  ('tutor_listing.renewal_reminder_days', 'tutors',
   '{"type": "array", "minItems": 0, "maxItems": 5, "items": {"type": "integer", "minimum": 1, "maximum": 60}}', '[7, 1]',
   'How many days before a trial or paid period ends a tutor is reminded to renew (one reminder for the nearest offset reached)'),
  ('tutor_listing.grace_reminder_days', 'tutors',
   '{"type": "array", "minItems": 0, "maxItems": 5, "items": {"type": "integer", "minimum": 1, "maximum": 30}}', '[1]',
   'How many days before the grace period ends a tutor who has not paid is reminded that the listing will be hidden'),
  ('tutor_listing.invoice_valid_days', 'tutors',
   '{"type": "integer", "minimum": 1, "maximum": 60}', '14',
   'Days an unpaid listing invoice can be paid at the price it was issued at; after that it is void and a new one is issued at the price then'),
  ('tutor_directory.search_per_hour', 'tutors',
   '{"type": "integer", "minimum": 5, "maximum": 600}', '60',
   'Directory searches one person may make per hour (a defence against scraping)'),
  ('tutor_directory.search_per_day', 'tutors',
   '{"type": "integer", "minimum": 20, "maximum": 5000}', '300',
   'Directory searches one person may make per day'),
  ('tutor_directory.profile_reads_per_hour', 'tutors',
   '{"type": "integer", "minimum": 20, "maximum": 2000}', '200',
   'Tutor profiles one person may open per hour')
) as d(key, module, value_schema, default_value, description)
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;

-- Platform configuration (docs/Spec_Review.md D42). Settable at platform scope only. The country that applies to a flow
-- before any school or user is known (phone sign-in, one-time codes, invitation accept); a school's, a user's and an
-- organization's own country come first (tenancy.CountryResolver). The value must name an ENABLED country: the settings
-- guard refuses anything else and the application refuses to start without a valid one. The seed is the default_value of
-- the definition; a platform override row (PUT /platform/configuration) replaces it. The code has no country fallback.
insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
values ('platform.default_country', 'platform',
        '{"type": "string", "pattern": "^[A-Z]{2}$"}', '"ET"', array['PLATFORM'],
        'Platform default country (ISO 3166-1 alpha-2, an ENABLED country): applies where no school, user or organization country is known (phone sign-in, one-time codes, invitation accept)')
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;

-- t1 curriculum (M16a): the curriculum module ships switched off (default false). A school gets it only when a platform
-- administrator enables it for the school (feature override) and its plan entitles it (R__30_subscription_plans.sql).
insert into feature_definitions (key, description, default_enabled) values
  ('curriculum', 'National curriculum catalogue, objective tagging and learning evidence (P2, off until enabled per school)', false)
on conflict (key) do update
  set description = excluded.description,
      default_enabled = excluded.default_enabled;

-- t3 fees (M31a): the fee feature flag and its settings. The flag defaults OFF: a school sees nothing of fees until it is
-- given the feature (its plan must entitle it, R__30) and an override turns it on (docs/Spec_Review.md D45).
insert into feature_definitions (key, description, default_enabled) values
  ('fees', 'School fees: fee structures, billing schedules and invoices (P3; payments and receipts follow in M31b)', false)
on conflict (key) do update
  set description = excluded.description,
      default_enabled = excluded.default_enabled;

-- t6 governance (M21a, docs/Database_Design.md §4.18): the two switches of data governance, both OFF until counsel has reviewed
-- the retention periods and the request process (U-10, U-59). Retention can be switched on per country (a country whose review
-- is done) or for the whole platform, never per school; data-subject requests only for the whole platform.
insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
values ('governance.retention.enabled', 'governance', '{"type": "boolean"}', 'false', array['PLATFORM', 'COUNTRY'],
        'Retention purges run (off until counsel has confirmed the periods of retention_policies; while off every purge job does nothing)'),
       ('governance.requests.enabled', 'governance', '{"type": "boolean"}', 'false', array['PLATFORM'],
        'People may file data-subject requests (export and erasure of their own or their child''s data); off until the legal review'),
       ('governance.requests.reauth_minutes', 'governance', '{"type": "integer", "minimum": 1, "maximum": 60}', '15', array['PLATFORM'],
        'A data-subject request needs a sign-in made at most this many minutes ago (identity check)'),
       ('governance.export.available_days', 'governance', '{"type": "integer", "minimum": 1, "maximum": 30}', '7', array['PLATFORM'],
        'Days an export stays downloadable after it is ready (it is assembled at each download and never stored)'),
       ('governance.export.max_downloads', 'governance', '{"type": "integer", "minimum": 1, "maximum": 20}', '5', array['PLATFORM'],
        'Downloads of one export')
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;

insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
select d.key, d.module, d.value_schema::jsonb, d.default_value::jsonb, d.allowed_scopes::text[], d.description
from (values
  ('fees.second_approval', 'fees',
   '{"type": "boolean"}', 'true', '{SCHOOL}',
   'Activating a billing schedule and approving a manual invoice run need a second person who manages fees, not the one who prepared it; off lets the creator activate, and the audit says so'),
  ('fees.single_person_mode', 'fees',
   '{"type": "boolean"}', 'false', '{SCHOOL}',
   'A one-person school: the same person may create and approve (schedules, manual runs, and later cash and voids). Every such action is flagged in the audit'),
  ('fees.reminders.due_days_before', 'fees',
   '{"type": "integer", "minimum": 0, "maximum": 30}', '3', '{PLATFORM,COUNTRY,ORGANIZATION,SCHOOL}',
   'Days before the due date on which guardians get the INVOICE_DUE reminder (0 turns the reminder off; the overdue notice is sent once)'),
  ('fees.cash.approval_threshold_minor', 'fees',
   '{"type": "integer", "minimum": 0, "maximum": 2000000000}', '0', '{SCHOOL}',
   'Cash below this amount (in minor units, for example cents) that a cashier records into a cash session they opened today counts at once and is checked by the session''s sign-off, within fees.cash.session_at_once_limit_minor. 0 (the default): every cash payment needs a second person'),
  ('fees.cash.session_at_once_limit_minor', 'fees',
   '{"type": "integer", "minimum": 0, "maximum": 2000000000}', '0', '{SCHOOL}',
   'The most cash (in minor units) that one cash session may count at once under fees.cash.approval_threshold_minor; what would go beyond it waits for a second person. 0 (the default): nothing counts at once')
) as d(key, module, value_schema, default_value, allowed_scopes, description)
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;

-- t1 exams (M42, Database_Design 4.33): question banks and secure online exams ship switched off (default false); they also need the
-- grading feature. The one setting ships off.
insert into feature_definitions (key, description, default_enabled) values
  ('exams', 'Question banks and secure online exams (P2, off until enabled per school; needs grading)', false)
on conflict (key) do update set description = excluded.description;

insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
values ('quizzes.bank.review_required', 'grading', '{"type": "boolean"}', 'false', array['PLATFORM', 'COUNTRY', 'ORGANIZATION', 'SCHOOL'],
        'A question of a school''s bank must be approved by somebody other than the person who wrote or last changed it')
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;

-- t2 lesson planning (M39): own statement so that other lanes' additions merge cleanly.
insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
values ('lesson_plans.notify_on_review', 'lesson_plans', '{"type": "boolean"}', 'false',
        array['PLATFORM', 'COUNTRY', 'ORGANIZATION', 'SCHOOL'],
        'Tell a teacher that a lesson plan of theirs was reviewed (the school''s name only: never the plan, the subject, the decision or the comment)')
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;

-- t1 report cards (M41): own statement so that other lanes' additions merge cleanly. The contact lines are printed on a school's
-- documents (optional; empty prints nothing).
insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
select d.key, 'reportcards', d.value_schema::jsonb, d.default_value::jsonb, array['SCHOOL'], d.description
from (values
  ('reportcards.second_signature_required', '{"type": "boolean"}', 'false',
   'A report card is issued only after a second person (a holder of school.reportcards.sign) approves it. A transcript always needs a second person'),
  ('reportcards.contact_po_box', '{"type": "string", "maxLength": 40}', '""', 'The P.O. box printed on report cards and transcripts'),
  ('reportcards.contact_fax', '{"type": "string", "maxLength": 40}', '""', 'The fax number printed on report cards and transcripts'),
  ('reportcards.contact_phone', '{"type": "string", "maxLength": 40}', '""',
   'The telephone number printed on report cards and transcripts (empty: the school''s phone number)')
) as d(key, value_schema, default_value, description)
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;

-- t1 assignments groups (M17c): own statement so that other lanes' additions merge cleanly. The group size is a school decision.
insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
values ('assignments.group.max_size', 'assignments', '{"type": "integer", "minimum": 2, "maximum": 30}', '6',
        array['PLATFORM', 'COUNTRY', 'ORGANIZATION', 'SCHOOL'],
        'The most students in one group of a group assignment')
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;

-- sms production delivery: the limits and budgets of SMS delivery (module sms). Own statement so that other lanes' additions
-- merge cleanly. The minimum/maximum of every schema is the SAFE BOUND: a value weaker than it is refused whoever asks (a
-- platform administrator included), and sms.SmsSettingsGuard adds the cross rules (the daily budget is not below the hourly one;
-- the deny list always keeps the baseline). SmsLimitKeys carries the same numbers; a test keeps the two equal. Per-country values
-- (budgets, the per-minute rate, the per-prefix rate) are COUNTRY overrides of these platform values.
insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
values
  ('sms.signin.codes_per_phone_per_hour', 'sms', '{"type": "integer", "minimum": 1, "maximum": 10}', '5',
   array['PLATFORM'], 'The most sign-in codes sent to one phone number per hour (every flow together); a further request is answered as usual but nothing is sent'),
  ('sms.max_per_phone_per_hour', 'sms', '{"type": "integer", "minimum": 1, "maximum": 20}', '8',
   array['PLATFORM'], 'The most SMS of any kind sent to one phone number per hour'),
  ('sms.signin.resend_cooldown_seconds', 'sms', '{"type": "integer", "minimum": 20, "maximum": 600}', '30',
   array['PLATFORM'], 'Seconds that must pass before a new sign-in code is sent to the same phone number (a request in between is answered as usual; the earlier code stays valid)'),
  ('sms.signin.per_address_per_hour', 'sms', '{"type": "integer", "minimum": 1, "maximum": 30}', '12',
   array['PLATFORM'], 'The most sign-in code requests by SMS from one client address per hour'),
  ('sms.per_prefix_per_hour', 'sms', '{"type": "integer", "minimum": 1, "maximum": 200}', '40',
   array['PLATFORM', 'COUNTRY'], 'The most SMS per hour to numbers that share a prefix (country calling code and the first three digits of the national number)'),
  ('sms.per_country_per_minute', 'sms', '{"type": "integer", "minimum": 1, "maximum": 300}', '60',
   array['PLATFORM', 'COUNTRY'], 'The most SMS per minute to one country'),
  ('sms.budget.hourly', 'sms', '{"type": "integer", "minimum": 1, "maximum": 5000}', '300',
   array['PLATFORM', 'COUNTRY'], 'The most SMS sent to one country per hour; when it is used up sending to that country stops until the hour ends and an alert is raised'),
  ('sms.budget.daily', 'sms', '{"type": "integer", "minimum": 1, "maximum": 50000}', '2000',
   array['PLATFORM', 'COUNTRY'], 'The most SMS sent to one country per day (UTC); when it is used up sending to that country stops until the day ends and an alert is raised'),
  ('sms.provider.max_attempts', 'sms', '{"type": "integer", "minimum": 1, "maximum": 4}', '3',
   array['PLATFORM'], 'Attempts at one provider for one message after a transient failure (never after a clear rejection) before the next provider is tried'),
  ('sms.provider.breaker_failures', 'sms', '{"type": "integer", "minimum": 2, "maximum": 20}', '5',
   array['PLATFORM'], 'Consecutive failures after which a provider is skipped for a while (circuit breaker) and an alert is raised'),
  ('sms.provider.breaker_open_seconds', 'sms', '{"type": "integer", "minimum": 30, "maximum": 900}', '60',
   array['PLATFORM'], 'Seconds an opened provider circuit stays open before one probe message is tried'),
  ('sms.share.invite_percent', 'sms', '{"type": "integer", "minimum": 1, "maximum": 50}', '30',
   array['PLATFORM'], 'The share (percent) of a country''s SMS rate and budgets that invitation codes and invitation texts may use together; the sign-in codes of existing accounts keep the rest (the two shares together stay at 80 or less)'),
  ('sms.share.notice_percent', 'sms', '{"type": "integer", "minimum": 1, "maximum": 50}', '30',
   array['PLATFORM'], 'The share (percent) of a country''s SMS rate and budgets that announcement texts may use'),
  ('sms.invite.per_key_per_day', 'sms', '{"type": "integer", "minimum": 1, "maximum": 20}', '5',
   array['PLATFORM'], 'The most code requests by SMS one invitation may cause per day, whatever the destinations'),
  ('sms.deny_prefixes', 'sms',
   '{"type": "array", "items": {"type": "string", "pattern": "^\\+[0-9]{1,8}$"}, "maxItems": 200}',
   '["+800", "+808", "+870", "+871", "+872", "+873", "+874", "+878", "+881", "+882", "+883", "+888", "+979"]',
   array['PLATFORM'], 'Number prefixes that never get an SMS (premium, shared-cost and satellite or international-network ranges); the baseline can be extended, never reduced')
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;

-- m44 tutor marketplace (docs/Tutor_Marketplace.md §8): every switch ships OFF, every number has a floor and a ceiling, nothing is a constant.
-- Settable at platform level and, where a country's value can differ (a switch, the commission, the amounts of its currency), at country
-- level too. A tutoring.commission_*, tutoring.payout_* or classroom.cost.* change needs platform.tutoring.finance (tutors.application.TutoringSettingsGuard).
-- classroom.provider, classroom.join_opens_minutes, classroom.whiteboard_enabled and classroom.presets.* belong to the classroom module.
insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
select d.key, d.module, d.value_schema::jsonb, d.default_value::jsonb, d.scopes, d.description
from (values
  ('tutoring.enabled', 'tutoring', '{"type": "boolean"}', 'false', array['PLATFORM', 'COUNTRY'],
   'The tutor marketplace is open for booking: services are bookable and learners can be added (off by default; tutors may set up services meanwhile)'),
  ('tutoring.payments_enabled', 'tutoring', '{"type": "boolean"}', 'false', array['PLATFORM', 'COUNTRY'],
   'Online lessons may be paid with real money (off until counsel and the provider have confirmed collecting money on behalf of tutors)'),
  ('tutoring.home_enabled', 'tutoring', '{"type": "boolean"}', 'false', array['PLATFORM', 'COUNTRY'],
   'Home tutorials may be offered and requested'),
  ('tutoring.group_classes_enabled', 'tutoring', '{"type": "boolean"}', 'false', array['PLATFORM', 'COUNTRY'],
   'Group classes may be offered and joined'),
  ('tutoring.reviews_enabled', 'tutoring', '{"type": "boolean"}', 'false', array['PLATFORM', 'COUNTRY'],
   'Families may review a completed lesson (until then no rating is shown anywhere)'),
  ('tutoring.commission_enabled', 'tutoring', '{"type": "boolean"}', 'true', array['PLATFORM', 'COUNTRY'],
   'The platform takes a commission on online lessons; when off, the platform carries the classroom cost and the price floor does not apply'),
  ('tutoring.commission_bps', 'tutoring', '{"type": "integer", "minimum": 0, "maximum": 5000}', '1500', array['PLATFORM', 'COUNTRY'],
   'The platform''s commission on an online lesson or group session in basis points (1500 = 15 percent); copied onto each booking when it is paid'),
  ('tutoring.hold_minutes', 'tutoring', '{"type": "integer", "minimum": 5, "maximum": 60}', '15', array['PLATFORM'],
   'Minutes a slot is held for a family while they pay'),
  ('tutoring.cancel_free_hours', 'tutoring', '{"type": "integer", "minimum": 0, "maximum": 168}', '24', array['PLATFORM', 'COUNTRY'],
   'A family that cancels at least this many hours before a lesson gets a full refund'),
  ('tutoring.earnings_hold_days', 'tutoring', '{"type": "integer", "minimum": 1, "maximum": 30}', '3', array['PLATFORM'],
   'Days a completed lesson''s earnings stay pending (the dispute window) before they are available to the tutor'),
  ('tutoring.payout_min_minor', 'tutoring', '{"type": "integer", "minimum": 0, "maximum": 1000000000000}', '10000', array['PLATFORM', 'COUNTRY'],
   'The smallest payout a tutor may request, in minor units of the country''s currency'),
  ('tutoring.payout_second_approval_minor', 'tutoring', '{"type": "integer", "minimum": 0, "maximum": 1000000000000}', '5000000', array['PLATFORM', 'COUNTRY'],
   'A payout above this amount (minor units of the country''s currency) needs a second finance person'),
  ('tutoring.durations', 'tutoring',
   '{"type": "array", "minItems": 1, "maxItems": 8, "items": {"type": "integer", "minimum": 5, "maximum": 480}}', '[30, 45, 60, 90]', array['PLATFORM', 'COUNTRY'],
   'The lesson lengths in minutes a tutor may price'),
  ('tutoring.home_address_retention_days', 'tutoring', '{"type": "integer", "minimum": 1, "maximum": 365}', '30', array['PLATFORM'],
   'Days after a home lesson that the family''s address is kept before it is erased'),
  ('tutoring.home_request_expiry_hours', 'tutoring', '{"type": "integer", "minimum": 1, "maximum": 720}', '72', array['PLATFORM'],
   'Hours a home tutorial request (and a tutor''s proposal of other times) waits for an answer before it is cancelled by the system'),
  ('tutor_listing.mode', 'tutors', '{"type": "string", "enum": ["FREE", "PAID"]}', '"PAID"', array['PLATFORM', 'COUNTRY'],
   'PAID: a tutor needs a live listing subscription to be in the directory; FREE: the directory does not ask for one and no trial or invoice can be started (a country''s value wins)'),
  ('classroom.cost.video_per_minute_micro_usd', 'classroom', '{"type": "integer", "minimum": 0, "maximum": 1000000}', '2000', array['PLATFORM'],
   'The provider''s price of one participant-minute of audio and video, in millionths of the cost currency (2000 = 0.002)'),
  ('classroom.cost.audio_per_minute_micro_usd', 'classroom', '{"type": "integer", "minimum": 0, "maximum": 1000000}', '500', array['PLATFORM'],
   'The provider''s price of one participant-minute of audio only, in millionths of the cost currency (500 = 0.0005)'),
  ('classroom.cost.included_minutes_video', 'classroom', '{"type": "integer", "minimum": 0, "maximum": 100000000}', '10000', array['PLATFORM'],
   'Audio and video participant-minutes the provider includes each month (used in reports only)'),
  ('classroom.cost.included_minutes_audio', 'classroom', '{"type": "integer", "minimum": 0, "maximum": 100000000}', '10000', array['PLATFORM'],
   'Audio-only participant-minutes the provider includes each month (used in reports only)'),
  ('classroom.cost.safety_factor_pct', 'classroom', '{"type": "integer", "minimum": 100, "maximum": 1000}', '150', array['PLATFORM'],
   'The safety factor of the classroom cost estimate in percent (150 = estimate times 1.5)'),
  ('classroom.cost.currency', 'classroom', '{"type": "string", "pattern": "^[A-Z]{3}$"}', '"USD"', array['PLATFORM'],
   'The currency the provider bills in; the rates above are in millionths of it')
) as d(key, module, value_schema, default_value, scopes, description)
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;

-- The exchange rate of every currency of the platform against the cost currency: units of the currency for one unit of the cost
-- currency (130.5 = 130.5 birr to one dollar). One definition per currency row, no default and no rate in code: until a platform
-- administrator sets one, an online price in that currency is refused (fail closed, 422 tutoring.fx_rate_missing).
insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
select 'classroom.cost.fx.' || c.code, 'classroom', '{"type": ["number", "null"], "minimum": 0.000001, "maximum": 1000000000}'::jsonb, 'null'::jsonb,
       array['PLATFORM'], 'Units of ' || c.code || ' for one unit of the cost currency (set by a platform administrator; none until then)'
from currencies c
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;

-- M45 online classroom core (module classroom; docs/Tutor_Marketplace.md sections 7 and 8, D56, D62). Own statement so that other
-- lanes' additions merge cleanly. Platform scope only (a platform administrator, PUT /platform/settings, audited);
-- classroom.application.ClassroomSettingsGuard adds the rules: REALTIMEKIT only when its adapter is configured on the instance and
-- every preset is named; the whiteboard and persisted chat cannot be switched on in this milestone. The cost rates
-- (classroom.cost.*) are defined by the tutoring lane (M44); the classroom reads them by key and counts zero while they do not exist.
insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
values
  ('classroom.provider', 'classroom', '{"type": "string", "enum": ["SIMULATED", "REALTIMEKIT"]}', '"SIMULATED"',
   array['PLATFORM'], 'The video provider of new classrooms. SIMULATED exists only in local development and tests (a deployed instance has no such adapter, so joins are refused until REALTIMEKIT is configured and chosen); a room keeps the provider it was created with'),
  ('classroom.join_opens_minutes', 'classroom', '{"type": "integer", "minimum": 0, "maximum": 30}', '10',
   array['PLATFORM'], 'Minutes before a lesson starts from which its participants may join; joining closes at the lesson''s end, and a token expires 15 minutes after it'),
  ('classroom.whiteboard_enabled', 'classroom', '{"type": "boolean"}', 'false',
   array['PLATFORM'], 'The provider''s hosted whiteboard (D62: the provider keeps every board indefinitely and cannot delete it). Stays off: it cannot be switched on until the notice to families and tutors exists'),
  ('classroom.presets.host_video', 'classroom', '{"type": "string", "pattern": "^$|^[A-Za-z0-9_-]{1,64}$"}', '""',
   array['PLATFORM'], 'The provider preset of a tutor in a video lesson (created by the operator: no recording permission; Runbook)'),
  ('classroom.presets.host_audio', 'classroom', '{"type": "string", "pattern": "^$|^[A-Za-z0-9_-]{1,64}$"}', '""',
   array['PLATFORM'], 'The provider preset of a tutor in an audio-only lesson (no recording permission; Runbook)'),
  ('classroom.presets.learner_video', 'classroom', '{"type": "string", "pattern": "^$|^[A-Za-z0-9_-]{1,64}$"}', '""',
   array['PLATFORM'], 'The provider preset of a learner seat in a video lesson (no recording, no private chat, no kicking, no screen-share; Runbook)'),
  ('classroom.presets.learner_audio', 'classroom', '{"type": "string", "pattern": "^$|^[A-Za-z0-9_-]{1,64}$"}', '""',
   array['PLATFORM'], 'The provider preset of a learner seat in an audio-only lesson (no recording, no private chat, no kicking, no screen-share; Runbook)'),
  ('classroom.presets.observer', 'classroom', '{"type": "string", "pattern": "^$|^[A-Za-z0-9_-]{1,64}$"}', '""',
   array['PLATFORM'], 'The provider preset of an adult who watches a lesson (view only: no camera, microphone, chat, kicking or recording; Runbook)'),
  ('classroom.chat_persist', 'classroom', '{"type": "boolean"}', 'false',
   array['PLATFORM'], 'Whether the provider keeps lesson chat beyond its default 7 days. Stays off: it cannot be switched on in this release')
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;

-- M46 individual online lessons (module tutoring; docs/Tutor_Marketplace.md §4.3, §6, §8). Own statement so that other lanes' additions
-- merge cleanly. tutoring.refund_* and tutoring.settlement_wait_hours need platform.tutoring.finance, the hold limits
-- platform.tutoring.manage (tutors.application.TutoringSettingsGuard).
insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
values
  ('tutoring.settlement_wait_hours', 'tutoring', '{"type": "integer", "minimum": 1, "maximum": 168}', '26', array['PLATFORM'],
   'Hours after a lesson''s end after which it is settled from the presence the platform has, even when the classroom''s nightly reconciliation with the provider has not covered it (a refused provider notice is not sent again)'),
  ('tutoring.min_tutor_presence_pct', 'tutoring', '{"type": "integer", "minimum": 1, "maximum": 100}', '50', array['PLATFORM'],
   'The tutor counts as present (and is paid) only when their verified presence in the classroom reaches this share of the lesson''s scheduled minutes; otherwise the family is refunded'),
  ('tutoring.holds_per_hour', 'tutoring', '{"type": "integer", "minimum": 1, "maximum": 100}', '10', array['PLATFORM'],
   'How many lesson holds one adult may start in an hour'),
  ('tutoring.max_live_holds', 'tutoring', '{"type": "integer", "minimum": 1, "maximum": 10}', '3', array['PLATFORM'],
   'How many unpaid lesson holds one adult may have at the same time'),
  ('tutoring.refund_second_approval_minor', 'tutoring', '{"type": "integer", "minimum": 0, "maximum": 1000000000000}', '5000000', array['PLATFORM', 'COUNTRY'],
   'A refund above this amount (minor units of the lesson''s currency) is recorded by a finance person other than the one who approved it')
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;

-- M47 group classes (module tutoring; docs/Tutor_Marketplace.md §4.4, §8; D61). Own statement so that other lanes' additions merge cleanly.
-- Both need platform.tutoring.manage (tutors.application.TutoringSettingsGuard).
insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
values
  ('tutoring.group_max_learners', 'tutoring', '{"type": "integer", "minimum": 2, "maximum": 50}', '12', array['PLATFORM'],
   'The most learners a tutor may admit to one weekly time of a group class'),
  ('tutoring.group_max_sessions', 'tutoring', '{"type": "integer", "minimum": 1, "maximum": 52}', '12', array['PLATFORM'],
   'The most weekly sessions one weekly time of a group class may have (all paid when enrolling)'),
  -- the host-centred presets of group sessions (classroom module; ClassroomSettingsGuard: named before REALTIMEKIT is chosen; Runbook)
  ('classroom.presets.group_learner_video', 'classroom', '{"type": "string", "pattern": "^$|^[A-Za-z0-9_-]{1,64}$"}', '""', array['PLATFORM'],
   'The provider preset of a learner seat in a group video session: sees and hears the host only (no participant list, other names hidden, no chat, polls, files, plugins, recording or screen-share; Runbook)'),
  ('classroom.presets.group_learner_audio', 'classroom', '{"type": "string", "pattern": "^$|^[A-Za-z0-9_-]{1,64}$"}', '""', array['PLATFORM'],
   'The provider preset of a learner seat in a group audio-only session: hears the host only (no participant list, other names hidden, no chat, polls, files, plugins or recording; Runbook)'),
  ('classroom.presets.group_observer', 'classroom', '{"type": "string", "pattern": "^$|^[A-Za-z0-9_-]{1,64}$"}', '""', array['PLATFORM'],
   'The provider preset of an adult who watches a group session: view only, the host only (no camera, microphone, participant list, chat or recording; Runbook)')
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;

-- M49 wallet payouts and finance reports (module tutoring; docs/Tutor_Marketplace.md §6.5, §10). Own statement so that other lanes'
-- additions merge cleanly. Needs platform.tutoring.finance (tutors.application.TutoringSettingsGuard).
insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
values
  ('tutoring.processing_cost_bps', 'tutoring', '{"type": "integer", "minimum": 0, "maximum": 2000}', '0', array['PLATFORM', 'COUNTRY'],
   'The payment providers'' fee on a family''s payment as an estimate in basis points (250 = 2.5 percent), used only by the finance reports while no fee data is recorded; 0 until finance sets it')
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;

-- M50 reviews and ratings (module tutoring; docs/Tutor_Marketplace.md section 1 row 10). Own statement so that other lanes' additions merge
-- cleanly. tutoring.reviews_enabled (above) is a switch (platform.tutoring.manage); these three are tuning values with floors that keep one
-- family from being picked out (a minimum of 3 different adults or families).
insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
values
  ('tutoring.review_window_days', 'tutoring', '{"type": "integer", "minimum": 1, "maximum": 365}', '30', array['PLATFORM'],
   'How many days after a lesson or a group class completed the paying adult may write, edit or withdraw a review of it'),
  ('tutoring.reviews_min_count', 'tutoring', '{"type": "integer", "minimum": 3, "maximum": 50}', '3', array['PLATFORM'],
   'A tutor''s rating and reviews are shown (and shown to the tutor) only when at least this many different adults wrote published reviews (so one family cannot be picked out)'),
  ('tutoring.recently_booked_min', 'tutoring', '{"type": "integer", "minimum": 3, "maximum": 100}', '5', array['PLATFORM'],
   'A tutor''s "recently booked" number (different families with a completed lesson or class in the last 90 days) is shown only at or above this number')
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;

-- d46 school payouts (module settlements; docs/Spec_Review.md D46). Own statement so that other lanes' additions merge cleanly. Ships OFF:
-- settlements.enabled is false until the owner has confirmed the provider's merchant terms (collecting on behalf of schools). Every key needs
-- platform.school_payouts.manage at platform scope, whatever endpoint carries the change (settlements.application.SettlementSettingsGuard).
-- There is no approval threshold: every payout to a school needs two different people, whatever the amount (owner decision, 16 Dec 2026).
insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
values
  ('settlements.enabled', 'settlements', '{"type": "boolean"}', 'false', array['PLATFORM', 'COUNTRY'],
   'Paying schools out of the money families paid in the app: the school''s payout pages, its bank account and the payouts of its country (the settlement ledger is kept whatever this says)'),
  ('settlements.hold_days', 'settlements', '{"type": "integer", "minimum": 0, "maximum": 90}', '7', array['PLATFORM', 'COUNTRY'],
   'Days a payment collected for a school stays pending (to absorb a reversal) before it can be paid out to the school'),
  ('settlements.processing_cost_bps', 'settlements', '{"type": "integer", "minimum": 0, "maximum": 2000}', '0', array['PLATFORM'],
   'The platform''s processing cost taken from each payment collected for a school, in basis points (250 = 2.5 percent), rounded down; 0 until the owner sets it. A payment keeps the rate in force when it was credited')
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;

-- t5 school billing (M31): what a school pays the platform for its plan. Configuration, never constants; settable at platform and
-- country level (a country's value wins), and the switch also at school level so that one school can be piloted. Every change needs
-- platform.billing.manage at platform scope (schoolbilling.application.SchoolBillingSettingsGuard), whatever endpoint carries it.
insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
values
  ('school_billing.enabled', 'schoolbilling', '{"type": "boolean"}', 'false', array['PLATFORM', 'COUNTRY', 'SCHOOL'],
   'Schools see their plan, a price for their size and can pay the platform for it (off by default: nothing about school billing is visible while it is off)'),
  ('school_billing.trial_days', 'schoolbilling', '{"type": "integer", "minimum": 0, "maximum": 365}', '90', array['PLATFORM', 'COUNTRY'],
   'Days of the free trial of a paid plan, once per school and only before it ever had a plan (0 = no trial)'),
  ('school_billing.grace_days', 'schoolbilling', '{"type": "integer", "minimum": 1, "maximum": 120}', '30', array['PLATFORM', 'COUNTRY'],
   'Days after a paid year ends without a payment during which the school keeps its plan; after that it falls back to the free plan (no data is deleted)'),
  ('school_billing.renewal_reminder_days', 'schoolbilling',
   '{"type": "array", "minItems": 0, "maxItems": 5, "items": {"type": "integer", "minimum": 1, "maximum": 120}}', '[30, 7, 1]', array['PLATFORM', 'COUNTRY'],
   'How many days before a trial or paid year ends the school''s plan managers are reminded to renew (one reminder for the nearest offset reached)'),
  ('school_billing.grace_reminder_days', 'schoolbilling',
   '{"type": "array", "minItems": 0, "maxItems": 5, "items": {"type": "integer", "minimum": 1, "maximum": 120}}', '[7, 1]', array['PLATFORM', 'COUNTRY'],
   'How many days before the grace ends the school''s plan managers are reminded that the school will fall back to the free plan'),
  ('school_billing.invoice_valid_days', 'schoolbilling', '{"type": "integer", "minimum": 1, "maximum": 90}', '30', array['PLATFORM', 'COUNTRY'],
   'Days an unpaid plan invoice can be paid at the price it was issued at; after that it is void and a new one is issued at the price and size then')
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;

-- m29 payment reconciliation (module payments; docs/as-built/M29.md). Own statement so that other lanes' additions merge cleanly. Ships OFF:
-- while payments.reconciliation.enabled is false the nightly run asks no provider and finance cannot mark a payment reversed. Every key
-- needs platform.payments.reconcile at platform scope, whatever endpoint carries the change (payments.application.ReconciliationSettings).
insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
values
  ('payments.reconciliation.enabled', 'payments', '{"type": "boolean"}', 'false', array['PLATFORM'],
   'Reconciling payments with the providers: the nightly comparison of our payments with each provider''s own status answers, finance''s "run now" and marking a payment reversed'),
  ('payments.reconciliation.window_days', 'payments', '{"type": "integer", "minimum": 1, "maximum": 93}', '14', array['PLATFORM'],
   'How many days back the reconciliation compares payments with the providers (payments that need a person are always included)')
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;

-- u62 tutor requirements clearance (docs/as-built/tutors-requirements-clearance.md). Own statement so that other lanes' additions merge cleanly.
-- How many days before a verification document with a validity period (a police clearance) expires the tutor is reminded to renew it; the
-- nearest offset reached wins and each offset is sent once per document and expiry date. An empty list switches the reminders off.
insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
values
  ('tutor_requirements.reminder_days', 'tutors',
   '{"type": "array", "minItems": 0, "maxItems": 5, "items": {"type": "integer", "minimum": 1, "maximum": 90}}', '[30, 7]', array['PLATFORM', 'COUNTRY'],
   'How many days before a tutor''s verification document (one that is mandatory or needed to teach children, with a validity period) expires the tutor is reminded to upload a new one (one reminder for the nearest offset reached)')
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;

-- translation (docs/as-built/translation.md, proposed decision D76). Own statement so that other lanes' additions merge cleanly. Each area
-- of teacher- and school-written text has its own per-school switch, default OFF (the feed's and messaging's are above); the translation
-- module reads them through translation.TranslationArea. Nothing is translated without a provider (school.translation.provider).
insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
values
  ('announcements.translation.enabled', 'announcements', '{"type": "boolean"}', 'false', array['PLATFORM', 'COUNTRY', 'ORGANIZATION', 'SCHOOL'],
   'Offer "Translate" on announcements that have no translation written by a person in the reader''s language (machine translation, always labelled; off until a provider is chosen and its quality checked)'),
  ('calendar.translation.enabled', 'calendar', '{"type": "boolean"}', 'false', array['PLATFORM', 'COUNTRY', 'ORGANIZATION', 'SCHOOL'],
   'Offer "Translate" on the titles and descriptions of school, campus, grade and class events (never parent meetings or personal events; machine translation, always labelled)'),
  ('assignments.translation.enabled', 'assignments', '{"type": "boolean"}', 'false', array['PLATFORM', 'COUNTRY', 'ORGANIZATION', 'SCHOOL'],
   'Offer "Translate" on the titles and instructions of published assignments (never students'' work or feedback; machine translation, always labelled)')
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;

-- translation: the cost bound. Platform and country only (a school cannot raise its own spending); 0 stops every provider call
-- (cached translations are still served).
insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
values
  ('translation.school_daily_provider_calls', 'translation', '{"type": "integer", "minimum": 0, "maximum": 100000}', '1000', array['PLATFORM', 'COUNTRY'],
   'At most this many calls to the machine-translation provider per school and day (each translated text that was not cached counts once; 0 stops them)')
on conflict (key) do update
  set module = excluded.module,
      value_schema = excluded.value_schema,
      default_value = excluded.default_value,
      allowed_scopes = excluded.allowed_scopes,
      description = excluded.description;
