"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeftIcon, BanIcon, CheckIcon, Undo2Icon, XIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate, useFormatInstant } from "@/components/calendar-preference";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSubmit } from "@/components/console/use-submit";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Link } from "@/i18n/navigation";
import { unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";
import { errorMessage } from "@/lib/console/errors";
import { canVerifyPayments, canVoidPayments } from "@/lib/fees/access";
import { manualPaymentActions, type PaymentAction } from "@/lib/fees/payments";
import {
  FEES_GC_MS,
  fetchManualPayment,
  fk,
  REJECTION_REASONS,
  VOID_REASONS,
  type ManualPayment,
  type RejectionReason,
  type VoidReason,
} from "@/lib/fees/queries";
import { Money, PaymentStatusBadge, useMoney, useProblemMessage } from "./fees-ui";
import { useOnce } from "./use-once";
import { Notice } from "@/components/ui/notice";

/**
 * One recorded payment and the decisions its state offers: verify or reject while it waits, void once verified. The buttons
 * follow the state and the viewer's permission; that it must be another person than the recorder is the API's rule, and its
 * refusal is shown in its own words. A decision cannot be sent twice: the record's state refuses the second.
 */
export function PaymentDetail({ paymentId }: { paymentId: string }) {
  const t = useTranslations("school.fees.payment");
  const tm = useTranslations("school.fees.methods");
  const { school, permissions } = useSchool();
  const format = useFormatDate();
  const formatInstant = useFormatInstant(school.timezone);
  const [action, setAction] = useState<PaymentAction | null>(null);
  const payment = useQuery({
    queryKey: fk.manualPayment(school.id, paymentId),
    queryFn: () => fetchManualPayment(school.id, paymentId),
    gcTime: FEES_GC_MS,
  });
  const base = `/s/${school.slug}/fees`;

  // A failed re-read after a decision keeps the page (and the open dialog with the API's sentence).
  const data = payment.data;
  if (!data) {
    if (payment.isPending) return <LoadingRows rows={5} />;
    return <ErrorNotice message={errorMessage(payment.error, t("loadFailed"))} onRetry={() => void payment.refetch()} />;
  }
  const allowed = manualPaymentActions(data.status).filter((a) => (a === "void" ? canVoidPayments(permissions) : canVerifyPayments(permissions)));

  return (
    <div className="flex flex-col gap-6">
      <Link href={`${base}/payments`} className="inline-flex min-h-11 items-center gap-2 self-start font-semibold text-brand underline-offset-4 hover:underline">
        <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
        {t("back")}
      </Link>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0">
          <h2 className="text-2xl font-bold">
            <Money minor={data.amountMinor} currency={data.currencyCode} /> · {tm(data.method)}
          </h2>
          <p className="text-muted-foreground">
            <Link href={`${base}/students/${data.studentId}`} className="inline-flex min-h-11 items-center font-semibold underline-offset-4 hover:underline">
              {data.studentName}
            </Link>
          </p>
        </div>
        <PaymentStatusBadge status={data.status} />
      </div>

      {data.status === "PENDING" ? <Notice tone="neutral">{t("pendingNote")}</Notice> : null}
      {data.singlePerson ? <p className="rounded-lg border border-dashed p-4 text-sm">{t("singlePerson")}</p> : null}
      {data.verificationMode === "CASH_SESSION" ? <p className="rounded-lg border border-dashed p-4 text-sm">{t("acceptedInSession")}</p> : null}

      <Card className="shadow-none">
        <CardContent>
          <dl className="grid gap-x-6 gap-y-3 sm:grid-cols-2">
            <Fact label={t("receivedOn")}>{format(data.receivedOn)}</Fact>
            <Fact label={t("reference")}>{data.reference ?? t("noReference")}</Fact>
            <Fact label={t("invoice")}>
              {data.invoiceId ? (
                <Link href={`${base}/invoices/${data.invoiceId}`} className="inline-flex min-h-11 items-center font-semibold text-brand underline-offset-4 hover:underline">
                  {data.invoiceNumber ?? t("openInvoice")}
                </Link>
              ) : (
                t("oldestFirst")
              )}
            </Fact>
            <Fact label={t("allowCredit")}>{data.allowCredit ? t("yes") : t("no")}</Fact>
            <Fact label={t("recordedBy")}>
              {data.recordedByName} · {formatInstant(data.recordedAt)}
            </Fact>
            {data.verifiedAt ? (
              <Fact label={t("verifiedAt")}>
                {data.verifiedByName ? `${data.verifiedByName} · ` : ""}
                {formatInstant(data.verifiedAt)}
              </Fact>
            ) : null}
            {data.rejectedAt ? (
              <Fact label={t("rejectedAt")}>
                {data.rejectedByName ? `${data.rejectedByName} · ` : ""}
                {formatInstant(data.rejectedAt)}
                {data.rejectionCode ? ` · ${t(`rejectionReasons.${data.rejectionCode}`)}` : ""}
              </Fact>
            ) : null}
            {data.voidedAt ? (
              <Fact label={t("voidedAt")}>
                {data.voidedByName ? `${data.voidedByName} · ` : ""}
                {formatInstant(data.voidedAt)}
                {data.voidReasonCode ? ` · ${t(`voidReasons.${data.voidReasonCode}`)}` : ""}
              </Fact>
            ) : null}
          </dl>
        </CardContent>
      </Card>

      <div className="flex flex-wrap items-center gap-3">
        {data.receiptId ? (
          <Button asChild variant="outline">
            <Link href={`${base}/receipts/${data.receiptId}`}>{t("seeReceipt")}</Link>
          </Button>
        ) : null}
        {data.cashSessionId ? (
          <Button asChild variant="outline">
            <Link href={`${base}/cash/${data.cashSessionId}`}>{t("seeCashSession")}</Link>
          </Button>
        ) : null}
        {allowed.includes("verify") ? (
          <Button onClick={() => setAction("verify")}>
            <CheckIcon className="size-4" aria-hidden />
            {t("verify")}
          </Button>
        ) : null}
        {allowed.includes("reject") ? (
          <Button variant="outline" onClick={() => setAction("reject")}>
            <XIcon className="size-4" aria-hidden />
            {t("reject")}
          </Button>
        ) : null}
        {allowed.includes("void") ? (
          <Button variant="outline" onClick={() => setAction("void")}>
            <BanIcon className="size-4" aria-hidden />
            {t("void")}
          </Button>
        ) : null}
      </div>

      {action === "verify" ? <VerifyDialog payment={data} onClose={() => setAction(null)} /> : null}
      {action === "reject" ? <ReasonDialog kind="reject" paymentId={data.id} onClose={() => setAction(null)} /> : null}
      {action === "void" ? <ReasonDialog kind="void" paymentId={data.id} onClose={() => setAction(null)} /> : null}
    </div>
  );
}

function Fact({ label, children }: { label: string; children: React.ReactNode }) {
  return (
    <div className="min-w-0">
      <dt className="text-sm text-muted-foreground">{label}</dt>
      <dd className="font-medium break-words">{children}</dd>
    </div>
  );
}

/** After any decision, successful or refused, the fee data is read again (somebody else may have decided meanwhile). */
function useRefresh() {
  const client = useQueryClient();
  const { school } = useSchool();
  return () => void client.invalidateQueries({ queryKey: fk.all(school.id) });
}

function VerifyDialog({ payment, onClose }: { payment: ManualPayment; onClose: () => void }) {
  const t = useTranslations("school.fees.payment");
  const { school } = useSchool();
  const money = useMoney();
  const problem = useProblemMessage();
  const refresh = useRefresh();
  const once = useOnce();
  const verify = useSubmit({
    mutationFn: async () =>
      unwrap(
        await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/manual-payments/{paymentId}/verify", {
          params: { path: { schoolId: school.id, paymentId: payment.id } },
        }),
      ),
    invalidate: [fk.all(school.id)],
    successMessage: t("verifyDone"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: onClose,
  });
  return (
    <ConfirmDialog
      destructive={false}
      title={t("verifyTitle")}
      description={t("verifyBody", { amount: money(payment.amountMinor, payment.currencyCode), name: payment.studentName })}
      confirmLabel={t("verify")}
      pending={verify.isPending}
      error={verify.isError ? problem(verify.error, t("saveFailed")) : null}
      onConfirm={() =>
        once.run(() =>
          verify.mutate(undefined, {
            onError: refresh,
            onSettled: once.release,
          }),
        )
      }
      onClose={onClose}
    />
  );
}

