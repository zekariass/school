"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeftIcon, CheckIcon, GraduationCapIcon, XIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate, useFormatInstant } from "@/components/calendar-preference";
import { NothingHere } from "@/components/moderation/nothing-here";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { ToneBadge, useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Link } from "@/i18n/navigation";
import { ApiRequestError } from "@/lib/api-error";
import { P } from "@/lib/console/permissions";
import { decideDocument, decideQualification, decideRequest, fetchRequest, tk } from "@/lib/tutors/queries";
import type { ReasonCode, RequestDecisionCode, TutorItemDecision, TutorReviewDetail } from "@/lib/tutors/types";
import { QUALIFICATION_TYPES, REASON_CODES, VERIFICATION_STATUSES } from "@/lib/tutors/types";
import {
  awaitsDecision,
  itemDecisionBody,
  itemsAwaiting,
  knownOr,
  mandatoryNotAccepted,
  requestDecisionBody,
  verificationTone,
} from "@/lib/tutors/view";
import { useCan } from "./console-context";
import { ProblemNotice } from "./problem-notice";
import { ErrorNotice, LoadingRows } from "./states";
import { IssueDateDialog, ReasonDialog } from "./tutor-dialogs";
import { OpenFileButton, SuspendControls } from "./tutor-parts";

const isNotFound = (error: unknown) => error instanceof ApiRequestError && error.status === 404;

/**
 * One verification request as a reviewer sees it: the tutor's identity documents and qualifications. Opening it is
 * one audited, rate-limited read (`tutor.review.read`), so the query never refetches by itself and nothing is kept
 * once the screen is left (`gcTime` 0). The address holds the request id only; the page title is fixed. Documents open
 * in a new tab on a button press through the API's signed link and are never drawn into the page or stored.
 */
export function TutorRequestView({ requestId }: { requestId: string }) {
  const t = useTranslations("console.tutors");
  const canReview = useCan(P.tutorsReview);
  const detail = useQuery({
    queryKey: tk.detail(requestId),
    queryFn: () => fetchRequest(requestId),
    // Each read is counted and audited: no automatic refetching, and nothing is kept once nobody looks at it.
    gcTime: 0,
    staleTime: Infinity,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    retry: false,
    enabled: canReview,
  });

  const back = (
    <Link href="/platform/tutors" className="inline-flex w-fit items-center gap-2 text-sm font-semibold text-muted-foreground hover:text-foreground">
      <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
      {t("back")}
    </Link>
  );

  if (!canReview) return <NothingHere homeHref="/platform" />;
  if (detail.isPending) {
    return (
      <div className={pageContainerClass("wide")}>
        {back}
        <LoadingRows rows={3} />
      </div>
    );
  }
  if (detail.isError) {
    return (
      <div className={pageContainerClass("wide")}>
        {back}
        {isNotFound(detail.error) ? (
          <NothingHere homeHref="/platform/tutors" />
        ) : detail.error instanceof ApiRequestError && detail.error.problem ? (
          <ProblemNotice error={detail.error} fallback={t("loadFailed")} />
        ) : (
          <ErrorNotice message={t("loadFailed")} onRetry={() => void detail.refetch()} />
        )}
      </div>
    );
  }
  return (
    <div className={pageContainerClass("wide")}>
      {back}
      <TutorRequestPanel requestId={requestId} detail={detail.data} />
    </div>
  );
}

