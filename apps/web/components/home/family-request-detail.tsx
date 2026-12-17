"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeftIcon, CheckIcon, HouseIcon, InfoIcon, XCircleIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { useDataSaver } from "@/components/data-saver";
import { useNow, useWhen } from "@/components/lessons/hooks";
import { NothingHere } from "@/components/moderation/nothing-here";
import { TutoringArea } from "@/components/tutoring/tutoring-area";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { scaleInterval } from "@/lib/data-saver";
import { HOME_GC_MS, acceptProposal, cancelFamilyRequest, declineProposal, fetchFamilyRequest, hk } from "@/lib/home/queries";
import { FAMILY_LIST_HREF, allSelected, chooseAgreed, currentTimes, hasExpired, isGone, knownStatus } from "@/lib/home/rules";
import { FAMILY_REASONS, type FamilyRequest } from "@/lib/home/types";
import { AddressForm } from "./address-form";
import { AddressReveal } from "./address-reveal";
import { HomeStatusChip, TimesList, useHomeProblemText, useReasonText } from "./hooks";
import { InlineProblem, ReasonAction, TimeChoice } from "./parts";
import { PaymentNote } from "./payment-note";

/** How often a request that is waiting for somebody is read again (the notice also tells the person). */
const POLL_MS = 60_000;

/**
 * One home request of the family (`/tutoring/home-requests/{requestId}`): the state, the learner's first name, the tutor, the
 * family's words and the times; what each state allows, as the API says it (`capabilities`): accept or decline the tutor's
 * proposal, cancel, and after an acceptance the **address** (give it, and show it only when the person presses the button). The
 * page says plainly that payment is arranged directly with the tutor: no price appears here. `now` is the page's clock (tests).
 */
export function FamilyRequestDetail({ requestId, now: nowOverride }: { requestId: string; now?: number }) {
  return <TutoringArea>{() => <Detail requestId={requestId} {...(nowOverride !== undefined ? { now: nowOverride } : {})} />}</TutoringArea>;
}

function Detail({ requestId, now: nowOverride }: { requestId: string; now?: number }) {
  const t = useTranslations("home.detail");
  const { saver } = useDataSaver();
  const now = useNow(15_000, true, nowOverride);
  const request = useQuery({
    queryKey: hk.familyOne(requestId),
    queryFn: () => fetchFamilyRequest(requestId),
    gcTime: HOME_GC_MS,
    staleTime: 0,
    refetchOnWindowFocus: false,
    retry: false,
    refetchInterval: (query) => (query.state.data?.status === "REQUESTED" || query.state.data?.status === "PROPOSED" ? scaleInterval(POLL_MS, saver) : false),
  });
  const problemText = useHomeProblemText();

  // A 404 replaces the whole page: the request is not there for this person, and the page never says why.
  if (isGone(request.error)) return <NothingHere homeHref={FAMILY_LIST_HREF} />;
  return (
    <div className="mx-auto flex w-full max-w-2xl flex-col gap-6" data-testid="home-request-detail">
      <Button asChild variant="ghost" className="min-h-11 self-start">
        <Link href={FAMILY_LIST_HREF}>
          <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
          {t("back")}
        </Link>
      </Button>
      {request.isPending ? <LoadingRows rows={3} /> : null}
      {request.isError ? <ErrorNotice message={problemText(request.error, t("loadFailed"))} onRetry={() => void request.refetch()} /> : null}
      {request.data ? <RequestBody request={request.data} requestId={requestId} now={now} /> : null}
    </div>
  );
}

