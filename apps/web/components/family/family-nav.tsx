"use client";

import { CalendarDaysIcon, ClipboardListIcon, FileBadgeIcon, GraduationCapIcon, HomeIcon, ImagesIcon, LibraryBigIcon, MegaphoneIcon, MessageCircleIcon, NotebookPenIcon, ReceiptTextIcon, SearchIcon, ShieldCheckIcon, type LucideIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useAnnouncementSummary } from "@/components/announcements/use-announcements";
import { useAssignmentsAvailable } from "@/components/assignments/use-assignments";
import { useFamilyExamsAvailable } from "@/components/exams/family/use-family-exams";
import { useDirectoryCapabilities } from "@/components/tutor-directory/gate";
import { useResultsAvailable } from "@/components/grading/use-grading";
import { useFamilyHasFees } from "@/components/fees/use-family-has-fees";
import { useLibrarySchools } from "@/components/library/use-library";
import { useDocumentsAvailable } from "@/components/reportcards/use-reportcards";
import { useUnreadCount } from "@/components/messaging/use-messaging";
import { useQuery } from "@tanstack/react-query";
import { Link, usePathname } from "@/i18n/navigation";
import { badgeCount, badgeText } from "@/lib/announcements/view";
import { familyKeys, fetchMyChildren } from "@/lib/family/queries";
import { activeSchools } from "@/lib/family/schools";
import { schoolsOfChildren } from "@/lib/library/family";
import { unreadBadge } from "@/lib/messaging/inbox";
import { showsDirectoryEntry } from "@/lib/tutor-directory/view";
import { cn } from "@/lib/utils";

type TabKey = "family" | "portfolio" | "assignments" | "grades" | "exams" | "documents" | "library" | "fees" | "tutors" | "announcements" | "messages" | "calendar" | "consent";

const TABS: readonly { href: string; key: TabKey; icon: LucideIcon }[] = [
  { href: "/family", key: "family", icon: HomeIcon },
  { href: "/family/portfolio", key: "portfolio", icon: ImagesIcon },
  { href: "/family/assignments", key: "assignments", icon: NotebookPenIcon },
  { href: "/family/grades", key: "grades", icon: GraduationCapIcon },
  { href: "/family/exams", key: "exams", icon: ClipboardListIcon },
  { href: "/family/documents", key: "documents", icon: FileBadgeIcon },
  { href: "/family/library", key: "library", icon: LibraryBigIcon },
  { href: "/family/fees", key: "fees", icon: ReceiptTextIcon },
  { href: "/announcements", key: "announcements", icon: MegaphoneIcon },
  { href: "/messages", key: "messages", icon: MessageCircleIcon },
  { href: "/calendar", key: "calendar", icon: CalendarDaysIcon },
  { href: "/tutor-directory", key: "tutors", icon: SearchIcon },
  { href: "/family/consent", key: "consent", icon: ShieldCheckIcon },
];

/**
 * Six pills (more where the school has assignments, results, report cards or the library on, the family has invoices or the tutor directory is open to
 * the person): my children, the portfolio, the children's work, fees, announcements and messages (each with the number still
 * unread), the calendar and consent. It sits in the top bar (a row that scrolls sideways on a phone); the active pill is the
 * soft brand colour. The work pill appears only when the API answered a child's list, the fees pill only while the family has
 * invoices, the "Find a tutor" pill only when the directory's capabilities say the person may use it.
 */
export function FamilyNav() {
  const t = useTranslations();
  const pathname = usePathname();
  const summary = useAnnouncementSummary();
  const unread = badgeCount(summary.data);
  const messages = useUnreadCount();
  const unreadMessages = messages.data?.unread ?? 0;
  const messagesBadge = unreadBadge(unreadMessages);
  // The children (and their schools) the guardian may see academics of: asked once, shared with the family pages.
  const children = useQuery({ queryKey: familyKeys.children, queryFn: fetchMyChildren });
  const targets = (children.data?.children ?? [])
    .filter((c) => c.permissions.canViewAcademics)
    .flatMap((c) => activeSchools(c).map((s) => ({ schoolId: s.schoolId, studentId: c.studentId })));
  const assignmentsOn = useAssignmentsAvailable(targets);
  const gradesOn = useResultsAvailable(targets.map((target) => target.schoolId));
  // The exams pill appears once one of the children has an online exam (the feature ships off).
  const examsOn = useFamilyExamsAvailable(targets);
  const hasFees = useFamilyHasFees();
  // A school a child left still serves that child's documents, so transferred schools count too.
  const documentsOn = useDocumentsAvailable(
    (children.data?.children ?? []).filter((c) => c.permissions.canViewAcademics).flatMap((c) => c.schools.map((s) => ({ schoolId: s.schoolId, studentId: c.studentId }))),
  );
  // The library of the schools the children study in, only where the API says it is on.
  const libraryOn = useLibrarySchools(schoolsOfChildren(children.data?.children ?? []).map((s) => s.schoolId)).length > 0;
  const directory = showsDirectoryEntry(useDirectoryCapabilities().data);
  return (
    <nav aria-label={t("nav.primary")}>
      <ul className="flex flex-nowrap gap-1">
        {TABS.filter((tab) => (tab.key !== "assignments" || assignmentsOn) && (tab.key !== "grades" || gradesOn) && (tab.key !== "exams" || examsOn) && (tab.key !== "documents" || documentsOn) && (tab.key !== "library" || libraryOn) && (tab.key !== "fees" || hasFees) && (tab.key !== "tutors" || directory)).map((tab) => {
          // The tutors pill stays lit on every page of the tutors area (search, group classes, saved, my children).
          const active = tab.href === "/family" ? pathname === tab.href : tab.key === "tutors" ? pathname.startsWith("/tutor-directory") || pathname.startsWith("/tutoring") : pathname.startsWith(tab.href);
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
                {tab.key === "family" ? t("nav.family") : tab.key === "portfolio" ? t("nav.portfolio") : tab.key === "assignments" ? t("nav.assignments") : tab.key === "grades" ? t("nav.grades") : tab.key === "exams" ? t("nav.exams") : tab.key === "fees" ? t("nav.fees") : tab.key === "documents" ? t("nav.reportCards") : tab.key === "library" ? t("nav.library") : tab.key === "announcements" ? t("nav.announcements") : tab.key === "messages" ? t("nav.messaging") : tab.key === "calendar" ? t("nav.calendar") : tab.key === "tutors" ? t("tutoring.nav") : t("consent.title")}
                {tab.key === "announcements" && unread > 0 ? (
                  <span className="grid min-w-5 place-items-center rounded-full bg-destructive px-1.5 text-xs leading-5 font-bold text-destructive-foreground" data-testid="family-announcements-badge">
                    {badgeText(unread)}
                  </span>
                ) : null}
                {tab.key === "messages" && messagesBadge ? (
                  <span
                    className="grid min-w-5 place-items-center rounded-full bg-destructive px-1.5 text-xs leading-5 font-bold text-destructive-foreground"
                    data-testid="family-messages-badge"
                    aria-label={t("family.messaging.unreadTab", { count: unreadMessages })}
                  >
                    {messagesBadge}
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
