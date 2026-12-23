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
import { applicationActions, CREDIT_REJECTIONS, CREDIT_VOIDS, returnActions, type CreditAction, type CreditFlow } from "@/lib/fees/credit";
import {
  FEES_GC_MS,
  fetchCreditApplication,
  fetchCreditReturn,
  fk,
  type CreditRejectionReason,
  type CreditStatus,
  type CreditVoidReason,
} from "@/lib/fees/queries";
import { CreditStatusBadge, Money, useMoney, useProblemMessage } from "./fees-ui";
import { useOnce } from "./use-once";
import { Notice } from "@/components/ui/notice";

const LINK = "inline-flex min-h-11 items-center font-semibold underline-offset-4 hover:underline";

/**
 * One use of credit on an invoice, and the decisions its state offers: approve or reject while it waits, void once used. The
 * buttons follow the state and the viewer's permission; that it must be another person than the requester is the API's rule,
 * and its refusal is shown in its own words. A decision cannot be sent twice: the record's state refuses the second.
 */
export function CreditApplicationDetail({ applicationId }: { applicationId: string }) {
  const t = useTranslations("school.fees.creditDetail");
  const { school } = useSchool();
  const formatInstant = useFormatInstant(school.timezone);
  const money = useMoney();
  const record = useQuery({
    queryKey: fk.creditApplication(school.id, applicationId),
    queryFn: () => fetchCreditApplication(school.id, applicationId),
    gcTime: FEES_GC_MS,
  });
  const base = `/s/${school.slug}/fees`;
  // A failed re-read after a decision keeps the page (and the open dialog with the API's sentence).
  const data = record.data;
  if (!data) {
    if (record.isPending) return <LoadingRows rows={5} />;
    return <ErrorNotice message={errorMessage(record.error, t("loadFailed"))} onRetry={() => void record.refetch()} />;
  }

  return (
    <RecordPage
      flow="application"
      id={data.id}
      backHref={`${base}/credit`}
      title={t("useTitle")}
      amount={<Money minor={data.amountMinor} currency={data.currencyCode} />}
      studentHref={`${base}/students/${data.studentId}`}
      studentName={data.studentName}
      status={data.status}
      pendingNote={t("pendingUseNote")}
      singlePerson={data.singlePerson}
      actions={applicationActions(data.status)}
      confirmBody={t("approveBody", { amount: money(data.amountMinor, data.currencyCode), name: data.studentName, number: data.invoiceNumber })}
    >
      <Fact label={t("invoice")}>
        <Link href={`${base}/invoices/${data.invoiceId}`} className={`${LINK} text-brand`}>
          {data.invoiceNumber}
        </Link>
      </Fact>
      <Fact label={t("requestedBy")}>
        {data.requestedByName} · {formatInstant(data.requestedAt)}
      </Fact>
      {data.approvedAt ? <Fact label={t("approvedAt")}>{whoWhen(data.approvedByName, formatInstant(data.approvedAt))}</Fact> : null}
      <Outcome
        rejectedAt={data.rejectedAt}
        rejectedByName={data.rejectedByName}
        voidedByName={data.voidedByName}
        rejectionCode={data.rejectionCode}
        voidedAt={data.voidedAt}
        voidReasonCode={data.voidReasonCode}
        formatInstant={formatInstant}
      />
    </RecordPage>
  );
}

