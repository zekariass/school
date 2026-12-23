"use client";

import {
  ArrowRightIcon,
  BanknoteArrowDownIcon,
  BarChart3Icon,
  CalendarCheckIcon,
  CircleDollarSignIcon,
  ListChecksIcon,
  SlidersHorizontalIcon,
  UsersIcon,
  WalletIcon,
  type LucideIcon,
} from "lucide-react";
import { useTranslations } from "next-intl";
import { Link } from "@/i18n/navigation";
import { marketplaceTabs, relatedPages, type MarketplacePage } from "@/lib/console/marketplace-access";
import { cn } from "@/lib/utils";
import { useConsole } from "./console-context";
import { MarketplaceFrame } from "./marketplace-parts";
import { SECTION_TONES } from "./section-icons";

const PAGE_ICONS: Record<Exclude<MarketplacePage, "overview">, LucideIcon> = {
  settings: SlidersHorizontalIcon,
  subscriptions: ListChecksIcon,
  payouts: WalletIcon,
  classes: UsersIcon,
  reports: BarChart3Icon,
};

const RELATED_ICONS: Record<ReturnType<typeof relatedPages>[number]["id"], LucideIcon> = {
  bookings: CalendarCheckIcon,
  refunds: BanknoteArrowDownIcon,
  prices: CircleDollarSignIcon,
};

/**
 * `/platform/marketplace`: the landing page of the tutor marketplace. A tile per page this person may open (settings, listing runs,
 * payouts, classes, the report) and per related page elsewhere in the console (lesson bookings, lesson refunds, the listing's plan
 * prices), each shown only with the permission that page needs. It reads nothing from the API.
 */
export function MarketplaceOverview() {
  const t = useTranslations("console.marketplace");
  const { permissions } = useConsole();
  const pages = marketplaceTabs(permissions).filter((tab) => tab.id !== "overview");
  const related = relatedPages(permissions);
  return (
    <MarketplaceFrame page="overview" title={t("title")} description={t("subtitle")}>
      <ul className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3" data-testid="marketplace-tiles">
        {pages.map((page) => {
          const id = page.id as Exclude<MarketplacePage, "overview">;
          return <Tile key={id} href={page.href} icon={PAGE_ICONS[id]} title={t(`tabs.${id}`)} body={t(`overview.${id}`)} testId={`marketplace-tile-${id}`} />;
        })}
      </ul>
      {related.length > 0 ? (
        <section aria-labelledby="marketplace-related" className="flex flex-col gap-3">
          <h2 id="marketplace-related" className="text-lg font-bold">
            {t("overview.related")}
          </h2>
          <ul className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
            {related.map((page) => (
              <Tile key={page.id} href={page.href} icon={RELATED_ICONS[page.id]} title={t(`overview.relatedTitle.${page.id}`)} body={t(`overview.relatedBody.${page.id}`)} testId={`marketplace-related-${page.id}`} />
            ))}
          </ul>
        </section>
      ) : null}
    </MarketplaceFrame>
  );
}

function Tile({ href, icon: Icon, title, body, testId }: { href: string; icon: LucideIcon; title: string; body: string; testId: string }) {
  return (
    <li>
      <Link
        href={href}
        data-testid={testId}
        className="group flex h-full items-start gap-4 rounded-lg border bg-card p-4 transition-all outline-none hover:border-primary/40 focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background"
      >
        <span aria-hidden className={cn("grid size-10 shrink-0 place-items-center rounded-md", SECTION_TONES.marketplace)}>
          <Icon className="size-5" />
        </span>
        <span className="min-w-0 flex-1">
          <span className="block font-heading text-heading">{title}</span>
          <span className="block text-callout text-muted-foreground">{body}</span>
        </span>
        <ArrowRightIcon aria-hidden className="mt-1 size-4 shrink-0 text-muted-foreground rtl:rotate-180" />
      </Link>
    </li>
  );
}
