"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeftIcon, CalendarPlusIcon, CheckCheckIcon, CheckIcon, HouseIcon, InfoIcon, XCircleIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { useDataSaver } from "@/components/data-saver";
import { useNow, useWhen } from "@/components/lessons/hooks";
import { NothingHere } from "@/components/moderation/nothing-here";
import { FormDialog } from "@/components/school/form-dialog";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { scaleInterval } from "@/lib/data-saver";
import { HOME_GC_MS, acceptRequest, cancelTutorRequest, completeRequest, declineRequest, fetchTutorRequest, hk, proposeTimes } from "@/lib/home/queries";
import { TUTOR_LIST_HREF, allSelected, blankRow, buildProposal, chooseAgreed, currentTimes, defaultLength, hasExpired, isGone, knownStatus, lengthsFor, timeProblems, type TimeRow } from "@/lib/home/rules";
import { TUTOR_CANCEL_REASONS, TUTOR_DECLINE_REASONS, type TutorRequest } from "@/lib/home/types";
import { TUTOR_GC_MS, fetchProfile, tk } from "@/lib/tutors/queries";
import { localName } from "@/lib/tutor-directory/view";
import { fetchMyServices, tgk } from "@/lib/tutoring/queries";
import { dayIn } from "@/lib/tutoring/week";
import { AddressReveal } from "./address-reveal";
import { HomeStatusChip, TimesList, useAgeBandText, useHomeProblemText, useReasonText } from "./hooks";
import { InlineProblem, ReasonAction, TimeChoice } from "./parts";
import { PaymentNote } from "./payment-note";
import { TimeRowsField } from "./time-rows-field";

/** How often a request that waits for the tutor is read again. */
const POLL_MS = 60_000;

/**
 * One home request as the tutor sees it (`/tutor/home-requests/{requestId}`): the learner's first name, age band and grade, the
 * family's area, the requirements text and the times, never who the family is. What the tutor may do is the API's `capabilities`:
 * accept (all the times or the ones that suit), decline with a reason, propose other times, mark it completed once the lesson
 * took place, cancel, and, once accepted and the family has given it, show the address (and the requesting adult's given name,
 * which appears only there). No price: payment is arranged directly with the family. `now` is the page's clock (tests).
 */
export function TutorRequestDetail({ requestId, now: nowOverride }: { requestId: string; now?: number }) {
  const t = useTranslations("home.tutor");
  const problemText = useHomeProblemText();
  const { saver } = useDataSaver();
  const now = useNow(15_000, true, nowOverride);
  const request = useQuery({
    queryKey: hk.tutorOne(requestId),
    queryFn: () => fetchTutorRequest(requestId),
    gcTime: HOME_GC_MS,
    staleTime: 0,
    refetchOnWindowFocus: false,
    retry: false,
    refetchInterval: (query) => (query.state.data?.status === "REQUESTED" || query.state.data?.status === "PROPOSED" || query.state.data?.status === "ACCEPTED" ? scaleInterval(POLL_MS, saver) : false),
  });

  // A 404 replaces the whole page: the request is not there for this tutor, and the page never says why.
  if (isGone(request.error)) return <NothingHere homeHref={TUTOR_LIST_HREF} />;
  return (
    <div className="mx-auto flex w-full max-w-2xl flex-col gap-6" data-testid="tutor-home-detail">
      <Button asChild variant="ghost" className="min-h-11 self-start">
        <Link href={TUTOR_LIST_HREF}>
          <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
          {t("back")}
        </Link>
      </Button>
      {request.isPending ? <LoadingRows rows={3} /> : null}
      {request.isError ? <ErrorNotice message={problemText(request.error, t("loadFailed"))} onRetry={() => void request.refetch()} /> : null}
      {request.data ? <TutorRequestBody request={request.data} requestId={requestId} now={now} /> : null}
    </div>
  );
}

