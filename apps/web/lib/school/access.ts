/**
 * What a signed-in user may see in a school's workspace, derived from `GET /me`
 * (role grants -> permissions, plus school memberships). This only decides which
 * menu items and buttons to show: the API still checks every call.
 */

export const SP = {
  read: "school.read",
  manage: "school.manage",
  settings: "school.settings.manage",
  academic: "school.academic.manage",
  staff: "school.staff.manage",
  students: "school.students.manage",
  importManage: "school.import.manage",
  classManage: "class.manage",
  guardians: "school.guardians.manage",
  policies: "school.policies.manage",
  pointsManage: "school.points.manage",
  pointsRead: "school.points.read",
  attendanceManage: "school.attendance.manage",
  attendanceRead: "school.attendance.read",
  attendanceCredentials: "school.attendance.credentials.manage",
  staffAttendanceManage: "school.staff_attendance.manage",
  staffAttendanceRead: "school.staff_attendance.read",
  feedManage: "school.feed.manage",
  announcementsManage: "school.announcements.manage",
  announcementsUrgent: "school.announcements.urgent",
  messagingModerate: "school.messaging.moderate",
  messagingReview: "school.messaging.review",
  calendarManage: "school.calendar.manage",
  moderationManage: "school.moderation.manage",
  safeguardingRead: "school.safeguarding.read",
  feesRead: "school.fees.read",
  feesManage: "school.fees.manage",
  feesRecord: "school.fees.record",
  feesVerify: "school.fees.verify",
  feesVoid: "school.fees.void",
  feesReport: "school.fees.report",
  timetableManage: "school.timetable.manage",
  libraryManage: "school.library.manage",
  dataGovernance: "school.data_governance.manage",
  curriculumManage: "school.curriculum.manage",
  idcardsManage: "school.idcards.manage",
  gradingManage: "school.grading.manage",
  gradingApprove: "school.grading.approve",
  examsManage: "school.exams.manage",
  gradingRead: "school.grading.read",
  reportCardsIssue: "school.reportcards.issue",
  reportCardsSign: "school.reportcards.sign",
  lessonPlansRead: "school.lesson_plans.read",
  lessonPlansReview: "school.lesson_plans.review",
  lessonPlansManage: "school.lesson_plans.manage",
  planManage: "school.plan.manage",
} as const;

export interface ScopeLike {
  scope: { type: string };
  schoolSlug?: string | null;
  permissions: readonly string[];
}

export interface MembershipLike {
  type: string;
  schoolSlug: string;
}

export interface MeLike {
  scopes: readonly ScopeLike[];
  memberships?: readonly MembershipLike[];
}

/** Grants above school level apply to every school below them (the API narrows by country or organization). */
const BROAD_SCOPES = new Set(["PLATFORM", "COUNTRY", "ORGANIZATION"]);

export interface SchoolAccess {
  permissions: ReadonlySet<string>;
  isTeacher: boolean;
  isStaff: boolean;
  isStudent: boolean;
}

/** The permissions and memberships that apply to the school behind `slug`. */
export function schoolAccess(me: MeLike, slug: string): SchoolAccess {
  const permissions = new Set<string>();
  for (const s of me.scopes) {
    if (BROAD_SCOPES.has(s.scope.type) || s.schoolSlug === slug) {
      for (const p of s.permissions) permissions.add(p);
    }
  }
  const here = (me.memberships ?? []).filter((m) => m.schoolSlug === slug);
  return {
    permissions,
    isTeacher: here.some((m) => m.type === "TEACHER"),
    isStaff: here.some((m) => m.type === "STAFF"),
    isStudent: here.some((m) => m.type === "STUDENT"),
  };
}

export type NavId =
  | "dashboard"
  | "classes"
  | "myClasses"
  | "students"
  | "teachers"
  | "import"
  | "academic"
  | "settings"
  | "features"
  | "families"
  | "attendance"
  | "points"
  | "feed"
  | "portfolio"
  | "announcements"
  | "messages"
  | "messageReview"
  | "moderation"
  | "safeguarding"
  | "concern"
  | "calendar"
  | "fees"
  | "timetable"
  | "lessonPlans"
  | "library"
  | "curriculum"
  | "idcards"
  | "grading"
  | "questionBanks"
  | "reportCards"
  | "policies"
  | "dataGovernance"
  | "downloads"
  | "billing";

