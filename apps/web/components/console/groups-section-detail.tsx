"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeftIcon, XIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { EnrolmentChip, SectionChip, SessionChip } from "@/components/groups/parts";
import { useAmount, useWhen } from "@/components/lessons/hooks";
import { LessonReasonDialog } from "@/components/lessons/reason-dialog";
import { NothingHere } from "@/components/moderation/nothing-here";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { ApiRequestError } from "@/lib/api-error";
import { P } from "@/lib/console/permissions";
import { fetchOpsSection, gk, opsCancelEnrolment, opsCancelSection } from "@/lib/groups/queries";
import { firstInstantOf, opsEnrolmentHref, shortId } from "@/lib/groups/rules";
import { GROUP_PLATFORM_CANCEL_REASONS, type PlatformCancelReason, type PlatformEnrolment, type PlatformSection } from "@/lib/groups/types";
import { knownCancelCode, refundLineOf } from "@/lib/lessons/rules";
import { useCan } from "./console-context";
import { ErrorNotice, LoadingRows } from "./states";
import { SECTION_ICONS } from "./section-icons";

type Dialog = { kind: "section" } | { kind: "enrolment"; id: string } | null;

/**
 * One weekly time for platform operations (`/platform/tutoring/groups/{id}`): the rhythm, the money, the seats, the cancellation,
 * the sessions and every enrolment as ids, a state, the money and its refunds. **No name of a child, a family or a tutor, and no
 * text.** Opening it is one read of the operations API (rate limited), so it never refetches by itself and nothing is kept once the
 * screen is left. Cancelling a time or an enrolment needs `platform.tutoring.manage` and a reason from the platform's closed
 * list; the API's refusals are shown inside the dialog in its words.
 */
export function OpsGroupSectionDetail({ sectionId }: { sectionId: string }) {
  const t = useTranslations("groupClasses.ops");
  const manage = useCan(P.tutoringManage);
  const finance = useCan(P.tutoringFinance);
  const allowed = manage || finance;
  const problemText = useProblemText();
  const section = useQuery({
    queryKey: gk.opsSection(sectionId),
    queryFn: () => fetchOpsSection(sectionId),
    gcTime: 0,
    staleTime: Infinity,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    retry: false,
    enabled: allowed,
  });
  if (!allowed) return <NothingHere homeHref="/platform" />;
  if (section.error instanceof ApiRequestError && section.error.status === 404) return <NothingHere homeHref="/platform" />;
  return (
    <div className={pageContainerClass("narrow")}>
      <Link href="/platform/tutoring/groups" className="inline-flex w-fit items-center gap-2 text-sm font-semibold text-muted-foreground hover:text-foreground">
        <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
        {t("back")}
      </Link>
      <PageHeader icon={SECTION_ICONS.tutoringGroups} title={t("detail.title")} />
      {section.isPending ? <LoadingRows rows={4} /> : null}
      {section.isError ? <ErrorNotice message={problemText(section.error, t("loadFailed"))} onRetry={() => void section.refetch()} /> : null}
      {section.data ? <Detail section={section.data} canManage={manage} /> : null}
    </div>
  );
}