/** The request and its actions (each action appears only when the API's `capabilities` and the state call for it). */
export function TutorRequestBody({ request, requestId, now }: { request: TutorRequest; requestId: string; now: number }) {
  const t = useTranslations("home.tutor");
  const tc = useTranslations("home.closed");
  const td = useTranslations("home.detail");
  const when = useWhen();
  const locale = useLocale();
  const ageText = useAgeBandText();
  const problemText = useHomeProblemText();
  const reasonText = useReasonText();
  const client = useQueryClient();
  const caps = request.capabilities;
  const status = knownStatus(request.status);
  const times = currentTimes(request);
  const expired = hasExpired(request.expiresAt, request.status, now);
  const learner = request.learner;
  // The area is named from the tutor's own places when it is one of them; an area inside one is "inside one of your places".
  const profile = useQuery({ queryKey: tk.profile, queryFn: fetchProfile, gcTime: TUTOR_GC_MS, retry: false });
  const place = (profile.data?.locations ?? []).find((location) => location.area?.id === request.areaId);
  const areaName = place ? localName(place.area?.name, locale) : "";
  const [selected, setSelected] = useState<ReadonlySet<string>>(() => allSelected(request.preferredTimes ?? []));
  const [proposing, setProposing] = useState(false);
  const [completing, setCompleting] = useState(false);

  const replace = async (answer?: TutorRequest) => {
    if (answer) client.setQueryData(hk.tutorOne(requestId), answer);
    await client.invalidateQueries({ queryKey: hk.tutor });
  };
  const accept = useMutation({
    gcTime: 0,
    mutationFn: (agreed: Parameters<typeof acceptRequest>[1]) => acceptRequest(requestId, agreed),
    onSuccess: (answer) => replace(answer),
  });
  const complete = useMutation({
    gcTime: 0,
    mutationFn: () => completeRequest(requestId),
    onSuccess: async (answer) => {
      await replace(answer);
      setCompleting(false);
    },
  });
  const agreement = chooseAgreed(request.preferredTimes ?? [], selected);
  const toggle = (key: string) =>
    setSelected((current) => {
      const next = new Set(current);
      if (next.has(key)) next.delete(key);
      else next.add(key);
      return next;
    });

  return (
    <>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <h1 className="flex items-center gap-2 text-2xl font-bold">
          <HouseIcon className="size-6 text-primary" aria-hidden />
          {t("title")}
        </h1>
        <HomeStatusChip status={status} />
      </div>

      {status === "REQUESTED" && request.expiresAt ? (
        <p role="status" className="flex items-start gap-2 rounded-2xl bg-accent p-4 text-sm font-medium text-accent-foreground" data-testid="tutor-home-answer-by">
          <InfoIcon className="mt-0.5 size-4 shrink-0 text-primary" aria-hidden />
          {expired ? t("expired") : t("answerBy", { until: `${when.day(request.expiresAt)}, ${when.clock(request.expiresAt)}` })}
        </p>
      ) : null}

      <dl className="grid gap-x-6 gap-y-3 rounded-3xl border bg-card p-5 text-sm sm:grid-cols-[10rem_1fr]" data-testid="tutor-home-summary">
        {learner ? (
          <>
            <dt className="text-muted-foreground">{t("learner")}</dt>
            <dd data-testid="tutor-home-learner">
              <span className="font-semibold break-words">{learner.firstName}</span>
              <span className="text-muted-foreground">
                {learner.ageBand ? ` · ${ageText(learner.ageBand)}` : ""}
                {learner.gradeLabel ? ` · ${learner.gradeLabel}` : ""}
              </span>
            </dd>
          </>
        ) : (
          <>
            <dt className="text-muted-foreground">{t("learner")}</dt>
            <dd className="text-muted-foreground" data-testid="tutor-home-learner-withheld">
              {t("learnerWithheld")}
            </dd>
          </>
        )}
        <dt className="text-muted-foreground">{t("area")}</dt>
        <dd data-testid="tutor-home-area">{areaName || t("areaInside")}</dd>
        {request.requirements ? (
          <>
            <dt className="text-muted-foreground">{t("requirements")}</dt>
            <dd className="break-words whitespace-pre-wrap" data-testid="tutor-home-requirements">
              {request.requirements}
            </dd>
          </>
        ) : null}
        <dt className="text-muted-foreground">{t("times")}</dt>
        <dd className="flex flex-col gap-3">
          <TimesList times={times.times} testId={`tutor-home-times-${times.kind}`} label={td(`timesKind.${times.kind}`)} />
        </dd>
      </dl>

      {caps?.canAccept ? (
        <section className="flex flex-col gap-3 rounded-3xl border bg-card p-5" aria-label={t("acceptTitle")} data-testid="tutor-home-accept">
          <h2 className="text-lg font-semibold">{t("acceptTitle")}</h2>
          <p className="text-sm text-muted-foreground">{t("acceptBody")}</p>
          <TimeChoice legend={t("acceptChoose")} times={request.preferredTimes ?? []} selected={selected} onToggle={toggle} testId="tutor-home-accept-times" />
          {accept.isError ? <InlineProblem error={accept.error} fallback={t("acceptFailed")} testId="tutor-home-accept-problem" /> : null}
          <Button type="button" className="min-h-11 self-start" disabled={!agreement.ok || accept.isPending} onClick={() => agreement.ok && accept.mutate(agreement.times)} data-testid="tutor-home-accept-button">
            <CheckIcon aria-hidden />
            {accept.isPending ? t("accepting") : t("accept")}
          </Button>
        </section>
      ) : null}

      {caps?.canDecline || caps?.canPropose || caps?.canCancel || caps?.canComplete ? (
        <div className="flex flex-wrap gap-2" data-testid="tutor-home-actions">
          {caps.canPropose ? (
            <Button type="button" variant="outline" className="min-h-11" onClick={() => setProposing(true)} data-testid="tutor-home-propose">
              <CalendarPlusIcon aria-hidden />
              {t("propose")}
            </Button>
          ) : null}
          {caps.canDecline ? (
            <ReasonAction
              testId="tutor-home-decline"
              label={t("decline")}
              title={t("declineTitle")}
              description={t("declineBody")}
              confirmLabel={t("declineConfirm")}
              codes={TUTOR_DECLINE_REASONS}
              icon={XCircleIcon}
              run={(code) => declineRequest(requestId, code)}
              onDone={() => void replace()}
            />
          ) : null}
          {caps.canComplete ? (
            <Button type="button" className="min-h-11" onClick={() => setCompleting(true)} data-testid="tutor-home-complete">
              <CheckCheckIcon aria-hidden />
              {t("complete")}
            </Button>
          ) : null}
          {caps.canCancel ? (
            <ReasonAction
              testId="tutor-home-cancel"
              label={t("cancel")}
              title={t("cancelTitle")}
              description={t("cancelBody")}
              confirmLabel={t("cancelConfirm")}
              codes={TUTOR_CANCEL_REASONS}
              icon={XCircleIcon}
              run={(code) => cancelTutorRequest(requestId, code)}
              onDone={() => void replace()}
            />
          ) : null}
        </div>
      ) : null}

      {status === "PROPOSED" ? (
        <p role="status" className="flex items-start gap-2 text-sm text-muted-foreground" data-testid="tutor-home-proposed">
          <InfoIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
          {t("proposedWaiting")}
        </p>
      ) : null}

      {status === "ACCEPTED" && caps?.canReadAddress && request.addressShared ? <AddressReveal requestId={requestId} role="tutor" /> : null}
      {status === "ACCEPTED" && !request.addressShared ? (
        <p role="status" className="flex items-start gap-2 text-sm text-muted-foreground" data-testid="tutor-home-no-address">
          <InfoIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
          {t("addressNotYet")}
        </p>
      ) : null}
      {status === "ACCEPTED" && request.readableUntil ? <p className="text-sm text-muted-foreground">{t("readableUntil", { until: `${when.day(request.readableUntil)}, ${when.clock(request.readableUntil)}` })}</p> : null}

      {status === "DECLINED" || status === "CANCELLED" ? (
        <section className="flex flex-col gap-1 rounded-3xl border bg-card p-5 text-sm" aria-label={tc("title")} data-testid="tutor-home-closed">
          <h2 className="text-lg font-semibold">{tc("title")}</h2>
          <p>{request.closedBy === "SYSTEM" ? (request.reasonCode === "EXPIRED" ? tc("expired") : tc("bySystem")) : request.closedBy === "FAMILY" ? tc("byFamilyForTutor") : request.closedBy === "TUTOR" ? tc("byYou") : tc("generic")}</p>
          {request.reasonCode ? <p className="text-muted-foreground">{reasonText(request.reasonCode)}</p> : null}
        </section>
      ) : null}
      {status === "COMPLETED" ? (
        <p role="status" className="text-sm text-muted-foreground" data-testid="tutor-home-completed">
          {t("completedBody")}
        </p>
      ) : null}

      <PaymentNote />

      {proposing ? <ProposeDialog request={request} requestId={requestId} onClose={() => setProposing(false)} onDone={replace} /> : null}
      {completing ? (
        <ConfirmDialog
          title={t("completeTitle")}
          description={t("completeBody")}
          confirmLabel={t("completeConfirm")}
          pending={complete.isPending}
          destructive={false}
          error={complete.isError ? problemText(complete.error, t("completeFailed")) : null}
          onConfirm={() => complete.mutate()}
          onClose={() => {
            complete.reset();
            setCompleting(false);
          }}
        />
      ) : null}
    </>
  );
}