/** The request exactly as the API returned it, with the review controls (shown by the request's status). */
export function TutorRequestPanel({ requestId, detail }: { requestId: string; detail: TutorReviewDetail }) {
  const t = useTranslations("console.tutors");
  const tt = useTranslations("tutors");
  const formatInstant = useFormatInstant();
  const formatDate = useFormatDate();
  const queryClient = useQueryClient();
  const open = awaitsDecision(detail);

  /** The answer of a decision is the whole request again: keep it in place of the old one and refresh the lists. */
  const accept = async (next: TutorReviewDetail) => {
    queryClient.setQueryData(tk.detail(requestId), next);
    await queryClient.invalidateQueries({ queryKey: tk.queueAll });
  };
  const reload = async () => {
    await queryClient.invalidateQueries({ queryKey: tk.queueAll });
    await queryClient.invalidateQueries({ queryKey: tk.listings });
  };

  const facts: Array<[string, React.ReactNode]> = [
    [t("request.country"), detail.countryCode ?? "—"],
    [t("request.phone"), detail.maskedPhone ?? "—"],
    [t("request.profileStatus"), tt(`status.verification.${knownOr(detail.profileStatus, VERIFICATION_STATUSES, "UNVERIFIED")}`)],
    [t("request.submitted"), detail.submittedAt ? formatInstant(detail.submittedAt) : "—"],
    [t("request.reviewed"), detail.reviewedAt ? formatInstant(detail.reviewedAt) : "—"],
  ];

  return (
    <div className="flex flex-col gap-6" data-testid="tutor-request" data-status={detail.status}>
      <PageHeader
        icon={GraduationCapIcon}
        title={detail.displayName ?? t("request.tutor")}
        description={t(`origin.${knownOr(detail.origin, ["NEW", "CHANGE", "EXPIRY"], "NEW")}`)}
        actions={<ToneBadge tone={verificationTone(detail.profileStatus)}>{t(`status.${knownOr(detail.status, ["PENDING_REVIEW", "NEEDS_INFO", "VERIFIED", "REJECTED", "DRAFT"], "DRAFT")}`)}</ToneBadge>}
      />
      <p className="text-sm text-muted-foreground">{t("request.openedNote")}</p>

      <Card>
        <CardContent>
          <dl className="grid gap-x-6 gap-y-3 sm:grid-cols-2">
            {facts.map(([label, value]) => (
              <div key={label} className="flex flex-col">
                <dt className="text-sm text-muted-foreground">{label}</dt>
                <dd className="font-semibold">{value}</dd>
              </div>
            ))}
            {detail.headline ? (
              <div className="flex flex-col sm:col-span-2">
                <dt className="text-sm text-muted-foreground">{t("request.headline")}</dt>
                <dd className="font-semibold">{detail.headline}</dd>
              </div>
            ) : null}
            {detail.reasonCode ? (
              <div className="flex flex-col">
                <dt className="text-sm text-muted-foreground">{t("reasonLabel")}</dt>
                <dd className="font-semibold">{t(`reason.${knownOr(detail.reasonCode, REASON_CODES, "OTHER")}`)}</dd>
              </div>
            ) : null}
            {detail.reviewerNotes ? (
              <div className="flex flex-col sm:col-span-2">
                <dt className="text-sm text-muted-foreground">{t("request.notes")}</dt>
                <dd className="whitespace-pre-wrap">{detail.reviewerNotes}</dd>
              </div>
            ) : null}
          </dl>
        </CardContent>
      </Card>

      {!open ? <p className="text-sm text-muted-foreground">{t("request.notWaiting")}</p> : null}

      <Card>
        <CardHeader>
          <CardTitle>{t("request.documents")}</CardTitle>
        </CardHeader>
        <CardContent>
          {(detail.documents ?? []).length === 0 ? (
            <p className="text-muted-foreground">{t("request.noDocuments")}</p>
          ) : (
            <ul className="flex flex-col gap-3" data-testid="tutor-review-documents">
              {(detail.documents ?? []).map((document) => (
                <ItemRow
                  key={document.requirementCode}
                  title={document.requirementName ?? document.requirementCode ?? ""}
                  caption={[
                    document.mandatory ? t("request.mandatory") : t("request.optional"),
                    document.validityMonths ? t("request.validity", { months: document.validityMonths }) : undefined,
                    document.expiresOn ? t("request.expiresOn", { date: formatDate(document.expiresOn) }) : undefined,
                    document.retired ? t("request.retiredRequirement") : undefined,
                  ]
                    .filter(Boolean)
                    .join(" · ")}
                  validityMonths={document.validityMonths}
                  status={document.status}
                  statusLabel={t(`request.documentStatus.${document.status ?? "PENDING"}`)}
                  reasonCode={document.reasonCode}
                  mediaId={document.mediaId}
                  mimeType={document.mimeType}
                  editable={open}
                  decide={(body) => decideDocument(requestId, document.requirementCode ?? "", body)}
                  onDecided={accept}
                  decidedStatus="ACCEPTED"
                  rejectedStatus="REJECTED"
                />
              ))}
            </ul>
          )}
        </CardContent>
      </Card>

      <Card>
        <CardHeader>
          <CardTitle>{t("request.qualifications")}</CardTitle>
        </CardHeader>
        <CardContent>
          {(detail.qualifications ?? []).length === 0 ? (
            <p className="text-muted-foreground">{t("request.noQualifications")}</p>
          ) : (
            <ul className="flex flex-col gap-3" data-testid="tutor-review-qualifications">
              {(detail.qualifications ?? []).map((q) => (
                <ItemRow
                  key={q.id}
                  title={q.title ?? ""}
                  caption={[
                    tt(`qualificationType.${knownOr(q.type, QUALIFICATION_TYPES, "CERTIFICATE")}`),
                    q.institution,
                    q.yearAwarded ? t("request.year", { year: q.yearAwarded }) : undefined,
                  ]
                    .filter(Boolean)
                    .join(" · ")}
                  status={q.status}
                  statusLabel={t(`request.qualificationStatus.${q.status ?? "PENDING"}`)}
                  reasonCode={q.reasonCode}
                  mediaId={q.documentMediaId}
                  mimeType={q.documentMimeType}
                  editable={open}
                  decide={(body) => decideQualification(requestId, q.id ?? "", body)}
                  onDecided={accept}
                  decidedStatus="VERIFIED"
                  rejectedStatus="REJECTED"
                />
              ))}
            </ul>
          )}
        </CardContent>
      </Card>

      {open ? <DecisionCard requestId={requestId} detail={detail} onDecided={accept} /> : null}

      {detail.tutorId ? (
        <Card>
          <CardHeader>
            <CardTitle>{t("account.title")}</CardTitle>
          </CardHeader>
          <CardContent>
            <SuspendControls tutorId={detail.tutorId} status={detail.profileStatus} onDone={async () => { await reload(); await queryClient.invalidateQueries({ queryKey: tk.detail(requestId) }); }} />
          </CardContent>
        </Card>
      ) : null}
    </div>
  );
}

