"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeftIcon, CheckIcon, FlagIcon, RotateCcwIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useAmount, useWhen } from "@/components/lessons/hooks";
import { LessonReasonDialog } from "@/components/lessons/reason-dialog";
import { NothingHere } from "@/components/moderation/nothing-here";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { ApiRequestError } from "@/lib/api-error";
import { P } from "@/lib/console/permissions";
import { fetchOpsGroupDispute, gk, opsDecideGroupDispute } from "@/lib/groups/queries";
import { OPS_GROUP_DISPUTES_HREF, opsEnrolmentHref } from "@/lib/groups/rules";
import type { GroupDisputeOutcome, PlatformGroupDispute } from "@/lib/groups/types";
import { decisionReasonsFor, knownDecisionReason, referenceOf } from "@/lib/lessons/rules";
import type { DisputeDecisionReason } from "@/lib/lessons/types";
import { useCan } from "./console-context";
import { SECTION_ICONS } from "./section-icons";
import { ErrorNotice, LoadingRows } from "./states";

/**
 * One dispute of a held group session (`/platform/tutoring/group-disputes/{id}`, M47c): ids, the session, the share, whether the
 * tutor's earning of it was released, the reason and **the family's note** (plain text). Opening it is one audited, rate-limited read,
 * so it never refetches by itself and nothing is kept once the screen is left (`gcTime` 0). Operations decide an open dispute:
 * COMPLETED (the tutor keeps the share) or REFUNDED (the share comes back; the earning is reversed), with a reason from the closed
 * list; the API refuses a decision about one's own class (`tutoring.own_lesson`) and that refusal is shown in its words.
 */
export function OpsGroupDisputeDetail({ disputeId }: { disputeId: string }) {
  const t = useTranslations("groupClasses.disputes");
  const manage = useCan(P.tutoringManage);
  const problemText = useProblemText();
  const dispute = useQuery({
    queryKey: gk.opsDispute(disputeId),
    queryFn: () => fetchOpsGroupDispute(disputeId),
    gcTime: 0,
    staleTime: Infinity,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    retry: false,
    enabled: manage,
  });
  if (!manage) return <NothingHere homeHref="/platform" />;
  if (dispute.error instanceof ApiRequestError && dispute.error.status === 404) return <NothingHere homeHref="/platform" />;
  return (
    <div className={pageContainerClass("narrow")}>
      <Link href={OPS_GROUP_DISPUTES_HREF} className="inline-flex w-fit items-center gap-2 text-sm font-semibold text-muted-foreground hover:text-foreground">
        <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
        {t("back")}
      </Link>
      <PageHeader icon={SECTION_ICONS.tutoringGroupDisputes} title={t("detail.title")} />
      {dispute.isPending ? <LoadingRows rows={4} /> : null}
      {dispute.isError ? <ErrorNotice message={problemText(dispute.error, t("loadFailed"))} onRetry={() => void dispute.refetch()} /> : null}
      {dispute.data ? <Detail dispute={dispute.data} /> : null}
    </div>
  );
}