/** Propose other times (one to five, on the tutor's own wall clock in their zone, with the zone named). Sent once; the API checks notice, horizon and lengths. */
function ProposeDialog({ request, requestId, onClose, onDone }: { request: TutorRequest; requestId: string; onClose: () => void; onDone: (answer?: TutorRequest) => Promise<void> }) {
  const t = useTranslations("home.propose");
  const problemText = useHomeProblemText();
  const when = useWhen();
  const services = useQuery({ queryKey: tgk.services, queryFn: fetchMyServices, gcTime: TUTOR_GC_MS, retry: false });
  // Lengths the API accepts: the tutor's own home service's, else the platform's list, else those of the request being answered
  // (never a guess such as an hour that may not be offered).
  const homeService = (services.data?.services ?? []).find((service) => service.deliveryMode === "HOME" && service.status !== "PAUSED");
  const lengths = lengthsFor(
    (homeService?.prices ?? []).map((price) => price.durationMinutes),
    services.data?.durations,
    [...(request.preferredTimes ?? []), ...(request.proposedTimes ?? [])].map((time) => time.durationMinutes),
  );
  const [now] = useState(() => Date.now());
  const [picked, setRows] = useState<TimeRow[]>(() => [blankRow(defaultLength(lengths))]);
  // A length that is not (or no longer) offered, because the lengths arrived after the row was made, becomes the default one.
  const rows = picked.map((row) => (row.minutes && lengths.includes(row.minutes) ? row : { ...row, minutes: defaultLength(lengths) }));
  const [shown, setShown] = useState<ReturnType<typeof timeProblems> | null>(null);
  const ctx = { zone: when.zone, now };
  const send = useMutation({
    gcTime: 0,
    mutationFn: (times: NonNullable<ReturnType<typeof buildProposal>>) => proposeTimes(requestId, times),
    onSuccess: async (answer) => {
      await onDone(answer);
      onClose();
    },
  });

  return (
    <FormDialog
      icon={CalendarPlusIcon}
      title={t("title")}
      description={t("description")}
      submitLabel={t("submit")}
      pending={send.isPending}
      error={send.isError ? problemText(send.error, t("failed")) : null}
      onClose={() => {
        send.reset();
        onClose();
      }}
      onSubmit={() => {
        // The clock is read again at the moment of sending.
        const sending = { ...ctx, now: Date.now() };
        const times = buildProposal(rows, sending);
        if (!times) {
          setShown(timeProblems(rows, sending));
          return;
        }
        setShown(null);
        send.mutate(times);
      }}
    >
      <TimeRowsField legend={t("times")} hint={t("hint")} rows={rows} onChange={setRows} lengths={lengths} zone={when.zone} today={dayIn(now, when.zone)} problems={shown?.rows} noTimes={shown?.noTimes} testId="tutor-home-propose-times" />
    </FormDialog>
  );
}
