"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeftIcon, XCircleIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { useWhen } from "@/components/lessons/hooks";
import { LessonReasonDialog } from "@/components/lessons/reason-dialog";
import { NothingHere } from "@/components/moderation/nothing-here";
import { TutoringArea } from "@/components/tutoring/tutoring-area";
import { useProblemText, useTutorMutation } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { ApiRequestError } from "@/lib/api-error";
import { PLACES_HREF, familyReasons, knownPlaceReason, placeActions } from "@/lib/groups/places";
import { GROUPS_GC_MS, cancelPlace, fetchPlace, gk } from "@/lib/groups/queries";
import { groupClassHref } from "@/lib/groups/rules";
import type { GroupPlace } from "@/lib/groups/types";
import { AreaLine, HomeNote, HomePriceLine, PlaceChip } from "./home-parts";
import { SessionChip, useRhythm, ZoneNote } from "./parts";
import { VenueReveal } from "./venue-reveal";

/**
 * One place in a HOME class for the requesting adult (`/tutoring/group-places/{placeId}`, the id is the only thing in the address): the
 * class and the tutor, the child (first name), the weekly time and its sessions in the person's zone, the area, what the tutor said
 * about the price (informative: paid directly), the state and, while a request waits, the time the tutor must answer by. An accepted place
 * offers "Show the place" (the venue, on demand, never cached) while the time lives; a request or a place can be ended with a reason (no
 * penalty: nothing was paid). Everything is what the API sent; it decides every action again. Nothing shown is stored.
 */
export function PlaceDetail({ placeId, now: nowOverride }: { placeId: string; now?: number }) {
  return <TutoringArea>{() => <Detail placeId={placeId} {...(nowOverride !== undefined ? { now: nowOverride } : {})} />}</TutoringArea>;
}

