"use client";

import { BabyIcon, CalendarCheckIcon, HeartIcon, SearchIcon, UsersIcon, type LucideIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { Link, usePathname } from "@/i18n/navigation";
import { cn } from "@/lib/utils";

type TabKey = "find" | "groups" | "lessons" | "saved" | "children";

/** The tutors area of a family: where each tab lives, and which paths keep it lit (the confirm page of a booking belongs to "Find a tutor"). */
export const TUTORING_TABS: readonly { key: TabKey; href: string; icon: LucideIcon; prefixes: readonly string[] }[] = [
  { key: "find", href: "/tutor-directory", icon: SearchIcon, prefixes: ["/tutor-directory", "/tutoring/book"] },
  { key: "groups", href: "/tutoring/group-classes", icon: UsersIcon, prefixes: ["/tutoring/group-classes"] },
  { key: "lessons", href: "/tutoring/lessons", icon: CalendarCheckIcon, prefixes: ["/tutoring/lessons", "/tutoring/home-requests", "/tutoring/group-enrolments"] },
  { key: "saved", href: "/tutoring/saved", icon: HeartIcon, prefixes: ["/tutoring/saved"] },
  { key: "children", href: "/tutoring/children", icon: BabyIcon, prefixes: ["/tutoring/children"] },
];

/** The key of the tab a path belongs to (the active one), or null. */
export function activeTab(pathname: string): TabKey | null {
  return TUTORING_TABS.find((tab) => tab.prefixes.some((prefix) => pathname === prefix || pathname.startsWith(`${prefix}/`)))?.key ?? null;
}

/**
 * The navigation of the tutors area: Find a tutor, Group classes, My lessons, Saved, My children. It is drawn only inside the directory's
 * gate (the API's capabilities), so a student's or an unverified account never sees it. Soft brand pills like the rest of the
 * signed-in shell, one row that scrolls on a phone, every target at least 44 px.
 */
export function TutoringTabs() {
  const t = useTranslations("tutoring.tabs");
  const pathname = usePathname();
  const current = activeTab(pathname);
  return (
    <nav aria-label={t("label")} className="-mx-4 overflow-x-auto px-4 sm:mx-0 sm:px-0 print:hidden" data-testid="tutoring-tabs">
      <ul className="flex flex-nowrap gap-1">
        {TUTORING_TABS.map((tab) => {
          const active = current === tab.key;
          return (
            <li key={tab.key} className="shrink-0">
              <Link
                href={tab.href}
                aria-current={active ? "page" : undefined}
                className={cn(
                  "flex min-h-11 items-center gap-2 rounded-md px-4 text-[0.95rem] transition-colors",
                  active ? "bg-primary-soft font-semibold text-brand" : "font-medium text-muted-foreground hover:bg-raised hover:text-foreground",
                )}
              >
                <tab.icon className={cn("size-5", active && "text-brand")} aria-hidden />
                {t(tab.key)}
              </Link>
            </li>
          );
        })}
      </ul>
    </nav>
  );
}
