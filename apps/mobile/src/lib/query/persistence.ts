import { isPersistableAnnouncementQuery } from '@/lib/announcements/keys';
import { isPersistableAssignmentQuery } from '@/lib/assignments/keys';
import { isPersistableAttendanceQuery } from '@/lib/attendance/keys';
import { isPersistableAttendanceQrQuery } from '@/lib/attendance-qr/keys';
import { isPersistableStaffAttendanceQuery } from '@/lib/attendance/staff/keys';
import { isPersistableCertificateQuery } from '@/lib/certificates/keys';
import { isPersistableCalendarQuery } from '@/lib/calendar/keys';
import { isPersistableCurriculumQuery } from '@/lib/curriculum/keys';
import { isPersistableExamQuery } from '@/lib/exams/keys';
import { isPersistableFamilyQuery } from '@/lib/family/keys';
import { isPersistableFeedQuery } from '@/lib/feed/keys';
import { isPersistableFeesQuery } from '@/lib/fees/keys';
import { isPersistableGradingQuery } from '@/lib/grading/keys';
import { isPersistableLessonPlanQuery } from '@/lib/lesson-plans/keys';
import { isPersistableLibraryQuery } from '@/lib/library/keys';
import { shouldPersistQuery } from '@/lib/media/url-cache';
import { isPersistableMessagingQuery } from '@/lib/messaging/keys';
import { isPersistableModerationQuery } from '@/lib/moderation/keys';
import { isPersistableNotificationQuery } from '@/lib/notifications/keys';
import { isPersistablePeopleQuery } from '@/lib/people/keys';
import { isPersistablePointsQuery } from '@/lib/points/keys';
import { isPersistablePortfolioQuery } from '@/lib/portfolio/keys';
import { isPersistableQuizQuery } from '@/lib/quizzes/keys';
import { isPersistableReportcardsQuery } from '@/lib/reportcards/keys';
import { isPersistableTimetableQuery } from '@/lib/timetable/keys';
import { isPersistableTranslationQuery } from '@/lib/translation/keys';
import { isPersistableTutorDirectoryQuery } from '@/lib/tutor-directory/keys';
import { isPersistableTutorInquiryQuery } from '@/lib/tutor-inquiries/keys';
import { isPersistableTutoringQuery } from '@/lib/tutoring/keys';

/**
 * Whether a query with this key may be written to the persisted cache (SQLite). Signed media links, notification texts and
 * counts, student records, the guardian screens, points, attendance (staff attendance too: employees' records), the feed, the announcements, the messaging, the QR check-in (sessions and their live lists), the calendar, the portfolio, the badge certificates (a child's name and badge; a class sheet), the digital library, the lesson plans (a teacher's plans and a reviewer's comments), the timetable, the assignments (work, feedback, hand-ins), grading (marks, grades, ranks), the quizzes (papers, answers, reviews), the exams (the list of exams; the paper itself is never a query), the report cards and transcripts (a child's issued documents and requests), the curriculum progress (a teacher's decision about a child's level, the evidence behind it), the fees (balances, invoices, payments, receipts), the tutor directory (what a parent searched for and read), the tutor inquiries (who a family asked, for which child's age and subject, and every word of the conversation), the tutor marketplace (a family's learners with first names, ages and grades, the saved tutors, a tutor's free times and a tutor's own services), reporting and machine translation all stay in memory only:
 * they describe children's school life. What a teacher needs offline is stored by `lib/offline` in its own owner-scoped table.
 */
export function isPersistableQuery(queryKey: readonly unknown[]): boolean {
  return (
    shouldPersistQuery(queryKey) &&
    isPersistableNotificationQuery(queryKey) &&
    isPersistablePeopleQuery(queryKey) &&
    isPersistableFamilyQuery(queryKey) &&
    isPersistableFeedQuery(queryKey) &&
    isPersistableFeesQuery(queryKey) &&
    isPersistableAnnouncementQuery(queryKey) &&
    isPersistableMessagingQuery(queryKey) &&
    isPersistablePointsQuery(queryKey) &&
    isPersistableAttendanceQuery(queryKey) &&
    isPersistableStaffAttendanceQuery(queryKey) &&
    isPersistableAttendanceQrQuery(queryKey) &&
    isPersistableCalendarQuery(queryKey) &&
    isPersistablePortfolioQuery(queryKey) &&
    isPersistableCertificateQuery(queryKey) &&
    isPersistableLibraryQuery(queryKey) &&
    isPersistableLessonPlanQuery(queryKey) &&
    isPersistableAssignmentQuery(queryKey) &&
    isPersistableTimetableQuery(queryKey) &&
    isPersistableGradingQuery(queryKey) &&
    isPersistableQuizQuery(queryKey) &&
    isPersistableReportcardsQuery(queryKey) &&
    isPersistableCurriculumQuery(queryKey) &&
    isPersistableExamQuery(queryKey) &&
    isPersistableTutorDirectoryQuery(queryKey) &&
    isPersistableTutorInquiryQuery(queryKey) &&
    isPersistableTutoringQuery(queryKey) &&
    isPersistableModerationQuery(queryKey) &&
    isPersistableTranslationQuery(queryKey)
  );
}

/**
 * Mutations are never written to the persisted cache. A mutation paused offline would be dehydrated **with its variables** (the home
 * address a family typed, the words of a request, a child's form) into the SQLite kv store and replayed on the next start. The
 * default keeps paused mutations, so this says no for every one of them (no mutation uses `setMutationDefaults`, so nothing relies on
 * being resumed after a restart; what must survive offline is the outbox of `lib/sync`, which has its own sealed storage).
 */
export const shouldDehydrateMutation = (): boolean => false;