/** One return of credit to a family: verify or reject while it waits, void once verified. */
export function CreditReturnDetail({ returnId }: { returnId: string }) {
  const t = useTranslations("school.fees.creditDetail");
  const tm = useTranslations("school.fees.returnMethods");
  const { school } = useSchool();
  const format = useFormatDate();
  const formatInstant = useFormatInstant(school.timezone);
  const money = useMoney();
  const record = useQuery({ queryKey: fk.creditReturn(school.id, returnId), queryFn: () => fetchCreditReturn(school.id, returnId), gcTime: FEES_GC_MS });
  const base = `/s/${school.slug}/fees`;
  const data = record.data;
  if (!data) {
    if (record.isPending) return <LoadingRows rows={5} />;
    return <ErrorNotice message={errorMessage(record.error, t("loadFailed"))} onRetry={() => void record.refetch()} />;
  }

  return (
    <RecordPage
      flow="return"
      id={data.id}
      backHref={`${base}/credit?view=returns`}
      title={t("returnTitle")}
      amount={<Money minor={data.amountMinor} currency={data.currencyCode} />}
      studentHref={`${base}/students/${data.studentId}`}
      studentName={data.studentName}
      status={data.status}
      pendingNote={t("pendingReturnNote")}
      singlePerson={data.singlePerson}
      actions={returnActions(data.status)}
      confirmBody={t("verifyBody", { amount: money(data.amountMinor, data.currencyCode), name: data.studentName })}
    >
      <Fact label={t("method")}>{tm(data.method)}</Fact>
      <Fact label={t("returnedOn")}>{format(data.returnedOn)}</Fact>
      <Fact label={t("reference")}>{data.reference ?? t("noReference")}</Fact>
      <Fact label={t("recordedBy")}>
        {data.recordedByName} · {formatInstant(data.recordedAt)}
      </Fact>
      {data.verifiedAt ? <Fact label={t("verifiedAt")}>{whoWhen(data.verifiedByName, formatInstant(data.verifiedAt))}</Fact> : null}
      <Outcome
        rejectedAt={data.rejectedAt}
        rejectedByName={data.rejectedByName}
        voidedByName={data.voidedByName}
        rejectionCode={data.rejectionCode}
        voidedAt={data.voidedAt}
        voidReasonCode={data.voidReasonCode}
        formatInstant={formatInstant}
      />
    </RecordPage>
  );
}

/** Who acted (staff views only) and when. */
const whoWhen = (name: string | undefined, when: string) => (name ? `${name} · ${when}` : when);

function Outcome({
  rejectedByName,
  voidedByName,
  rejectedAt,
  rejectionCode,
  voidedAt,
  voidReasonCode,
  formatInstant,
}: {
  rejectedByName: string | undefined;
  voidedByName: string | undefined;
  rejectedAt: string | undefined;
  rejectionCode: CreditRejectionReason | undefined;
  voidedAt: string | undefined;
  voidReasonCode: CreditVoidReason | undefined;
  formatInstant: (instant: string) => string;
}) {
  const t = useTranslations("school.fees.creditDetail");
  return (
    <>
      {rejectedAt ? (
        <Fact label={t("rejectedAt")}>
          {whoWhen(rejectedByName, formatInstant(rejectedAt))}
          {rejectionCode ? ` · ${t(`rejectionReasons.${rejectionCode}`)}` : ""}
        </Fact>
      ) : null}
      {voidedAt ? (
        <Fact label={t("voidedAt")}>
          {whoWhen(voidedByName, formatInstant(voidedAt))}
          {voidReasonCode ? ` · ${t(`voidReasons.${voidReasonCode}`)}` : ""}
        </Fact>
      ) : null}
    </>
  );
}

