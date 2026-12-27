-- Notification types (repeatable). Code-owned (R-26: types are data, not an enum): ON CONFLICT DO UPDATE.
-- A new type needs its texts in messages.properties and messages_am.properties
-- (notification.<code in lower case>.title and .body; NotificationTypesSeedTest checks them).
-- Message arguments of each type are documented next to its texts in messages.properties.
-- Channels: IN_APP is the inbox row itself; PUSH is the mobile/web push; EMAIL (docs/as-built/email-zeptomail.md, D77) is in
-- default_channels only for the account-security types that cannot be switched off (SIGN_IN_CHANGED, SIGN_IN_NEW_DEVICE): every
-- other type is e-mailed only when the person switched EMAIL on for it. Email and SMS of announcements are recorded on
-- announcement_recipients by the communications module, not through these types (email_offered = false, see the end of the file).

-- defer_in_quiet_hours: a push inside the recipient's quiet hours waits for their end instead of being dropped (M10a).
-- urgent_overrides_preferences: an URGENT notification of the type is pushed even when the recipient switched the type's
-- push off (the floor of urgent and safety announcements; in-app is always on). Quiet hours are bypassed by URGENT either way.
insert into notification_types (code, category, default_channels, can_be_urgent, user_can_disable, description,
                                defer_in_quiet_hours, urgent_overrides_preferences) values
  ('ATTENDANCE_MARKED',       'CLASSROOM', '{IN_APP,PUSH}', false, true,  'A student was marked absent or late', false, false),
  ('NEW_MESSAGE',             'MESSAGING', '{IN_APP,PUSH}', false, true,  'A new direct or group message (generic text: never the message, the child or the sender''s name)', true, false),
  ('POINT_AWARDED',           'CLASSROOM', '{IN_APP,PUSH}', false, true,  'A student received points', false, false),
  ('NEW_POST',                'CLASSROOM', '{IN_APP,PUSH}', false, true,  'A new class post', false, false),
  ('NEW_STORY',               'CLASSROOM', '{IN_APP}',      false, true,  'A new class story', false, false),
  ('POST_APPROVED',           'CLASSROOM', '{IN_APP,PUSH}', false, true,  'A post awaiting approval was approved', false, false),
  ('ANNOUNCEMENT_PUBLISHED',  'SCHOOL',    '{IN_APP,PUSH}', true,  true,  'A school announcement was published', true, true),
  ('ACK_REQUESTED',           'SCHOOL',    '{IN_APP,PUSH}', true,  true,  'An acknowledgement is requested', true, true),
  ('PORTFOLIO_REVIEWED',      'LEARNING',  '{IN_APP,PUSH}', false, true,  'A portfolio item was reviewed', false, false),
  ('IMPORT_COMPLETED',        'SCHOOL',    '{IN_APP}',      false, true,  'A bulk import finished', false, false),
  ('CONSENT_REQUESTED',       'SAFETY',    '{IN_APP,PUSH}', true,  false, 'A guardian consent is requested', false, false),
  ('GUARDIAN_LINK_APPROVED',  'ACCOUNT',   '{IN_APP,PUSH}', false, true,  'A guardian link request was approved', false, false),
  ('UPCOMING_EVENT',          'SCHOOL',    '{IN_APP,PUSH}', false, true,  'An event starts soon', false, false),
  ('ROLE_GRANTED',            'ACCOUNT',   '{IN_APP,PUSH}', false, true,  'An administrative role was given to the user', false, false),
  ('STAFF_ADDED',             'ACCOUNT',   '{IN_APP,PUSH}', false, true,  'The user was added to a school as staff', false, false),
  ('TEST_NOTIFICATION',       'ACCOUNT',   '{IN_APP,PUSH}', true,  true,  'Sent by the "send me a test" button of the platform console', false, false),
  ('GUARDIAN_LINK_REQUESTED', 'ACCOUNT',   '{IN_APP,PUSH}', false, true,  'A guardian asked to be linked to a student (to the school''s verifiers)', false, false),
  ('GUARDIAN_LINK_REJECTED',  'ACCOUNT',   '{IN_APP,PUSH}', false, true,  'A guardian link request was not approved', false, false),
  ('BADGE_AWARDED',           'CLASSROOM', '{IN_APP,PUSH}', false, true,  'A student earned a badge', false, false),
  ('ABSENCE_REPORTED',        'CLASSROOM', '{IN_APP,PUSH}', false, true,  'A guardian reported an absence of a student (to the student''s teachers)', false, false),
  ('POST_REJECTED',           'CLASSROOM', '{IN_APP,PUSH}', false, true,  'A contribution was not approved (to the contributor)', false, false),
  ('CONTRIBUTION_PENDING',    'CLASSROOM', '{IN_APP,PUSH}', false, true,  'A family or student contribution waits for approval (to the class''s lead teachers)', false, false),
  ('POST_PUBLISH_BLOCKED',    'CLASSROOM', '{IN_APP,PUSH}', false, false, 'A scheduled post was not published because a tagged student lacks media consent (to the author)', false, false),
  ('POST_MEDIA_WITHHELD',     'SAFETY',    '{IN_APP,PUSH}', false, false, 'The photos of a published post are hidden because media consent was withdrawn (to the author)', false, false),
  ('ANNOUNCEMENT_UPDATED',    'SCHOOL',    '{IN_APP,PUSH}', true,  true,  'An announcement was changed in a way that matters', true, true),
  ('ANNOUNCEMENT_REMINDER',   'SCHOOL',    '{IN_APP,PUSH}', true,  true,  'Reminder to acknowledge an announcement', true, true),
  ('ANNOUNCEMENT_WITHDRAWN',  'SCHOOL',    '{IN_APP}',      false, true,  'An announcement was withdrawn by its sender', false, false),
  ('ANNOUNCEMENT_PUBLISH_BLOCKED', 'SCHOOL', '{IN_APP,PUSH}', false, false, 'A scheduled announcement was not published because its author may no longer send it (to the author)', false, false),
  ('NEW_MESSAGE_QUIET',       'MESSAGING', '{IN_APP}',      false, true,  'A new message that arrived outside the recipient''s office hours (in-app only, no push)', false, false),
  ('MESSAGE_OBSERVER_ADDED',  'SAFETY',    '{IN_APP,PUSH}', false, false, 'A guardian can now read (not write in) a conversation of their child with an adult', false, false),
  ('MESSAGE_REPORTED',        'SAFETY',    '{IN_APP,PUSH}', false, false, 'A message was reported (to the conversation''s moderators and the school''s reviewers; never the text)', false, false),
  ('GROUP_APPROVAL_REQUESTED','MESSAGING', '{IN_APP,PUSH}', false, true,  'A student group waits for a teacher''s approval (to the class''s lead and co-teachers)', false, false),
  ('MESSAGE_SCHEDULE_BLOCKED','MESSAGING', '{IN_APP,PUSH}', false, false, 'A scheduled message was not sent because the sender may no longer send it (to the sender)', false, false),
  ('EVENT_INVITATION',        'SCHOOL',    '{IN_APP,PUSH}', false, true,  'An invitation to a parent meeting, or a new event when the school asks for it', true, false),
  ('EVENT_UPDATED',           'SCHOOL',    '{IN_APP,PUSH}', false, true,  'An event was moved to another time or place', true, false),
  ('EVENT_CANCELLED',         'SCHOOL',    '{IN_APP,PUSH}', false, true,  'An event or one of its occurrences was cancelled', true, false),
  -- M13 (docs/Safeguarding_Rules.md): the texts are GENERIC on purpose: no content, no names, no outcome, no case id.
  ('REPORT_ACKNOWLEDGED',     'SAFETY',    '{IN_APP}',      false, true,  'Thank you for your report (to the reporter, once per report)', false, false),
  ('REPORT_REVIEWED',         'SAFETY',    '{IN_APP}',      false, true,  'Your report was reviewed (to the reporter; never the outcome)', false, false),
  ('CASE_ASSIGNED',           'SAFETY',    '{IN_APP,PUSH}', false, false, 'A moderation case was assigned to the user', false, false),
  ('SAFEGUARDING_ALERT',      'SAFETY',    '{IN_APP,PUSH}', false, false, 'A matter needs a safeguarding lead (to the school''s leads, or the platform leads when it has none)', false, false),
  ('ACCOUNT_WARNING',         'SAFETY',    '{IN_APP}',      false, false, 'Something on the account did not follow the rules (to the warned person; never quotes content)', false, false),
  ('PORTFOLIO_SUBMITTED',     'LEARNING',  '{IN_APP,PUSH}', false, true,  'A portfolio item waits for review (to the class''s reviewing teachers; generic text, never the title or the child)', false, false),
  ('PORTFOLIO_NEW_ITEM',      'LEARNING',  '{IN_APP,PUSH}', false, true,  'A guardian-visible portfolio item of the child was approved (to the guardians, once per item; generic text)', false, false),
  ('PORTFOLIO_COMMENT',       'LEARNING',  '{IN_APP}',      false, true,  'Somebody commented on the student''s portfolio item (to the student; never the comment)', false, false),
  -- t1 portfolio (M20): generic texts, never a title, a note, the feedback, a score or a child's name
  ('PORTFOLIO_COLLECTION_SUBMITTED', 'LEARNING', '{IN_APP,PUSH}', false, true, 'A portfolio collection waits for approval (to the class''s reviewing teachers; generic text)', false, false),
  ('PORTFOLIO_COLLECTION_REVIEWED',  'LEARNING', '{IN_APP,PUSH}', false, true, 'A portfolio collection was reviewed (to the student; never the decision or the note)', false, false),
  ('PORTFOLIO_FEEDBACK',             'LEARNING', '{IN_APP}',      false, true, 'A teacher gave feedback on a portfolio item (to the student; never the feedback or a score)', false, false),
  -- U-11: a file was quarantined by the malware scan (to the uploader; one generic text, never the file name, the reason or the signature)
  ('MEDIA_REJECTED',          'ACCOUNT',   '{IN_APP,PUSH}', false, true,  'A file the user uploaded did not pass the malware scan and was not accepted (to the uploader; generic text)', false, false),
  -- M15d: a password was set, changed or reset (to the account's owner; one generic text, never the password or who changed it)
  ('SIGN_IN_CHANGED',         'ACCOUNT',   '{IN_APP,PUSH,EMAIL}', false, false, 'A way to sign in to the account changed (a password was set, changed or reset; to the owner; generic text)', false, false),
  -- t2 timetable (M37a): generic texts, the school's name only: never a subject, a class, a child, the substitute or why
  -- t1 grading (M18a): generic text, the school's name only: never a subject, a title, a mark or a child
  ('RESULTS_PUBLISHED',       'LEARNING',  '{IN_APP,PUSH}', false, true,  'New results of a class were published (to the students and their guardians; the school''s name only, never a mark or a subject)', false, false),
  -- t1 quizzes: generic text, the school's name only: never a title, a subject or a child; never for an exam sitting
  ('QUIZ_GIVEN',              'LEARNING',  '{IN_APP,PUSH}', false, true,  'A quiz was opened to a class (to its students; the school''s name only, never the title)', true, false),
  -- t1 marklists (M40): generic text, the school's name and the subject and date only: never a mark, a rank or a reason
  ('RESULT_AMENDED',          'LEARNING',  '{IN_APP,PUSH}', false, true,  'A published result was changed (to the student and their guardians; the subject and the date, never the old or new mark, a rank or the reason)', false, false),
  ('TIMETABLE_PUBLISHED',     'SCHOOL',    '{IN_APP,PUSH}', false, true,  'A new timetable was published (to the teachers who have lessons in it; the school''s name only)', true, false),
  ('TIMETABLE_LESSON_CHANGED','SCHOOL',    '{IN_APP,PUSH}', false, true,  'A lesson was cancelled, given to a substitute or moved to another room for one date (to the substitute and the class''s guardians; it says that a lesson changed, never why)', true, false),
  -- t4 tutors (M25): to the tutor; generic texts, never what was decided, a reason, a document or a reviewer
  ('TUTOR_VERIFICATION_UPDATED','ACCOUNT',  '{IN_APP,PUSH}', false, true,  'The status of the tutor''s verification changed (to the tutor; generic text: never the reason, a document or a reviewer)', false, false),
  ('TUTOR_LISTING_REVIEWED',   'ACCOUNT',   '{IN_APP,PUSH}', false, true,  'The tutor''s listing text and photo were reviewed (to the tutor; generic text: never the outcome or a reason)', false, false),
  -- t4 tutor inquiries (M27a, R14): generic texts only, never the message, a name, the subject, the age band or a reason
  ('TUTOR_INQUIRY_RECEIVED',   'MESSAGING', '{IN_APP,PUSH}', false, true,  'Someone sent the tutor a new inquiry (to the tutor; generic text: never the message, a name or the subject)', true, false),
  ('TUTOR_INQUIRY_REPLY',      'MESSAGING', '{IN_APP,PUSH}', false, true,  'A new message in a tutor inquiry (to the other side; generic text: never the message or a name)', true, false),
  ('TUTOR_INQUIRY_CLOSED',     'MESSAGING', '{IN_APP,PUSH}', false, true,  'A tutor inquiry was closed (to the side that did not close it; generic text: never who, why or a name)', true, false),
  -- m27b tutor listing subscription: to the tutor; generic texts, never an amount, a plan or a price
  ('TUTOR_LISTING_ENDING',     'ACCOUNT',   '{IN_APP,PUSH}', false, true,  'The tutor''s listing (trial or paid period) ends soon (to the tutor; generic text: never an amount or a price)', false, false),
  ('TUTOR_LISTING_GRACE',      'ACCOUNT',   '{IN_APP,PUSH}', false, true,  'The tutor''s paid period ended without a payment; the listing still shows for a few days (to the tutor; generic text)', false, false),
  ('TUTOR_LISTING_EXPIRED',    'ACCOUNT',   '{IN_APP,PUSH}', false, true,  'The tutor''s listing is hidden because it was not renewed; the data is kept (to the tutor; generic text)', false, false),
  ('TUTOR_LISTING_PAID',       'ACCOUNT',   '{IN_APP,PUSH}', false, true,  'A payment for the tutor''s listing was received and the listing is renewed (to the tutor; generic text: never an amount)', false, false),
  -- t1 assignments (M17a): generic texts, the school's name only: never the title, the instructions, the feedback or a child's name
  ('NEW_ASSIGNMENT',          'LEARNING',  '{IN_APP,PUSH}', false, true,  'New work was set for a class (to the addressed students and their guardians; the school''s name only)', true, false),
  ('ASSIGNMENT_RETURNED',     'LEARNING',  '{IN_APP,PUSH}', false, true,  'A teacher returned handed-in work or asked for a resubmission (to the student and their guardians; it never carries the feedback)', true, false),
  ('ASSIGNMENT_DUE_SOON',     'LEARNING',  '{IN_APP,PUSH}', false, true,  'Work is due within a day and nothing was handed in yet (to the student and their guardians; once per assignment)', true, false),
  -- t1 assignments groups and extensions (M17c): to the student or the members of the group and their guardians, once per change; the school's name only: never the reason, the dates, the assignment or a name
  ('ASSIGNMENT_DEADLINE_CHANGED', 'LEARNING', '{IN_APP,PUSH}', false, true, 'The due date of some work changed for the student or their group (to them and their guardians; it never carries the date, the reason or a classmate)', true, false),
  -- t2 idcards (M35): a student was marked transferred or reinstated (to the guardians; the school's name only: never a destination, a date or a reason)
  ('STUDENT_ENROLMENT_CHANGED','SCHOOL',    '{IN_APP,PUSH}', false, false, 'A child''s enrolment at a school changed (marked as transferred, or reinstated; to the guardians; the school''s name only)', false, false),
  -- t2 academic plan (M37b): only when the plan asked for it, once, to the school's guardians and staff; the school's name only
  ('ACADEMIC_PLAN_PUBLISHED', 'SCHOOL',    '{IN_APP,PUSH}', false, true,  'The school published its academic plan (to its guardians and staff, once, only when the plan asked for it; the school''s name only)', true, false)
on conflict (code) do update
  set category = excluded.category,
      default_channels = excluded.default_channels,
      can_be_urgent = excluded.can_be_urgent,
      user_can_disable = excluded.user_can_disable,
      description = excluded.description,
      defer_in_quiet_hours = excluded.defer_in_quiet_hours,
      urgent_overrides_preferences = excluded.urgent_overrides_preferences;

-- t3 fees (M31a): the texts are GENERIC on purpose: the school's name and the due date, never an amount, a child's name or a
-- balance; invoice notices go to guardians (an ACTIVE, unrestricted link with can_view_fees), never to a student account.
-- FEE_RUN_COMPLETED goes to the school's finance users with counts only (the exceptions are listed in the app).
insert into notification_types (code, category, default_channels, can_be_urgent, user_can_disable, description,
                                defer_in_quiet_hours, urgent_overrides_preferences) values
  ('INVOICE_ISSUED',    'SCHOOL', '{IN_APP,PUSH}', false, true, 'A school fee invoice was issued for the guardian''s child (school name and due date only: never the amount or the child''s name)', true, false),
  ('INVOICE_DUE',       'SCHOOL', '{IN_APP,PUSH}', false, true, 'A school fee invoice is due soon (school name and due date only)', true, false),
  ('INVOICE_OVERDUE',   'SCHOOL', '{IN_APP,PUSH}', false, true, 'A school fee invoice is past its due date (school name and due date only; no amount, no names, never to a student)', true, false),
  ('FEE_RUN_COMPLETED', 'SCHOOL', '{IN_APP}',      false, true, 'An invoice run finished (to the school''s finance users; counts only, the exceptions are listed in the app)', false, false)
on conflict (code) do update
  set category = excluded.category,
      default_channels = excluded.default_channels,
      can_be_urgent = excluded.can_be_urgent,
      user_can_disable = excluded.user_can_disable,
      description = excluded.description,
      defer_in_quiet_hours = excluded.defer_in_quiet_hours,
      urgent_overrides_preferences = excluded.urgent_overrides_preferences;

-- t3 fees (M31b): a payment was received and a receipt issued. GENERIC texts: the school's name only, never an amount, a balance,
-- a receipt number or a child's name; only to guardians with an ACTIVE, unrestricted link, can_view_fees and can_receive_notifications
-- (the in-app payer gets FEE_PAYMENT_RECEIVED, the child's other guardians FEE_RECEIPT_ISSUED), never to a student account or staff.
insert into notification_types (code, category, default_channels, can_be_urgent, user_can_disable, description,
                                defer_in_quiet_hours, urgent_overrides_preferences) values
  ('FEE_PAYMENT_RECEIVED', 'SCHOOL', '{IN_APP,PUSH}', false, true, 'The school received the guardian''s own fee payment and issued a receipt (the school''s name only: never the amount, a balance or the child''s name)', true, false),
  ('FEE_RECEIPT_ISSUED',   'SCHOOL', '{IN_APP,PUSH}', false, true, 'A fee receipt was issued for the guardian''s child (the school''s name only: never the amount, a balance or the child''s name)', true, false)
on conflict (code) do update
  set category = excluded.category,
      default_channels = excluded.default_channels,
      can_be_urgent = excluded.can_be_urgent,
      user_can_disable = excluded.user_can_disable,
      description = excluded.description,
      defer_in_quiet_hours = excluded.defer_in_quiet_hours,
      urgent_overrides_preferences = excluded.urgent_overrides_preferences;

-- t3 fees (M31b follow-up, D47): a second person approved a use of a child's credit on a fee invoice, or verified that credit was
-- returned to the family outside the system. GENERIC texts: the school's name only, never an amount, a balance, an invoice number,
-- a reference or a child's name; only to guardians with an ACTIVE, unrestricted link, can_view_fees and can_receive_notifications,
-- never to a student account or staff; nobody is told of a request, a rejection or a void.
insert into notification_types (code, category, default_channels, can_be_urgent, user_can_disable, description,
                                defer_in_quiet_hours, urgent_overrides_preferences) values
  ('FEE_CREDIT_APPLIED',  'SCHOOL', '{IN_APP,PUSH}', false, true, 'The school used the credit on the guardian''s child''s fee account to pay a fee invoice (the school''s name only: never the amount, a balance or the child''s name)', true, false),
  ('FEE_CREDIT_RETURNED', 'SCHOOL', '{IN_APP,PUSH}', false, true, 'The school recorded that credit on the guardian''s child''s fee account was returned to the family (the school''s name only: never the amount, a reference or the child''s name)', true, false)
on conflict (code) do update
  set category = excluded.category,
      default_channels = excluded.default_channels,
      can_be_urgent = excluded.can_be_urgent,
      user_can_disable = excluded.user_can_disable,
      description = excluded.description,
      defer_in_quiet_hours = excluded.defer_in_quiet_hours,
      urgent_overrides_preferences = excluded.urgent_overrides_preferences;

-- t2 lesson planning (M39): to the plan's author, only while lesson_plans.notify_on_review is on; the school's name only
insert into notification_types (code, category, default_channels, can_be_urgent, user_can_disable, description,
                                defer_in_quiet_hours, urgent_overrides_preferences) values
  ('LESSON_PLAN_REVIEWED', 'LEARNING', '{IN_APP,PUSH}', false, true, 'A lesson plan was reviewed (to its author; the school''s name only, never the plan, the decision or the comment)', true, false)
on conflict (code) do update
  set category = excluded.category,
      default_channels = excluded.default_channels,
      can_be_urgent = excluded.can_be_urgent,
      user_can_disable = excluded.user_can_disable,
      description = excluded.description,
      defer_in_quiet_hours = excluded.defer_in_quiet_hours,
      urgent_overrides_preferences = excluded.urgent_overrides_preferences;

-- t1 report cards (M41): to the student and their guardians; the school's name only, never the kind of document, a child or a mark
insert into notification_types (code, category, default_channels, can_be_urgent, user_can_disable, description,
                                defer_in_quiet_hours, urgent_overrides_preferences) values
  ('SCHOOL_DOCUMENT_ISSUED', 'LEARNING', '{IN_APP,PUSH}', false, true, 'A school issued a document (a report card or transcript, new or replacing one) for the student (the school''s name only, never a mark, a rank or the child''s name)', true, false)
on conflict (code) do update
  set category = excluded.category,
      default_channels = excluded.default_channels,
      can_be_urgent = excluded.can_be_urgent,
      user_can_disable = excluded.user_can_disable,
      description = excluded.description,
      defer_in_quiet_hours = excluded.defer_in_quiet_hours,
      urgent_overrides_preferences = excluded.urgent_overrides_preferences;

-- M46 tutor marketplace, individual online lessons: GENERIC texts, the booking id in the path only: never a child's name, a price, a
-- tutor's name, a time or anything typed. Each is sent once per source (alreadyNotified).
insert into notification_types (code, category, default_channels, can_be_urgent, user_can_disable, description,
                                defer_in_quiet_hours, urgent_overrides_preferences) values
  ('TUTORING_BOOKING_CONFIRMED', 'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'A lesson the adult booked was paid and confirmed (to the booking adult; generic text)', true, false),
  ('TUTORING_LESSON_BOOKED',     'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'A family booked and paid a lesson with the tutor (to the tutor; generic text: never the learner or the price)', true, false),
  ('TUTORING_PAYMENT_FAILED',    'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'A payment for a held lesson did not go through (to the booking adult; generic text)', false, false),
  ('TUTORING_LESSON_CANCELLED',  'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'A lesson was cancelled (to the side that did not cancel it, both when the platform did; generic text: never who or why)', false, false),
  ('TUTORING_REFUND_RECORDED',   'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'Platform finance returned the money of a lesson (to the payer; generic text: never the amount)', true, false),
  ('TUTORING_LESSON_REMINDER',   'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'A lesson starts within a day or within 15 minutes (to the booking adult and the tutor; generic text: never the time or a name)', false, false),
  ('TUTORING_EARNINGS_RELEASED', 'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'The earnings of a completed lesson are available after the dispute window (to the tutor; generic text: never the amount)', true, false),
  ('TUTORING_LESSON_RESCHEDULED','MARKETPLACE', '{IN_APP,PUSH}', false, true, 'Platform operations moved a lesson to another time (to the booking adult and the tutor; generic text: never the time, who or why)', false, false)
on conflict (code) do update
  set category = excluded.category,
      default_channels = excluded.default_channels,
      can_be_urgent = excluded.can_be_urgent,
      user_can_disable = excluded.user_can_disable,
      description = excluded.description,
      defer_in_quiet_hours = excluded.defer_in_quiet_hours,
      urgent_overrides_preferences = excluded.urgent_overrides_preferences;

-- M47 tutor marketplace, group classes: GENERIC texts, an enrolment or weekly-time id in the path only: never a child's name, a class
-- title, a price, a tutor's name, a time or anything typed. Each is sent once per recipient and source (alreadyNotified). The payment-failed,
-- refund-recorded and earnings-released notices are the lessons' types.
insert into notification_types (code, category, default_channels, can_be_urgent, user_can_disable, description,
                                defer_in_quiet_hours, urgent_overrides_preferences) values
  ('TUTORING_GROUP_ENROLMENT_CONFIRMED', 'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'A place in a group class was paid and confirmed (to the booking adult; generic text)', true, false),
  ('TUTORING_GROUP_NEW_ENROLMENT',       'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'A family paid for a place in a weekly time of the tutor''s group class (to the tutor; generic text: never the learner or the price)', true, false),
  ('TUTORING_GROUP_MIN_REACHED',         'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'A weekly time of the tutor''s group class reached its least number of learners and will run (to the tutor; generic text)', true, false),
  ('TUTORING_GROUP_FULL',                'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'A weekly time of the tutor''s group class is full (to the tutor; generic text)', true, false),
  ('TUTORING_GROUP_BELOW_MINIMUM',       'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'A weekly time is still below its least number of learners a day before its enrolment deadline (to the tutor, who may move the deadline once; generic text)', true, false),
  ('TUTORING_GROUP_SECTION_CANCELLED',   'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'A weekly time of a group class was cancelled and the sessions not held are refunded (to the families and the tutor, never to who cancelled it; generic text: never why)', false, false),
  ('TUTORING_GROUP_ENROLMENT_CANCELLED', 'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'An enrolment in a group class was cancelled (to the side that did not cancel it; generic text: never who or why)', false, false),
  ('TUTORING_GROUP_SESSION_REMINDER',    'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'A group class session starts within a day (the first one) or within 15 minutes (to the tutor and the paying families; generic text)', false, false),
  ('TUTORING_GROUP_SESSION_REFUNDED',    'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'The tutor did not hold a group class session, so its share is refunded (to the booking adult; generic text: never the amount)', true, false)
on conflict (code) do update
  set category = excluded.category,
      default_channels = excluded.default_channels,
      can_be_urgent = excluded.can_be_urgent,
      user_can_disable = excluded.user_can_disable,
      description = excluded.description,
      defer_in_quiet_hours = excluded.defer_in_quiet_hours,
      urgent_overrides_preferences = excluded.urgent_overrides_preferences;

-- M47c group session disputes and platform refunds of settled sessions: GENERIC texts (never the family's note, the reason, the outcome
-- in a push, a name, a title or an amount); the path carries an enrolment or weekly-time id only. Once per recipient and source.
insert into notification_types (code, category, default_channels, can_be_urgent, user_can_disable, description,
                                defer_in_quiet_hours, urgent_overrides_preferences) values
  ('TUTORING_GROUP_SESSION_DISPUTED',    'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'A family reported a problem with a held group class session; its earning waits for platform operations (to the tutor; generic text: never who, why or the note)', true, false),
  ('TUTORING_GROUP_DISPUTE_DECIDED',     'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'Platform operations decided a reported problem with a group class session (to the booking adult and the tutor; generic text: never the outcome or the note)', true, false),
  ('TUTORING_GROUP_EARNING_REVERSED',    'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'Platform finance refunded a held group class session, so its earning was taken back from the wallet (to the tutor; generic text: never the amount or the family)', true, false)
on conflict (code) do update
  set category = excluded.category,
      default_channels = excluded.default_channels,
      can_be_urgent = excluded.can_be_urgent,
      user_can_disable = excluded.user_can_disable,
      description = excluded.description,
      defer_in_quiet_hours = excluded.defer_in_quiet_hours,
      urgent_overrides_preferences = excluded.urgent_overrides_preferences;

-- m48 home tutorials: generic texts, never an address, a child's name, a time or the requirements text; the path carries the request id only
insert into notification_types (code, category, default_channels, can_be_urgent, user_can_disable, description,
                                defer_in_quiet_hours, urgent_overrides_preferences) values
  ('TUTORING_HOME_REQUEST_RECEIVED',  'MARKETPLACE', '{IN_APP,PUSH}', false, true,  'A family asked a tutor to come to their home (to the tutor; generic text: never a name, an address, a time or the requirements)', true, false),
  ('TUTORING_HOME_REQUEST_ACCEPTED',  'MARKETPLACE', '{IN_APP,PUSH}', false, true,  'A home tutorial request was accepted (to the family, or to the tutor when the family accepted the tutor''s proposal; generic text)', true, false),
  ('TUTORING_HOME_REQUEST_DECLINED',  'MARKETPLACE', '{IN_APP,PUSH}', false, true,  'A home tutorial request or a proposal of other times was declined (to the other side; generic text: never the reason)', true, false),
  ('TUTORING_HOME_REQUEST_PROPOSED',  'MARKETPLACE', '{IN_APP,PUSH}', false, true,  'The tutor proposed other times for a home tutorial request (to the family; generic text: never the times)', true, false),
  ('TUTORING_HOME_REQUEST_CANCELLED', 'MARKETPLACE', '{IN_APP,PUSH}', false, true,  'A home tutorial request or arrangement was cancelled (to the other side; generic text: never the reason)', true, false),
  ('TUTORING_HOME_REQUEST_EXPIRED',   'MARKETPLACE', '{IN_APP,PUSH}', false, true,  'A home tutorial request went unanswered and was cancelled (to both sides; generic text)', true, false),
  ('TUTORING_HOME_ADDRESS_SHARED',    'MARKETPLACE', '{IN_APP,PUSH}', false, true,  'The family gave the address for an accepted home tutorial (to the tutor; generic text: never the address)', true, false)
on conflict (code) do update
  set category = excluded.category,
      default_channels = excluded.default_channels,
      can_be_urgent = excluded.can_be_urgent,
      user_can_disable = excluded.user_can_disable,
      description = excluded.description,
      defer_in_quiet_hours = excluded.defer_in_quiet_hours,
      urgent_overrides_preferences = excluded.urgent_overrides_preferences;

-- M49 wallet payouts: GENERIC texts to the tutor, the request id in the path only: never an amount, an account number, a bank, a transfer
-- reference or a reason. Each once per source (alreadyNotified).
insert into notification_types (code, category, default_channels, can_be_urgent, user_can_disable, description,
                                defer_in_quiet_hours, urgent_overrides_preferences) values
  ('TUTORING_PAYOUT_ACCOUNT_VERIFIED', 'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'Platform finance checked a payout account of the tutor (generic text: never the number or the bank)', true, false),
  ('TUTORING_PAYOUT_ACCOUNT_REJECTED', 'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'Platform finance did not accept a payout account of the tutor (generic text: never the reason)', true, false),
  ('TUTORING_PAYOUT_PAID',             'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'A payout was transferred and recorded (to the tutor; generic text: never the amount or the reference)', true, false),
  ('TUTORING_PAYOUT_REJECTED',         'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'A payout request was not approved; the amount is available again (to the tutor; generic text)', true, false),
  ('TUTORING_PAYOUT_FAILED',           'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'A recorded payout came back; the amount is available again (to the tutor; generic text)', true, false)
on conflict (code) do update
  set category = excluded.category,
      default_channels = excluded.default_channels,
      can_be_urgent = excluded.can_be_urgent,
      user_can_disable = excluded.user_can_disable,
      description = excluded.description,
      defer_in_quiet_hours = excluded.defer_in_quiet_hours,
      urgent_overrides_preferences = excluded.urgent_overrides_preferences;

-- M50 reviews of tutors: GENERIC texts (never the rating, the words, a child's name or a tutor's name). Each is sent once per recipient and review.
insert into notification_types (code, category, default_channels, can_be_urgent, user_can_disable, description,
                                defer_in_quiet_hours, urgent_overrides_preferences) values
  ('TUTORING_REVIEW_RECEIVED', 'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'A family wrote a review of the tutor (to the tutor; generic text: never the rating, the words or who wrote it)', true, false),
  ('TUTORING_REVIEW_REPLIED',  'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'The tutor replied to a review the adult wrote (to the author; generic text: never the reply)', true, false)
on conflict (code) do update
  set category = excluded.category,
      default_channels = excluded.default_channels,
      can_be_urgent = excluded.can_be_urgent,
      user_can_disable = excluded.user_can_disable,
      description = excluded.description,
      defer_in_quiet_hours = excluded.defer_in_quiet_hours,
      urgent_overrides_preferences = excluded.urgent_overrides_preferences;

-- M47d HOME group classes (places at a physical venue, no money): GENERIC texts, a place or weekly-time id in the path only: never a child's name,
-- an area, a venue, a time, a reason or anything typed. Each is sent once per recipient and source (alreadyNotified).
insert into notification_types (code, category, default_channels, can_be_urgent, user_can_disable, description,
                                defer_in_quiet_hours, urgent_overrides_preferences) values
  ('TUTORING_GROUP_PLACE_REQUESTED', 'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'A family asked for a place in a weekly time of the tutor''s home group class (to the tutor; generic text: never the learner or the family)', true, false),
  ('TUTORING_GROUP_PLACE_ACCEPTED',  'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'The tutor accepted a place in a home group class (to the requesting adult; generic text: never the venue)', true, false),
  ('TUTORING_GROUP_PLACE_DECLINED',  'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'The tutor declined a request for a place in a home group class (to the requesting adult; generic text: never why)', true, false),
  ('TUTORING_GROUP_PLACE_ENDED',     'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'A request or place in a home group class ended (to the side that did not end it, both when the platform did; generic text: never who or why; nothing is refunded because nothing was paid)', false, false),
  ('TUTORING_GROUP_VENUE_CHANGED',   'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'The tutor changed where a home group class is held (to the adults of the accepted places; generic text: never the venue)', false, false)
on conflict (code) do update
  set category = excluded.category,
      default_channels = excluded.default_channels,
      can_be_urgent = excluded.can_be_urgent,
      user_can_disable = excluded.user_can_disable,
      description = excluded.description,
      defer_in_quiet_hours = excluded.defer_in_quiet_hours,
      urgent_overrides_preferences = excluded.urgent_overrides_preferences;

-- Tutor marketplace, review of a group class on its own (D67): GENERIC text, the class id in the path only: never the title, the words, the
-- decision, the reason code or who decided. Sent once per decision (alreadyNotified); the tutor reads the result in the class's own screen.
insert into notification_types (code, category, default_channels, can_be_urgent, user_can_disable, description,
                                defer_in_quiet_hours, urgent_overrides_preferences) values
  ('TUTORING_GROUP_CLASS_REVIEWED', 'MARKETPLACE', '{IN_APP,PUSH}', false, true, 'A reviewer decided on one of the tutor''s group classes (to the tutor; generic text: never the class, the decision, the reason or who decided)', true, false)
on conflict (code) do update
  set category = excluded.category,
      default_channels = excluded.default_channels,
      can_be_urgent = excluded.can_be_urgent,
      user_can_disable = excluded.user_can_disable,
      description = excluded.description,
      defer_in_quiet_hours = excluded.defer_in_quiet_hours,
      urgent_overrides_preferences = excluded.urgent_overrides_preferences;

-- t1 exams (M42 follow-up): to the students who sit the exam (not their guardians, as for QUIZ_GIVEN); the exam's title and a time in the
-- class's zone only: never a question, an access code, a network, a mark or a name. Each is sent once per source (alreadyNotified).
-- EXAM_OPENED is not deferred in quiet hours: the window is short.
insert into notification_types (code, category, default_channels, can_be_urgent, user_can_disable, description,
                                defer_in_quiet_hours, urgent_overrides_preferences) values
  ('EXAM_SCHEDULED',   'LEARNING', '{IN_APP,PUSH}', false, true, 'An online exam was scheduled for the student''s class (to its students; the exam''s title and the start time only)', true, false),
  ('EXAM_RESCHEDULED', 'LEARNING', '{IN_APP,PUSH}', false, true, 'The time of an online exam changed (to the class''s students; the exam''s title and the new start time only)', true, false),
  ('EXAM_CANCELLED',   'LEARNING', '{IN_APP,PUSH}', false, true, 'An online exam was cancelled before anybody started it (to the class''s students; the exam''s title and the time it had only)', true, false),
  ('EXAM_OPENED',      'LEARNING', '{IN_APP,PUSH}', false, true, 'An online exam is open now (to the class''s students; the exam''s title and the start time only, never an access code)', false, false),
  ('EXAM_CLOSED',      'LEARNING', '{IN_APP,PUSH}', false, true, 'An online exam has closed (to the class''s students; the exam''s title and the closing time only, never a mark)', true, false)
on conflict (code) do update
  set category = excluded.category,
      default_channels = excluded.default_channels,
      can_be_urgent = excluded.can_be_urgent,
      user_can_disable = excluded.user_can_disable,
      description = excluded.description,
      defer_in_quiet_hours = excluded.defer_in_quiet_hours,
      urgent_overrides_preferences = excluded.urgent_overrides_preferences;

-- d46 school payouts: GENERIC texts to the school's finance people (holders of school.fees.manage at the school), the school's name only:
-- never an amount, an account number, a bank, a transfer reference or a reason. Each once per recipient and source (alreadyNotified).
insert into notification_types (code, category, default_channels, can_be_urgent, user_can_disable, description,
                                defer_in_quiet_hours, urgent_overrides_preferences) values
  ('SCHOOL_PAYOUT_PAID',             'SCHOOL', '{IN_APP,PUSH}', false, true, 'Platform finance recorded a transfer to the school''s bank account (to the school''s finance people; the school''s name only: never the amount or the reference)', true, false),
  ('SCHOOL_PAYOUT_FAILED',           'SCHOOL', '{IN_APP,PUSH}', false, true, 'A recorded transfer to the school came back; the amount is owed again (to the school''s finance people; the school''s name only)', true, false),
  ('SCHOOL_PAYOUT_ACCOUNT_VERIFIED', 'SCHOOL', '{IN_APP,PUSH}', false, true, 'Platform finance checked the school''s payout bank account (to the school''s finance people; never the number or the bank)', true, false),
  ('SCHOOL_PAYOUT_ACCOUNT_REJECTED', 'SCHOOL', '{IN_APP,PUSH}', false, true, 'Platform finance did not accept the school''s payout bank account (to the school''s finance people; never the reason)', true, false),
  ('SCHOOL_PAYOUT_ACCOUNT_CHANGED',  'SCHOOL', '{IN_APP,PUSH}', false, false, 'Somebody registered a new payout bank account for the school; it is checked again before money goes to it (to the school''s finance people; never the number or who; cannot be switched off)', false, false)
on conflict (code) do update
  set category = excluded.category,
      default_channels = excluded.default_channels,
      can_be_urgent = excluded.can_be_urgent,
      user_can_disable = excluded.user_can_disable,
      description = excluded.description,
      defer_in_quiet_hours = excluded.defer_in_quiet_hours,
      urgent_overrides_preferences = excluded.urgent_overrides_preferences;

-- t5 school billing (M31): to the school's plan managers (school.plan.manage at the school); the school's name only: never an amount,
-- a price, a plan, a student count, a date or a discount. Each is sent once per run, period end and offset (alreadyNotified).
insert into notification_types (code, category, default_channels, can_be_urgent, user_can_disable, description,
                                defer_in_quiet_hours, urgent_overrides_preferences) values
  ('SCHOOL_PLAN_ENDING',  'SCHOOL', '{IN_APP,PUSH}', false, true, 'The school''s trial or paid year ends soon (to its plan managers; the school''s name only, never an amount or a date)', true, false),
  ('SCHOOL_PLAN_GRACE',   'SCHOOL', '{IN_APP,PUSH}', false, true, 'The school''s paid year ended without a payment; it keeps its plan for a few days (to its plan managers; the school''s name only)', true, false),
  ('SCHOOL_PLAN_EXPIRED', 'SCHOOL', '{IN_APP,PUSH}', false, true, 'The school fell back to the free plan because the plan was not renewed; no data was deleted (to its plan managers; the school''s name only)', true, false),
  ('SCHOOL_PLAN_PAID',    'SCHOOL', '{IN_APP,PUSH}', false, true, 'A payment for the school''s plan was received and the plan is renewed (to its plan managers; the school''s name only, never an amount)', true, false)
on conflict (code) do update
  set category = excluded.category,
      default_channels = excluded.default_channels,
      can_be_urgent = excluded.can_be_urgent,
      user_can_disable = excluded.user_can_disable,
      description = excluded.description,
      defer_in_quiet_hours = excluded.defer_in_quiet_hours,
      urgent_overrides_preferences = excluded.urgent_overrides_preferences;


-- t1 exams (M42 follow-up 2): the reminder to the guardians of the students who sit an online exam, from 24 hours before it opens (once per
-- guardian, exam and opening time: a reschedule sends a new one, a cancellation takes it back). The exam title and the start time in the
-- class zone only: never a child name, a question, an access code, a network or a mark. Deferred in quiet hours, switchable by the guardian.
insert into notification_types (code, category, default_channels, can_be_urgent, user_can_disable, description,
                                defer_in_quiet_hours, urgent_overrides_preferences) values
  ('EXAM_GUARDIAN_REMINDER', 'LEARNING', '{IN_APP,PUSH}', false, true, 'A reminder, from a day before, that an online exam of the guardian''s child opens (to guardians; the exam title and the start time only)', true, false)
on conflict (code) do update
  set category = excluded.category,
      default_channels = excluded.default_channels,
      can_be_urgent = excluded.can_be_urgent,
      user_can_disable = excluded.user_can_disable,
      description = excluded.description,
      defer_in_quiet_hours = excluded.defer_in_quiet_hours,
      urgent_overrides_preferences = excluded.urgent_overrides_preferences;

-- u62 tutor document expiry: to the tutor; GENERIC texts, never which document, the date or a reviewer. Each once per document and expiry date
-- (alreadyNotified); the reminder once per offset.
insert into notification_types (code, category, default_channels, can_be_urgent, user_can_disable, description,
                                defer_in_quiet_hours, urgent_overrides_preferences) values
  ('TUTOR_DOCUMENT_EXPIRING', 'ACCOUNT', '{IN_APP,PUSH}', false, false, 'A verification document of the tutor expires soon (to the tutor; generic text: never which document or the date; cannot be switched off)', true, false),
  ('TUTOR_DOCUMENT_EXPIRED',  'ACCOUNT', '{IN_APP,PUSH}', false, false, 'A verification document of the tutor has expired and a new one is needed (to the tutor; generic text: never which document; cannot be switched off)', false, false)
on conflict (code) do update
  set category = excluded.category,
      default_channels = excluded.default_channels,
      can_be_urgent = excluded.can_be_urgent,
      user_can_disable = excluded.user_can_disable,
      description = excluded.description,
      defer_in_quiet_hours = excluded.defer_in_quiet_hours,
      urgent_overrides_preferences = excluded.urgent_overrides_preferences;

-- u34 background reports: GENERIC texts to the person who asked for a report (no argument at all: never a figure, a name, a school, the report's
-- title or its parameters). The page to open is the person's Downloads. Each once per job (alreadyNotified).
insert into notification_types (code, category, default_channels, can_be_urgent, user_can_disable, description,
                                defer_in_quiet_hours, urgent_overrides_preferences) values
  ('REPORT_READY',  'SCHOOL', '{IN_APP}', false, true, 'A report prepared in the background is ready to download (to the person who asked for it; generic text: nothing about the report)', false, false),
  ('REPORT_FAILED', 'SCHOOL', '{IN_APP}', false, true, 'A report prepared in the background could not be finished (to the person who asked for it; generic text: nothing about the report)', false, false)
on conflict (code) do update
  set category = excluded.category,
      default_channels = excluded.default_channels,
      can_be_urgent = excluded.can_be_urgent,
      user_can_disable = excluded.user_can_disable,
      description = excluded.description,
      defer_in_quiet_hours = excluded.defer_in_quiet_hours,
      urgent_overrides_preferences = excluded.urgent_overrides_preferences;

-- u51 second factor: a sign-in on a device the account had not used before (to the owner; one generic text, never the device, the
-- address, the place or the time). Not switchable, like SIGN_IN_CHANGED (which also carries the second-factor changes).
insert into notification_types (code, category, default_channels, can_be_urgent, user_can_disable, description,
                                defer_in_quiet_hours, urgent_overrides_preferences) values
  ('SIGN_IN_NEW_DEVICE', 'ACCOUNT', '{IN_APP,PUSH,EMAIL}', false, false, 'The account was signed in to on a device it had not used before (to the owner; generic text, never the device or where)', false, false)
on conflict (code) do update
  set category = excluded.category,
      default_channels = excluded.default_channels,
      can_be_urgent = excluded.can_be_urgent,
      user_can_disable = excluded.user_can_disable,
      description = excluded.description,
      defer_in_quiet_hours = excluded.defer_in_quiet_hours,
      urgent_overrides_preferences = excluded.urgent_overrides_preferences;

-- D77: the types that are never e-mailed through the generic EMAIL channel (the person is not offered the switch). Announcements have
-- their own e-mail channel (announcements.channel.email.enabled, with its own opt-out); moderation, safeguarding and messaging notices
-- stay in the app because a mailbox is a less controlled place than the app.
update notification_types set email_offered = (code not in (
  'ANNOUNCEMENT_PUBLISHED', 'ANNOUNCEMENT_UPDATED', 'ANNOUNCEMENT_REMINDER', 'ANNOUNCEMENT_WITHDRAWN',
  'ANNOUNCEMENT_PUBLISH_BLOCKED', 'ACK_REQUESTED',
  'NEW_MESSAGE', 'NEW_MESSAGE_QUIET', 'MESSAGE_OBSERVER_ADDED', 'MESSAGE_REPORTED', 'GROUP_APPROVAL_REQUESTED',
  'MESSAGE_SCHEDULE_BLOCKED', 'TUTOR_INQUIRY_RECEIVED', 'TUTOR_INQUIRY_REPLY', 'TUTOR_INQUIRY_CLOSED',
  'REPORT_ACKNOWLEDGED', 'REPORT_REVIEWED', 'CASE_ASSIGNED', 'SAFEGUARDING_ALERT', 'ACCOUNT_WARNING',
  'POST_MEDIA_WITHHELD', 'TEST_NOTIFICATION'));
