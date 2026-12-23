package com.nemaz.school.common.security;

import java.util.List;

/**
 * Permission codes: the single source of truth in code. The database seed
 * ({@code R__40_roles_permissions.sql}) declares the same codes and maps them to roles;
 * {@code RolesAndPermissionsSeedTest} keeps the two in step. Format:
 * {@code <area>.<resource>.<action>} or {@code <resource>.<action>}.
 *
 * <p>
 * A permission is held <em>at a scope</em> (platform, country, organization, school or
 * campus) through a role assignment; checks go through {@link AccessControl} or the
 * {@code @authz} bean in {@code @PreAuthorize}. Permissions held at platform scope are also
 * exposed as Spring Security authorities, so {@code hasAuthority(...)} means "held
 * platform-wide".
 */
public final class Permissions {

	public static final String PLATFORM_ORGANIZATIONS_MANAGE = "platform.organizations.manage";

	public static final String PLATFORM_SCHOOLS_MANAGE = "platform.schools.manage";

	public static final String PLATFORM_SUBSCRIPTIONS_MANAGE = "platform.subscriptions.manage";

	public static final String PLATFORM_FEATURES_MANAGE = "platform.features.manage";

	public static final String PLATFORM_SETTINGS_MANAGE = "platform.settings.manage";

	public static final String PLATFORM_ROLES_MANAGE = "platform.roles.manage";

	public static final String SCHOOL_READ = "school.read";

	public static final String SCHOOL_MANAGE = "school.manage";

	public static final String SCHOOL_SETTINGS_MANAGE = "school.settings.manage";

	public static final String AUDIT_READ = "audit.read";

	/** Academic years, periods, grade levels and subjects of a school. */
	public static final String SCHOOL_ACADEMIC_MANAGE = "school.academic.manage";

	public static final String SCHOOL_STAFF_MANAGE = "school.staff.manage";

	public static final String SCHOOL_STUDENTS_MANAGE = "school.students.manage";

	/** Roster imports of a school: upload, check and commit files of students, staff, classes, subjects and grade levels. */
	public static final String SCHOOL_IMPORT_MANAGE = "school.import.manage";

	/** Every class of the covered school or campus (rosters, teachers, login codes). */
	public static final String CLASS_MANAGE = "class.manage";

	/**
	 * Guardians of the school's students: invite, verify, change permission flags and custody restrictions, revoke,
	 * record paper consent (M5).
	 */
	public static final String SCHOOL_GUARDIANS_MANAGE = "school.guardians.manage";

	/** The school's own policy texts (account participation, media publication) (M5). */
	public static final String SCHOOL_POLICIES_MANAGE = "school.policies.manage";

	/**
	 * A school's point categories and badge definitions, school-wide awards, reversing any point of the school and the
	 * school's activity templates (M6).
	 */
	public static final String SCHOOL_POINTS_MANAGE = "school.points.manage";

	/** The school-wide points reports (CSV export included) and any student's points of the school (M6). */
	public static final String SCHOOL_POINTS_READ = "school.points.read";

	/**
	 * Attendance of the whole school: take or correct any class's roll, edit a locked roll with an audited reason,
	 * decide on absence reports, read the absence-report notes (M7).
	 */
	public static final String SCHOOL_ATTENDANCE_MANAGE = "school.attendance.manage";

	/** The school-wide attendance dashboard, summary reports (CSV export included) and any student's attendance (M7). */
	public static final String SCHOOL_ATTENDANCE_READ = "school.attendance.read";

	/**
	 * Staff attendance (M7d): mark staff for a day and correct a staff record with a reason. Never a teacher as such: a
	 * teacher reads only their own record.
	 */
	public static final String SCHOOL_STAFF_ATTENDANCE_MANAGE = "school.staff_attendance.manage";

	/** The school's staff attendance records and their daily and monthly summaries, CSV export included (M7d). */
	public static final String SCHOOL_STAFF_ATTENDANCE_READ = "school.staff_attendance.read";

