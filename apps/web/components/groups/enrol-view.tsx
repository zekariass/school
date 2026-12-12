"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeftIcon, BabyIcon, CalendarClockIcon, ImageIcon, InfoIcon, PlusIcon, UserRoundIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { FamilyNoticeStep } from "@/components/lessons/family-notice";
import { LearnerChoice } from "@/components/lessons/confirm-view";
import { useAmount, useWhen } from "@/components/lessons/hooks";
import { MediaImage } from "@/components/media/media-image";
import { NothingHere } from "@/components/moderation/nothing-here";
import { PageHeader } from "@/components/school/page-header";
import { LearnerDialog } from "@/components/tutoring/learner-dialog";
import { TutoringArea } from "@/components/tutoring/tutoring-area";
import { useProblemText, useTutorMutation } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Link, useRouter } from "@/i18n/navigation";
import { ApiRequestError } from "@/lib/api-error";
import { GROUPS_GC_MS, GROUP_COUNTED_READ, fetchEnrolments, fetchGroupClass, gk, holdEnrolment } from "@/lib/groups/queries";
import { ENROLMENTS_HREF, defaultEligibleId, enrolmentHref, enrolmentInSection, groupClassHref, groupHoldProblemOf, groupSendsBackToTimes, isFullTime, shownPrice, splitLearners, timeById, type GroupHoldProblem } from "@/lib/groups/rules";
import type { GroupClass } from "@/lib/groups/types";
import { LEARNERS_GC_MS, OWN_STALE_MS, createLearner, fetchLearners, tgk } from "@/lib/tutoring/queries";
import { usePriceLines, useRhythm, ZoneNote } from "./parts";
import { RequestPlace } from "./request-place";

/** The state the page starts in. Only tests pass it: it shows the states that otherwise need a click (a refused hold, the notice). */
export interface EnrolInitial {
  noticeNeeded?: boolean;
  problem?: GroupHoldProblem;
  holdError?: unknown;
}

/**
 * The confirm page of an enrolment (`/tutoring/group-classes/{classId}/enrol?section={sectionId}`: two ids, nothing else): the
 * class, the learner picker (only learners the class takes by age: a children's class takes children, an adult class adults;
 * "Add a child" for the first), the chosen weekly time with "Change", the number of classes and the total (the whole time is paid
 * at once, D61), the family notice when the API asks for it and "Next", which holds a place (`POST /tutoring/group-enrolments`)
 * and opens the enrolment's page, where the family pays. Never claims anything is paid.
 */
export function EnrolView({ link, initial }: { link: { classId: string; sectionId: string } | null; initial?: EnrolInitial }) {
  return <TutoringArea>{() => (link ? <EnrolOrRequest classId={link.classId} sectionId={link.sectionId} {...(initial ? { initial } : {})} /> : <NothingHere />)}</TutoringArea>;
}

/**
 * The same address serves both kinds of class: an online class is held and paid (`Enrol`), a class at a place (M47d) is **requested**
 * (`RequestPlace`: nothing is paid or held). The class is asked once (the same query both read).
 */
function EnrolOrRequest({ classId, sectionId, initial }: { classId: string; sectionId: string; initial?: EnrolInitial }) {
  const query = useQuery({ queryKey: gk.detail(classId), queryFn: () => fetchGroupClass(classId), ...GROUP_COUNTED_READ });
  if (query.data?.deliveryMode === "HOME") return <RequestPlace classId={classId} sectionId={sectionId} />;
  return <Enrol classId={classId} sectionId={sectionId} {...(initial ? { initial } : {})} />;
}

