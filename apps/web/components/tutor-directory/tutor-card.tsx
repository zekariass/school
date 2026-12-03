"use client";

import { useLocale, useTranslations } from "next-intl";
import { languageLabel } from "@school/i18n/locales";
import { useFormatDate } from "@/components/calendar-preference";
import { Card, CardContent } from "@/components/ui/card";
import { Link } from "@/i18n/navigation";
import type { DirectoryCard } from "@/lib/tutor-directory/types";
import { localName } from "@/lib/tutor-directory/view";
import { TutorPhoto, VerifiedBadge } from "./profile-view";
import { useRateText } from "./rate-text";

/** One search result, with only what the card of the API holds. The address of its link holds the tutor id only. */
export function TutorCard({ card }: { card: DirectoryCard }) {
  const t = useTranslations("tutorDirectory");
  const locale = useLocale();
  const formatDate = useFormatDate();
  const rate = useRateText()(card.rate);
  const areas = (card.areas ?? []).map((area) => localName(area.name, locale)).filter(Boolean);
  const languages = (card.languages ?? []).map((code) => languageLabel(code, locale));
  const delivery = [card.teachesInPerson ? t("mode.IN_PERSON") : null, card.teachesOnline ? t("mode.ONLINE") : null].filter(Boolean);

  return (
    <Card data-testid="directory-card">
      <CardContent className="flex items-start gap-4">
        <TutorPhoto mediaId={card.photoMediaId} name={card.displayName ?? ""} size="small" />
        <div className="flex min-w-0 flex-1 flex-col gap-1">
          <h2 className="text-lg font-bold break-words">
            <Link href={`/tutor-directory/${card.tutorId}`} className="inline-flex min-h-11 items-center underline-offset-4 hover:underline">
              {card.displayName}
            </Link>
          </h2>
          {card.verified ? <VerifiedBadge /> : null}
          {card.headline ? <p className="break-words">{card.headline}</p> : null}
          {(card.subjects ?? []).length > 0 ? <p className="text-sm font-medium break-words">{(card.subjects ?? []).join(" · ")}</p> : null}
          <p className="text-sm text-muted-foreground break-words">{[...delivery, ...areas].join(" · ")}</p>
          {languages.length > 0 ? <p className="text-sm text-muted-foreground">{languages.join(" · ")}</p> : null}
          <p className="text-sm">
            {rate ?? t("rate.notGiven")}
            {card.yearsExperience !== undefined ? <span className="text-muted-foreground"> · {t("years", { years: card.yearsExperience })}</span> : null}
          </p>
          <p className="text-sm text-muted-foreground">
            {card.acceptingLearners ? t("accepting.yes") : t("accepting.no")}
            {card.activeWeek ? ` · ${t("activeWeek", { date: formatDate(card.activeWeek) })}` : ""}
          </p>
        </div>
      </CardContent>
    </Card>
  );
}