/** The request itself: shown for any state; each section appears only when the API's `capabilities` and the state call for it. */
export function RequestBody({ request, requestId, now }: { request: FamilyRequest; requestId: string; now: number }) {
  const t = useTranslations("home.detail");
  const tc = useTranslations("home.closed");
  const when = useWhen();
  const reasonText = useReasonText();
  const client = useQueryClient();
  const caps = request.capabilities;
  const status = knownStatus(request.status);
  const times = currentTimes(request);
  const expired = hasExpired(request.expiresAt, request.status, now);
  const learner = request.learner;

  const replace = async (answer?: FamilyRequest) => {
    if (answer) client.setQueryData(hk.familyOne(requestId), answer);
    await client.invalidateQueries({ queryKey: hk.family });
  };

  return (
    <>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <h1 className="flex items-center gap-2 text-2xl font-bold">
          <HouseIcon className="size-6 text-primary" aria-hidden />
          {t("title", { name: request.tutorName ?? "" })}
        </h1>
        <HomeStatusChip status={status} />
      </div>

      {status === "REQUESTED" ? (
        <p role="status" className="flex items-start gap-2 rounded-2xl bg-accent p-4 text-sm font-medium text-accent-foreground" data-testid="home-waiting">
          <InfoIcon className="mt-0.5 size-4 shrink-0 text-primary" aria-hidden />
          {request.expiresAt && !expired ? t("waiting", { until: `${when.day(request.expiresAt)}, ${when.clock(request.expiresAt)}` }) : t("waitingNoDate")}
        </p>
      ) : null}
      {status === "ACCEPTED" ? (
        <p role="status" className="flex items-start gap-2 rounded-2xl bg-accent p-4 text-sm font-medium text-accent-foreground" data-testid="home-accepted">
          <InfoIcon className="mt-0.5 size-4 shrink-0 text-primary" aria-hidden />
          {request.addressGiven ? t("acceptedAddressGiven") : t("accepted")}
        </p>
      ) : null}

      <dl className="grid gap-x-6 gap-y-3 rounded-3xl border bg-card p-5 text-sm sm:grid-cols-[10rem_1fr]" data-testid="home-summary">
        <dt className="text-muted-foreground">{t("learner")}</dt>
        <dd className="font-semibold break-words" data-testid="home-learner">
          {learner?.available === false || !learner?.firstName ? t("learnerUnavailable") : learner.firstName}
        </dd>
        <dt className="text-muted-foreground">{t("tutor")}</dt>
        <dd className="font-semibold break-words">{request.tutorName}</dd>
        {request.requirements ? (
          <>
            <dt className="text-muted-foreground">{t("requirements")}</dt>
            <dd className="break-words whitespace-pre-wrap" data-testid="home-requirements">
              {request.requirements}
            </dd>
          </>
        ) : null}
        <dt className="text-muted-foreground">{t("times")}</dt>
        <dd className="flex flex-col gap-3">
          <TimesList times={times.times} testId={`home-times-${times.kind}`} label={t(`timesKind.${times.kind}`)} />
          {times.kind === "proposed" && (request.preferredTimes?.length ?? 0) > 0 ? <TimesList times={request.preferredTimes ?? []} testId="home-times-preferred" label={t("timesKind.yourPreferred")} /> : null}
        </dd>
      </dl>

      {status === "PROPOSED" ? <Proposal request={request} requestId={requestId} expired={expired} replace={replace} /> : null}

      {status === "ACCEPTED" && caps?.canGiveAddress ? <AddressForm requestId={requestId} given={request.addressGiven === true} /> : null}
      {status === "ACCEPTED" && caps?.canReadAddress && request.addressGiven ? (
        <>
          <AddressReveal requestId={requestId} role="family" />
          {request.readableUntil ? <p className="text-sm text-muted-foreground">{t("readableUntil", { until: `${when.day(request.readableUntil)}, ${when.clock(request.readableUntil)}` })}</p> : null}
        </>
      ) : null}

      {status === "DECLINED" || status === "CANCELLED" ? (
        <section className="flex flex-col gap-1 rounded-3xl border bg-card p-5 text-sm" aria-label={tc("title")} data-testid="home-closed">
          <h2 className="text-lg font-semibold">{tc("title")}</h2>
          <p>{closedLine(request, tc)}</p>
          {request.reasonCode ? <p className="text-muted-foreground">{reasonText(request.reasonCode)}</p> : null}
        </section>
      ) : null}
      {status === "COMPLETED" ? (
        <p role="status" className="text-sm text-muted-foreground" data-testid="home-completed">
          {t("completedBody")}
        </p>
      ) : null}

      <PaymentNote />

      {(status === "REQUESTED" || status === "ACCEPTED") && caps?.canCancel ? (
        <ReasonAction
          testId="home-cancel"
          label={t("cancel")}
          title={t("cancelTitle")}
          description={status === "ACCEPTED" ? t("cancelBodyAccepted") : t("cancelBody")}
          confirmLabel={t("cancelConfirm")}
          codes={FAMILY_REASONS}
          icon={XCircleIcon}
          run={(code) => cancelFamilyRequest(requestId, code)}
          onDone={() => void replace()}
        />
      ) : null}
    </>
  );
}