/** Reject (a pending payment) or void (a verified one): both ask for a reason code, chosen on purpose (no default). */
function ReasonDialog({ kind, paymentId, onClose }: { kind: "reject" | "void"; paymentId: string; onClose: () => void }) {
  const t = useTranslations("school.fees.payment");
  const { school } = useSchool();
  const problem = useProblemMessage();
  const refresh = useRefresh();
  const once = useOnce();
  const [reason, setReason] = useState("");
  const [missing, setMissing] = useState(false);
  const reasons: readonly string[] = kind === "reject" ? REJECTION_REASONS : VOID_REASONS;
  const decide = useSubmit({
    mutationFn: async (code: string) =>
      kind === "reject"
        ? unwrap(
            await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/manual-payments/{paymentId}/reject", {
              params: { path: { schoolId: school.id, paymentId } },
              body: { reasonCode: code as RejectionReason },
            }),
          )
        : unwrap(
            await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/manual-payments/{paymentId}/void", {
              params: { path: { schoolId: school.id, paymentId } },
              body: { reasonCode: code as VoidReason },
            }),
          ),
    invalidate: [fk.all(school.id)],
    successMessage: kind === "reject" ? t("rejectDone") : t("voidDone"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: onClose,
  });

  function submit() {
    if (!reason) {
      setMissing(true);
      return;
    }
    setMissing(false);
    once.run(() => decide.mutate(reason, { onError: refresh, onSettled: once.release }));
  }

  return (
    <FormDialog
      icon={kind === "reject" ? XIcon : Undo2Icon}
      title={kind === "reject" ? t("rejectTitle") : t("voidTitle")}
      description={kind === "reject" ? t("rejectBody") : t("voidBody")}
      submitLabel={kind === "reject" ? t("reject") : t("void")}
      pending={decide.isPending}
      error={decide.isError ? problem(decide.error, t("saveFailed")) : null}
      onSubmit={submit}
      onClose={onClose}
    >
      <SelectField
        label={t("reason")}
        value={reason}
        onChange={setReason}
        placeholder={t("pickReason")}
        error={missing ? t("pickReason") : null}
        options={reasons.map((code) => ({
          value: code,
          label: kind === "reject" ? t(`rejectionReasons.${code as RejectionReason}`) : t(`voidReasons.${code as VoidReason}`),
        }))}
      />
    </FormDialog>
  );
}
