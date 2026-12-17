"use client";

import { HomeIcon, MicIcon, VideoIcon, type LucideIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { formatMoney } from "@/lib/fees/money";
import type { ServiceKind } from "@/lib/tutoring/services";
import type { PriceView } from "@/lib/tutoring/types";

const ICONS: Record<ServiceKind, LucideIcon> = { ONLINE_VIDEO: VideoIcon, ONLINE_AUDIO: MicIcon, HOME: HomeIcon };

/** One kind of lesson with its icon and its words ("Online, video", "At the learner's home"). The icon is decoration. */
export function ServiceKindLabel({ kind, className }: { kind: ServiceKind; className?: string }) {
  const t = useTranslations("tutoring.service.kind");
  const Icon = ICONS[kind];
  return (
    <span className={className ?? "inline-flex items-center gap-1.5 text-sm"} data-kind={kind}>
      <Icon className="size-4 shrink-0 text-primary" aria-hidden />
      {t(kind)}
    </span>
  );
}

/** "KES 1,000.00" in the viewer's language, from the API's minor units and currency code. Empty when the price is incomplete. */
export function useMoneyText(): (price: Pick<PriceView, "priceMinor" | "currencyCode"> | undefined) => string {
  const locale = useLocale();
  return (price) => (price && price.priceMinor !== undefined && price.currencyCode ? formatMoney(price.priceMinor, price.currencyCode, locale) : "");
}

/** "From KES 1,000.00 · 60 min": the lowest price of a tutor with the lesson length it is for. Null without a price. */
export function useStartingPriceText(): (price: PriceView | undefined) => string | null {
  const t = useTranslations("tutoring.price");
  const money = useMoneyText();
  return (price) => {
    const amount = money(price);
    if (!amount || price?.durationMinutes === undefined) return null;
    return t("from", { amount, minutes: price.durationMinutes });
  };
}
