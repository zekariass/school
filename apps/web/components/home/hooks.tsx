"use client";

import { ClockIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useWhen } from "@/components/lessons/hooks";
import { ToneBadge, useProblemText } from "@/components/tutors/shared";
import { homeProblemOf, knownAgeBand, knownReason, knownStatus, statusTone } from "@/lib/home/rules";
import type { HomeTime } from "@/lib/home/types";

/**
 * The words of a refusal. A 404 is one sentence ("not available": the API never says why and neither does the page), a 503 for a
 * missing address key says the address cannot be shared yet, and everything else is the API's own sentence (with the wait on a 429).
 */
export function useHomeProblemText(): (error: unknown, fallback: string) => string {
  const t = useTranslations("home.problem");
  const problemText = useProblemText();
  return (error, fallback) => {
    const kind = homeProblemOf(error);
    if (kind === "notAvailable") return t("notAvailable");
    if (kind === "keyMissing") return t("keyMissing");
    return problemText(error, fallback);
  };
}

/** The chip of a request's state: the colour follows the tone, the meaning is always in the words. */
export function HomeStatusChip({ status }: { status: string | undefined }) {
  const t = useTranslations("home.status");
  const known = knownStatus(status);
  return (
    <ToneBadge tone={statusTone(known)} testId="home-status">
      {t(known)}
    </ToneBadge>
  );
}

/** The reason a request ended, as words (a code the app does not know is "another reason"). */
export function useReasonText(): (code: string | undefined) => string {
  const t = useTranslations("home.reasons");
  return (code) => t(knownReason(code));
}

export function useAgeBandText(): (band: string | undefined) => string {
  const t = useTranslations("home.ageBand");
  return (band) => t(knownAgeBand(band));
}

/**
 * A list of lesson times in the person's own zone and calendar, with the zone named once under the list (a time is never
 * ambiguous). Used for the preferred, the proposed and the agreed times.
 */
export function TimesList({ times, testId, label }: { times: readonly HomeTime[]; testId: string; label: string }) {
  const t = useTranslations("home.times");
  const when = useWhen();
  const first = times[0]?.startsAt;
  if (times.length === 0) return null;
  return (
    <div className="flex flex-col gap-1">
      <p className="text-sm font-semibold">{label}</p>
      <ul className="flex flex-col gap-1" data-testid={testId}>
        {times.map((time) => (
          <li key={`${time.startsAt}-${time.durationMinutes}`} className="flex items-start gap-2 text-sm">
            <ClockIcon className="mt-0.5 size-4 shrink-0 text-primary" aria-hidden />
            <span>
              {when.range(time.startsAt, time.endsAt)} <span className="text-muted-foreground">· {t("minutes", { minutes: time.durationMinutes ?? 0 })}</span>
            </span>
          </li>
        ))}
      </ul>
      <p className="text-xs text-muted-foreground">{t("yourZone", { zone: when.zoneName(first) })}</p>
    </div>
  );
}
