import { messagingDeepLink } from "@/lib/messaging/deep-link";
import { sanitizeNextPath } from "@/lib/safe-redirect";

/**
 * The in-app route a notification opens, from its `data.path`. Only same-origin relative
 * paths pass (see sanitizeNextPath); anything else is null and the item just gets marked read.
 * Paths in notifications carry no locale: the localized router adds it.
 */
export function resolveDeepLink(
  data: unknown,
  context: { schoolSlug?: string | null; schoolId?: string | null } = {},
): string | null {
  if (typeof data !== "object" || data === null) return null;
  const path = (data as { path?: unknown }).path;
  const safe = typeof path === "string" ? sanitizeNextPath(path) : null;
  if (!safe) return null;
  const base = safe.split(/[?#]/)[0] ?? "";
  // A guardian's "your child got points" opens that child's page when the notification says which child.
  const studentId = (data as { studentId?: unknown }).studentId;
  if (base === "/children" && typeof studentId === "string" && UUID.test(studentId)) {
    // An attendance notification names the day too: it opens the attendance section of the child's page.
    const date = (data as { date?: unknown }).date;
    return typeof date === "string" && ISO_DATE.test(date) ? `/family/children/${studentId}#attendance` : `/family/children/${studentId}`;
  }
  // "A guardian reported an absence" opens the class's absence inbox; the API's path has no school, so the caller says which.
  const inbox = CLASS_INBOX.exec(base);
  if (inbox) {
    const slug = context.schoolSlug;
    return slug && SLUG.test(slug) ? `/s/${slug}/classes/${inbox[1]}?tab=absences` : null;
  }
  // Feed links name only the post or story: the school comes from the notification itself (never from the text).
  const post = FEED_POST.exec(base);
  if (post) return context.schoolId && UUID.test(context.schoolId) ? `/feed/posts/${context.schoolId}/${post[1]}` : null;
  const story = FEED_STORY.exec(base);
  if (story) return context.schoolId && UUID.test(context.schoolId) ? `/feed/stories/${context.schoolId}/${story[1]}` : null;
  // Portfolio links name only the item: the school comes from the notification itself, and the item page needs it.
  const portfolio = PORTFOLIO_ITEM.exec(base);
  if (portfolio) return context.schoolId && UUID.test(context.schoolId) ? `/portfolio/items/${context.schoolId}/${portfolio[1]}` : null;
  // Collection links (`PORTFOLIO_COLLECTION_SUBMITTED`, `PORTFOLIO_COLLECTION_REVIEWED`) work the same way. Formal feedback
  // (`PORTFOLIO_FEEDBACK`) uses the item's path above: the item page shows it.
  const collection = PORTFOLIO_COLLECTION.exec(base);
  if (collection) return context.schoolId && UUID.test(context.schoolId) ? `/portfolio/collections/${context.schoolId}/${collection[1]}` : null;
  // Assignment links (`NEW_ASSIGNMENT`, `ASSIGNMENT_RETURNED`, `ASSIGNMENT_DUE_SOON`) name only the assignment: the school comes
  // from the notification itself. The page works out who is looking (student, guardian, teacher).
  const assignment = ASSIGNMENT.exec(base);
  if (assignment) return context.schoolId && UUID.test(context.schoolId) ? `/assignments/${context.schoolId}/${assignment[1]}` : null;
  // `RESULTS_PUBLISHED` opens `/grades`; the school comes from the notification itself. The page works out who is looking (a
  // student sees their results, a guardian is taken to the family page). Without a valid school the student's own list opens.
  if (base === GRADES) return context.schoolId && UUID.test(context.schoolId) ? `/grades/${context.schoolId}` : "/grades";
  // `SCHOOL_DOCUMENT_ISSUED` opens `/documents`; the school comes from the notification. A guardian is taken to the family page.
  if (base === DOCUMENTS) return context.schoolId && UUID.test(context.schoolId) ? `/documents/${context.schoolId}` : "/documents";
  // Fee links: a guardian's invoice notice (`/fees/invoices/{id}`, the id alone: the invoice page needs no school) and a finance
  // user's run summary (`/s/{slug}/fees/runs/{id}`, which carries its slug). Both ids are checked as UUIDs.
  const invoice = FEE_INVOICE.exec(base);
  if (invoice) return `/family/fees/invoices/${invoice[1]}`;
  // A guardian's receipt notice (`FEE_PAYMENT_RECEIVED`, `FEE_RECEIPT_ISSUED`): `/fees/receipts/{id}`, the id alone.
  const receipt = FEE_RECEIPT.exec(base);
  if (receipt) return `/family/fees/receipts/${receipt[1]}`;
  // A child's credit was used or returned (`FEE_CREDIT_APPLIED`, `FEE_CREDIT_RETURNED`): `/fees/credits/{studentId}`.
  const credit = FEE_CREDIT.exec(base);
  if (credit) return `/family/fees/credits/${credit[1]}`;
  // `GUARDIAN_LINK_REQUESTED` sends the people who check family connections to `/s/{slug}/guardian-links`, which is the families page here.
  const links = GUARDIAN_LINKS.exec(base);
  if (links) return `/s/${links[1]}/families`;
  const feeRun = FEE_RUN.exec(base);
  if (feeRun) return `/s/${feeRun[1]}/fees/runs/${feeRun[2]}`;
  // Announcement links name only the announcement; the school comes from the notification (its `schoolId`, in `data` too).
  if (base === ANNOUNCEMENTS_INBOX) return "/announcements";
  if (base.startsWith(ANNOUNCEMENTS_PREFIX)) {
    const match = ANNOUNCEMENT.exec(base);
    if (!match) return null;
    const schoolId = context.schoolId ?? (data as { schoolId?: unknown }).schoolId;
    // Without a valid school the item is still marked read and the inbox lists the announcement.
    return typeof schoolId === "string" && UUID.test(schoolId) ? `/announcements/${schoolId}/${match[1]}` : "/announcements";
  }
  // Calendar links name only the event (`EVENT_INVITATION`, `EVENT_UPDATED`, `EVENT_CANCELLED`, `UPCOMING_EVENT`): the id goes
  // into an API path, so only a well-formed one passes; the detail page needs no school.
  if (base === CALENDAR || base === CALENDAR_EVENTS.slice(0, -1) || base.startsWith(CALENDAR_EVENTS)) {
    if (base === CALENDAR || base === CALENDAR_EVENTS.slice(0, -1)) return CALENDAR;
    const match = CALENDAR_EVENT.exec(base);
    return match ? `${CALENDAR_EVENTS}${match[1]}` : null;
  }
  // Timetable links (`TIMETABLE_PUBLISHED`, `TIMETABLE_LESSON_CHANGED`): teachers open the workspace's timetable (the school's slug
  // comes from the notification), guardians the family timetable; the date, when there is one, must be a plain date.
  if (base === TIMETABLE) {
    const slug = context.schoolSlug;
    return slug && SLUG.test(slug) ? `/s/${slug}/timetable${dateQuery(safe)}` : null;
  }
  if (TIMETABLE_CLASS.test(base)) return `/family/timetable${dateQuery(safe)}`;
  // `LESSON_PLAN_REVIEWED` names only the plan: the school's slug comes from the notification. The page shows what the person
  // may see (a plan they may not read is "not found").
  const lessonPlan = LESSON_PLAN.exec(base);
  if (lessonPlan) {
    const slug = context.schoolSlug;
    return slug && SLUG.test(slug) ? `/s/${slug}/lesson-plans/${lessonPlan[1]}` : null;
  }
  if (base === FEED_APPROVALS) {
    const slug = context.schoolSlug;
    return slug && SLUG.test(slug) ? `/s/${slug}/feed/approvals` : null;
  }
  // Home tutorials (`TUTORING_HOME_REQUEST_*`, `TUTORING_HOME_ADDRESS_SHARED`): the family's path is already a page of the web
  // (`/tutoring/home-requests/{id}`); the tutor's is an API path (`/tutors/me/home-requests/{id}`) and opens the tutor's own page.
  // The id is checked as a UUID and nothing else (never a name, an area or an address) is in the link.
  const tutorHome = TUTOR_HOME_REQUEST.exec(base);
  if (tutorHome) return `/tutor/home-requests/${tutorHome[1]}`;
  // Group classes (`TUTORING_GROUP_*`, M47): the family's path (`/tutoring/group-enrolments/{id}`) is a page of the web as it is; the
  // tutor's is an API path (`/tutoring/teaching/group-sections/{id}`) and opens the tutor's own page of that weekly time. Ids only.
  const tutorGroup = TUTOR_GROUP_SECTION.exec(base);
  if (tutorGroup) return `/tutor/group-sections/${tutorGroup[1]}`;
  // The review of a class (`TUTORING_GROUP_CLASS_REVIEWED`, D67): the tutor's `/tutoring/teaching/group-classes/{id}` opens the tutor's list of classes,
  // where the result is shown; the id is checked as a UUID and is not put in the link.
  if (TUTOR_GROUP_CLASS.test(base)) return "/tutor/group-classes";
  // HOME group classes (M47d): the family's place path `/tutoring/group-places/{id}` is a page of the web (the id is checked as a UUID); the tutor's
  // requests arrive on the weekly time's path above. Ids only: never a venue, an area or a name.
  const familyPlace = FAMILY_GROUP_PLACE.exec(base);
  if (familyPlace) return `/tutoring/group-places/${familyPlace[1]}`;
  // Individual lessons and the tutor's wallet (`TUTORING_BOOKING_*`, `TUTORING_LESSON_*`, `TUTORING_PAYMENT_FAILED`, `_REFUND_RECORDED`,
  // `_EARNINGS_RELEASED`, `TUTORING_PAYOUT_*`, `TUTORING_GROUP_EARNING_REVERSED`): the family's API path `/tutoring/bookings/{id}` opens the
  // family's lesson page; the tutor's `/tutoring/lessons/{id}` (the tutor has no page of one lesson) opens the Lessons tab of the tutor's
  // area and `/tutoring/wallet[/payouts/{id}]` its Wallet tab. The id is checked as a UUID and no id reaches the tutor's links.
  const familyLesson = FAMILY_LESSON.exec(base);
  if (familyLesson) return `/tutoring/lessons/${familyLesson[1]}`;
  if (TUTOR_LESSON.test(base)) return "/tutor/lessons";
  if (TUTOR_WALLET.test(base)) return "/tutor/wallet";
  // Messaging: `/messages/{conversation}`, the approvals queue and the reviewers' page (ids are checked as UUIDs).
  const messaging = messagingDeepLink(base);
  if (messaging) return messaging;
  return WEB_PATHS[base] ?? safe;
}

/** True when the notification's path needs the school's slug to be resolved (see `schoolSlugOf`). */
export function deepLinkNeedsSchool(data: unknown): boolean {
  if (typeof data !== "object" || data === null) return false;
  const path = (data as { path?: unknown }).path;
  const base = typeof path === "string" ? (path.split(/[?#]/)[0] ?? "") : "";
  return CLASS_INBOX.test(base) || base === FEED_APPROVALS || base === TIMETABLE || LESSON_PLAN.test(base);
}

interface MeSchools {
  memberships?: readonly { schoolId: string; schoolSlug: string }[];
  scopes?: readonly { schoolSlug?: string | null; scope?: { schoolId?: string | null } }[];
}

/** The slug of a school from the signed-in user's memberships, else from their grants at that school. */
export function schoolSlugOf(me: MeSchools, schoolId: string): string | null {
  const member = me.memberships?.find((m) => m.schoolId === schoolId);
  if (member) return member.schoolSlug;
  const grant = me.scopes?.find((s) => s.scope?.schoolId === schoolId && s.schoolSlug);
  return grant?.schoolSlug ?? null;
}

/** Paths the API sends for guardians (see `GuardianNotifications`, `ConsentRequests`) and where the web shows them. */
const ISO_DATE = /^\d{4}-\d{2}-\d{2}$/;
const SLUG = /^[a-z0-9][a-z0-9-]*$/;
const CLASS_INBOX = /^\/classes\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\/attendance$/i;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const FEED_POST = /^\/feed\/posts\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i;
const FEED_STORY = /^\/feed\/stories\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i;
const PORTFOLIO_ITEM = /^\/portfolio\/items\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i;
const PORTFOLIO_COLLECTION = /^\/portfolio\/collections\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i;
const ASSIGNMENT = /^\/assignments\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i;
const TUTOR_HOME_REQUEST = /^\/tutors\/me\/home-requests\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i;
const TUTOR_GROUP_SECTION = /^\/tutoring\/teaching\/group-sections\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i;
const TUTOR_GROUP_CLASS = /^\/tutoring\/teaching\/group-classes\/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const FAMILY_GROUP_PLACE = /^\/tutoring\/group-places\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i;
const FAMILY_LESSON = /^\/tutoring\/bookings\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i;
const TUTOR_LESSON = /^\/tutoring\/lessons\/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const TUTOR_WALLET = /^\/tutoring\/wallet(?:\/payouts\/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})?$/i;
const GRADES = "/grades";
const DOCUMENTS = "/documents";
const FEE_INVOICE = /^\/fees\/invoices\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i;
const FEE_RECEIPT = /^\/fees\/receipts\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i;
const FEE_CREDIT = /^\/fees\/credits\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i;
const FEE_RUN = /^\/s\/([a-z0-9][a-z0-9-]*)\/fees\/runs\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i;
const GUARDIAN_LINKS = /^\/s\/([a-z0-9][a-z0-9-]*)\/guardian-links$/i;
const FEED_APPROVALS = "/feed/approvals";
const LESSON_PLAN = /^\/lesson-plans\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i;
const TIMETABLE = "/timetable";
const TIMETABLE_CLASS = /^\/timetable\/classes\/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const CALENDAR = "/calendar";
const CALENDAR_EVENTS = "/calendar/events/";
const CALENDAR_EVENT = /^\/calendar\/events\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i;
const ANNOUNCEMENTS_INBOX = "/announcements";
const ANNOUNCEMENTS_PREFIX = "/announcements/";
const ANNOUNCEMENT = /^\/announcements\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i;

const WEB_PATHS: Record<string, string> = {
  "/children": "/family",
  "/consents": "/family/consent",
  // M50: a new review of the tutor opens the tutor area on its Reviews tab (the path carries nothing of the review).
  "/tutoring/teaching/reviews": "/tutor/reviews",
  // U-62: a verification document expires soon, or has expired (the path carries nothing of the document).
  "/tutors/me/verification": "/tutor/verification",
};

/** "?date=2026-12-03" when the path names a plain date, else nothing (nothing else of a query is ever copied). */
function dateQuery(path: string): string {
  const match = /[?&]date=(\d{4}-\d{2}-\d{2})(?:[&#]|$)/.exec(path);
  return match ? `?date=${match[1]}` : "";
}
