"use client";

import { AwardIcon, CalendarClockIcon, CalendarDaysIcon, ClipboardCheckIcon, FileClockIcon, GaugeIcon, GraduationCapIcon, FileBadgeIcon, HomeIcon, IdCardIcon, LibraryBigIcon, MessageCircleIcon, NotebookPenIcon, PaletteIcon, type LucideIcon } from "lucide-react";
import { useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { useAssignmentsAvailable } from "@/components/assignments/use-assignments";
import { useProgressAvailable } from "@/components/curriculum/use-progress-available";
import { useExamsAvailable } from "@/components/exams/student/use-exams";
import { useResultsAvailable } from "@/components/grading/use-grading";
import { useLibrarySchools } from "@/components/library/use-library";
import { useStudentMessagingHidden, useUnreadCount } from "@/components/messaging/use-messaging";
import { useQuizzesAvailable } from "@/components/quizzes/student/use-quizzes-available";
import { useDocumentsAvailable } from "@/components/reportcards/use-reportcards";
import { useTimetableAvailable } from "@/components/timetable/use-timetable-available";
import { Link, usePathname } from "@/i18n/navigation";
import { fetchMyCards, ik, IDCARDS_GC_MS } from "@/lib/idcards/queries";
import { unreadBadge } from "@/lib/messaging/inbox";
import { cn } from "@/lib/utils";

type TabKey = "home" | "points" | "portfolio" | "assignments" | "timetable" | "quizzes" | "exams" | "grades" | "progress" | "documents" | "library" | "messages" | "calendar" | "idcard";

const TABS: readonly { href: string; key: TabKey; icon: LucideIcon }[] = [
  { href: "/student-app", key: "home", icon: HomeIcon },
  { href: "/points", key: "points", icon: AwardIcon },
  { href: "/portfolio", key: "portfolio", icon: PaletteIcon },
  { href: "/assignments", key: "assignments", icon: NotebookPenIcon },
  { href: "/timetable", key: "timetable", icon: CalendarClockIcon },
  { href: "/quizzes", key: "quizzes", icon: ClipboardCheckIcon },
  { href: "/exams", key: "exams", icon: FileClockIcon },
  { href: "/grades", key: "grades", icon: GraduationCapIcon },
  { href: "/progress", key: "progress", icon: GaugeIcon },
  { href: "/documents", key: "documents", icon: FileBadgeIcon },
  { href: "/library", key: "library", icon: LibraryBigIcon },
  { href: "/messages", key: "messages", icon: MessageCircleIcon },
  { href: "/calendar", key: "calendar", icon: CalendarDaysIcon },
  { href: "/id-card", key: "idcard", icon: IdCardIcon },
];

/**
 * The student's places as pills: home (the class feed), points (school and home points, badges, attendance), portfolio, work (only where a school of theirs has assignments on),
 * the timetable, the library and "Progress" (each only where a school of theirs has that feature on, from its capabilities), quizzes and
 * results (only where a school of theirs has grading on), exams (only where one is listed for them), report cards (only where
 * the API lists them), messages (with the unread number; not while the student's schools have student messaging off) and calendar.
 */
export function StudentNav({ schools = [] }: { schools?: readonly { schoolId: string; studentId: string }[] }) {
  const t = useTranslations("nav");
  const pathname = usePathname();
  const unread = useUnreadCount().data?.unread ?? 0;
  const noMessages = useStudentMessagingHidden();
  const badge = unreadBadge(unread);
  const assignmentsOn = useAssignmentsAvailable(schools);
  // The ID card pill appears once the student has a card (`GET /me/id-cards` is empty while the school has the feature off).
  const hasCard = (useQuery({ queryKey: ik.mine, queryFn: fetchMyCards, gcTime: IDCARDS_GC_MS, retry: false, staleTime: 5 * 60_000 }).data?.length ?? 0) > 0;
  const gradesOn = useResultsAvailable(schools.map((s) => s.schoolId));
  const quizzesOn = useQuizzesAvailable(schools.map((s) => s.schoolId));
  const examsOn = useExamsAvailable(schools.map((s) => s.schoolId));
  const documentsOn = useDocumentsAvailable(schools);
  const timetableOn = useTimetableAvailable(schools.map((s) => s.schoolId));
  const progressOn = useProgressAvailable(schools.map((s) => s.schoolId));
  const libraryOn = useLibrarySchools(schools.map((s) => s.schoolId)).length > 0;
  const shown: Partial<Record<TabKey, boolean>> = { assignments: assignmentsOn, timetable: timetableOn, grades: gradesOn, progress: progressOn, documents: documentsOn, library: libraryOn, quizzes: quizzesOn, exams: examsOn, idcard: hasCard, messages: !noMessages };
  return (
    <nav aria-label={t("primary")}>
      <ul className="flex flex-nowrap gap-1">
        {TABS.filter((tab) => shown[tab.key] !== false).map((tab) => {
          const active = tab.key === "home" ? pathname === "/student-app" : pathname.startsWith(tab.href);
          return (
            <li key={tab.href} className="shrink-0">
              <Link
                href={tab.href}
                aria-current={active ? "page" : undefined}
                className={cn(
                  "flex min-h-11 items-center gap-2 rounded-md px-3.5 text-[0.95rem] transition-colors",
                  active ? "bg-primary-soft font-semibold text-brand" : "font-medium text-muted-foreground hover:bg-raised hover:text-foreground",
                )}
              >
                <tab.icon className={cn("size-5", active && "text-brand")} aria-hidden />
                {tab.key === "messages" ? t("messaging") : tab.key === "documents" ? t("reportCards") : tab.key === "points" ? t("pointsShort") : t(tab.key)}
                {tab.key === "messages" && badge ? (
                  <span
                    data-testid="student-messages-badge"
                    className="grid min-w-5 place-items-center rounded-full bg-destructive px-1.5 text-xs leading-5 font-bold text-destructive-foreground"
                  >
                    {badge}
                  </span>
                ) : null}
              </Link>
            </li>
          );
        })}
      </ul>
    </nav>
  );
}
