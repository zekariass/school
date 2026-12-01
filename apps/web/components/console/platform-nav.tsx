"use client";

import {
  ActivityIcon,
  BuildingIcon,
  FlagIcon,
  LayoutDashboardIcon,
  LifeBuoyIcon,
  UserSearchIcon,
  ScrollTextIcon,
  SchoolIcon,
  ShieldAlertIcon,
  ShieldCheckIcon,
  SlidersHorizontalIcon,
  type LucideIcon,
} from "lucide-react";
import { useTranslations } from "next-intl";
import { Link, usePathname } from "@/i18n/navigation";
import { visibleGroups, type SectionId } from "@/lib/console/permissions";
import { cn } from "@/lib/utils";
import { useConsole } from "./console-context";

const ICONS: Record<SectionId, LucideIcon> = {
  schools: SchoolIcon,
  organizations: BuildingIcon,
  featureFlags: FlagIcon,
  settings: SlidersHorizontalIcon,
  audit: ScrollTextIcon,
  moderation: ShieldAlertIcon,
  safeguarding: ShieldCheckIcon,
  users: UserSearchIcon,
  support: LifeBuoyIcon,
  health: ActivityIcon,
};

/** Left navigation of the platform console; sections depend on the user's permissions. */
export function PlatformNav({ orientation }: { orientation: "vertical" | "horizontal" }) {
  const t = useTranslations("console.nav");
  const pathname = usePathname();
  const { permissions } = useConsole();
  const groups = visibleGroups(permissions);
  const vertical = orientation === "vertical";

  const entry = (id: SectionId | "overview", href: string, Icon: LucideIcon) => {
    const active = href === "/platform" ? pathname === href : pathname.startsWith(href);
    return (
      <li key={id} className="shrink-0">
        <Link
          href={href}
          aria-current={active ? "page" : undefined}
          className={cn(
            "flex min-h-11 items-center gap-3 rounded-xl px-4 text-base font-semibold transition-colors",
            active
              ? "bg-primary text-primary-foreground shadow-sm"
              : "text-muted-foreground hover:bg-accent hover:text-accent-foreground",
          )}
        >
          <Icon className="size-5" aria-hidden />
          {t(id)}
        </Link>
      </li>
    );
  };

  // Vertical: a heading per group (each section shows only with its permission). Horizontal: one scrolling row.
  return (
    <nav aria-label={t("label")}>
      {vertical ? (
        <div className="flex flex-col gap-4">
          <ul className="flex flex-col gap-1">{entry("overview", "/platform", LayoutDashboardIcon)}</ul>
          {groups.map((group) => (
            <section key={group.id} aria-labelledby={`nav-group-${group.id}`} className="flex flex-col gap-1">
              <h2
                id={`nav-group-${group.id}`}
                className="px-4 text-xs font-bold uppercase tracking-wide text-muted-foreground"
              >
                {t(`groups.${group.id}`)}
              </h2>
              <ul className="flex flex-col gap-1">
                {group.sections.map((s) => entry(s.id, s.href, ICONS[s.id]))}
              </ul>
            </section>
          ))}
        </div>
      ) : (
        <ul className="flex gap-1 overflow-x-auto px-3 py-2">
          {entry("overview", "/platform", LayoutDashboardIcon)}
          {groups.flatMap((group) => group.sections.map((s) => entry(s.id, s.href, ICONS[s.id])))}
        </ul>
      )}
    </nav>
  );
}
