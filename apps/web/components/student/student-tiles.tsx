"use client";

import { CalendarDaysIcon, MessageCircleIcon, PaletteIcon, type LucideIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useStudentMessagingHidden } from "@/components/messaging/use-messaging";
import { Link } from "@/i18n/navigation";
import { cn } from "@/lib/utils";

const TILES: { href: string; key: "portfolio" | "messages" | "calendar"; icon: LucideIcon; tone: string; testId?: string }[] = [
  { href: "/portfolio", key: "portfolio", icon: PaletteIcon, tone: "bg-grape-100 text-grape-700 dark:bg-grape-900/60 dark:text-grape-200", testId: "student-portfolio-link" },
  { href: "/messages", key: "messages", icon: MessageCircleIcon, tone: "bg-sky-100 text-sky-700 dark:bg-sky-900/60 dark:text-sky-200" },
  { href: "/calendar", key: "calendar", icon: CalendarDaysIcon, tone: "bg-sunshine-100 text-sunshine-800 dark:bg-sunshine-900/60 dark:text-sunshine-200" },
];

/**
 * Big, friendly doors on the student's home: the portfolio (only for a student who belongs to a school), messages (not while
 * every school of the student has student messaging off) and the calendar. Links only: the API decides what each page may show.
 */
export function StudentTiles({ showPortfolio }: { showPortfolio: boolean }) {
  const t = useTranslations("school.studentApp.tiles");
  const tNav = useTranslations("nav");
  const noMessages = useStudentMessagingHidden();
  const tiles = TILES.filter((tile) => (tile.key !== "portfolio" || showPortfolio) && (tile.key !== "messages" || !noMessages));
  return (
    <ul className={cn("grid gap-3", tiles.length === 3 ? "sm:grid-cols-3" : "sm:grid-cols-2")}>
      {tiles.map(({ href, key, icon: Icon, tone, testId }) => (
        <li key={key}>
          <Link
            href={href}
            data-testid={testId}
            className="group flex h-full min-h-28 items-center gap-4 rounded-3xl border bg-card p-4 shadow-xs transition-all outline-none hover:-translate-y-0.5 hover:border-primary/40 hover:shadow-md focus-visible:ring-[3px] focus-visible:ring-ring/50 sm:flex-col sm:items-start sm:gap-3"
          >
            <span aria-hidden className={cn("grid size-14 shrink-0 place-items-center rounded-2xl transition-transform group-hover:scale-105", tone)}>
              <Icon className="size-7" />
            </span>
            <span className="min-w-0">
              <span className="block text-lg font-extrabold">{key === "messages" ? tNav("messaging") : tNav(key)}</span>
              <span className="block text-sm text-muted-foreground">{t(key)}</span>
            </span>
          </Link>
        </li>
      ))}
    </ul>
  );
}