/** What the menu needs to know beyond `/me`: whether the school has the timetable on (its capabilities say so; the feature ships off). */
export interface NavOptions {
  timetableEnabled?: boolean;
  /** Whether the school has the digital library on (`GET .../library/capabilities` answers 200; the feature ships off). */
  libraryEnabled?: boolean;
  /** Whether the school has the curriculum on (`GET .../curriculum/capabilities` says `enabled`; the feature ships off). */
  curriculumEnabled?: boolean;
  /** Whether the school has grading on (`GET .../grading/capabilities` says `enabled`; the feature ships off). */
  gradingEnabled?: boolean;
  /** Whether lesson planning is on and the caller can do something with it (`GET .../lesson-plans/capabilities`; the feature ships off). */
  lessonPlansEnabled?: boolean;
  /** Whether the school has question banks on for this person (`GET .../exams/capabilities` says `questionBanks`; the feature ships off). */
  questionBanksEnabled?: boolean;
  /** Whether report cards are on for the school (`GET .../documents/capabilities` says `enabled`; the feature ships off). */
  reportCardsEnabled?: boolean;
}

/** The workspace menu for this access, in display order. */
export function navItems(access: SchoolAccess, options: NavOptions = {}): NavId[] {
  const can = (p: string) => access.permissions.has(p);
  const items: NavId[] = ["dashboard"];
  if (can(SP.classManage)) items.push("classes");
  else if (access.isTeacher) items.push("myClasses");
  if (can(SP.students)) items.push("students");
  if (can(SP.staff)) items.push("teachers");
  if (can(SP.importManage)) items.push("import");
  if (can(SP.academic)) items.push("academic");
  // Teachers confirm and invite guardians of their own classes (the API decides how far, by lead role and school setting).
  if (can(SP.guardians) || access.isTeacher) items.push("families");
  // Attendance dashboard and reports: teachers (their classes), attendance readers and managers; the Staff tab: staff attendance readers and managers.
  if (can(SP.attendanceManage) || can(SP.attendanceRead) || can(SP.staffAttendanceManage) || can(SP.staffAttendanceRead) || access.isTeacher) items.push("attendance");
  // Points and badges: teachers (reports of their classes), points managers and readers.
  if (can(SP.pointsManage) || can(SP.pointsRead) || access.isTeacher) items.push("points");
  // The school feed and its approvals queue: members who work at the school (the API decides who may post).
  if (canOpenFeed(access)) items.push("feed");
  // The school portfolio gallery: members who work at the school. Reviewing and quick capture live on the class page.
  if (canOpenPortfolio(access)) items.push("portfolio");
  // Announcements: members who work at the school read the school's list and, per the API's capabilities, write their own.
  if (canOpenAnnouncements(access)) items.push("announcements");
  // Messages: teachers, other staff and moderators (the API decides what each may start). Guardians use the family tabs.
  if (canOpenMessages(access)) items.push("messages");
  // Safeguarding review: only holders of the review permission (the API stays the authority and audits every read).
  if (canReviewMessages(access)) items.push("messageReview");
  // Moderation queue: holders of `school.moderation.manage`. Safeguarding incidents: leads only (`school.safeguarding.read`; administrators
  // do not hold it and are not shown the item). Raising a concern: teachers and other staff.
  if (can(SP.moderationManage)) items.push("moderation");
  if (can(SP.safeguardingRead)) items.push("safeguarding");
  if (access.isTeacher || access.isStaff) items.push("concern");
  // The school's calendar: members who work at the school (the API decides who may create what, from its capabilities).
  if (canOpenCalendar(access)) items.push("calendar");
  // Fees: holders of `school.fees.read` (administrators, bursars, finance managers) and of `school.fees.report` (also campus
  // administrators, who see only the reports). The menu hides the item while the school has the feature off (`useFeesAvailable`):
  // the API answers 403 `fee.feature_disabled` then. Teachers never see balances.
  if (can(SP.feesRead) || can(SP.feesReport)) items.push("fees");
  // The timetable: members who work at the school, and only where the school has it on (`GET .../timetable/capabilities`).
  if (options.timetableEnabled && canOpenTimetable(access)) items.push("timetable");
  // Lesson plans (staff only): only where the school has them on and the API says the caller can do something with them.
  if (options.lessonPlansEnabled && canOpenLessonPlans(access)) items.push("lessonPlans");
  // The digital library: members who work at the school and library managers, and only where the school has it on.
  if (options.libraryEnabled && canOpenLibrary(access)) items.push("library");
  // Curriculum settings (the system, the adopted versions, the mapping of grades and subjects): holders of `school.curriculum.manage`, where the school has it on.
  if (options.curriculumEnabled && can(SP.curriculumManage)) items.push("curriculum");
  // ID cards and student numbers: holders of `school.idcards.manage`. The menu hides the item while the school has the feature off
  // (`useIdCardsAvailable`): the API answers 403 `idcard.feature_disabled` then.
  if (can(SP.idcardsManage)) items.push("idcards");
  // Grading schemes and rubrics: holders of `school.grading.manage`, and only where the school has grading on (teachers use the class page's Grades tab).
  if (options.gradingEnabled && canManageGrading(access)) items.push("grading");
  // Question banks of online exams: teachers and exam managers, and only where the API lets them in (never students or guardians).
  if (options.questionBanksEnabled && canOpenQuestionBanks(access)) items.push("questionBanks");
  // Report cards and transcripts: the registry's readers, issuers and signers, and only where the school has them on.
  if (options.reportCardsEnabled && canOpenReportCards(access)) items.push("reportCards");
  if (can(SP.policies)) items.push("policies");
  if (can(SP.settings)) items.push("settings");
  // The school's plan with the platform (M31): holders of `school.plan.manage`. The menu hides the item while school billing is off
  // for the school (`useSchoolBillingAvailable`): the API answers 403 `school_billing.disabled` then.
  if (can(SP.planManage)) items.push("billing");
  // Retention periods, legal holds and the erasure requests that need the school's approval: holders of `school.data_governance.manage`.
  if (can(SP.dataGovernance)) items.push("dataGovernance");
  // Reports prepared in the background (U-34): the people who hold a report permission the Downloads page can serve (fee reports, attendance
  // reports of the school). What each may ask for is the API's list; a teacher's class report stays on the class page.
  if (can(SP.feesReport) || can(SP.attendanceManage) || can(SP.attendanceRead)) items.push("downloads");
  if (can(SP.read)) items.push("features");
  return items;
}

