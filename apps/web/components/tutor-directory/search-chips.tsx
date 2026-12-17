"use client";

import { useQuery } from "@tanstack/react-query";
import { useLocale, useTranslations } from "next-intl";
import { languageLabel } from "@school/i18n/locales";
import { ActiveFilterChips, type FilterChip } from "@/components/tutoring/active-filter-chips";
import { formatMoney } from "@/lib/fees/money";
import { chipIds, type ChipId } from "@/lib/tutor-directory/chips";
import { DIRECTORY_GC_MS, REFERENCE_STALE_MS, dk, fetchCurriculum } from "@/lib/tutor-directory/queries";
import { dayName, localName, type SearchParams } from "@/lib/tutor-directory/view";

/**
 * The chips of the search that was sent, in the person's words. A subject or level is named from the curriculum (the cache the
 * filters already filled); a place by the name chosen when the search was sent. Removing one asks for the search again without it.
 */
export function SearchChips({ params, areaName, onRemove }: { params: SearchParams; areaName: string; onRemove: (id: ChipId) => void }) {
  const t = useTranslations("tutorDirectory");
  const tf = useTranslations("tutorDirectory.filters");
  const tc = useTranslations("tutorDirectory.chips");
  const locale = useLocale();
  const curriculum = useQuery({ queryKey: dk.curriculum, queryFn: fetchCurriculum, gcTime: DIRECTORY_GC_MS, staleTime: REFERENCE_STALE_MS, retry: false });
  const nameOf = (list: readonly { id?: string; name?: Record<string, string>; code?: string }[] | undefined, id: string | undefined) => {
    const found = (list ?? []).find((item) => item.id === id);
    return found ? localName(found.name, locale) || found.code || "" : "";
  };
  const money = (minor: number) => formatMoney(minor, params.currencyCode ?? "", locale);

  const label = (id: ChipId): string => {
    switch (id) {
      case "q":
        return tc("words", { q: params.q ?? "" });
      case "subject":
        return nameOf(curriculum.data?.subjects, params.subjectId);
      case "level":
        return nameOf(curriculum.data?.levels, params.levelId);
      case "language":
        return languageLabel(params.language ?? "", locale);
      case "delivery":
        return params.deliveryMode ? tf(`deliveryOption.${params.deliveryMode}`) : "";
      case "area":
        return areaName;
      case "media":
        return params.mediaFormat ? tf(`mediaOption.${params.mediaFormat}`) : "";
      case "teaching":
        return params.teachingType ? tf(`teachingOption.${params.teachingType}`) : "";
      case "length":
        return tf("lengthOption", { minutes: params.duration ?? 0 });
      case "age":
        return params.ageGroup ? t(`age.${params.ageGroup}`) : "";
      case "price":
        if (!params.currencyCode) return "";
        if (params.minPrice !== undefined && params.maxPrice !== undefined) return tc("priceBetween", { min: money(params.minPrice), max: money(params.maxPrice) });
        return params.minPrice !== undefined ? tc("priceFrom", { amount: money(params.minPrice) }) : tc("priceUpTo", { amount: money(params.maxPrice ?? 0) });
      case "day":
        return dayName(params.day ?? 1, locale);
      case "time":
        return tc("time", { from: params.timeFrom ?? "", to: params.timeTo ?? "" });
      case "accepting":
        return tf("acceptingOnly");
    }
  };

  // A chip with no words (a subject the curriculum does not list, a place without a name) is left out rather than drawn empty.
  const chips: FilterChip[] = chipIds(params).flatMap((id) => {
    const text = label(id);
    return text ? [{ key: id, label: text, onRemove: () => onRemove(id) }] : [];
  });
  return <ActiveFilterChips chips={chips} testId="directory-active-filters" />;
}