/** One document or qualification: its status, the file (opened on a press) and, while the request waits, accept and reject. */
function ItemRow({
  title,
  caption,
  status,
  statusLabel,
  reasonCode,
  mediaId,
  mimeType,
  editable,
  validityMonths,
  decide,
  onDecided,
  decidedStatus,
  rejectedStatus,
}: {
  title: string;
  caption: string;
  status: string | undefined;
  statusLabel: string;
  reasonCode: string | undefined;
  mediaId: string | undefined;
  mimeType: string | undefined;
  editable: boolean;
  /** Set for a document of a requirement with a validity period: accepting then needs the issue date printed on it. */
  validityMonths?: number | undefined;
  decide: (body: TutorItemDecision) => Promise<TutorReviewDetail>;
  onDecided: (detail: TutorReviewDetail) => Promise<void>;
  decidedStatus: string;
  rejectedStatus: string;
}) {
  const t = useTranslations("console.tutors");
  const problemText = useProblemText();
  const [rejecting, setRejecting] = useState(false);
  const [dating, setDating] = useState(false);

  const mutate = useMutation({
    gcTime: 0,
    mutationFn: decide,
    onSuccess: async (next) => {
      setRejecting(false);
      setDating(false);
      await onDecided(next);
    },
  });
  const run = (decision: "ACCEPTED" | "REJECTED", reason: ReasonCode | "", issuedOn?: string) => {
    const result = itemDecisionBody(decision, reason, issuedOn);
    if (result.ok) mutate.mutate(result.body);
  };
  const tone = status === decidedStatus ? "good" : status === rejectedStatus ? "bad" : "neutral";

  return (
    <li className="flex flex-col gap-2 rounded-2xl border p-4" data-testid="tutor-review-item" data-status={status}>
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div className="min-w-0">
          <p className="font-semibold">{title}</p>
          <p className="text-sm text-muted-foreground">{caption}</p>
        </div>
        <ToneBadge tone={tone}>{statusLabel}</ToneBadge>
      </div>
      {reasonCode ? (
        <p className="text-sm text-muted-foreground">
          {t("reasonLabel")}: {t(`reason.${knownOr(reasonCode, REASON_CODES, "OTHER")}`)}
        </p>
      ) : null}
      <div className="flex flex-wrap items-start gap-2">
        {mediaId ? <OpenFileButton mediaId={mediaId} mimeType={mimeType} /> : <span className="text-sm text-muted-foreground">{t("request.noFile")}</span>}
        {editable && status !== decidedStatus ? (
          <Button
            type="button"
            size="sm"
            onClick={() => (validityMonths ? setDating(true) : run("ACCEPTED", ""))}
            disabled={mutate.isPending}
            data-testid="tutor-item-accept"
          >
            <CheckIcon className="size-4" aria-hidden />
            {t("item.accept")}
          </Button>
        ) : null}
        {editable && status !== rejectedStatus ? (
          <Button type="button" size="sm" variant="outline" onClick={() => setRejecting(true)} disabled={mutate.isPending} data-testid="tutor-item-reject">
            <XIcon className="size-4" aria-hidden />
            {t("item.reject")}
          </Button>
        ) : null}
      </div>
      {dating ? (
        <IssueDateDialog
          months={validityMonths ?? 0}
          pending={mutate.isPending}
          error={mutate.isError ? problemText(mutate.error, t("loadFailed")) : null}
          onSubmit={(issuedOn) => run("ACCEPTED", "", issuedOn)}
          onClose={() => setDating(false)}
        />
      ) : null}
      {mutate.isError && !rejecting && !dating ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {problemText(mutate.error, t("loadFailed"))}
        </p>
      ) : null}
      {rejecting ? (
        <ReasonDialog
          icon={XIcon}
          title={t("item.rejectTitle")}
          description={t("item.rejectBody")}
          confirmLabel={t("item.rejectConfirm")}
          pending={mutate.isPending}
          error={mutate.isError ? problemText(mutate.error, t("loadFailed")) : null}
          onSubmit={(reason) => run("REJECTED", reason)}
          onClose={() => setRejecting(false)}
        />
      ) : null}
    </li>
  );
}

