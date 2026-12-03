"use client";

import { useLocale, useTranslations } from "next-intl";
import { formatMoney } from "@/lib/fees/money";
import type { RateView } from "@/lib/tutor-directory/types";

/** "From <amount> an hour", in the currency the API sent. Null when the tutor gave no rate. */
export function useRateText(): (rate: RateView | undefined | null) => string | null {
  const t = useTranslations("tutorDirectory.rate");
  const locale = useLocale();
  return (rate) => {
    if (!rate || rate.fromMinor === undefined || !rate.unit || !rate.currencyCode) return null;
    return t(`from.${rate.unit}`, { amount: formatMoney(rate.fromMinor, rate.currencyCode, locale) });
  };
}