function RecordPage({
  flow,
  id,
  backHref,
  title,
  amount,
  studentHref,
  studentName,
  status,
  pendingNote,
  singlePerson,
  actions,
  confirmBody,
  children,
}: {
  flow: CreditFlow;
  id: string;
  backHref: string;
  title: string;
  amount: React.ReactNode;
  studentHref: string;
  studentName: string;
  status: CreditStatus;
  pendingNote: string;
  singlePerson: boolean;
  actions: CreditAction[];
  confirmBody: string;
  children: React.ReactNode;
}) {
  const t = useTranslations("school.fees.creditDetail");
  const { permissions } = useSchool();
  const [action, setAction] = useState<CreditAction | null>(null);
  const allowed = actions.filter((a) => (a === "void" ? canVoidPayments(permissions) : canVerifyPayments(permissions)));

  return (
    <div className="flex flex-col gap-6">
      <Link href={backHref} className={`${LINK} gap-2 self-start text-brand`}>
        <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
        {t("back")}
      </Link>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0">
          <h2 className="text-2xl font-bold">
            {title} · {amount}
          </h2>
          <p className="text-muted-foreground">
            <Link href={studentHref} className={LINK}>
              {studentName}
            </Link>
          </p>
        </div>
        <CreditStatusBadge status={status} />
      </div>

      {status === "PENDING" ? <Notice tone="neutral">{pendingNote}</Notice> : null}
      {singlePerson ? <p className="rounded-lg border border-dashed p-4 text-sm">{t("singlePerson")}</p> : null}

      <Card className="shadow-none">
        <CardContent>
          <dl className="grid gap-x-6 gap-y-3 sm:grid-cols-2">{children}</dl>
        </CardContent>
      </Card>

      <div className="flex flex-wrap items-center gap-3">
        {allowed.includes("approve") ? (
          <Button onClick={() => setAction("approve")}>
            <CheckIcon className="size-4" aria-hidden />
            {t("approve")}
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

      {action === "approve" || action === "verify" ? <AgreeDialog flow={flow} id={id} body={confirmBody} onClose={() => setAction(null)} /> : null}
      {action === "reject" || action === "void" ? <ReasonDialog flow={flow} kind={action} id={id} onClose={() => setAction(null)} /> : null}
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

/** After a refusal the fee data is read again: somebody else may have decided, or the credit or the invoice changed. */
function useRefresh() {
  const client = useQueryClient();
  const { school } = useSchool();
  return () => void client.invalidateQueries({ queryKey: fk.all(school.id) });
}

/** Approve a use, or verify a return. */
function AgreeDialog({ flow, id, body, onClose }: { flow: CreditFlow; id: string; body: string; onClose: () => void }) {
  const t = useTranslations("school.fees.creditDetail");
  const { school } = useSchool();
  const problem = useProblemMessage();
  const refresh = useRefresh();
  const once = useOnce();
  const agree = useSubmit({
    mutationFn: async () =>
      flow === "application"
        ? unwrap(
            await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/credit-applications/{applicationId}/approve", {
              params: { path: { schoolId: school.id, applicationId: id } },
            }),
          )
        : unwrap(
            await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/credit-returns/{returnId}/verify", {
              params: { path: { schoolId: school.id, returnId: id } },
            }),
          ),
    invalidate: [fk.all(school.id)],
    successMessage: flow === "application" ? t("approveDone") : t("verifyDone"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    gcTime: 0,
    onSuccess: onClose,
  });
  return (
    <ConfirmDialog
      destructive={false}
      title={flow === "application" ? t("approveTitle") : t("verifyTitle")}
      description={body}
      confirmLabel={flow === "application" ? t("approve") : t("verify")}
      pending={agree.isPending}
      error={agree.isError ? problem(agree.error, t("saveFailed")) : null}
      onConfirm={() => once.run(() => agree.mutate(undefined, { onError: refresh, onSettled: once.release }))}
      onClose={onClose}
    />
  );
}

/** Reject (a waiting record) or void (a decided one): both ask for a reason code, chosen on purpose (no default). */
function ReasonDialog({ flow, kind, id, onClose }: { flow: CreditFlow; kind: "reject" | "void"; id: string; onClose: () => void }) {
  const t = useTranslations("school.fees.creditDetail");
  const { school } = useSchool();
  const problem = useProblemMessage();
  const refresh = useRefresh();
  const once = useOnce();
  const [reason, setReason] = useState("");
  const [missing, setMissing] = useState(false);
  const reasons: readonly string[] = kind === "reject" ? CREDIT_REJECTIONS[flow] : CREDIT_VOIDS[flow];
  const decide = useSubmit({
    mutationFn: async (code: string) => {
      const api = getBrowserApi();
      const use = { path: { schoolId: school.id, applicationId: id } };
      const returned = { path: { schoolId: school.id, returnId: id } };
      if (kind === "reject") {
        const body = { reasonCode: code as CreditRejectionReason };
        return flow === "application"
          ? unwrap(await api.POST("/api/v1/schools/{schoolId}/fees/credit-applications/{applicationId}/reject", { params: use, body }))
          : unwrap(await api.POST("/api/v1/schools/{schoolId}/fees/credit-returns/{returnId}/reject", { params: returned, body }));
      }
      const body = { reasonCode: code as CreditVoidReason };
      return flow === "application"
        ? unwrap(await api.POST("/api/v1/schools/{schoolId}/fees/credit-applications/{applicationId}/void", { params: use, body }))
        : unwrap(await api.POST("/api/v1/schools/{schoolId}/fees/credit-returns/{returnId}/void", { params: returned, body }));
    },
    invalidate: [fk.all(school.id)],
    successMessage: kind === "reject" ? t("rejectDone") : t("voidDone"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    gcTime: 0,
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

  const use = flow === "application";
  return (
    <FormDialog
      icon={kind === "reject" ? XIcon : Undo2Icon}
      title={kind === "reject" ? (use ? t("rejectUseTitle") : t("rejectReturnTitle")) : use ? t("voidUseTitle") : t("voidReturnTitle")}
      description={kind === "reject" ? t("rejectBody") : use ? t("voidUseBody") : t("voidReturnBody")}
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
          label: kind === "reject" ? t(`rejectionReasons.${code as CreditRejectionReason}`) : t(`voidReasons.${code as CreditVoidReason}`),
        }))}
      />
    </FormDialog>
  );
}