function Detail({ dispute }: { dispute: PlatformGroupDispute }) {
  const t = useTranslations("groupClasses.disputes.detail");
  const ts = useTranslations("groupClasses.disputes");
  const td = useTranslations("lessons.reasons.dispute");
  const tl = useTranslations("lessons.ops.detail");
  const when = useWhen();
  const amount = useAmount();
  const problemText = useProblemText();
  const client = useQueryClient();
  const [outcome, setOutcome] = useState<GroupDisputeOutcome | null>(null);
  const id = dispute.id ?? "";
  const open = dispute.status !== "DECIDED";
  const decide = useMutation({
    gcTime: 0,
    mutationFn: (vars: { outcome: GroupDisputeOutcome; code: DisputeDecisionReason }) => opsDecideGroupDispute(id, vars.outcome, vars.code),
    onSuccess: async (fresh) => {
      // The answer carries no note: the decided dispute replaces the one on the screen and keeps the words already shown.
      client.setQueryData(gk.opsDispute(id), { ...fresh, note: dispute.note });
      await client.invalidateQueries({ queryKey: [...gk.opsRoot, "disputes"] });
      setOutcome(null);
    },
  });
  const reference = referenceOf(dispute.reference);

  return (
    <>
      <dl className="grid gap-x-6 gap-y-3 rounded-3xl border bg-card p-5 text-sm sm:grid-cols-[12rem_1fr]" data-testid="group-dispute-detail">
        {reference ? (
          <>
            <dt className="text-muted-foreground">{t("reference")}</dt>
            <dd className="font-mono font-semibold">{reference}</dd>
          </>
        ) : null}
        <dt className="text-muted-foreground">{t("enrolment")}</dt>
        <dd>
          <Link href={opsEnrolmentHref(dispute.enrolmentId ?? "")} className="font-mono text-xs break-all underline underline-offset-2">
            {dispute.enrolmentId}
          </Link>
        </dd>
        <dt className="text-muted-foreground">{t("tutor")}</dt>
        <dd className="font-mono text-xs break-all">{dispute.tutorId}</dd>
        <dt className="text-muted-foreground">{t("bookedBy")}</dt>
        <dd className="font-mono text-xs break-all">{dispute.bookedBy}</dd>
        <dt className="text-muted-foreground">{t("session")}</dt>
        <dd className="font-semibold">
          {ts("row.session", { number: dispute.sessionSeq ?? 0 })}
          {dispute.sessionStartsAt ? ` · ${when.day(dispute.sessionStartsAt)}, ${when.clock(dispute.sessionStartsAt)}` : ""}
        </dd>
        <dt className="text-muted-foreground">{t("share")}</dt>
        <dd className="font-semibold tabular-nums">{amount(dispute.shareMinor, dispute.currencyCode)}</dd>
        <dt className="text-muted-foreground">{t("earning")}</dt>
        <dd data-testid="group-dispute-released">{dispute.released ? t("released") : t("pending")}</dd>
      </dl>

      <section className="flex flex-col gap-2 rounded-3xl border bg-card p-5 text-sm" aria-label={t("dispute")} data-testid="group-dispute">
        <h2 className="flex items-center gap-2 text-lg font-semibold">
          <FlagIcon className="size-5 text-primary" aria-hidden />
          {t("dispute")}
        </h2>
        <p>{open ? t("open") : dispute.outcome === "REFUNDED" ? t("decidedRefunded") : t("decidedCompleted")}</p>
        {dispute.reasonCode ? <p className="text-muted-foreground">{td(dispute.reasonCode)}</p> : null}
        {dispute.note ? (
          <p className="rounded-2xl bg-muted/60 p-3 whitespace-pre-wrap break-words" data-testid="group-dispute-note">
            {dispute.note}
          </p>
        ) : null}
        {dispute.decisionReason ? <p className="text-muted-foreground">{tl("decisionReason", { reason: tl(`decisionReasons.${knownDecisionReason(dispute.decisionReason)}`) })}</p> : null}
      </section>

      {open ? (
        <div className="flex flex-wrap gap-2" data-testid="group-dispute-actions">
          <Button type="button" className="min-h-11" onClick={() => setOutcome("COMPLETED")} data-testid="group-decide-completed">
            <CheckIcon aria-hidden />
            {t("decideCompleted")}
          </Button>
          <Button type="button" variant="outline" className="min-h-11" onClick={() => setOutcome("REFUNDED")} data-testid="group-decide-refunded">
            <RotateCcwIcon aria-hidden />
            {t("decideRefunded")}
          </Button>
        </div>
      ) : null}

      {outcome ? (
        <LessonReasonDialog
          title={outcome === "COMPLETED" ? t("decideCompletedTitle") : t("decideRefundedTitle")}
          description={outcome === "COMPLETED" ? t("decideCompletedBody") : t("decideRefundedBody")}
          confirmLabel={t("decideConfirm")}
          reasonLabel={t("reason")}
          codes={decisionReasonsFor(outcome)}
          codeText={(code) => tl(`decisionReasons.${code}`)}
          pending={decide.isPending}
          error={decide.isError ? problemText(decide.error, t("actionFailed")) : null}
          onSubmit={(code) => decide.mutate({ outcome, code })}
          onClose={() => {
            decide.reset();
            setOutcome(null);
          }}
        />
      ) : null}
    </>
  );
}
