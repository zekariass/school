"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeftIcon, BabyIcon, CalendarClockIcon, GlobeIcon, InfoIcon, PlusIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { NothingHere } from "@/components/moderation/nothing-here";
import { PageHeader } from "@/components/school/page-header";
import { LearnerDialog } from "@/components/tutoring/learner-dialog";
import { ServiceKindLabel } from "@/components/tutoring/service-kind";
import { TutoringArea } from "@/components/tutoring/tutoring-area";
import { useProblemText, useTutorMutation } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Link, useRouter } from "@/i18n/navigation";
import { ApiRequestError } from "@/lib/api-error";
import { holdProblemOf, learnerDetail, lessonHref, sendsBackToTimes, type BookingLink, type HoldProblem, defaultLearnerId } from "@/lib/lessons/rules";
import { holdBooking } from "@/lib/lessons/queries";
import { COUNTED_READ, dk, fetchDirectoryTutor } from "@/lib/tutor-directory/queries";
import { LEARNERS_GC_MS, OWN_STALE_MS, fetchLearners, tgk } from "@/lib/tutoring/queries";
import { serviceKind, unavailableReasonOf } from "@/lib/tutoring/services";
import type { Learner } from "@/lib/tutoring/types";
import { showsTutorZone, zoneLabel } from "@/lib/tutoring/week";
import { cn } from "@/lib/utils";
import { FamilyNoticeStep } from "./family-notice";
import { useAmount, useNow, useWhen } from "./hooks";

/**
 * The confirm page of a lesson (`/tutoring/book/{tutorId}/{serviceId}?start=&minutes=`): the lesson in one card (tutor, kind of
 * lesson, day and time in the person's zone and calendar with the zone named, length, price), the child picker with
 * "Add a child", the family notice when the API asks for it, and "Next", which holds the slot (`POST /tutoring/bookings`) and
 * moves to the pay step of that booking. The address holds ids, an instant and a length only. `now` is the page's clock (tests).
 */
export function ConfirmView({ link, now, initial }: { link: BookingLink | null; now?: number; initial?: ConfirmInitial }) {
  return <TutoringArea>{() => (link ? <Confirm link={link} {...(now !== undefined ? { now } : {})} {...(initial ? { initial } : {})} /> : <NothingHere />)}</TutoringArea>;
}

/** The state the page starts in. Only tests pass it: it shows the states that otherwise need a click (a refused hold, the notice). */
export interface ConfirmInitial {
  noticeNeeded?: boolean;
  problem?: HoldProblem;
  holdError?: unknown;
}

