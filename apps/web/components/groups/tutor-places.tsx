"use client";

import { useQueryClient } from "@tanstack/react-query";
import { CheckIcon, UserMinusIcon, UsersIcon, XIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useWhen } from "@/components/lessons/hooks";
import { LessonReasonDialog } from "@/components/lessons/reason-dialog";
import { useProblemText, useTutorMutation } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { placeCounts, rosterActions, tutorReasons } from "@/lib/groups/places";
import { acceptPlace, declinePlace, gk, removePlace } from "@/lib/groups/queries";
import { knownAgeBand } from "@/lib/groups/rules";
import type { PlaceReason, RosterPlace } from "@/lib/groups/types";
import { PlaceChip } from "./home-parts";

type Ending = { kind: "decline" | "remove"; entry: RosterPlace } | null;

/**
 * The requests and places of a HOME weekly time for its tutor. **A row is a first name, an age band and a grade, and the state**: never the
 * adult, a contact, the family's area or an address. A request waits for the tutor's answer (accept: a seat, decline: a reason from the
 * tutor's closed list); an accepted place can be removed with a reason. A request nobody answers ends by itself at the time shown. The API
 * decides again (the time may be full, the learner busy) and its refusals are shown in its own words.
 */
export function TutorPlaces({ places, maxLearners }: { places: readonly RosterPlace[]; maxLearners: number | undefined }) {
  const t = useTranslations("groupClasses.home.tutor");
  const tb = useTranslations("lessons.ageBand");
  const tr = useTranslations("groupClasses.home.tutor.reasons");
  const when = useWhen();
  const problemText = useProblemText();
  const client = useQueryClient();
  const [ending, setEnding] = useState<Ending>(null);
  const counts = placeCounts(places);
  const refresh = () => client.invalidateQueries({ queryKey: gk.root });
  const accept = useTutorMutation(async (placeId: string) => acceptPlace(placeId), refresh);
  const end = useTutorMutation(
    async (vars: { kind: "decline" | "remove"; placeId: string; reason: PlaceReason }) => (vars.kind === "decline" ? declinePlace(vars.placeId, vars.reason) : removePlace(vars.placeId, vars.reason)),
    async () => {
      await refresh();
      setEnding(null);
    },
  );
  return (
    <section aria-labelledby="tutor-places" className="flex flex-col gap-3" data-testid="tutor-places">
      <h2 id="tutor-places" className="flex items-center gap-2 text-lg font-semibold">
        <UsersIcon className="size-5 text-primary" aria-hidden />
        {t("title")}
      </h2>
      <p className="text-sm text-muted-foreground" data-testid="places-counts">
        {t("counts", { waiting: counts.waiting, accepted: counts.accepted, max: maxLearners ?? 0 })}
      </p>
      {places.length === 0 ? (
        <p role="status" className="rounded-2xl bg-muted p-4 text-sm" data-testid="places-empty">
          {t("empty")}
        </p>
      ) : (
        <ul className="flex flex-col gap-2">
          {places.map((entry) => {
            const actions = rosterActions(entry);
            return (
              <li key={entry.placeId} className="flex flex-col gap-2 rounded-2xl border bg-card p-4" data-testid="place-row" data-status={entry.status}>
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="min-w-0">
                    <p className="font-semibold break-words">{entry.firstName}</p>
                    <p className="text-sm text-muted-foreground">{[tb(knownAgeBand(entry.ageBand)), entry.gradeLabel].filter(Boolean).join(" · ")}</p>
                    {entry.status === "REQUESTED" && entry.answerBy ? (
                      <p className="text-sm text-muted-foreground" data-testid="place-answer-by">
                        {t("answerBy", { when: `${when.day(entry.answerBy)}, ${when.clock(entry.answerBy)}` })}
                      </p>
                    ) : null}
                  </div>
                  <PlaceChip status={entry.status} />
                </div>
                <div className="flex flex-wrap gap-2">
                  {actions.accept ? (
                    <Button type="button" className="min-h-11" disabled={accept.isPending} onClick={() => accept.mutate(entry.placeId ?? "")} data-testid="place-accept">
                      <CheckIcon aria-hidden />
                      {t("accept")}
                    </Button>
                  ) : null}
                  {actions.decline ? (
                    <Button type="button" variant="outline" className="min-h-11" onClick={() => setEnding({ kind: "decline", entry })} data-testid="place-decline">
                      <XIcon aria-hidden />
                      {t("decline")}
                    </Button>
                  ) : null}
                  {actions.remove ? (
                    <Button type="button" variant="outline" className="min-h-11" onClick={() => setEnding({ kind: "remove", entry })} data-testid="place-remove">
                      <UserMinusIcon aria-hidden />
                      {t("remove")}
                    </Button>
                  ) : null}
                </div>
              </li>
            );
          })}
        </ul>
      )}
      {accept.isError ? (
        <p role="alert" className="text-sm font-medium text-destructive" data-testid="place-accept-problem">
          {problemText(accept.error, t("acceptFailed"))}
        </p>
      ) : null}
      {ending ? (
        <LessonReasonDialog
          title={t(`${ending.kind}Dialog.title`)}
          description={t(`${ending.kind}Dialog.body`)}
          confirmLabel={t(`${ending.kind}Dialog.confirm`)}
          reasonLabel={t("reason")}
          codes={tutorReasons()}
          codeText={(code) => tr(code)}
          pending={end.isPending}
          error={end.isError ? problemText(end.error, t("endFailed")) : null}
          onSubmit={(reason) => end.mutate({ kind: ending.kind, placeId: ending.entry.placeId ?? "", reason })}
          onClose={() => {
            end.reset();
            setEnding(null);
          }}
        />
      ) : null}
    </section>
  );
}
