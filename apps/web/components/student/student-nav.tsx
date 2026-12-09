"use client";

import { CalendarDaysIcon, ClipboardCheckIcon, FileClockIcon, GraduationCapIcon, FileBadgeIcon, HomeIcon, IdCardIcon, MessageCircleIcon, NotebookPenIcon, PaletteIcon, type LucideIcon } from "lucide-react";
import { useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { useAssignmentsAvailable } from "@/components/assignments/use-assignments";
import { useExamsAvailable } from "@/components/exams/student/use-exams";
import { useResultsAvailable } from "@/components/grading/use-grading";
import { useStudentMessagingHidden, useUnreadCount } from "@/components/messaging/use-messaging";
import { useQuizzesAvailable } from "@/components/quizzes/student/use-quizzes-available";
import { useDocumentsAvailable } from "@/components/reportcards/use-reportcards";
import { Link, usePathname } from "@/i18n/navigation";
import { fetchMyCards, ik, IDCARDS_GC_MS } from "@/lib/idcards/queries";
import { unreadBadge } from "@/lib/messaging/inbox";
import { cn } from "@/lib/utils";

const TABS: readonly { href: string; key: "home" | "portfolio" | "assignments" | "quizzes" | "exams" | "grades" | "documents" | "messages" | "calendar" | "idcard"; icon: LucideIcon }[] = [
  { href: "/student-app", key: "home", icon: HomeIcon },
  { href: "/portfolio", key: "portfolio", icon: PaletteIcon },
  { href: "/assignments", key: "assignments", icon: NotebookPenIcon },
  { href: "/quizzes", key: "quizzes", icon: ClipboardCheckIcon },
  { href: "/exams", key: "exams", icon: FileClockIcon },
  { href: "/grades", key: "grades", icon: GraduationCapIcon },
  { href: "/documents", key: "documents", icon: FileBadgeIcon },
  { href: "/messages", key: "messages", icon: MessageCircleIcon },
  { href: "/calendar", key: "calendar", icon: CalendarDaysIcon },
  { href: "/id-card", key: "idcard", icon: IdCardIcon },
];

/**
 * The student's places as pills: home (points and attendance), portfolio, work (only where a school of theirs has assignments on),
 * quizzes and results (only where a school of theirs has grading on), exams (only where one is listed for them), report cards (only where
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
  return (
    <nav aria-label={t("primary")}>
      <ul className="flex flex-nowrap gap-1">
        {TABS.filter((tab) => (tab.key !== "assignments" || assignmentsOn) && (tab.key !== "grades" || gradesOn) && (tab.key !== "documents" || documentsOn) && (tab.key !== "quizzes" || quizzesOn) && (tab.key !== "exams" || examsOn) && (tab.key !== "idcard" || hasCard) && (tab.key !== "messages" || !noMessages)).map((tab) => {
          const active = tab.key === "home" ? pathname === "/student-app" || pathname === "/points" : pathname.startsWith(tab.href);
          return (
            <li key={tab.href} className="shrink-0">
              <Link
                href={tab.href}
                aria-current={active ? "page" : undefined}
                className={cn(
                  "flex min-h-11 items-center gap-2 rounded-full px-3.5 text-[0.95rem] font-semibold transition-colors",
                  active ? "bg-accent text-accent-foreground" : "text-muted-foreground hover:bg-muted hover:text-foreground",
                )}
              >
                <tab.icon className={cn("size-5", active && "text-primary")} aria-hidden />
                {tab.key === "messages" ? t("messaging") : tab.key === "documents" ? t("reportCards") : t(tab.key)}
                {tab.key === "messages" && badge ? (
                  <span
                    data-testid="student-messages-badge"
                    className="grid min-w-5 place-items-center rounded-full bg-destructive px-1.5 text-xs leading-5 font-bold text-white"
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