	/**
	 * The QR credentials of attendance (M7e): issue, reissue and revoke the cards of students and staff and list their
	 * state. Class LEAD teachers and class managers issue and revoke for the students of their own classes without it.
	 */
	public static final String SCHOOL_ATTENDANCE_CREDENTIALS_MANAGE = "school.attendance.credentials.manage";

	/**
	 * The school-wide feed (M8): post and pin school-wide posts and stories, approve or reject contributions of any class,
	 * and moderate (hide, delete) any post, story or comment of the school.
	 */
	public static final String SCHOOL_FEED_MANAGE = "school.feed.manage";

	/**
	 * Announcements (M10): compose, publish, edit and withdraw announcements to the whole school, a campus, a grade, any
	 * class or chosen people; read any announcement's delivery report and send reminders.
	 */
	public static final String SCHOOL_ANNOUNCEMENTS_MANAGE = "school.announcements.manage";

	/** URGENT and SAFETY announcements: they bypass quiet hours and cannot be muted (M10). */
	public static final String SCHOOL_ANNOUNCEMENTS_URGENT = "school.announcements.urgent";

	/**
	 * Moderate the school's group conversations (M9): create school and staff groups, approve student groups, add and remove
	 * members, lock, archive, hide messages. Does not allow reading anybody's messages.
	 */
	public static final String SCHOOL_MESSAGING_MODERATE = "school.messaging.moderate";

	/**
	 * Review admin-visible and reported conversations through the audited, reason-bound read endpoint, and list students'
	 * blocks of adults (M9, safeguarding).
	 */
	public static final String SCHOOL_MESSAGING_REVIEW = "school.messaging.review";

	/**
	 * The school calendar (M11): create, change, cancel and delete school-wide, campus and grade events, and any class event
	 * of the school. Teachers create events for their own classes without it (setting), and parent meetings are the
	 * teacher's own.
	 */
	public static final String SCHOOL_CALENDAR_MANAGE = "school.calendar.manage";

	/**
	 * The school's moderation queue (M13): assign, decide and read reported content through the audited case path. Held by
	 * school, organization, country and platform administrators and by safeguarding leads. Does not include the identity of
	 * reporters (only leads and platform moderators see it) and never any safeguarding incident.
	 */
	public static final String SCHOOL_MODERATION_MANAGE = "school.moderation.manage";

	/**
	 * Read safeguarding incidents (and the identity of the reporters of cases). Held by the SAFEGUARDING_LEAD roles ONLY, never
	 * by administrators, platform administrators included (docs/Safeguarding_Rules.md S4.2).
	 */
	public static final String SCHOOL_SAFEGUARDING_READ = "school.safeguarding.read";

	/** Work safeguarding incidents (notes, status, assignment, referral, legal hold). SAFEGUARDING_LEAD roles only. */
	public static final String SCHOOL_SAFEGUARDING_MANAGE = "school.safeguarding.manage";

	/** The platform moderation queue (cases about school administrators, platform-scope targets, escalations). */
	public static final String PLATFORM_MODERATION_MANAGE = "platform.moderation.manage";

	/** Lock and unlock an account platform-wide (every session ends). */
	public static final String PLATFORM_USERS_LOCK = "platform.users.lock";

	/**
	 * Find one account by an exact phone, email or id (M13d): masked summary, no listing, no partial match, rate limited per
	 * actor, every search audited without its value. Platform administrators, platform moderators and support agents.
	 */
	public static final String PLATFORM_USERS_SEARCH = "platform.users.search";

	/**
	 * Open a time-boxed, audited, read-only support view of one account with a mandatory reason (M13d,
	 * docs/Safeguarding_Rules.md S7.4). Platform administrators and support agents.
	 */
	public static final String PLATFORM_SUPPORT_VIEW = "platform.support.view";

