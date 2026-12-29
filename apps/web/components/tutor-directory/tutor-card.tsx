"use client";

import { useLocale, useTranslations } from "next-intl";
import { RatingSummary } from "@/components/reviews/public-reviews";
import { SaveTutorButton } from "@/components/tutoring/save-button";
import { ServiceKindLabel, useStartingPriceText } from "@/components/tutoring/service-kind";
import { Link } from "@/i18n/navigation";
import type { DirectoryCard } from "@/lib/tutor-directory/types";
import { cardKinds, subjectWithLevels } from "@/lib/tutoring/services";
import { TutorPhoto, VerifiedBadge } from "./profile-view";
import { useRateText } from "./rate-text";

/** Tutors as rows of one rounded panel, separated by hairlines: the search results and the saved tutors. */
export function TutorRows({ cards, headingLevel }: { cards: readonly DirectoryCard[]; headingLevel?: "h2" | "h3" }) {
  return (
    <ul className="divide-y overflow-hidden rounded-xl border bg-card" data-testid="tutor-rows">
      {cards.map((card) => (
        <li key={card.tutorId}>
          <TutorCard card={card} {...(headingLevel ? { headingLevel } : {})} />
        </li>
      ))}
    </ul>
  );
}

/**
 * One search result or saved tutor as a row, with only what the card of the API holds: photo, name and VERIFIED mark (only
 * when the API says so), the subjects, then the starting price (the lowest of the tutor's active services with its lesson
 * length), experience and kinds of lesson. A rating and a "recently booked" count appear only when the API sends them
 * (reviews on and the platform's minimums met): never a zero, and the order of the results never reads them. The whole row
 * opens the tutor (the name's link covers it, and its address holds the tutor id only); the heart stays on top of it. The
 * headline, places, languages, free days and "Message tutor" are on the profile. The listing's last change (`activeWeek`)
 * is not shown: it only matters to the order, and the API does the ordering.
 */
export function TutorCard({ card, headingLevel: Heading = "h2" }: { card: DirectoryCard; /** The tutor's name is a heading one level under the list's own heading ("h3" under the results' "h2"). */ headingLevel?: "h2" | "h3" }) {
  const t = useTranslations("tutorDirectory");
  const locale = useLocale();
  const startingText = useStartingPriceText()(card.startingPrice);
  const rate = useRateText()(card.rate);
  const kinds = cardKinds(card.services);
  const subjectLines = (card.subjectLevels ?? []).map((subject) => subjectWithLevels(subject, locale, (from, to) => t("profile.levelRange", { from, to }))).filter((line) => line.name);
  const subjects = subjectLines.length > 0 ? subjectLines.map((line) => (line.levels ? `${line.name}, ${line.levels}` : line.name)) : (card.subjects ?? []);
  const name = card.displayName ?? "";
  // Tutors who have not set up services yet still show what they stated about how they teach.
  const legacy = [card.teachesInPerson ? t("mode.IN_PERSON") : null, card.teachesOnline ? t("mode.ONLINE") : null].filter(Boolean);

  return (
    <div className="relative flex items-start gap-3 p-4 hover:bg-raised" data-testid="directory-card">
      <TutorPhoto mediaId={card.photoMediaId} name={name} size="row" />
      <div className="flex min-w-0 flex-1 flex-col gap-1">
        <div className="flex flex-wrap items-center gap-x-2">
          <Heading className="text-lg font-bold break-words">
            {/* The link's box is the whole row (`after:`), so the focus ring goes round the row too. */}
            <Link href={`/tutor-directory/${card.tutorId}`} className="outline-none after:absolute after:inset-0 focus-visible:after:ring-2 focus-visible:after:ring-ring focus-visible:after:ring-inset">
              {name}
            </Link>
          </Heading>
          {card.verified ? <VerifiedBadge /> : null}
        </div>
        {subjects.length > 0 ? (
          <p className="text-sm break-words text-muted-foreground" data-testid="card-subjects">
            {subjects.join(" · ")}
          </p>
        ) : null}
        <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-sm text-muted-foreground">
          <span className="font-semibold text-foreground" data-testid="card-price">
            {startingText ?? rate ?? t("rate.notGiven")}
          </span>
          {card.yearsExperience !== undefined ? <span>{t("years", { years: card.yearsExperience })}</span> : null}
          {kinds.length > 0 ? (
            <ul className="flex flex-wrap gap-x-3 gap-y-1" aria-label={t("card.services")}>
              {kinds.map((kind) => (
                <li key={kind}>
                  <ServiceKindLabel kind={kind} />
                </li>
              ))}
            </ul>
          ) : legacy.length > 0 ? (
            <span>{legacy.join(" · ")}</span>
          ) : null}
          {/* Only what the API sent: a missing "accepting" says nothing, and only a "no" is worth a word here. */}
          {card.acceptingLearners === false ? <span>{t("accepting.no")}</span> : null}
        </div>
        <RatingSummary rating={card.rating} recentlyBooked={card.recentlyBooked} />
      </div>
      {card.tutorId ? <SaveTutorButton tutorId={card.tutorId} name={name} saved={card.saved} className="relative z-10 shrink-0 items-end" /> : null}
    </div>
  );
}