function Enrol({ classId, sectionId, initial }: { classId: string; sectionId: string; initial?: EnrolInitial }) {
  const t = useTranslations("groupClasses.enrol");
  const problemText = useProblemText();
  const router = useRouter();
  const queryClient = useQueryClient();
  const query = useQuery({ queryKey: gk.detail(classId), queryFn: () => fetchGroupClass(classId), ...GROUP_COUNTED_READ });
  const learners = useQuery({ queryKey: tgk.learners, queryFn: fetchLearners, gcTime: LEARNERS_GC_MS, staleTime: OWN_STALE_MS, refetchOnWindowFocus: false, retry: false });
  const [pickedId, setPickedId] = useState<string | null>(null);
  const [adding, setAdding] = useState(false);
  const [noticeNeeded, setNoticeNeeded] = useState(initial?.noticeNeeded ?? false);
  const [problem, setProblem] = useState<GroupHoldProblem | null>(initial?.problem ?? null);

  // Only when the hold was refused because the learner already has a place here: find that enrolment to link to it.
  const alreadyEnrolled = problem === "alreadyEnrolled";
  const mine = useQuery({ queryKey: gk.existing(sectionId), queryFn: () => fetchEnrolments("UPCOMING", undefined, 50), enabled: alreadyEnrolled, gcTime: GROUPS_GC_MS, staleTime: 0, refetchOnWindowFocus: false, retry: false });
  const existing = enrolmentInSection(mine.data?.items, sectionId);
  const data = query.data;
  const split = splitLearners(learners.data?.items ?? [], data?.ageGroups);
  const chosenId = pickedId && split.eligible.some((l) => l.id === pickedId) ? pickedId : defaultEligibleId(split.eligible);
  const chosen = split.eligible.find((l) => l.id === chosenId);
  const time = timeById(data?.weeklyTimes, sectionId);

  const body = { learnerId: chosenId, sectionId };
  // The hold keeps its `Idempotency-Key` only while the same request is retried after a lost answer; a refusal (the notice, a
  // full time) renews it, so asking again after the notice is a new request.
  const hold = useTutorMutation(
    (vars: typeof body, key) => holdEnrolment(vars, key),
    (held) => {
      router.push(enrolmentHref(held.id ?? ""));
    },
  );
  const holdError = initial?.holdError ?? (hold.isError ? hold.error : undefined);
  const send = () => {
    setProblem(null);
    setNoticeNeeded(false);
    hold.mutate(body, {
      onError: (error) => {
        const kind = groupHoldProblemOf(error);
        setProblem(kind);
        if (kind === "notice") setNoticeNeeded(true);
        if (groupSendsBackToTimes(kind)) void queryClient.invalidateQueries({ queryKey: gk.detail(classId) });
      },
    });
  };

  if (query.error instanceof ApiRequestError && query.error.status === 404) return <NothingHere />;
  const backHref = groupClassHref(classId);
  const blocked: "gone" | "full" | null = data && (!time || !time.id) ? "gone" : time && isFullTime(time) ? "full" : null;
  // After a hold the page is on its way to the pay step: a second press would ask for a second hold.
  const canNext = !!chosenId && !blocked && !hold.isPending && !hold.isSuccess && !!time && !noticeNeeded;

  return (
    <div className="mx-auto flex w-full max-w-2xl flex-col gap-6" data-testid="group-enrol">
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
        <p role="status" className="flex items-start gap-2 rounded-2xl bg-muted p-4 text-sm" data-testid={`enrol-blocked-${blocked}`}>
          <InfoIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
          <span>
            {t(`blocked.${blocked}`)}{" "}
            <Link href={backHref} className="font-semibold text-primary underline-offset-4 hover:underline">
              {t("chooseAnother")}
            </Link>
          </span>
        </p>
      ) : null}

      <section aria-labelledby="enrol-learner" className="flex flex-col gap-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2 id="enrol-learner" className="text-lg font-semibold">
            {t("learner")}
          </h2>
          {data && split.eligible.length > 0 && data.ageGroups?.every((g) => g !== "ADULT") ? (
            <Button type="button" variant="outline" className="min-h-11" onClick={() => setAdding(true)} data-testid="enrol-add-child">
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
              <LearnerChoice key={learner.id} learner={learner} name="group-learner" checked={learner.id === chosenId} onChoose={() => setPickedId(learner.id ?? null)} />
            ))}
          </fieldset>
        ) : null}
        {split.ineligible.length > 0 ? (
          <ul className="flex flex-col gap-1 text-sm text-muted-foreground" data-testid="enrol-mismatch">
            {split.ineligible.map(({ learner, reason }) => (
              <li key={learner.id} className="flex items-start gap-2 rounded-xl bg-muted/60 p-3">
                <InfoIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
                <span>{t(`mismatch.${reason}`, { name: learner.firstName ?? "" })}</span>
              </li>
            ))}
          </ul>
        ) : null}
        {chosen?.minor ? (
          <p className="flex items-start gap-2 rounded-2xl bg-muted p-3 text-sm" data-testid="enrol-minor">
            <InfoIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
            {t("minorNote", { name: chosen.firstName ?? "" })}
          </p>
        ) : null}
      </section>

      {time && data ? <ScheduleCard data={data} time={time} backHref={backHref} /> : null}

      {noticeNeeded ? <FamilyNoticeStep onAccepted={send} /> : null}

      {holdError !== undefined && !noticeNeeded ? (
        <div role="alert" className="flex flex-col gap-2 rounded-2xl bg-destructive/10 p-4 text-sm text-destructive" data-testid={`enrol-problem-${problem ?? "other"}`}>
          <p className="font-medium">{problemText(holdError, t("holdFailed"))}</p>
          {problem === "alreadyEnrolled" ? (
            <Link href={existing ? enrolmentHref(existing) : ENROLMENTS_HREF} className="font-semibold underline underline-offset-4" data-testid="enrol-existing">
              {t("existingAction")}
            </Link>
          ) : null}
          {problem && groupSendsBackToTimes(problem) ? (
            <Link href={backHref} className="font-semibold underline underline-offset-4">
              {problem === "sectionFull" ? t("fullAction") : t("chooseAnother")}
            </Link>
          ) : null}
        </div>
      ) : null}

      <div className="flex flex-col gap-2">
        <Button type="button" className="min-h-12 w-full sm:w-auto sm:self-end" disabled={!canNext} onClick={send} data-testid="enrol-next">
          {hold.isPending ? t("holding") : t("next")}
        </Button>
        <p className="text-sm text-muted-foreground sm:text-end">{t("holdNote")}</p>
      </div>

      {adding ? <LearnerDialog onClose={() => setAdding(false)} /> : null}
    </div>
  );
}

