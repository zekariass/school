"use client";

import { CalendarDaysIcon, HomeIcon, ImagesIcon, MegaphoneIcon, MessageCircleIcon, ReceiptTextIcon, ShieldCheckIcon, type LucideIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useAnnouncementSummary } from "@/components/announcements/use-announcements";
import { useFamilyHasFees } from "@/components/fees/use-family-has-fees";
import { useUnreadCount } from "@/components/messaging/use-messaging";
import { Link, usePathname } from "@/i18n/navigation";
import { badgeCount, badgeText } from "@/lib/announcements/view";
import { unreadBadge } from "@/lib/messaging/inbox";
import { cn } from "@/lib/utils";

const TABS: readonly { href: string; key: "family" | "portfolio" | "fees" | "announcements" | "messages" | "calendar" | "consent"; icon: LucideIcon }[] = [
  { href: "/family", key: "family", icon: HomeIcon },
  { href: "/family/portfolio", key: "portfolio", icon: ImagesIcon },
  { href: "/family/fees", key: "fees", icon: ReceiptTextIcon },
  { href: "/announcements", key: "announcements", icon: MegaphoneIcon },
  { href: "/messages", key: "messages", icon: MessageCircleIcon },
  { href: "/calendar", key: "calendar", icon: CalendarDaysIcon },
  { href: "/family/consent", key: "consent", icon: ShieldCheckIcon },
];

/**
 * Six pills (a seventh, Fees, only while the family has invoices): my children, the portfolio, announcements and messages (each with the number still unread), the calendar and
 * consent. It sits in the top bar (a row that scrolls sideways on a phone); the active pill is the soft brand colour.
 */
export function FamilyNav() {
  const t = useTranslations();
  const pathname = usePathname();
  const summary = useAnnouncementSummary();
  const unread = badgeCount(summary.data);
  const messages = useUnreadCount();
  const unreadMessages = messages.data?.unread ?? 0;
  const messagesBadge = unreadBadge(unreadMessages);
  const hasFees = useFamilyHasFees();
  return (
    <nav aria-label={t("nav.primary")}>
      <ul className="flex flex-nowrap gap-1">
        {TABS.filter((tab) => tab.key !== "fees" || hasFees).map((tab) => {
          const active = tab.href === "/family" ? pathname === tab.href : pathname.startsWith(tab.href);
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
                {tab.key === "family" ? t("nav.family") : tab.key === "portfolio" ? t("nav.portfolio") : tab.key === "fees" ? t("nav.fees") : tab.key === "announcements" ? t("nav.announcements") : tab.key === "messages" ? t("nav.messaging") : tab.key === "calendar" ? t("nav.calendar") : t("consent.title")}
                {tab.key === "announcements" && unread > 0 ? (
                  <span className="grid min-w-5 place-items-center rounded-full bg-destructive px-1.5 text-xs leading-5 font-bold text-white" data-testid="family-announcements-badge">
                    {badgeText(unread)}
                  </span>
                ) : null}
                {tab.key === "messages" && messagesBadge ? (
                  <span
                    className="grid min-w-5 place-items-center rounded-full bg-destructive px-1.5 text-xs leading-5 font-bold text-white"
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
