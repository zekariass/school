"use client";

import { CalendarDaysIcon, HomeIcon, MessageCircleIcon, NotebookPenIcon, PaletteIcon, type LucideIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useAssignmentsAvailable } from "@/components/assignments/use-assignments";
import { useUnreadCount } from "@/components/messaging/use-messaging";
import { Link, usePathname } from "@/i18n/navigation";
import { unreadBadge } from "@/lib/messaging/inbox";
import { cn } from "@/lib/utils";

const TABS: readonly { href: string; key: "home" | "portfolio" | "assignments" | "messages" | "calendar"; icon: LucideIcon }[] = [
  { href: "/student-app", key: "home", icon: HomeIcon },
  { href: "/portfolio", key: "portfolio", icon: PaletteIcon },
  { href: "/assignments", key: "assignments", icon: NotebookPenIcon },
  { href: "/messages", key: "messages", icon: MessageCircleIcon },
  { href: "/calendar", key: "calendar", icon: CalendarDaysIcon },
];

/**
 * The student's places as pills: home (points and attendance), portfolio, work (only where a school of theirs has assignments on),
 * messages (with the unread number) and calendar.
 */
export function StudentNav({ schools = [] }: { schools?: readonly { schoolId: string; studentId: string }[] }) {
  const t = useTranslations("nav");
  const pathname = usePathname();
  const unread = useUnreadCount().data?.unread ?? 0;
  const badge = unreadBadge(unread);
  const assignmentsOn = useAssignmentsAvailable(schools);
  return (
    <nav aria-label={t("primary")}>
      <ul className="flex flex-nowrap gap-1">
        {TABS.filter((tab) => tab.key !== "assignments" || assignmentsOn).map((tab) => {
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
                {tab.key === "messages" ? t("messaging") : t(tab.key)}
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