function Detail({ section, canManage }: { section: PlatformSection; canManage: boolean }) {
  const t = useTranslations("groupClasses.ops.detail");
  const tc = useTranslations("lessons.reasons.cancel");
  const tb = useTranslations("lessons.cancelledBy");
  const to = useTranslations("groupClasses.ops");
  const when = useWhen();
  const amount = useAmount();
  const problemText = useProblemText();
  const client = useQueryClient();
  const [dialog, setDialog] = useState<Dialog>(null);
  const live = section.status !== "CANCELLED" && section.status !== "COMPLETED";
  const cancel = useMutation({
    gcTime: 0,
    mutationFn: (vars: { reason: PlatformCancelReason; enrolmentId?: string }) => (vars.enrolmentId ? opsCancelEnrolment(vars.enrolmentId, vars.reason) : opsCancelSection(section.id ?? "", vars.reason)),
    onSuccess: async (updated) => {
      // The answer is the section as it is now: it replaces what is on the screen.
      client.setQueryData(gk.opsSection(section.id ?? ""), updated);
      await client.invalidateQueries({ queryKey: [...gk.opsRoot, "sections"] });
      setDialog(null);
    },
  });
  const first = firstInstantOf(section);
  const c = section.cancellation;
  const known = (["FAMILY", "TUTOR", "PLATFORM"] as const).find((role) => role === c?.byRole);

  return (
    <>
      <dl className="grid gap-x-6 gap-y-3 rounded-3xl border bg-card p-5 text-sm sm:grid-cols-[11rem_1fr]" data-testid="ops-group-detail">
        <dt className="text-muted-foreground">{t("section")}</dt>
        <dd className="font-mono text-xs font-semibold">{shortId(section.id)}</dd>
        <dt className="text-muted-foreground">{t("tutor")}</dt>
        <dd className="font-mono text-xs font-semibold">{shortId(section.tutorId)}</dd>
        <dt className="text-muted-foreground">{t("state")}</dt>
        <dd>
          <SectionChip status={section.status} />
        </dd>
        <dt className="text-muted-foreground">{t("when")}</dt>
        <dd>{when.range(first, undefined) || section.firstSessionOn}</dd>
        <dt className="text-muted-foreground">{t("price")}</dt>
        <dd className="font-semibold tabular-nums">
          {amount(section.pricePerSessionMinor, section.currencyCode)} × {section.sessionCount}
        </dd>
        <dt className="text-muted-foreground">{t("seats")}</dt>
        <dd>{to("row.seats", { taken: section.seatsTaken ?? 0, min: section.minLearners ?? 0, max: section.maxLearners ?? 0, paid: section.confirmed ?? 0 })}</dd>
        {section.enrolmentDeadline ? (
          <>
            <dt className="text-muted-foreground">{t("deadline")}</dt>
            <dd>
              {when.day(section.enrolmentDeadline)}, {when.clock(section.enrolmentDeadline)}
            </dd>
          </>
        ) : null}
        <dt className="text-muted-foreground">{t("tutorCancellations")}</dt>
        <dd>{section.tutorCancellations ?? 0}</dd>
        {c ? (
          <>
            <dt className="text-muted-foreground">{t("cancelled")}</dt>
            <dd data-testid="ops-group-cancelled">
              {known ? tb(known) : t("cancelledGeneric")}
              {c.reasonCode ? ` · ${c.reasonCode === "MIN_NOT_REACHED" ? t("minNotReached") : tc(knownCancelCode(c.reasonCode))}` : ""}
            </dd>
          </>
        ) : null}
      </dl>

      {canManage && live ? (
        <div>
          <Button type="button" variant="outline" className="min-h-11" onClick={() => setDialog({ kind: "section" })} data-testid="ops-cancel-section">
            <XIcon aria-hidden />
            {t("cancelSection")}
          </Button>
        </div>
      ) : null}

      {(section.sessions ?? []).length > 0 ? (
        <section aria-labelledby="ops-group-sessions" className="flex flex-col gap-2">
          <h2 id="ops-group-sessions" className="text-lg font-semibold">
            {t("sessions")}
          </h2>
          <ol className="flex flex-col gap-2" data-testid="ops-group-sessions">
            {[...(section.sessions ?? [])]
              .sort((a, b) => (a.seq ?? 0) - (b.seq ?? 0))
              .map((session) => (
                <li key={session.id} className="flex flex-wrap items-center justify-between gap-2 rounded-xl border bg-card p-3 text-sm">
                  <span>
                    {t("sessionNumber", { number: session.seq ?? 0 })} · {when.range(session.startsAt, session.endsAt)}
                  </span>
                  <span className="flex items-center gap-2">
                    <span className="text-muted-foreground">{t("attended", { count: session.learnersAttended ?? 0 })}</span>
                    <SessionChip status={session.status} />
                  </span>
                </li>
              ))}
          </ol>
        </section>
      ) : null}

      <section aria-labelledby="ops-group-enrolments" className="flex flex-col gap-2">
        <h2 id="ops-group-enrolments" className="text-lg font-semibold">
          {t("enrolments")}
        </h2>
        {(section.enrolments ?? []).length === 0 ? <p className="text-sm text-muted-foreground">{t("noEnrolments")}</p> : null}
        <ul className="flex flex-col gap-2" data-testid="ops-group-enrolments">
          {(section.enrolments ?? []).map((enrolment) => (
            <EnrolmentLine key={enrolment.id} enrolment={enrolment} canCancel={canManage && (enrolment.status === "HELD" || enrolment.status === "CONFIRMED")} onCancel={() => setDialog({ kind: "enrolment", id: enrolment.id ?? "" })} />
          ))}
        </ul>
      </section>

      {dialog ? (
        <LessonReasonDialog
          title={dialog.kind === "section" ? t("cancelSectionTitle") : t("cancelEnrolmentTitle")}
          description={dialog.kind === "section" ? t("cancelSectionBody") : t("cancelEnrolmentBody")}
          confirmLabel={t("cancelConfirm")}
          reasonLabel={t("reason")}
          codes={GROUP_PLATFORM_CANCEL_REASONS}
          codeText={(code) => tc(code)}
          pending={cancel.isPending}
          error={cancel.isError ? problemText(cancel.error, t("actionFailed")) : null}
          onSubmit={(reason) => cancel.mutate(dialog.kind === "enrolment" ? { reason, enrolmentId: dialog.id } : { reason })}
          onClose={() => {
            cancel.reset();
            setDialog(null);
          }}
        />
      ) : null}
    </>
  );
}

/** One enrolment: its id, state, money and refunds. Never the family's or the child's name. */
function EnrolmentLine({ enrolment, canCancel, onCancel }: { enrolment: PlatformEnrolment; canCancel: boolean; onCancel: () => void }) {
  const t = useTranslations("groupClasses.ops.detail");
  const tr = useTranslations("lessons.refund");
  const amount = useAmount();
  return (
    <li className="flex flex-col gap-2 rounded-xl border bg-card p-3 text-sm" data-testid="ops-group-enrolment" data-status={enrolment.status}>
      <div className="flex flex-wrap items-center justify-between gap-2">
        <Link href={opsEnrolmentHref(enrolment.id ?? "")} className="font-mono text-xs font-semibold underline underline-offset-2" data-testid="ops-enrolment-link">
          {shortId(enrolment.id)}
        </Link>
        <span className="flex items-center gap-2">
          <span className="font-semibold tabular-nums">{amount(enrolment.amountMinor, enrolment.currencyCode)}</span>
          <EnrolmentChip status={enrolment.status} />
        </span>
      </div>
      <p className="text-muted-foreground">{t("sessionsPaid", { count: enrolment.sessionsPaid ?? 0, kept: enrolment.keptSessions ?? 0 })}</p>
      {(enrolment.refunds ?? []).map((refund) => {
        const line = refundLineOf(refund);
        return line ? (
          <p key={refund.id} data-line={line}>
            {tr(line, { amount: amount(refund.amountMinor, refund.currencyCode) })}
          </p>
        ) : null;
      })}
      {canCancel ? (
        <div>
          <Button type="button" variant="outline" size="sm" className="min-h-11" onClick={onCancel} data-testid="ops-cancel-enrolment">
            {t("cancelEnrolment")}
          </Button>
        </div>
      ) : null}
    </li>
  );
}