function closedLine(request: FamilyRequest, tc: (key: "expired" | "bySystem" | "byTutor" | "byFamily" | "generic") => string): string {
  if (request.closedBy === "SYSTEM") return request.reasonCode === "EXPIRED" ? tc("expired") : tc("bySystem");
  if (request.closedBy === "TUTOR") return tc("byTutor");
  if (request.closedBy === "FAMILY") return tc("byFamily");
  return tc("generic");
}

/** The tutor proposed other times: choose which of them suit, or decline. The API checks again (a time that passed or clashes is refused). */
function Proposal({ request, requestId, expired, replace }: { request: FamilyRequest; requestId: string; expired: boolean; replace: (answer?: FamilyRequest) => Promise<void> }) {
  const t = useTranslations("home.proposal");
  const proposed = request.proposedTimes ?? [];
  const [selected, setSelected] = useState<ReadonlySet<string>>(() => allSelected(proposed));
  const caps = request.capabilities;
  const accept = useMutation({
    gcTime: 0,
    mutationFn: (times: Parameters<typeof acceptProposal>[1]) => acceptProposal(requestId, times),
    onSuccess: (answer) => replace(answer),
  });
  const agreement = chooseAgreed(proposed, selected);
  const toggle = (key: string) =>
    setSelected((current) => {
      const next = new Set(current);
      if (next.has(key)) next.delete(key);
      else next.add(key);
      return next;
    });

  return (
    <section className="flex flex-col gap-4 rounded-3xl border bg-card p-5" aria-label={t("title")} data-testid="home-proposal">
      <h2 className="text-lg font-semibold">{t("title")}</h2>
      <p className="text-sm text-muted-foreground">{expired ? t("expired") : t("body")}</p>
      {caps?.canAcceptProposal ? <TimeChoice legend={t("choose")} times={proposed} selected={selected} onToggle={toggle} testId="home-proposal-times" /> : null}
      {accept.isError ? <InlineProblem error={accept.error} fallback={t("acceptFailed")} testId="home-proposal-problem" /> : null}
      <div className="flex flex-wrap gap-2">
        {caps?.canAcceptProposal ? (
          <Button type="button" className="min-h-11" disabled={!agreement.ok || accept.isPending} onClick={() => agreement.ok && accept.mutate(agreement.times)} data-testid="home-proposal-accept">
            <CheckIcon aria-hidden />
            {accept.isPending ? t("accepting") : t("accept")}
          </Button>
        ) : null}
        {caps?.canDecline ? (
          <ReasonAction
            testId="home-proposal-decline"
            label={t("decline")}
            title={t("declineTitle")}
            description={t("declineBody")}
            confirmLabel={t("declineConfirm")}
            codes={FAMILY_REASONS}
            icon={XCircleIcon}
            run={(code) => declineProposal(requestId, code)}
            onDone={() => void replace()}
          />
        ) : null}
        {caps?.canCancel && !caps.canDecline ? (
          <ReasonAction
            testId="home-proposal-cancel"
            label={t("cancel")}
            title={t("cancelTitle")}
            confirmLabel={t("cancelConfirm")}
            codes={FAMILY_REASONS}
            icon={XCircleIcon}
            run={(code) => cancelFamilyRequest(requestId, code)}
            onDone={() => void replace()}
          />
        ) : null}
      </div>
    </section>
  );
}
