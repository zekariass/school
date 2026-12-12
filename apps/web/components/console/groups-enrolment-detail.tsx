"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeftIcon, RotateCcwIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { EnrolmentChip, SessionChip } from "@/components/groups/parts";
import { useAmount, useWhen } from "@/components/lessons/hooks";
import { LessonReasonDialog } from "@/components/lessons/reason-dialog";
import { NothingHere } from "@/components/moderation/nothing-here";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { ApiRequestError } from "@/lib/api-error";
import { P } from "@/lib/console/permissions";
import { fetchOpsEnrolment, financeRefundSessions, gk } from "@/lib/groups/queries";
import { opsSectionHref, refundSelectionTotal, refundableSessions } from "@/lib/groups/rules";
import type { PlatformEnrolment } from "@/lib/groups/types";
import { referenceOf, refundLineOf } from "@/lib/lessons/rules";
import { REFUND_REASONS, type PlatformRefundReason } from "@/lib/lessons/types";
import { useCan } from "./console-context";
import { SECTION_ICONS } from "./section-icons";
import { ErrorNotice, LoadingRows } from "./states";

/**
 * One group enrolment for the console (`/platform/tutoring/group-enrolments/{id}`, M47c): ids, money, states, refunds and, per
 * session, the share it paid and what became of it (paid, refunded, released, disputed). **No name, no text.** Opening it is one
 * audited, rate-limited read (`gcTime` 0, never refetched by itself). Finance (`platform.tutoring.finance`) may refund one or more
 * held sessions after settlement: only the ones the API marks `refundable`, with a reason from the closed list; the API checks the
 * cap, the open disputes, the own-class rule and the second person again, and its refusals are shown in its words.
 */
export function OpsGroupEnrolmentDetail({ enrolmentId }: { enrolmentId: string }) {
  const t = useTranslations("groupClasses.refundSessions");
  const manage = useCan(P.tutoringManage);
  const finance = useCan(P.tutoringFinance);
  const allowed = manage || finance;
  const problemText = useProblemText();
  const enrolment = useQuery({
    queryKey: gk.opsEnrolment(enrolmentId),
    queryFn: () => fetchOpsEnrolment(enrolmentId),
    gcTime: 0,
    staleTime: Infinity,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    retry: false,
    enabled: allowed,
  });
  if (!allowed) return <NothingHere homeHref="/platform" />;
  if (enrolment.error instanceof ApiRequestError && enrolment.error.status === 404) return <NothingHere homeHref="/platform" />;
  const sectionId = enrolment.data?.sectionId;
  return (
    <div className={pageContainerClass("narrow")}>
      <Link href={sectionId ? opsSectionHref(sectionId) : "/platform/tutoring/groups"} className="inline-flex w-fit items-center gap-2 text-sm font-semibold text-muted-foreground hover:text-foreground">
        <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
        {t("back")}
      </Link>
      <PageHeader icon={SECTION_ICONS.tutoringGroups} title={t("title")} />
      {enrolment.isPending ? <LoadingRows rows={4} /> : null}
      {enrolment.isError ? <ErrorNotice message={problemText(enrolment.error, t("loadFailed"))} onRetry={() => void enrolment.refetch()} /> : null}
      {enrolment.data ? <Detail enrolment={enrolment.data} canRefund={finance} /> : null}
    </div>
  );
}

