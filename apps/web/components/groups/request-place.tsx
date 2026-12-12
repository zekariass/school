"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeftIcon, BabyIcon, CalendarClockIcon, ImageIcon, InfoIcon, PlusIcon, UserRoundIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { LearnerChoice } from "@/components/lessons/confirm-view";
import { useWhen } from "@/components/lessons/hooks";
import { MediaImage } from "@/components/media/media-image";
import { NothingHere } from "@/components/moderation/nothing-here";
import { PageHeader } from "@/components/school/page-header";
import { LearnerDialog } from "@/components/tutoring/learner-dialog";
import { useProblemText, useTutorMutation } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Link, useRouter } from "@/i18n/navigation";
import { ApiRequestError } from "@/lib/api-error";
import { PLACES_HREF, placeHref, placeProblemOf, placeSendsBackToTimes, type PlaceProblem } from "@/lib/groups/places";
import { GROUP_COUNTED_READ, fetchGroupClass, gk, requestPlace } from "@/lib/groups/queries";
import { defaultEligibleId, groupClassHref, isFullTime, splitLearners, timeById } from "@/lib/groups/rules";
import type { GroupClass } from "@/lib/groups/types";
import { LEARNERS_GC_MS, OWN_STALE_MS, createLearner, fetchLearners, tgk } from "@/lib/tutoring/queries";
import { AreaLine, HomeNote, HomePriceLine } from "./home-parts";
import { useRhythm, ZoneNote } from "./parts";

/** The state the page starts in. Only tests pass it: it shows the states that otherwise need a click (a refused request). */
export interface RequestInitial {
  problem?: PlaceProblem;
  requestError?: unknown;
}

/**
 * The page that asks for a place in a HOME weekly time (the same address as the enrolment of an online class: two ids, nothing else). The
 * class, the area (never a venue: the tutor shares it once they accept), the learner picker (only learners the class takes by age, as
 * for any class), the chosen weekly time with "Change" and the sentence that **nothing is paid or held**: "Send request" asks, the tutor
 * accepts or declines, and the family is told. No payment step, no family notice, no total. A repeat of the same request keeps its
 * `Idempotency-Key`; a refusal renews it.
 */
