"use client";

import { CalendarCheckIcon, GraduationCapIcon, MapPinIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { languageLabel } from "@school/i18n/locales";
import { RatingSummary } from "@/components/reviews/public-reviews";
import { MessageTutorButton } from "@/components/tutor-inquiries/contact-tutor";
import { SaveTutorButton } from "@/components/tutoring/save-button";
import { ServiceKindLabel, useStartingPriceText } from "@/components/tutoring/service-kind";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Link } from "@/i18n/navigation";
import type { DirectoryCard } from "@/lib/tutor-directory/types";
import { dayName, localName } from "@/lib/tutor-directory/view";
import { availableDaysOf, cardKinds, subjectWithLevels } from "@/lib/tutoring/services";
import { TutorPhoto, VerifiedBadge } from "./profile-view";
import { useRateText } from "./rate-text";

/**
 * One search result or saved tutor, with only what the card of the API holds. The address of its link holds the tutor id
 * only. The VERIFIED badge shows only when the API says so, and the starting price is the
 * lowest of the tutor's active services with the lesson length it is for. A rating and a "recently booked" count appear only when
 * the API sends them (reviews on and the platform's minimums met): never a zero, and the order of the results never reads them.
 * "Message tutor" is the inquiry flow and appears only for somebody the API lets write. The listing's last change (`activeWeek`)
 * is not shown: it only matters to the order, and the API does the ordering.
 */
export function TutorCard({ card, headingLevel: Heading = "h2" }: { card: DirectoryCard; /** The tutor's name is a heading one level under the list's own heading ("h3" under the results' "h2"). */ headingLevel?: "h2" | "h3" }) {
  const t = useTranslations("tutorDirectory");
  const locale = useLocale();
  const startingText = useStartingPriceText()(card.startingPrice);
  const rate = useRateText()(card.rate);
  const areas = (card.areas ?? []).map((area) => localName(area.name, locale)).filter(Boolean);
  const languages = (card.languages ?? []).map((code) => languageLabel(code, locale));
  const kinds = cardKinds(card.services);
  const subjectLines = (card.subjectLevels ?? []).map((subject) => subjectWithLevels(subject, locale, (from, to) => t("profile.levelRange", { from, to }))).filter((line) => line.name);
  const days = availableDaysOf(card.availableDays);
  const name = card.displayName ?? "";
  // Tutors who have not set up services yet still show what they stated about how they teach.
  const legacy = [card.teachesInPerson ? t("mode.IN_PERSON") : null, card.teachesOnline ? t("mode.ONLINE") : null].filter(Boolean);

  // Only what the API sent: a missing "accepting" says nothing.
  const availability = [
    card.acceptingLearners === true ? t("accepting.yes") : card.acceptingLearners === false ? t("accepting.no") : null,
    days.length > 0 ? (days.length === 7 ? t("card.availableEveryDay") : t("card.availableDays", { days: days.map((day) => dayName(day, locale)).join(", ") })) : null,
  ]
    .filter(Boolean)
    .join(" · ");

  return (
    <Card data-testid="directory-card">
      <CardContent className="flex flex-col gap-4 sm:flex-row sm:items-start">
        <div className="flex items-start gap-4 sm:flex-1">
          <TutorPhoto mediaId={card.photoMediaId} name={name} size="card" />
          <div className="flex min-w-0 flex-1 flex-col gap-1.5">
            <Heading className="text-lg font-bold break-words">
              <Link href={`/tutor-directory/${card.tutorId}`} className="inline-flex min-h-11 items-center underline-offset-4 hover:underline">
                {name}
              </Link>
            </Heading>
            {card.verified ? <VerifiedBadge /> : null}
            {card.headline ? <p className="break-words">{card.headline}</p> : null}
            <RatingSummary rating={card.rating} recentlyBooked={card.recentlyBooked} />
            {subjectLines.length > 0 ? (
              <p className="flex items-start gap-1.5 text-sm font-medium break-words" data-testid="card-subjects">
                <GraduationCapIcon className="mt-0.5 size-4 shrink-0 text-primary" aria-hidden />
                <span>{subjectLines.map((line) => (line.levels ? `${line.name}, ${line.levels}` : line.name)).join(" · ")}</span>
              </p>
            ) : (card.subjects ?? []).length > 0 ? (
              <p className="flex items-start gap-1.5 text-sm font-medium break-words" data-testid="card-subjects">
                <GraduationCapIcon className="mt-0.5 size-4 shrink-0 text-primary" aria-hidden />
                <span>{(card.subjects ?? []).join(" · ")}</span>
              </p>
            ) : null}
            {kinds.length > 0 ? (
              <ul className="flex flex-col gap-1" aria-label={t("card.services")}>
                {kinds.map((kind) => (
                  <li key={kind}>
                    <ServiceKindLabel kind={kind} />
                  </li>
                ))}
              </ul>
            ) : legacy.length > 0 ? (
              <p className="text-sm text-muted-foreground">{legacy.join(" · ")}</p>
            ) : null}
            {areas.length > 0 ? (
              <p className="flex items-start gap-1.5 text-sm text-muted-foreground break-words">
                <MapPinIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
                <span>{areas.join(" · ")}</span>
              </p>
            ) : null}
            {languages.length > 0 ? <p className="text-sm text-muted-foreground">{languages.join(" · ")}</p> : null}
            {availability ? (
              <p className="flex items-start gap-1.5 text-sm text-muted-foreground">
                <CalendarCheckIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
                <span>{availability}</span>
              </p>
            ) : null}
          </div>
        </div>

        <div className="flex flex-col gap-3 sm:w-56 sm:shrink-0 sm:items-end sm:text-end">
          <div className="flex items-start justify-between gap-3 sm:flex-col sm:items-end">
            <div>
              <p className="font-semibold" data-testid="card-price">
                {startingText ?? rate ?? t("rate.notGiven")}
              </p>
              {card.yearsExperience !== undefined ? <p className="text-sm text-muted-foreground">{t("years", { years: card.yearsExperience })}</p> : null}
            </div>
            {card.tutorId ? <SaveTutorButton tutorId={card.tutorId} name={name} saved={card.saved} /> : null}
          </div>
          <div className="flex flex-wrap gap-2 sm:justify-end">
            <Button asChild className="min-h-11">
              <Link href={`/tutor-directory/${card.tutorId}`}>{t("card.choose")}</Link>
            </Button>
            {card.tutorId ? <MessageTutorButton tutorId={card.tutorId} subjects={card.subjects ?? []} acceptingLearners={card.acceptingLearners} className="min-h-11" /> : null}
          </div>
        </div>
      </CardContent>
    </Card>
  );
}