/** VERIFY, ask for more or reject. Verifying needs every required document accepted (the API enforces it and its sentence is shown). */
function DecisionCard({ requestId, detail, onDecided }: { requestId: string; detail: TutorReviewDetail; onDecided: (detail: TutorReviewDetail) => Promise<void> }) {
  const t = useTranslations("console.tutors");
  const problemText = useProblemText();
  const [decision, setDecision] = useState<RequestDecisionCode | null>(null);
  const awaiting = itemsAwaiting(detail);
  const openRequired = mandatoryNotAccepted(detail);

  const decide = useMutation({
    gcTime: 0,
    mutationFn: async (body: Parameters<typeof decideRequest>[1]) => decideRequest(requestId, body),
    onSuccess: async (next) => {
      setDecision(null);
      await onDecided(next);
    },
  });

  const copy = {
    VERIFY: { title: t("decide.dialogVerify"), icon: CheckIcon },
    NEEDS_INFO: { title: t("decide.dialogNeedsInfo"), icon: GraduationCapIcon },
    REJECT: { title: t("decide.dialogReject"), icon: XIcon },
  } as const;

  return (
    <Card>
      <CardHeader>
        <CardTitle>{t("decide.title")}</CardTitle>
        <CardDescription>{t("decide.hint")}</CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <ul className="text-sm text-muted-foreground">
          <li>{t("request.awaiting", { count: awaiting })}</li>
          <li>{t("request.mandatoryOpen", { count: openRequired })}</li>
        </ul>
        <div className="flex flex-wrap gap-2">
          <Button type="button" onClick={() => setDecision("VERIFY")} data-testid="tutor-decide-verify">
            {t("decide.VERIFY")}
          </Button>
          <Button type="button" variant="outline" onClick={() => setDecision("NEEDS_INFO")} data-testid="tutor-decide-needs-info">
            {t("decide.NEEDS_INFO")}
          </Button>
          <Button type="button" variant="destructive" onClick={() => setDecision("REJECT")} data-testid="tutor-decide-reject">
            {t("decide.REJECT")}
          </Button>
        </div>
      </CardContent>
      {decision ? (
        <ReasonDialog
          key={decision}
          icon={copy[decision].icon}
          title={copy[decision].title}
          description={t("decide.dialogBody")}
          confirmLabel={t("decide.confirm")}
          showReason={decision !== "VERIFY"}
          withNote
          pending={decide.isPending}
          error={decide.isError ? problemText(decide.error, t("loadFailed")) : null}
          onSubmit={(reason, note) => {
            const result = requestDecisionBody(decision, reason, note);
            if (result.ok) decide.mutate(result.body);
          }}
          onClose={() => {
            decide.reset();
            setDecision(null);
          }}
        />
      ) : null}
    </Card>
  );
}