export function RequestPlace({ classId, sectionId, initial }: { classId: string; sectionId: string; initial?: RequestInitial }) {
  const t = useTranslations("groupClasses.home.request");
  const problemText = useProblemText();
  const router = useRouter();
  const queryClient = useQueryClient();
  const query = useQuery({ queryKey: gk.detail(classId), queryFn: () => fetchGroupClass(classId), ...GROUP_COUNTED_READ });
  const learners = useQuery({ queryKey: tgk.learners, queryFn: fetchLearners, gcTime: LEARNERS_GC_MS, staleTime: OWN_STALE_MS, refetchOnWindowFocus: false, retry: false });
  const [pickedId, setPickedId] = useState<string | null>(null);
  const [adding, setAdding] = useState(false);
  const [problem, setProblem] = useState<PlaceProblem | null>(initial?.problem ?? null);
  const data = query.data;
  const split = splitLearners(learners.data?.items ?? [], data?.ageGroups);
  const chosenId = pickedId && split.eligible.some((l) => l.id === pickedId) ? pickedId : defaultEligibleId(split.eligible);
  const chosen = split.eligible.find((l) => l.id === chosenId);
  const time = timeById(data?.weeklyTimes, sectionId);
  const body = { learnerId: chosenId, sectionId };

  const send = useTutorMutation(
    (vars: typeof body, key) => requestPlace(vars, key),
    (requested) => {
      router.push(placeHref(requested.id ?? ""));
    },
  );
  const requestError = initial?.requestError ?? (send.isError ? send.error : undefined);
  const submit = () => {
    setProblem(null);
    send.mutate(body, {
      onError: (error) => {
        const kind = placeProblemOf(error);
        setProblem(kind);
        if (placeSendsBackToTimes(kind)) void queryClient.invalidateQueries({ queryKey: gk.detail(classId) });
      },
    });
  };

  if (query.error instanceof ApiRequestError && query.error.status === 404) return <NothingHere />;
  const backHref = groupClassHref(classId);
  const blocked: "gone" | "full" | null = data && (!time || !time.id) ? "gone" : time && isFullTime(time) ? "full" : null;
  const canSend = !!chosenId && !blocked && !send.isPending && !send.isSuccess && !!time;

  return (
    <div className="mx-auto flex w-full max-w-2xl flex-col gap-6" data-testid="group-request">
      <Button asChild variant="ghost" className="min-h-11 self-start">
        <Link href={backHref}>
          <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
          {t("back")}
        </Link>
      </Button>
      <PageHeader icon={CalendarClockIcon} title={t("title")} description={t("subtitle")} />
      {query.isPending ? <LoadingRows rows={3} /> : null}
      {query.isError ? <ErrorNotice message={problemText(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} /> : null}
      {data ? <ClassHeader data={data} /> : null}

      {blocked ? (
        <p role="status" className="flex items-start gap-2 rounded-2xl bg-muted p-4 text-sm" data-testid={`request-blocked-${blocked}`}>
          <InfoIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
          <span>
            {t(`blocked.${blocked}`)}{" "}
            <Link href={backHref} className="font-semibold text-primary underline-offset-4 hover:underline">
              {t("chooseAnother")}
            </Link>
          </span>
        </p>
      ) : null}

      <section aria-labelledby="request-learner" className="flex flex-col gap-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2 id="request-learner" className="text-lg font-semibold">
            {t("learner")}
          </h2>
          {data && split.eligible.length > 0 && data.ageGroups?.every((g) => g !== "ADULT") ? (
            <Button type="button" variant="outline" className="min-h-11" onClick={() => setAdding(true)} data-testid="request-add-child">
              <PlusIcon aria-hidden />
              {t("addChild")}
            </Button>
          ) : null}
        </div>
        {learners.isPending ? <LoadingRows rows={2} /> : null}
        {learners.isError ? <ErrorNotice message={problemText(learners.error, t("learnersFailed"))} onRetry={() => void learners.refetch()} /> : null}
        {data && learners.data && split.eligible.length === 0 ? <NoEligible adultsClass={data.ageGroups?.includes("ADULT") === true} onAddChild={() => setAdding(true)} /> : null}
        {split.eligible.length > 0 ? (
          <fieldset className="flex flex-col gap-2">
            <legend className="sr-only">{t("learner")}</legend>
            {split.eligible.map((learner) => (
              <LearnerChoice key={learner.id} learner={learner} name="place-learner" checked={learner.id === chosenId} onChoose={() => setPickedId(learner.id ?? null)} />
            ))}
          </fieldset>
        ) : null}
        {split.ineligible.length > 0 ? (
          <ul className="flex flex-col gap-1 text-sm text-muted-foreground" data-testid="request-mismatch">
            {split.ineligible.map(({ learner, reason }) => (
              <li key={learner.id} className="flex items-start gap-2 rounded-xl bg-muted/60 p-3">
                <InfoIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
                <span>{t(`mismatch.${reason}`, { name: learner.firstName ?? "" })}</span>
              </li>
            ))}
          </ul>
        ) : null}
        {chosen?.minor ? (
          <p className="flex items-start gap-2 rounded-2xl bg-muted p-3 text-sm" data-testid="request-minor">
            <InfoIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
            {t("minorNote", { name: chosen.firstName ?? "" })}
          </p>
        ) : null}
      </section>

      {time && data ? <ScheduleCard data={data} time={time} backHref={backHref} /> : null}

      <HomeNote />

      {requestError !== undefined ? (
        <div role="alert" className="flex flex-col gap-2 rounded-2xl bg-destructive/10 p-4 text-sm text-destructive" data-testid={`request-problem-${problem ?? "other"}`}>
          <p className="font-medium">{problemText(requestError, t("sendFailed"))}</p>
          {problem === "alreadyRequested" ? (
            <Link href={PLACES_HREF} className="font-semibold underline underline-offset-4" data-testid="request-existing">
              {t("existingAction")}
            </Link>
          ) : null}
          {problem && placeSendsBackToTimes(problem) ? (
            <Link href={backHref} className="font-semibold underline underline-offset-4">
              {problem === "sectionFull" ? t("fullAction") : t("chooseAnother")}
            </Link>
          ) : null}
        </div>
      ) : null}

      <div className="flex flex-col gap-2">
        <Button type="button" className="min-h-12 w-full sm:w-auto sm:self-end" disabled={!canSend} onClick={submit} data-testid="request-send">
          {send.isPending ? t("sending") : t("send")}
        </Button>
        <p className="text-sm text-muted-foreground sm:text-end">{t("sendNote")}</p>
      </div>

      {adding ? <LearnerDialog onClose={() => setAdding(false)} /> : null}
    </div>
  );
}

function ClassHeader({ data }: { data: GroupClass }) {
  const t = useTranslations("groupClasses.home.request");
  return (
    <section aria-label={t("theClass")} className="flex items-center gap-4" data-testid="request-class">
      <div className="aspect-video w-28 shrink-0 overflow-hidden rounded-xl bg-muted">
        <MediaImage
          mediaId={data.imageMediaId}
          variant="THUMB"
          alt={t("imageAlt", { title: data.title ?? "" })}
          width={224}
          height={126}
          className="size-full object-cover"
          fallback={
            <span className="grid size-full place-items-center">
              <ImageIcon className="size-6 text-muted-foreground" aria-hidden />
            </span>
          }
        />
      </div>
      <div className="flex min-w-0 flex-col gap-1">
        <h2 className="text-lg font-bold break-words">{data.title}</h2>
        {data.tutor?.displayName ? <p className="text-sm text-muted-foreground">{t("with", { tutor: data.tutor.displayName })}</p> : null}
        <AreaLine area={data.area} />
        <HomePriceLine pricePerSessionMinor={data.pricePerSessionMinor} currencyCode={data.currencyCode} />
      </div>
    </section>
  );
}

function NoEligible({ adultsClass, onAddChild }: { adultsClass: boolean; onAddChild: () => void }) {
  const t = useTranslations("groupClasses.home.request");
  const problemText = useProblemText();
  const client = useQueryClient();
  const self = useTutorMutation(
    (_: void, key) => createLearner({ kind: "SELF" }, key),
    async () => {
      await client.invalidateQueries({ queryKey: tgk.learners });
    },
  );
  return (
    <div role="status" className="flex flex-col items-start gap-3 rounded-2xl border border-dashed bg-card/50 p-5" data-testid="request-no-eligible">
      <span aria-hidden className="grid size-12 place-items-center rounded-2xl bg-accent">
        {adultsClass ? <UserRoundIcon className="size-6 text-primary" /> : <BabyIcon className="size-6 text-primary" />}
      </span>
      <p className="text-muted-foreground">{adultsClass ? t("noEligibleAdults") : t("noEligibleChildren")}</p>
      {adultsClass ? (
        <>
          <Button type="button" className="min-h-11" disabled={self.isPending} onClick={() => self.mutate()} data-testid="request-add-self">
            <PlusIcon aria-hidden />
            {t("addSelf")}
          </Button>
          {self.isError ? (
            <p role="alert" className="text-sm font-medium text-destructive">
              {problemText(self.error, t("addSelfFailed"))}
            </p>
          ) : null}
        </>
      ) : (
        <Button type="button" className="min-h-11" onClick={onAddChild}>
          <PlusIcon aria-hidden />
          {t("addChild")}
        </Button>
      )}
    </div>
  );
}

/** The chosen weekly time and Change (back to the times): the rhythm, the first class, how many sessions; no total. */
function ScheduleCard({ data, time, backHref }: { data: GroupClass; time: NonNullable<ReturnType<typeof timeById>>; backHref: string }) {
  const t = useTranslations("groupClasses.home.request");
  const rhythm = useRhythm();
  const when = useWhen();
  return (
    <Card>
      <CardHeader>
        <CardTitle className="flex items-center justify-between gap-2 text-lg">
          {t("schedule")}
          <Button asChild variant="outline" size="sm" className="min-h-11">
            <Link href={backHref}>{t("change")}</Link>
          </Button>
        </CardTitle>
      </CardHeader>
      <CardContent className="flex flex-col gap-2" data-testid="request-schedule">
        <p className="text-base font-semibold" data-testid="request-when">
          {rhythm.line(time, data.sessionMinutes)}
        </p>
        {time.firstSessionAt ? <p className="text-sm font-medium text-success">{t("firstClass", { date: when.day(time.firstSessionAt) })}</p> : null}
        <p className="text-sm text-muted-foreground">{t("sessions", { count: time.sessionCount ?? 0 })}</p>
        <ZoneNote at={time.firstSessionAt} classZone={time.timeZone} />
      </CardContent>
    </Card>
  );
}
