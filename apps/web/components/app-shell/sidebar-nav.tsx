"use client";

import {
  BookOpenCheckIcon,
  BookOpenIcon,
  CalendarClockIcon,
  CalendarDaysIcon,
  CalendarRangeIcon,
  ClipboardCheckIcon,
  FileBadgeIcon,
  FileUpIcon,
  FileDownIcon,
  FileTextIcon,
  HeartHandshakeIcon,
  IdCardIcon,
  ImagesIcon,
  LibraryBigIcon,
  LibraryIcon,
  ScaleIcon,
  GraduationCapIcon,
  PaletteIcon,
  ReceiptTextIcon,
  LayoutDashboardIcon,
  MegaphoneIcon,
  FlagIcon,
  MessageCircleIcon,
  NotebookPenIcon,
  ShieldAlertIcon,
  ShieldCheckIcon,
  TrophyIcon,
  CreditCardIcon,
  SettingsIcon,
  SlidersHorizontalIcon,
  SmileIcon,
  UsersIcon,
  type LucideIcon,
} from "lucide-react";
import { useTranslations } from "next-intl";
import { useFeesAvailable } from "@/components/fees/fees-ui";
import { useIdCardsAvailable } from "@/components/idcards/use-idcards";
import { useSchoolBillingAvailable } from "@/components/school-billing/use-school-billing";
import { useUnreadCount } from "@/components/messaging/use-messaging";
import { Link, usePathname } from "@/i18n/navigation";
import { unreadBadge } from "@/lib/messaging/inbox";
import { NAV_PATH, type NavId } from "@/lib/school/access";
import { cn } from "@/lib/utils";

const ICONS: Record<NavId, LucideIcon> = {
  dashboard: LayoutDashboardIcon,
  classes: BookOpenIcon,
  myClasses: BookOpenIcon,
  students: SmileIcon,
  teachers: UsersIcon,
  import: FileUpIcon,
  academic: CalendarRangeIcon,
  settings: SettingsIcon,
  features: SlidersHorizontalIcon,
  families: HeartHandshakeIcon,
  attendance: ClipboardCheckIcon,
  points: TrophyIcon,
  feed: ImagesIcon,
  portfolio: PaletteIcon,
  announcements: MegaphoneIcon,
  messages: MessageCircleIcon,
  messageReview: ShieldCheckIcon,
  moderation: ShieldAlertIcon,
  safeguarding: ShieldCheckIcon,
  concern: FlagIcon,
  calendar: CalendarDaysIcon,
  fees: ReceiptTextIcon,
  timetable: CalendarClockIcon,
  lessonPlans: NotebookPenIcon,
  library: LibraryBigIcon,
  curriculum: BookOpenCheckIcon,
  idcards: IdCardIcon,
  grading: GraduationCapIcon,
  questionBanks: LibraryIcon,
  reportCards: FileBadgeIcon,
  policies: FileTextIcon,
  dataGovernance: ScaleIcon,
  downloads: FileDownIcon,
  billing: CreditCardIcon,
};

/** Vertical list in the desktop sidebar, horizontal scroller on small screens. Only the items the caller may use. */
export function SidebarNav({
  school,
  items: allItems,
  orientation,
}: {
  school: string;
  items: readonly NavId[];
  orientation: "vertical" | "horizontal";
}) {
  const t = useTranslations("nav");
  const tMessages = useTranslations("school.messaging.link");
  const pathname = usePathname();
  // Fees ships off: the item appears only once the school has the feature (the API answers 403 `fee.feature_disabled` otherwise).
  const feesAvailable = useFeesAvailable({ enabled: allItems.includes("fees") }).data === true;
  // ID cards ship off too: the item appears once the school has the feature (403 `idcard.feature_disabled` otherwise).
  const idcardsAvailable = useIdCardsAvailable({ enabled: allItems.includes("idcards") }).data === true;
  // School billing ships off too (M31): the item appears once billing is on for the school (403 `school_billing.disabled` otherwise).
  const billingAvailable = useSchoolBillingAvailable({ enabled: allItems.includes("billing") }).data === true;
  const items = allItems.filter((id) => (id !== "fees" || feesAvailable) && (id !== "idcards" || idcardsAvailable) && (id !== "billing" || billingAvailable));
  const base = `/s/${encodeURIComponent(school)}`;
  const hasMessages = items.includes("messages");
  const unreadMessages = useUnreadCount(hasMessages).data?.unread ?? 0;
  const messagesBadge = hasMessages ? unreadBadge(unreadMessages) : null;

  return (
    <nav aria-label={t("primary")}>
      <ul
        className={cn(
          "flex gap-1",
          orientation === "vertical" ? "flex-col" : "overflow-x-auto px-3 py-2",
        )}
      >
        {items.map((id) => {
          const Icon = ICONS[id];
          const slug = NAV_PATH[id];
          const href = slug ? `${base}/${slug}` : base;
          // "messages" is also the parent of "messages/review", which has its own item
          const active = slug ? pathname.startsWith(href) && !(id === "messages" && pathname.startsWith(`${href}/review`)) : pathname === base;
          return (
            <li key={id} className="shrink-0">
              <Link
                href={href}
                aria-current={active ? "page" : undefined}
                className={cn(
                  "flex min-h-11 items-center gap-3 rounded-md px-4 text-base transition-colors",
                  active ? "bg-primary-soft font-semibold text-brand" : "font-medium text-muted-foreground hover:bg-raised hover:text-foreground",
                )}
              >
                <Icon className={cn("size-5", active && "text-brand")} aria-hidden />
                {t(id)}
                {id === "messages" && messagesBadge ? (
                  <span
                    data-testid="nav-messages-badge"
                    aria-label={tMessages("unread", { count: unreadMessages })}
                    className="ms-auto grid min-w-5 place-items-center rounded-full bg-destructive px-1.5 text-xs leading-5 font-bold text-destructive-foreground"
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