function Confirm({ link, now: nowOverride, initial }: { link: BookingLink; now?: number; initial?: ConfirmInitial }) {
  const t = useTranslations("lessons.confirm");
  const tp = useTranslations("tutoring.panel");
  const locale = useLocale();
  const problemText = useProblemText();
  const router = useRouter();
  const queryClient = useQueryClient();
  const when = useWhen();
  const amount = useAmount();
  const now = useNow(30_000, true, nowOverride);

  const profile = useQuery({ queryKey: dk.profile(link.tutorId), queryFn: () => fetchDirectoryTutor(link.tutorId), ...COUNTED_READ });
  const learners = useQuery({ queryKey: tgk.learners, queryFn: fetchLearners, gcTime: LEARNERS_GC_MS, staleTime: OWN_STALE_MS, refetchOnWindowFocus: false, retry: false });
  const list = learners.data?.items ?? [];
  const [pickedId, setPickedId] = useState<string | null>(null);
  const chosenId = pickedId && list.some((l) => l.id === pickedId) ? pickedId : defaultLearnerId(learners.data?.items);
  const chosen = list.find((l) => l.id === chosenId);
  const [adding, setAdding] = useState(false);
  const [noticeNeeded, setNoticeNeeded] = useState(initial?.noticeNeeded ?? false);
  const [problem, setProblem] = useState<HoldProblem | null>(initial?.problem ?? null);

  const body = { tutorId: link.tutorId, serviceId: link.serviceId, learnerId: chosenId, startsAt: link.startsAt, durationMinutes: link.durationMinutes };
  // The hold keeps its `Idempotency-Key` only while the same request is retried after a lost answer; a refusal (the notice, a taken
  // slot) renews it, so asking again after the notice is a new request.
  const hold = useTutorMutation(
    (vars: typeof body, key) => holdBooking(vars, key),
    (held) => {
      router.push(lessonHref(held.id ?? ""));
    },
  );
  const holdError = initial?.holdError ?? (hold.isError ? hold.error : undefined);
  const send = () => {
    setProblem(null);
    setNoticeNeeded(false);
    hold.mutate(body, {
      onError: (error) => {
        const kind = holdProblemOf(error);
        setProblem(kind);
        if (kind === "notice") setNoticeNeeded(true);
        if (sendsBackToTimes(kind)) void queryClient.invalidateQueries({ queryKey: [...tgk.root, "slots"] });
      },
    });
  };

  if (profile.error instanceof ApiRequestError && profile.error.status === 404) return <NothingHere />;
  const data = profile.data;
  const service = data?.services?.find((s) => s.id === link.serviceId);
  const price = service?.prices?.find((p) => p.durationMinutes === link.durationMinutes);
  const unavailable = service ? unavailableReasonOf(service) : null;
  const startMs = Date.parse(link.startsAt);
  const passed = Number.isNaN(startMs) || startMs <= now;
  const serviceMissing = !!data && (!service || service.teachingType !== "INDIVIDUAL" || service.deliveryMode !== "ONLINE");
  const blocked = serviceMissing ? "serviceGone" : service && service.canBook === false ? "cannotBook" : passed ? "passed" : null;
  // After a hold the page is on its way to the pay step: a second press would ask for a second hold.
  const canNext = !!chosenId && !blocked && !hold.isPending && !hold.isSuccess && !!data && !noticeNeeded;
  const backHref = `/tutor-directory/${link.tutorId}` as const;

  return (
    <div className="mx-auto flex w-full max-w-2xl flex-col gap-6" data-testid="lesson-confirm">
      <Button asChild variant="ghost" className="min-h-11 self-start">
        <Link href={backHref}>
          <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
          {t("back")}
        </Link>
      </Button>
      <PageHeader icon={CalendarClockIcon} title={t("title")} description={t("subtitle")} />

      {profile.isError ? <ErrorNotice message={problemText(profile.error, t("loadFailed"))} onRetry={() => void profile.refetch()} /> : null}
      {profile.isPending ? <LoadingRows rows={3} /> : null}

      {data ? (
        <section aria-labelledby="confirm-lesson" className="flex flex-col gap-3 rounded-3xl border bg-card p-4">
          <h2 id="confirm-lesson" className="text-lg font-semibold">
            {t("lesson")}
          </h2>
          <p className="text-xl font-bold" data-testid="confirm-tutor">
            {data.displayName}
          </p>
          {service ? <ServiceKindLabel kind={serviceKind(service)} /> : null}
          {service?.subjects && service.subjects.length > 0 ? <p className="text-sm text-muted-foreground">{service.subjects.join(", ")}</p> : null}
        </section>
      ) : null}

      <Card>
        <CardHeader>
          <CardTitle className="flex items-center justify-between gap-2 text-lg">
            {t("schedule")}
            <Button asChild variant="outline" size="sm" className="min-h-11">
              <Link href={backHref}>{t("change")}</Link>
            </Button>
          </CardTitle>
        </CardHeader>
        <CardContent className="flex flex-col gap-2" data-testid="confirm-schedule">
          <p className="text-base font-semibold" data-testid="confirm-when">
            {when.range(link.startsAt, new Date(startMs + link.durationMinutes * 60_000).toISOString())}
          </p>
          <p className="text-sm text-muted-foreground">{t("minutes", { minutes: link.durationMinutes })}</p>
          <p className="flex items-start gap-1.5 text-xs text-muted-foreground" data-testid="confirm-zone">
            <GlobeIcon className="mt-0.5 size-3.5 shrink-0" aria-hidden />
            <span>
              {t("yourZone", { zone: when.zoneName(link.startsAt) })}
              {showsTutorZone(when.zone, data?.timeZone, link.startsAt) && data?.timeZone ? ` ${t("tutorZone", { zone: zoneLabel(data.timeZone, link.startsAt, locale) })}` : ""}
            </span>
          </p>
          {price ? (
            <p className="pt-1 text-lg font-bold" data-testid="confirm-price">
              {t("price", { amount: amount(price.priceMinor, price.currencyCode) })}
            </p>
          ) : null}
        </CardContent>
      </Card>

      {blocked ? (
        <p role="status" className="flex items-start gap-2 rounded-2xl bg-muted p-4 text-sm" data-testid={`confirm-blocked-${blocked}`}>
          <InfoIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
          <span>
            {blocked === "cannotBook" ? (unavailable ? tp(`unavailable.${unavailable}`) : t("blocked.cannotBook")) : t(`blocked.${blocked}`)}{" "}
            <Link href={backHref} className="font-semibold text-primary underline-offset-4 hover:underline">
              {t("chooseAnother")}
            </Link>
          </span>
        </p>
      ) : null}

      <section aria-labelledby="confirm-child" className="flex flex-col gap-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2 id="confirm-child" className="text-lg font-semibold">
            {t("child")}
          </h2>
          {list.length > 0 ? (
            <Button type="button" variant="outline" className="min-h-11" onClick={() => setAdding(true)} data-testid="confirm-add-child">
              <PlusIcon aria-hidden />
              {t("addChild")}
            </Button>
          ) : null}
        </div>
        {learners.isPending ? <LoadingRows rows={2} /> : null}
        {learners.isError ? <ErrorNotice message={problemText(learners.error, t("learnersFailed"))} onRetry={() => void learners.refetch()} /> : null}
        {learners.data && list.length === 0 ? (
          <div role="status" className="flex flex-col items-start gap-3 rounded-2xl border border-dashed bg-card/50 p-5" data-testid="confirm-no-learners">
            <span aria-hidden className="grid size-12 place-items-center rounded-2xl bg-accent">
              <BabyIcon className="size-6 text-primary" />
            </span>
            <p className="text-muted-foreground">{t("noLearners")}</p>
            <Button type="button" className="min-h-11" onClick={() => setAdding(true)}>
              <PlusIcon aria-hidden />
              {t("addChild")}
            </Button>
          </div>
        ) : null}
        {list.length > 0 ? (
          <fieldset className="flex flex-col gap-2">
            <legend className="sr-only">{t("child")}</legend>
            {list.map((learner) => (
              <LearnerChoice key={learner.id} learner={learner} checked={learner.id === chosenId} onChoose={() => setPickedId(learner.id ?? null)} />
            ))}
          </fieldset>
        ) : null}
        {chosen?.minor ? (
          <p className="flex items-start gap-2 rounded-2xl bg-muted p-3 text-sm" data-testid="confirm-minor">
            <InfoIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
            {t("minorNote", { name: chosen.firstName ?? "" })}
          </p>
        ) : null}
      </section>

      {noticeNeeded ? <FamilyNoticeStep onAccepted={send} /> : null}

      {holdError !== undefined && !noticeNeeded ? (
        <div role="alert" className="flex flex-col gap-2 rounded-2xl bg-destructive/10 p-4 text-sm text-destructive" data-testid={`confirm-problem-${problem ?? "other"}`}>
          <p className="font-medium">{problemText(holdError, t("holdFailed"))}</p>
          {problem && sendsBackToTimes(problem) ? (
            <Link href={backHref} className="font-semibold underline underline-offset-4">
              {problem === "slotTaken" ? t("slotTakenAction") : t("chooseAnother")}
            </Link>
          ) : null}
        </div>
      ) : null}

      <div className="flex flex-col gap-2">
        <Button type="button" className="min-h-12 w-full sm:w-auto sm:self-end" disabled={!canNext} onClick={send} data-testid="confirm-next">
          {hold.isPending ? t("holding") : t("next")}
        </Button>
        <p className="text-sm text-muted-foreground sm:text-end">{t("holdNote")}</p>
      </div>

      {adding ? <LearnerDialog onClose={() => setAdding(false)} /> : null}
    </div>
  );
}

/** One child in the picker (a radio with their first name, age and grade); the home request form uses the same one. */
export function LearnerChoice({ learner, checked, onChoose, name = "learner" }: { learner: Learner; checked: boolean; onChoose: () => void; name?: string }) {
  const t = useTranslations("lessons.confirm");
  const tl = useTranslations("tutoring.learners");
  const detail = learnerDetail(learner, (years) => tl("age", { years }));
  return (
    <label
      className={cn(
        "flex min-h-14 cursor-pointer items-center gap-3 rounded-2xl border bg-card p-3 transition-colors has-[:focus-visible]:ring-[3px] has-[:focus-visible]:ring-ring/50",
        checked ? "border-primary bg-accent" : "hover:bg-muted/60",
      )}
      data-testid="learner-choice"
      data-kind={learner.kind}
    >
      <input type="radio" name={name} className="size-5 accent-primary" checked={checked} onChange={onChoose} />
      <span className="flex min-w-0 flex-col">
        <span className="font-semibold break-words">
          {learner.firstName}
          {learner.kind === "SELF" ? ` (${t("you")})` : ""}
        </span>
        {detail ? <span className="text-sm text-muted-foreground">{detail}</span> : null}
      </span>
    </label>
  );
}