	/** Read the system health overview (readiness, scheduled jobs, outbox, failed deliveries and imports; no personal data). */
	public static final String PLATFORM_HEALTH_READ = "platform.health.read";

	/**
	 * Read the release-gate analytics of any school or of the whole platform (M14a, D44): weekly counts and rates per school, no
	 * personal data. Platform administrators only. (A school administrator reads their own school's numbers with
	 * {@code school.settings.manage}.)
	 */
	public static final String PLATFORM_ANALYTICS_READ = "platform.analytics.read";

	// t4 tutors (M25)

	/**
	 * Review tutors (M25, Database_Design §4.27): read the identity documents of submitted verification requests (every read audited), accept or
	 * reject documents and qualifications, verify, ask for more information, reject, suspend and reinstate a tutor, and decide on a tutor's
	 * listing text and photo. Platform administrators and platform moderators only; no school role ever holds it.
	 */
	public static final String PLATFORM_TUTORS_REVIEW = "platform.tutors.review";

	// m27b billing

	/**
	 * Set the prices of the platform's plans per country (a tutor's listing, later school plans): new versions with an effective
	 * date, promotions and retirement, and see and void the platform invoices. Platform administrators only: it is money.
	 */
	public static final String PLATFORM_BILLING_MANAGE = "platform.billing.manage";

	// t5 school billing (M31)

	/**
	 * See the school's own plan with the platform and its price for the school's size, start the free trial, ask for the yearly invoice
	 * and pay it, and read the plan invoices. Every administrator who may grant SCHOOL_ADMIN; not the fee finance roles by default.
	 */
	public static final String SCHOOL_PLAN_MANAGE = "school.plan.manage";

	// t0 tutor requirements

	/**
	 * Configure what a country asks of a tutor (owner decision D51): whether each verification requirement is mandatory and the order
	 * they are listed in. Platform administrators only: moderators review tutors, they do not set the rules they review against.
	 */
	public static final String PLATFORM_TUTOR_REQUIREMENTS_MANAGE = "platform.tutor_requirements.manage";

	// t2 timetable (M37a)

	/**
	 * Build, publish and override the school's timetable (M37): bell schedules, rooms, weekly period requirements, versions and
	 * lessons, substitutions and cancellations. The published timetable is read through class membership, not this permission.
	 */
	public static final String SCHOOL_TIMETABLE_MANAGE = "school.timetable.manage";

	// t1 grading (M18a)

	/**
	 * Read every assessment, unpublished result, gradebook and period grade of the school, whatever the class (M18). Teachers read
	 * the classes they teach through their class membership (a subject teacher their own subject), without it.
	 */
	public static final String SCHOOL_GRADING_READ = "school.grading.read";

	/**
	 * Manage the school's grading schemes and rubrics, enter and publish results and period grades in any class, and take
	 * published results back with a reason (M18). Teachers write the classes and subjects they teach without it.
	 */
	public static final String SCHOOL_GRADING_MANAGE = "school.grading.manage";

	// t1 marklists (M40)

	/**
	 * Approve a submitted marklist and decide an amendment of a published result (M40). Never the person who submitted the marklist
	 * or requested the amendment; head of department is not modelled, a school grants this to the people it names.
	 */
	public static final String SCHOOL_GRADING_APPROVE = "school.grading.approve";

	/**
	 * Administrator oversight of student portfolios (M12a): review, comment on, archive and delete items of the school. Class
	 * teachers review the items of their own classes through their class membership, without it.
	 */
	public static final String SCHOOL_PORTFOLIOS_REVIEW = "school.portfolios.review";

	// --- t1 curriculum (M16a)

	/**
	 * Manage the national curriculum catalogue (education systems, versions, levels, subjects, topics, objectives; the editor
	 * and the import are M16b) and read every version whatever its status. Platform administrators.
	 */
	public static final String PLATFORM_CURRICULUM_MANAGE = "platform.curriculum.manage";