function Detail({ enrolment, canRefund }: { enrolment: PlatformEnrolment; canRefund: boolean }) {
  const t = useTranslations("groupClasses.refundSessions");
  const tr = useTranslations("lessons.refund");
  const tl = useTranslations("lessons.ops.detail");
  const when = useWhen();
  const amount = useAmount();
  const problemText = useProblemText();
  const client = useQueryClient();
  const [chosen, setChosen] = useState<ReadonlySet<string>>(new Set());
  const [open, setOpen] = useState(false);
  const id = enrolment.id ?? "";
  const sessions = [...(enrolment.sessions ?? [])].sort((a, b) => (a.seq ?? 0) - (b.seq ?? 0));
  const refundable = refundableSessions(sessions);
  const total = refundSelectionTotal(sessions, chosen);
  const refund = useMutation({
    gcTime: 0,
    mutationFn: (code: PlatformRefundReason) => financeRefundSessions(id, [...chosen], code),
    onSuccess: async (fresh) => {
      client.setQueryData(gk.opsEnrolment(id), fresh);
      await client.invalidateQueries({ queryKey: gk.opsRoot });
      setChosen(new Set());
      setOpen(false);
    },
  });
  const toggle = (sessionId: string, on: boolean) => {
    const next = new Set(chosen);
    if (on) next.add(sessionId);
    else next.delete(sessionId);
    setChosen(next);
  };
  const reference = referenceOf(enrolment.reference);

  return (
    <>
      <div className="flex flex-wrap items-center gap-3">
        <EnrolmentChip status={enrolment.status} />
      </div>
      <dl className="grid gap-x-6 gap-y-3 rounded-3xl border bg-card p-5 text-sm sm:grid-cols-[12rem_1fr]" data-testid="ops-enrolment-detail">
        {reference ? (
          <>
            <dt className="text-muted-foreground">{t("reference")}</dt>
            <dd className="font-mono font-semibold">{reference}</dd>
          </>
        ) : null}
        <dt className="text-muted-foreground">{t("enrolment")}</dt>
        <dd className="font-mono text-xs break-all">{enrolment.id}</dd>
        <dt className="text-muted-foreground">{t("bookedBy")}</dt>
        <dd className="font-mono text-xs break-all">{enrolment.bookedBy}</dd>
        <dt className="text-muted-foreground">{t("amount")}</dt>
        <dd className="font-semibold tabular-nums">
          {amount(enrolment.amountMinor, enrolment.currencyCode)}
          {enrolment.commissionBps !== undefined ? ` · ${tl("commission", { percent: enrolment.commissionBps / 100 })}` : ""}
        </dd>
      </dl>

      {(enrolment.refunds ?? []).length > 0 ? (
        <section className="flex flex-col gap-1 rounded-3xl border bg-card p-5 text-sm" aria-label={tr("title")} data-testid="ops-enrolment-refunds">
          <h2 className="text-lg font-semibold">{tr("title")}</h2>
          {(enrolment.refunds ?? []).map((r) => {
            const line = refundLineOf(r);
            return line ? (
              <p key={r.id} data-line={line}>
                {tr(line, { amount: amount(r.amountMinor, r.currencyCode) })}
              </p>
            ) : null;
          })}
        </section>
      ) : null}

      <section aria-labelledby="ops-enrolment-sessions" className="flex flex-col gap-2">
        <h2 id="ops-enrolment-sessions" className="text-lg font-semibold">
          {t("sessions")}
        </h2>
        {canRefund && refundable.length > 0 ? <p className="text-sm text-muted-foreground">{t("hint")}</p> : null}
        <ol className="flex flex-col gap-2" data-testid="ops-enrolment-sessions">
          {sessions.map((s) => {
            const sid = s.sessionId ?? "";
            const selectable = canRefund && s.refundable === true;
            return (
              <li key={sid} className="flex flex-wrap items-center justify-between gap-2 rounded-xl border bg-card p-3 text-sm" data-testid="ops-enrolment-session" data-refundable={s.refundable ? "true" : "false"}>
                <span className="flex items-center gap-3">
                  {selectable ? (
                    <input
                      id={`refund-${sid}`}
                      type="checkbox"
                      className="size-5 accent-primary"
                      checked={chosen.has(sid)}
                      onChange={(event) => toggle(sid, event.target.checked)}
                      aria-label={t("choose", { number: s.seq ?? 0 })}
                      data-testid="refund-session-choice"
                    />
                  ) : null}
                  <span>
                    {t("sessionNumber", { number: s.seq ?? 0 })}
                    {s.startsAt ? ` · ${when.day(s.startsAt)}, ${when.clock(s.startsAt)}` : ""}
                  </span>
                </span>
                <span className="flex flex-wrap items-center gap-2">
                  <span className="font-semibold tabular-nums">{amount(s.shareMinor, enrolment.currencyCode)}</span>
                  {s.refunded ? <span className="text-xs font-semibold text-muted-foreground">{t("refunded")}</span> : null}
                  {s.released ? <span className="text-xs font-semibold text-muted-foreground">{t("released")}</span> : null}
                  {s.disputeStatus === "OPEN" ? <span className="rounded-full bg-destructive/10 px-2 py-0.5 text-xs font-semibold text-destructive">{t("disputed")}</span> : null}
                  <SessionChip status={s.status} />
                </span>
              </li>
            );
          })}
        </ol>
      </section>

      {canRefund && refundable.length > 0 ? (
        <div className="flex flex-col gap-2">
          <Button type="button" variant="outline" className="min-h-11 self-start" disabled={chosen.size === 0} onClick={() => setOpen(true)} data-testid="refund-sessions">
            <RotateCcwIcon aria-hidden />
            {chosen.size > 0 ? t("buttonAmount", { amount: amount(total, enrolment.currencyCode) }) : t("button")}
          </Button>
        </div>
      ) : null}

      {open ? (
        <LessonReasonDialog
          title={t("dialogTitle")}
          description={t("dialogBody", { amount: amount(total, enrolment.currencyCode) })}
          confirmLabel={t("confirm")}
          reasonLabel={t("reason")}
          codes={REFUND_REASONS}
          codeText={(code) => tl(`refundReasons.${code}`)}
          pending={refund.isPending}
          error={refund.isError ? problemText(refund.error, t("failed")) : null}
          onSubmit={(code) => refund.mutate(code)}
          onClose={() => {
            refund.reset();
            setOpen(false);
          }}
        />
      ) : null}
    </>
  );
}