function Detail({ placeId }: { placeId: string; now?: number }) {
  const t = useTranslations("groupClasses.home.place");
  const problemText = useProblemText();
  const query = useQuery({ queryKey: gk.place(placeId), queryFn: () => fetchPlace(placeId), gcTime: GROUPS_GC_MS, refetchOnWindowFocus: false, retry: false });
  if (query.error instanceof ApiRequestError && query.error.status === 404) return <NothingHere />;
  return (
    <div className="flex flex-col gap-6" data-testid="group-place">
      <Button asChild variant="ghost" className="min-h-11 self-start">
        <Link href={PLACES_HREF}>
          <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
          {t("back")}
        </Link>
      </Button>
      {query.isPending ? <LoadingRows rows={3} /> : null}
      {query.isError ? <ErrorNotice message={problemText(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
      {query.data ? <PlaceBody place={query.data} /> : null}
    </div>
  );
}

export function PlaceBody({ place }: { place: GroupPlace }) {
  const t = useTranslations("groupClasses.home.place");
  const when = useWhen();
  const rhythm = useRhythm();
  const [cancelling, setCancelling] = useState(false);
  const actions = placeActions(place);
  const sessions = [...(place.sessions ?? [])].sort((a, b) => (a.seq ?? 0) - (b.seq ?? 0));
  const first = sessions[0];
  const minutes = first?.startsAt && first.endsAt ? Math.round((Date.parse(first.endsAt) - Date.parse(first.startsAt)) / 60_000) : undefined;
  return (
    <>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <h1 className="text-2xl font-bold break-words" data-testid="place-title">
          {place.classTitle ?? t("title")}
        </h1>
        <PlaceChip status={place.status} />
      </div>
      <AreaLine area={place.area} />

      <dl className="grid gap-x-6 gap-y-3 rounded-3xl border bg-card p-5 text-sm sm:grid-cols-[11rem_1fr]" data-testid="place-summary">
        <dt className="text-muted-foreground">{t("tutor")}</dt>
        <dd className="font-semibold break-words">{place.tutor?.displayName}</dd>
        {place.learner?.firstName ? (
          <>
            <dt className="text-muted-foreground">{t("learner")}</dt>
            <dd className="font-semibold break-words">{place.learner.firstName}</dd>
          </>
        ) : null}
        {first?.startsAt ? (
          <>
            <dt className="text-muted-foreground">{t("weekly")}</dt>
            <dd>
              <p className="font-semibold">{rhythm.line({ firstSessionAt: first.startsAt }, minutes)}</p>
              <ZoneNote at={first.startsAt} classZone={place.timeZone} />
            </dd>
          </>
        ) : null}
        <dt className="text-muted-foreground">{t("price")}</dt>
        <dd>
          <HomePriceLine pricePerSessionMinor={place.pricePerSessionMinor} currencyCode={place.currencyCode} />
        </dd>
        {place.status === "REQUESTED" && place.answerBy ? (
          <>
            <dt className="text-muted-foreground">{t("answerBy")}</dt>
            <dd data-testid="place-answer-by">
              {when.day(place.answerBy)}, {when.clock(place.answerBy)}
            </dd>
          </>
        ) : null}
      </dl>

      {place.status === "REQUESTED" ? (
        <p role="status" className="rounded-2xl bg-muted p-4 text-sm" data-testid="place-waiting">
          {t("waiting")}
        </p>
      ) : null}
      {place.status === "ACCEPTED" ? (
        <p role="status" className="rounded-2xl bg-muted p-4 text-sm" data-testid="place-accepted">
          {t("accepted")}
        </p>
      ) : null}
      {place.closure ? <Closure place={place} /> : null}

      {actions.venue && place.id ? <VenueReveal target={{ kind: "family", placeId: place.id }} /> : null}

      {sessions.length > 0 ? (
        <section aria-labelledby="place-sessions" className="flex flex-col gap-3">
          <h2 id="place-sessions" className="text-lg font-semibold">
            {t("sessions")}
          </h2>
          <ol className="flex flex-col gap-2" data-testid="place-sessions">
            {sessions.map((session) => (
              <li key={session.id} className="flex flex-wrap items-center justify-between gap-2 rounded-2xl border bg-card p-4" data-testid="place-session">
                <div>
                  <p className="font-semibold">{t("sessionNumber", { number: session.seq ?? 0 })}</p>
                  <p className="text-sm text-muted-foreground">{when.range(session.startsAt, session.endsAt)}</p>
                </div>
                <SessionChip status={session.status} />
              </li>
            ))}
          </ol>
        </section>
      ) : null}

      <HomeNote />

      <div className="flex flex-wrap gap-2">
        {place.classId ? (
          <Button asChild variant="outline" className="min-h-11">
            <Link href={groupClassHref(place.classId)}>{t("viewClass")}</Link>
          </Button>
        ) : null}
        {actions.cancel ? (
          <Button type="button" variant="outline" className="min-h-11" onClick={() => setCancelling(true)} data-testid="place-cancel">
            <XCircleIcon aria-hidden />
            {place.status === "REQUESTED" ? t("withdraw") : t("cancel")}
          </Button>
        ) : null}
      </div>
      {cancelling && place.id ? <CancelPlaceDialog place={place} onClose={() => setCancelling(false)} /> : null}
    </>
  );
}

/** Why a place ended and who ended it (a code and a role: never words of the other side). */
function Closure({ place }: { place: GroupPlace }) {
  const t = useTranslations("groupClasses.home.place");
  const tr = useTranslations("groupClasses.home.reasons");
  const c = place.closure;
  const by = (["FAMILY", "TUTOR", "PLATFORM", "SYSTEM"] as const).find((role) => role === c?.byRole);
  return (
    <section className="flex flex-col gap-1 rounded-3xl border bg-card p-5 text-sm" data-testid="place-closure">
      <h2 className="text-lg font-semibold">{t("closureTitle")}</h2>
      <p>{by ? t(`closedBy.${by}`) : t("closedByUnknown")}</p>
      {c?.reasonCode ? <p className="text-muted-foreground">{tr(knownPlaceReason(c.reasonCode))}</p> : null}
      <p className="text-muted-foreground">{t("nothingPaid")}</p>
    </section>
  );
}

function CancelPlaceDialog({ place, onClose }: { place: GroupPlace; onClose: () => void }) {
  const t = useTranslations("groupClasses.home.cancel");
  const tr = useTranslations("groupClasses.home.reasons");
  const problemText = useProblemText();
  const client = useQueryClient();
  const cancel = useTutorMutation(
    async (reason: Parameters<typeof cancelPlace>[1]) => cancelPlace(place.id ?? "", reason),
    async () => {
      await client.invalidateQueries({ queryKey: gk.placesRoot });
      await client.invalidateQueries({ queryKey: gk.place(place.id ?? "") });
      onClose();
    },
  );
  return (
    <LessonReasonDialog
      title={place.status === "REQUESTED" ? t("withdrawTitle") : t("title")}
      description={t("body")}
      confirmLabel={place.status === "REQUESTED" ? t("withdrawConfirm") : t("confirm")}
      reasonLabel={t("reason")}
      codes={familyReasons()}
      codeText={(code) => tr(code)}
      pending={cancel.isPending}
      error={cancel.isError ? problemText(cancel.error, t("failed")) : null}
      onSubmit={(code) => cancel.mutate(code)}
      onClose={() => {
        cancel.reset();
        onClose();
      }}
    />
  );
}