function ClassHeader({ data }: { data: GroupClass }) {
  const t = useTranslations("groupClasses.enrol");
  const amount = useAmount();
  const price = shownPrice(data.weeklyTimes, data.pricePerSessionMinor);
  return (
    <section aria-label={t("theClass")} className="flex items-center gap-4" data-testid="enrol-class">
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
      <div className="min-w-0">
        <h2 className="text-lg font-bold break-words">{data.title}</h2>
        {price !== undefined ? <p className="text-sm text-muted-foreground">{t("perSession", { amount: amount(price, data.weeklyTimes?.[0]?.currencyCode ?? data.currencyCode) })}</p> : null}
        {data.tutor?.displayName ? <p className="text-sm text-muted-foreground">{t("with", { tutor: data.tutor.displayName })}</p> : null}
      </div>
    </section>
  );
}

/** What there is to say when the class takes none of the adult's learners: add the first child, or (an adult class) add yourself. */
function NoEligible({ adultsClass, onAddChild }: { adultsClass: boolean; onAddChild: () => void }) {
  const t = useTranslations("groupClasses.enrol");
  const problemText = useProblemText();
  const client = useQueryClient();
  const self = useTutorMutation(
    (_: void, key) => createLearner({ kind: "SELF" }, key),
    async () => {
      await client.invalidateQueries({ queryKey: tgk.learners });
    },
  );
  return (
    <div role="status" className="flex flex-col items-start gap-3 rounded-2xl border border-dashed bg-card/50 p-5" data-testid="enrol-no-eligible">
      <span aria-hidden className="grid size-12 place-items-center rounded-2xl bg-accent">
        {adultsClass ? <UserRoundIcon className="size-6 text-primary" /> : <BabyIcon className="size-6 text-primary" />}
      </span>
      <p className="text-muted-foreground">{adultsClass ? t("noEligibleAdults") : t("noEligibleChildren")}</p>
      {adultsClass ? (
        <>
          <Button type="button" className="min-h-11" disabled={self.isPending} onClick={() => self.mutate()} data-testid="enrol-add-self">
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

/** The chosen weekly time, its numbers and Change (back to the times). */
function ScheduleCard({ data, time, backHref }: { data: GroupClass; time: NonNullable<ReturnType<typeof timeById>>; backHref: string }) {
  const t = useTranslations("groupClasses.enrol");
  const rhythm = useRhythm();
  const when = useWhen();
  const prices = usePriceLines();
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
      <CardContent className="flex flex-col gap-2" data-testid="enrol-schedule">
        <p className="text-base font-semibold" data-testid="enrol-when">
          {rhythm.line(time, data.sessionMinutes)}
        </p>
        {time.firstSessionAt ? <p className="text-sm font-medium text-success">{t("firstClass", { date: when.day(time.firstSessionAt) })}</p> : null}
        <p className="text-sm text-muted-foreground">{t("sessions", { count: time.sessionCount ?? 0 })}</p>
        <ZoneNote at={time.firstSessionAt} classZone={time.timeZone} />
        <p className="pt-1 text-lg font-bold" data-testid="enrol-total">
          {prices.total(time)}
        </p>
        {time.pricePerSessionMinor !== undefined ? <p className="text-sm text-muted-foreground">{prices.perSession(time.pricePerSessionMinor, time.currencyCode)}</p> : null}
        <p className="text-sm text-muted-foreground">{t("paidInFull")}</p>
      </CardContent>
    </Card>
  );
}