	/**
	 * Manage how a school uses the curriculum (adoption and mapping of its grades and subjects, M16b) and browse the curriculum
	 * of a school that has it switched on. Platform, country and organization administrators and school administrators; teachers
	 * browse as school staff without it.
	 */
	public static final String SCHOOL_CURRICULUM_MANAGE = "school.curriculum.manage";

	// t6 governance (M21a)

	/**
	 * Platform data governance (M21a): retention policies at every scope, legal holds on any person or school, the decision of
	 * data-subject requests that no school decides, and resuming held requests. Platform administrators only.
	 */
	public static final String PLATFORM_DATA_GOVERNANCE_MANAGE = "platform.data_governance.manage";

	/**
	 * A school's data governance (M21a): read its effective retention policies, place and lift legal holds on the school and on
	 * people who hold a record in it, approve or refuse erasure requests touching its records. School administrators (and the
	 * administrators above them).
	 */
	public static final String SCHOOL_DATA_GOVERNANCE_MANAGE = "school.data_governance.manage";

	// --- t5 library (M19)

	/**
	 * Manage the school's digital library (M19): see every resource of the school (drafts and taken-down ones too), edit, publish,
	 * take down and delete any of them, share with the whole school or the public, manage categories. School staff contribute and
	 * share with their own classes and grades without it. Platform, country, organization and school administrators.
	 */
	public static final String SCHOOL_LIBRARY_MANAGE = "school.library.manage";

	// t3 payments (M22a)
	/**
	 * Read the manual payment reconciliation report (M22a): every payment of a date range with its references, status, amount
	 * and currency, no payer or name. Platform administrators only.
	 */
	public static final String PLATFORM_PAYMENTS_READ = "platform.payments.read";

	// sms production delivery
	/**
	 * Configure the delivery of sign-in codes by SMS (providers, per-country routing, sender id, limits and budgets), acknowledge its
	 * alerts and send a test message to one's own verified number. Platform administrators only; no secret value is ever readable
	 * (the database holds environment variable names).
	 */
	public static final String PLATFORM_SMS_MANAGE = "platform.sms.manage";

	/** Read the SMS delivery configuration, alerts and the delivery summary (counts, masked numbers only, never a code). */
	public static final String PLATFORM_SMS_READ = "platform.sms.read";

	// m44 tutor marketplace
	/**
	 * Money of the tutor marketplace: the commission, the payout amounts and the classroom cost rates (a setting change needs it at
	 * platform scope, whatever endpoint carries it); later refunds, payouts and finance reports. Platform administrators only.
	 */
	public static final String PLATFORM_TUTORING_FINANCE = "platform.tutoring.finance";

	/** Operate the tutor marketplace: bookings, classes, cancellations with a reason, listing subscriptions. Platform administrators only. */
	public static final String PLATFORM_TUTORING_MANAGE = "platform.tutoring.manage";

	// d46 school payouts
	/**
	 * Pay schools out of the money families paid in the app (D46): read every school's settlement balance and payouts, verify or reject a
	 * school's payout bank account (reading its number while unverified, audited), create, approve, reject and record payouts, export the
	 * balances and change the {@code settlements.*} settings. Platform administrators only.
	 */
	public static final String PLATFORM_SCHOOL_PAYOUTS_MANAGE = "platform.school_payouts.manage";

	// m29 payment reconciliation
	/**
	 * Platform finance's reconciliation of payments (M29): read the discrepancies between our payments and the providers' own answers,
	 * resolve or ignore them with a reason, start a reconciliation run, mark a verified payment REVERSED (a refund made outside the system
	 * or a chargeback) and change the {@code payments.reconciliation.*} settings. Platform administrators only.
	 */
	public static final String PLATFORM_PAYMENTS_RECONCILE = "platform.payments.reconcile";

