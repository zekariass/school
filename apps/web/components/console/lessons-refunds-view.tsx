"use client";

import { useInfiniteQuery, useMutation, useQueryClient } from "@tanstack/react-query";
import { BanknoteArrowDownIcon, CheckIcon, FileSearchIcon, ReceiptIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { knownRefundReason } from "@/lib/payments/labels";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { useAmount, useWhen } from "@/components/lessons/hooks";
import { ChipGroup } from "@/components/moderation/chips";
import { NothingHere } from "@/components/moderation/nothing-here";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { FormDialog } from "@/components/school/form-dialog";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { ToneBadge, useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Link } from "@/i18n/navigation";
import { P } from "@/lib/console/permissions";
import { OPS_GC_MS, fetchOpsRefunds, lk, opsApproveRefund, opsRecordRefund } from "@/lib/lessons/queries";
import { gk } from "@/lib/groups/queries";
import { shortId } from "@/lib/lessons/ops";
import { returnReferenceProblem } from "@/lib/lessons/rules";
import { REFUND_STATUSES, type PlatformRefund, type RefundStatus } from "@/lib/lessons/types";
import { useCan } from "./console-context";
import { ProblemNotice } from "./problem-notice";
import { SECTION_ICONS } from "./section-icons";
import { EmptyNotice, LoadMore, LoadingRows } from "./states";

/**
 * `/platform/tutoring/refunds`: the refunds of individual lessons by state, oldest first (keyset paged). A refund is a record:
 * finance approves it, returns the money outside the system and records the return with its reference (no provider call is
 * made here). Above the second-approval limit the person who records it is not the person who approved it, and nobody
 * decides a lesson of their own: the API's refusals (`tutoring.refund_second_person`, `tutoring.refund_own`) are shown in the
 * dialog in its own words. Needs `platform.tutoring.finance`.
 */
export function OpsRefundsView() {
  const finance = useCan(P.tutoringFinance);
  if (!finance) return <NothingHere homeHref="/platform" />;
  return <Refunds />;
}

function Refunds() {
  const t = useTranslations("lessons.ops");
  const ts = useTranslations("lessons.ops.refundStatus");
  const [status, setStatus] = useState<RefundStatus>("REQUESTED");
  const query = useInfiniteQuery({
    queryKey: lk.opsRefunds(status),
    queryFn: ({ pageParam }) => fetchOpsRefunds(status, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    gcTime: OPS_GC_MS,
    refetchOnWindowFocus: false,
    retry: false,
  });
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];

  return (
    <div className={pageContainerClass("wide")}>
      <PageHeader icon={SECTION_ICONS.tutoringRefunds} title={t("refunds.title")} description={t("refunds.subtitle")} />
      <div className="rounded-2xl border bg-card p-3">
        <ChipGroup<RefundStatus>
          label={t("filters.status")}
          testId="refund-filter-status"
          value={status}
          options={REFUND_STATUSES.map((value) => ({ value, label: ts(value) }))}
          onChange={setStatus}
        />
      </div>
      {query.isPending ? <LoadingRows rows={3} /> : null}
      {query.isError ? <ProblemNotice error={query.error} fallback={t("loadFailed")} /> : null}
      {query.isSuccess && items.length === 0 ? <EmptyNotice icon={FileSearchIcon}>{t("refunds.empty")}</EmptyNotice> : null}
      <ul className="flex flex-col gap-3" data-testid="ops-refunds">
        {items.map((refund) => (
          <RefundRow key={refund.id} refund={refund} />
        ))}
      </ul>
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </div>
  );
}

/** One refund: the amount, the lesson it belongs to, the reason code and how far finance is, with the next step. */
export function RefundRow({ refund }: { refund: PlatformRefund }) {
  const t = useTranslations("lessons.ops");
  const ts = useTranslations("lessons.ops.refundStatus");
  const trr = useTranslations("lessons.ops.refundRow.reasons");
  const amount = useAmount();
  const when = useWhen();
  const [dialog, setDialog] = useState<"approve" | "record" | null>(null);
  const status = refund.status ?? "REQUESTED";
  return (
    <li className="flex flex-col gap-3 rounded-2xl border bg-card p-4" data-testid="ops-refund-row" data-status={status}>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0">
          <p className="text-lg font-bold tabular-nums">{amount(refund.amountMinor, refund.currencyCode)}</p>
          <p className="text-sm text-muted-foreground">
            {refund.groupEnrolmentId ? (
              // A group enrolment's refund (M47): the enrolment's id (and the session's, for one session's share); the console has no page by
              // enrolment id, so it is text, never a link.
              <span data-testid="refund-group">
                {t("refundRow.group")} <span className="font-mono text-xs font-semibold">{shortId(refund.groupEnrolmentId)}</span>
                {refund.groupSessionId ? ` · ${t("refundRow.groupSession")} ${shortId(refund.groupSessionId)}` : ""}
              </span>
            ) : (
              <>
                {t("refundRow.lesson")}{" "}
                <Link href={`/platform/tutoring/bookings/${refund.bookingId}`} className="font-mono text-xs font-semibold text-primary underline-offset-4 hover:underline">
                  {shortId(refund.bookingId)}
                </Link>
              </>
            )}
            {refund.reasonCode ? ` · ${trr(knownRefundReason(refund.reasonCode))}` : ""}
          </p>
          {refund.requestedAt ? <p className="text-sm text-muted-foreground">{t("refundRow.requested", { when: `${when.day(refund.requestedAt)}, ${when.clock(refund.requestedAt)}` })}</p> : null}
          {refund.returnReference ? (
            <p className="text-sm text-muted-foreground" data-testid="refund-reference">
              {t("refundRow.reference", { reference: refund.returnReference })}
            </p>
          ) : null}
        </div>
        <div className="flex flex-col items-end gap-1">
          <ToneBadge tone={status === "RECORDED" ? "good" : "neutral"}>{ts(status)}</ToneBadge>
          {refund.secondPersonRequired ? <span className="text-xs text-muted-foreground">{t("refundRow.secondPerson")}</span> : null}
        </div>
      </div>
      {status === "REQUESTED" ? (
        <div>
          <Button type="button" className="min-h-11" onClick={() => setDialog("approve")} data-testid="refund-approve">
            <CheckIcon aria-hidden />
            {t("refundRow.approve")}
          </Button>
        </div>
      ) : null}
      {status === "APPROVED" ? (
        <div>
          <Button type="button" className="min-h-11" onClick={() => setDialog("record")} data-testid="refund-record">
            <ReceiptIcon aria-hidden />
            {t("refundRow.record")}
          </Button>
        </div>
      ) : null}
      {dialog === "approve" ? <ApproveDialog refund={refund} onClose={() => setDialog(null)} /> : null}
      {dialog === "record" ? <RecordDialog refund={refund} onClose={() => setDialog(null)} /> : null}
    </li>
  );
}

function useRefreshRefunds() {
  const client = useQueryClient();
  return async () => {
    await client.invalidateQueries({ queryKey: [...lk.opsRoot, "refunds"] });
    await client.invalidateQueries({ queryKey: [...lk.opsRoot, "bookings"] });
    await client.invalidateQueries({ queryKey: gk.opsRoot });
  };
}

export function ApproveDialog({ refund, onClose }: { refund: PlatformRefund; onClose: () => void }) {
  const t = useTranslations("lessons.ops.approve");
  const problemText = useProblemText();
  const amount = useAmount();
  const refresh = useRefreshRefunds();
  const approve = useMutation({
    gcTime: 0,
    mutationFn: () => opsApproveRefund(refund.id ?? ""),
    onSuccess: async () => {
      await refresh();
      onClose();
    },
  });
  return (
    <ConfirmDialog
      destructive={false}
      title={t("title")}
      description={t("body", { amount: amount(refund.amountMinor, refund.currencyCode) })}
      confirmLabel={t("confirm")}
      pending={approve.isPending}
      error={approve.isError ? problemText(approve.error, t("failed")) : null}
      onConfirm={() => approve.mutate()}
      onClose={onClose}
    />
  );
}

export function RecordDialog({ refund, onClose }: { refund: PlatformRefund; onClose: () => void }) {
  const t = useTranslations("lessons.ops.record");
  const problemText = useProblemText();
  const amount = useAmount();
  const refresh = useRefreshRefunds();
  const [reference, setReference] = useState("");
  const [shown, setShown] = useState(false);
  const problem = returnReferenceProblem(reference);
  const record = useMutation({
    gcTime: 0,
    mutationFn: (value: string) => opsRecordRefund(refund.id ?? "", value),
    onSuccess: async () => {
      await refresh();
      onClose();
    },
  });
  return (
    <FormDialog
      icon={BanknoteArrowDownIcon}
      title={t("title")}
      description={t("body", { amount: amount(refund.amountMinor, refund.currencyCode) })}
      submitLabel={t("confirm")}
      pending={record.isPending}
      error={record.isError ? problemText(record.error, t("failed")) : null}
      onClose={onClose}
      onSubmit={() => {
        setShown(true);
        if (!problem) record.mutate(reference.trim());
      }}
    >
      <FormField label={t("reference")} hint={t("referenceHint")} error={shown && problem ? t(`problem.${problem}`) : null}>
        {(props) => <Input {...props} value={reference} maxLength={100} autoComplete="off" onChange={(event) => setReference(event.target.value)} data-testid="refund-reference-input" />}
      </FormField>
    </FormDialog>
  );
}