/** The school feed page: teachers, other staff and school feed managers. */
export function canOpenFeed(access: SchoolAccess): boolean {
  return access.isTeacher || access.isStaff || access.permissions.has(SP.feedManage);
}

/** The school's portfolio gallery page: teachers and other staff (the API decides what the gallery shows to whom). */
export function canOpenPortfolio(access: SchoolAccess): boolean {
  return access.isTeacher || access.isStaff;
}

/** The school's announcements section: teachers, other staff and announcement managers (guardians use the inbox). */
export function canOpenAnnouncements(access: SchoolAccess): boolean {
  return access.isTeacher || access.isStaff || access.permissions.has(SP.announcementsManage);
}

/** The school's messages: teachers, other staff and moderators. (Students and guardians use their own screens.) */
export function canOpenMessages(access: SchoolAccess): boolean {
  return access.isTeacher || access.isStaff || access.permissions.has(SP.messagingModerate) || access.permissions.has(SP.messagingReview);
}

/** Moderating groups (hide a message, remove a member, lock): the permission; owners of a group are told by the API's `canModerate`. */
export function canModerateMessages(access: Pick<SchoolAccess, "permissions">): boolean {
  return access.permissions.has(SP.messagingModerate);
}

/** The audited safeguarding review: exactly `school.messaging.review`, nothing derived from it (administrator or not). */
export function canReviewMessages(access: Pick<SchoolAccess, "permissions">): boolean {
  return access.permissions.has(SP.messagingReview);
}

/** The school's calendar page: teachers, other staff and calendar managers (families and students use the top-level calendar). */
export function canOpenCalendar(access: SchoolAccess): boolean {
  return access.isTeacher || access.isStaff || access.permissions.has(SP.calendarManage);
}

/** The school's timetable pages: teachers, other staff and timetable managers (families read it through their children's pages). */
export function canOpenTimetable(access: SchoolAccess): boolean {
  return access.isTeacher || access.isStaff || access.permissions.has(SP.timetableManage);
}