	// u51 second factor
	/**
	 * Remove the second factor of another account (U-51: a lost phone): every session of the account ends, its owner is told, the
	 * reset is audited with a reason code and needs the administrator's own fresh second factor. Platform administrators only.
	 */
	public static final String PLATFORM_USERS_MFA_RESET = "platform.users.mfa_reset";

	// --- t3 fees (M31a, Database_Design 4.36) ---

	/** Read the school's fee set-up, invoice runs, invoices and student statements. */
	public static final String SCHOOL_FEES_READ = "school.fees.read";

	/** Manage fee items, structures, plans, assignments, discounts, billing schedules and invoice runs. */
	public static final String SCHOOL_FEES_MANAGE = "school.fees.manage";

	/** Record cash, cheque and deposit-slip payments (M31b). */
	public static final String SCHOOL_FEES_RECORD = "school.fees.record";

	/** Verify recorded payments and review payment claims (M31b, M31c). */
	public static final String SCHOOL_FEES_VERIFY = "school.fees.verify";

	/** Void a recorded payment and its receipt with a reason (M31b). */
	public static final String SCHOOL_FEES_VOID = "school.fees.void";

	/** Export the fee reports (M31d). */
	public static final String SCHOOL_FEES_REPORT = "school.fees.report";

	// t2 idcards (M35)
	/**
	 * Student numbers and ID cards (M35): the school's number format and the bulk numbering of existing students, card templates,
	 * issuing, reissuing and revoking the cards of students and staff, and printing batches. The student and their guardians read
	 * their own card without it. School administrators (and the administrators above them).
	 */
	public static final String SCHOOL_IDCARDS_MANAGE = "school.idcards.manage";

	// t1 exams (M42)

	/**
	 * Manage the school's online exams and question banks (M42): schedule and change exam sittings of a class one may grade, read a
	 * paper before its sitting opens, give learners extra time, and manage banks shared with the school or a subject team (never
	 * another person's private bank). Teachers work with their own banks and quizzes without it.
	 */
	public static final String SCHOOL_EXAMS_MANAGE = "school.exams.manage";

	/** Write the platform-curated question banks that schools with online exams may read (M42). Platform administrators. */
	public static final String PLATFORM_QUESTIONBANK_MANAGE = "platform.questionbank.manage";

	// --- t2 lesson planning (M39, Database_Design 4.31) ---

	/** Add and retire platform, country and education-system lesson-plan templates. Platform administrators. */
	public static final String PLATFORM_LESSON_PLANS_MANAGE = "platform.lesson_plans.manage";

	/** Read the school's lesson plans that were submitted at least once; never a teacher's private draft. */
	public static final String SCHOOL_LESSON_PLANS_READ = "school.lesson_plans.read";

	/** Read and review every lesson plan of the school (never one's own). */
	public static final String SCHOOL_LESSON_PLANS_REVIEW = "school.lesson_plans.review";

	/** The school's own lesson-plan templates and the appointment of reviewers. */
	public static final String SCHOOL_LESSON_PLANS_MANAGE = "school.lesson_plans.manage";

	// t1 report cards (M41)
	/** Prepare, issue, replace, revoke and print report cards and transcripts, and answer transcript requests. */
	public static final String SCHOOL_REPORTCARDS_ISSUE = "school.reportcards.issue";

	/** Approve, as the second person, a document somebody else prepared (never one's own). */
	public static final String SCHOOL_REPORTCARDS_SIGN = "school.reportcards.sign";

	/** Every permission code, in seed order. */
	public static final List<String> ALL = List.of(PLATFORM_ORGANIZATIONS_MANAGE, PLATFORM_SCHOOLS_MANAGE,
			PLATFORM_SUBSCRIPTIONS_MANAGE, PLATFORM_FEATURES_MANAGE, PLATFORM_SETTINGS_MANAGE, PLATFORM_ROLES_MANAGE,
			SCHOOL_READ, SCHOOL_MANAGE, SCHOOL_SETTINGS_MANAGE, AUDIT_READ, SCHOOL_ACADEMIC_MANAGE, SCHOOL_STAFF_MANAGE,
			SCHOOL_STUDENTS_MANAGE, CLASS_MANAGE, SCHOOL_IMPORT_MANAGE, SCHOOL_GUARDIANS_MANAGE, SCHOOL_POLICIES_MANAGE,
			SCHOOL_POINTS_MANAGE, SCHOOL_POINTS_READ, SCHOOL_ATTENDANCE_MANAGE, SCHOOL_ATTENDANCE_READ, SCHOOL_STAFF_ATTENDANCE_MANAGE,
			SCHOOL_STAFF_ATTENDANCE_READ, SCHOOL_ATTENDANCE_CREDENTIALS_MANAGE, SCHOOL_FEED_MANAGE,
			SCHOOL_ANNOUNCEMENTS_MANAGE, SCHOOL_ANNOUNCEMENTS_URGENT, SCHOOL_MESSAGING_MODERATE, SCHOOL_MESSAGING_REVIEW, SCHOOL_CALENDAR_MANAGE,
			SCHOOL_MODERATION_MANAGE, SCHOOL_SAFEGUARDING_READ, SCHOOL_SAFEGUARDING_MANAGE, PLATFORM_MODERATION_MANAGE,
			PLATFORM_USERS_LOCK, SCHOOL_GRADING_READ, SCHOOL_GRADING_MANAGE,
			SCHOOL_PORTFOLIOS_REVIEW, PLATFORM_USERS_SEARCH, PLATFORM_SUPPORT_VIEW, PLATFORM_HEALTH_READ,
			PLATFORM_ANALYTICS_READ, SCHOOL_TIMETABLE_MANAGE, PLATFORM_CURRICULUM_MANAGE, SCHOOL_CURRICULUM_MANAGE,
			PLATFORM_DATA_GOVERNANCE_MANAGE, SCHOOL_DATA_GOVERNANCE_MANAGE,
			SCHOOL_LIBRARY_MANAGE,
			// t3 payments (M22a)
			PLATFORM_PAYMENTS_READ,
			// t3 fees
			SCHOOL_FEES_READ, SCHOOL_FEES_MANAGE, SCHOOL_FEES_RECORD, SCHOOL_FEES_VERIFY, SCHOOL_FEES_VOID, SCHOOL_FEES_REPORT,
			// t4 tutors (M25)
			PLATFORM_TUTORS_REVIEW,
			// t1 marklists (M40)
			SCHOOL_GRADING_APPROVE,
			// t2 idcards (M35)
			SCHOOL_IDCARDS_MANAGE,
			// m27b billing
			PLATFORM_BILLING_MANAGE,
			// t5 school billing (M31)
			SCHOOL_PLAN_MANAGE,
			// t0 tutor requirements
			PLATFORM_TUTOR_REQUIREMENTS_MANAGE,
			// t2 lesson planning (M39)
			PLATFORM_LESSON_PLANS_MANAGE, SCHOOL_LESSON_PLANS_READ, SCHOOL_LESSON_PLANS_REVIEW, SCHOOL_LESSON_PLANS_MANAGE,
			// t1 exams (M42)
			SCHOOL_EXAMS_MANAGE, PLATFORM_QUESTIONBANK_MANAGE,
			// t1 report cards (M41)
			SCHOOL_REPORTCARDS_ISSUE, SCHOOL_REPORTCARDS_SIGN,
			// sms production delivery
			PLATFORM_SMS_MANAGE, PLATFORM_SMS_READ,
			// m44 tutor marketplace
			PLATFORM_TUTORING_FINANCE, PLATFORM_TUTORING_MANAGE,
			// d46 school payouts
			PLATFORM_SCHOOL_PAYOUTS_MANAGE,
			// m29 payment reconciliation
			PLATFORM_PAYMENTS_RECONCILE,
			// u51 second factor
			PLATFORM_USERS_MFA_RESET);

	private Permissions() {
	}

}