/** Who may be asked about lesson plans: people who work at the school and holders of a lesson-plan permission (never students or guardians). */
export function canOpenLessonPlans(access: SchoolAccess): boolean {
  return access.isTeacher || access.isStaff || [SP.lessonPlansRead, SP.lessonPlansReview, SP.lessonPlansManage].some((p) => access.permissions.has(p));
}

/** The school's library pages: teachers, other staff and library managers (guardians and students read it on their own screens). */
export function canOpenLibrary(access: SchoolAccess): boolean {
  return access.isTeacher || access.isStaff || access.permissions.has(SP.libraryManage);
}

/** The school's grading schemes and rubrics: the manager permission (teachers grade from the class page). */
export function canManageGrading(access: Pick<SchoolAccess, "permissions">): boolean {
  return access.permissions.has(SP.gradingManage);
}

/** The question banks of the school: its teachers and exam managers (the API refuses everybody else). */
export function canOpenQuestionBanks(access: SchoolAccess): boolean {
  return access.isTeacher || access.permissions.has(SP.examsManage);
}

/** Report cards and transcripts of a school: who the API lets read the registry (teachers have none of these). */
export function canOpenReportCards(access: Pick<SchoolAccess, "permissions">): boolean {
  return [SP.gradingRead, SP.gradingManage, SP.reportCardsIssue, SP.reportCardsSign].some((p) => access.permissions.has(p));
}

/** School-wide, campus and grade events: the calendar manager permission (teachers' class events and meetings come from the API's capabilities). */
export function canManageCalendar(access: Pick<SchoolAccess, "permissions">): boolean {
  return access.permissions.has(SP.calendarManage);
}

/** Writes to the whole school, campuses and grades, sees every announcement's report and reminds: the manager permission. */
export function canManageAnnouncements(access: Pick<SchoolAccess, "permissions">): boolean {
  return access.permissions.has(SP.announcementsManage);
}

/** Urgent and safety announcements: their own permission (the API's capabilities say the same). */
export function canSendUrgentAnnouncements(access: Pick<SchoolAccess, "permissions">): boolean {
  return access.permissions.has(SP.announcementsUrgent);
}

/** Posting to the whole school: the feed managers' own permission. */
export function canPostSchoolWide(access: Pick<SchoolAccess, "permissions">): boolean {
  return access.permissions.has(SP.feedManage);
}

/**
 * The approvals queue of family contributions: the class's lead teachers and managers (the API narrows it to the
 * classes the caller leads or manages and answers 403/404 otherwise).
 */
export function canOpenApprovals(access: SchoolAccess): boolean {
  return access.isTeacher || access.permissions.has(SP.feedManage) || access.permissions.has(SP.classManage);
}

/** Students only use the mobile app: a STUDENT membership without anything else has no workspace. */
export function isStudentOnly(access: SchoolAccess): boolean {
  return access.isStudent && !access.isTeacher && !access.isStaff && access.permissions.size === 0;
}

/** True for teachers who run classes but hold no administrative class permission. */
export function isTeacherOnly(access: SchoolAccess): boolean {
  return access.isTeacher && !access.permissions.has(SP.classManage) && !access.permissions.has(SP.read);
}

/** The route (under /s/{slug}) of each menu item. */
export const NAV_PATH: Record<NavId, string> = {
  dashboard: "",
  classes: "classes",
  myClasses: "classes",
  students: "students",
  teachers: "teachers",
  import: "import",
  academic: "academic",
  settings: "settings",
  features: "features",
  families: "families",
  attendance: "attendance",
  points: "points",
  feed: "feed",
  portfolio: "portfolio",
  announcements: "announcements",
  messages: "messages",
  messageReview: "messages/review",
  moderation: "moderation",
  safeguarding: "safeguarding",
  concern: "concern",
  calendar: "calendar",
  fees: "fees",
  timetable: "timetable",
  lessonPlans: "lesson-plans",
  library: "library",
  curriculum: "curriculum",
  idcards: "id-cards",
  grading: "grading",
  questionBanks: "question-banks",
  reportCards: "report-cards",
  policies: "policies",
  dataGovernance: "data-governance",
  downloads: "downloads",
  billing: "billing",
};
