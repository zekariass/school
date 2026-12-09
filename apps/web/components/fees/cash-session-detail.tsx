"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeftIcon, CalculatorIcon, CheckIcon, Undo2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate, useFormatInstant } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSubmit } from "@/components/console/use-submit";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { Link } from "@/i18n/navigation";
import { unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";
import { errorMessage } from "@/lib/console/errors";
import { canRecordPayments, canVerifyPayments } from "@/lib/fees/access";
import { cashActions, closeForCashierRequest, closeRequest, parseCashAmount, type CashAmountError } from "@/lib/fees/cash";
import {
  CASH_ABSENCE_REASONS,
  CASH_DIFFERENCE_REASONS,
  CASH_REJECTION_REASONS,
  FEES_GC_MS,
  fetchCashSession,
  fetchManualPayments,
  fk,
  type CashAbsenceReason,
  type CashCount,
  type CashDifferenceReason,
  type CashRejectionReason,
  type CashSession,
  type CashSessionCloseForCashierRequest,
  type CashSessionCloseRequest,
  type ManualPayment,
} from "@/lib/fees/queries";
import { CashStatusBadge, ListBody, Money, PaymentStatusBadge, useFeeList, useMoney, useProblemMessage } from "./fees-ui";
import { useOnce } from "./use-once";

type Action = "count" | "countForCashier" | "signOff" | "reject";

/**
 * One cash session: what the drawer should hold (the API's figure), every count with its difference and decision, and the
 * cash recorded into it. The cashier counts; somebody else signs the count off or sends it back. A decision names the count
 * on screen, so a newer one is never decided unseen.
 */
export function CashSessionDetail({ sessionId }: { sessionId: string }) {
  const t = useTranslations("school.fees.cash");
  const { school, permissions, userId } = useSchool();
  const formatInstant = useFormatInstant(school.timezone);
  const [action, setAction] = useState<Action | null>(null);
  const session = useQuery({
    queryKey: fk.cashSession(school.id, sessionId),
    queryFn: () => fetchCashSession(school.id, sessionId),
    gcTime: FEES_GC_MS,
  });
  const base = `/s/${school.slug}/fees`;

  const data = session.data;
  if (!data) {
    if (session.isPending) return <LoadingRows rows={5} />;
    return <ErrorNotice message={errorMessage(session.error, t("loadFailed"))} onRetry={() => void session.refetch()} />;
  }
  const allowed = cashActions(data, { userId, canRecord: canRecordPayments(permissions), canVerify: canVerifyPayments(permissions) });
  const waiting = data.counts.find((count) => !count.decision);

  return (
    <div className="flex flex-col gap-6">
      <Link href={`${base}/cash`} className="inline-flex min-h-11 items-center gap-2 self-start font-semibold text-primary underline-offset-4 hover:underline">
        <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
        {t("back")}
      </Link>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0">
          <h2 className="text-2xl font-bold">{t("heading", { name: data.cashierName })}</h2>
          <p className="text-muted-foreground">
            {formatInstant(data.openedAt)}
            {data.campusName ? ` · ${data.campusName}` : ""}
          </p>
        </div>
        <CashStatusBadge status={data.status} />
      </div>

      {data.singlePerson ? <p className="rounded-2xl border border-dashed p-4 text-sm">{t("singlePerson")}</p> : null}
      {data.changedSinceCount ? (
        <p className="rounded-2xl bg-muted p-4 text-sm">{data.status === "SIGNED_OFF" ? t("changedSignedOff") : t("changed")}</p>
      ) : null}
      {data.status === "CLOSED" && data.pendingCount > 0 ? <p className="rounded-2xl bg-muted p-4 text-sm">{t("pendingNote")}</p> : null}

      <Card className="shadow-none">
        <CardContent>
          <dl className="grid gap-x-6 gap-y-3 sm:grid-cols-3">
            <Fact label={t("float")}>
              <Money minor={data.openingFloatMinor} currency={data.currencyCode} />
            </Fact>
            <Fact label={t("cashRecorded")}>
              <Money minor={data.cashMinor} currency={data.currencyCode} />
            </Fact>
            <Fact label={t("expected")}>
              <Money minor={data.expectedMinor} currency={data.currencyCode} />
            </Fact>
            <Fact label={t("paymentCount")}>{data.paymentCount}</Fact>
            <Fact label={t("pendingCount")}>{data.pendingCount}</Fact>
            <Fact label={t("acceptedAtOnce")}>{data.acceptedAtOnceCount}</Fact>
          </dl>
        </CardContent>
      </Card>

      <div className="flex flex-wrap items-center gap-3">
        {allowed.count ? (
          <Button onClick={() => setAction("count")}>
            <CalculatorIcon className="size-4" aria-hidden />
            {data.status === "REJECTED" ? t("countAgain") : t("close")}
          </Button>
        ) : null}
        {allowed.countForCashier ? (
          <Button variant="outline" onClick={() => setAction("countForCashier")}>
            <CalculatorIcon className="size-4" aria-hidden />
            {t("closeForCashier")}
          </Button>
        ) : null}
        {allowed.decide && waiting ? (
          <>
            <Button onClick={() => setAction("signOff")}>
              <CheckIcon className="size-4" aria-hidden />
              {t("signOff")}
            </Button>
            <Button variant="outline" onClick={() => setAction("reject")}>
              <Undo2Icon className="size-4" aria-hidden />
              {t("reject")}
            </Button>
          </>
        ) : null}
      </div>

      <Counts session={data} />
      <SessionPayments sessionId={data.id} />

      {action === "count" ? <CountDialog session={data} onClose={() => setAction(null)} /> : null}
      {action === "countForCashier" ? <CountDialog session={data} forCashier onClose={() => setAction(null)} /> : null}
      {action === "signOff" && waiting ? <SignOffDialog session={data} count={waiting} onClose={() => setAction(null)} /> : null}
      {action === "reject" && waiting ? <RejectDialog sessionId={data.id} countId={waiting.id} onClose={() => setAction(null)} /> : null}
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

/** Every closing, oldest first: nothing is ever rewritten, so a count that was sent back stays. */
function Counts({ session }: { session: CashSession }) {
  const t = useTranslations("school.fees.cash");
  const { school } = useSchool();
  const formatInstant = useFormatInstant(school.timezone);
  if (session.counts.length === 0) return null;
  return (
    <section aria-labelledby="cash-counts" className="flex flex-col gap-3">
      <h3 id="cash-counts" className="text-lg font-bold">
        {t("counts")}
      </h3>
      {session.counts.map((count: CashCount) => (
        <Card key={count.id} className="shadow-none">
          <CardContent>
            <dl className="grid gap-x-6 gap-y-3 sm:grid-cols-3">
              <Fact label={t("expected")}>
                <Money minor={count.expectedMinor} currency={session.currencyCode} />
              </Fact>
              <Fact label={t("counted")}>
                <Money minor={count.countedMinor} currency={session.currencyCode} />
              </Fact>
              <Fact label={t("difference")}>
                <Money minor={count.differenceMinor} currency={session.currencyCode} />
                {count.differenceReasonCode ? ` · ${t(`differenceReasons.${count.differenceReasonCode}`)}` : ""}
              </Fact>
              <Fact label={t("countedAt")}>{formatInstant(count.countedAt)}</Fact>
              <Fact label={t("countedBy")}>
                {count.countedByName}
                {count.absenceReasonCode ? ` · ${t(`absenceReasons.${count.absenceReasonCode}`)}` : ""}
              </Fact>
              <Fact label={t("decision")}>
                {count.decision === "SIGNED_OFF"
                  ? t("signedOffBy", { name: count.decidedByName ?? "" })
                  : count.decision === "REJECTED"
                    ? t("rejectedBy", { name: count.decidedByName ?? "" })
                    : t("waiting")}
                {count.rejectionCode ? ` · ${t(`rejectionReasons.${count.rejectionCode}`)}` : ""}
              </Fact>
              {count.decidedAt ? <Fact label={t("decidedAt")}>{formatInstant(count.decidedAt)}</Fact> : null}
            </dl>
          </CardContent>
        </Card>
      ))}
    </section>
  );
}

function SessionPayments({ sessionId }: { sessionId: string }) {
  const t = useTranslations("school.fees.cash");
  const { school } = useSchool();
  const format = useFormatDate();
  const filters = { cashSessionId: sessionId };
  const list = useFeeList(fk.manualPayments(school.id, filters), (cursor) => fetchManualPayments(school.id, filters, cursor));
  const base = `/s/${school.slug}/fees`;
  return (
    <section aria-labelledby="cash-payments" className="flex flex-col gap-3">
      <h3 id="cash-payments" className="text-lg font-bold">
        {t("payments")}
      </h3>
      <ListBody list={list} loadFailed={t("loadFailed")} empty={t("noPayments")} emptyIcon={CalculatorIcon}>
        {(rows: ManualPayment[]) => (
          <div className="rounded-2xl border">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>{t("columns.received")}</TableHead>
                  <TableHead>{t("columns.student")}</TableHead>
                  <TableHead className="text-end">{t("columns.amount")}</TableHead>
                  <TableHead>{t("columns.status")}</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {rows.map((payment) => (
                  <TableRow key={payment.id}>
                    <TableCell>{format(payment.receivedOn)}</TableCell>
                    <TableCell className="whitespace-normal">
                      <Link href={`${base}/payments/${payment.id}`} className="inline-flex min-h-11 items-center font-semibold text-primary underline-offset-4 hover:underline">
                        {payment.studentName}
                      </Link>
                    </TableCell>
                    <TableCell className="text-end font-semibold">
                      <Money minor={payment.amountMinor} currency={payment.currencyCode} />
                    </TableCell>
                    <TableCell>
                      <PaymentStatusBadge status={payment.status} />
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        )}
      </ListBody>
    </section>
  );
}

/** After any step, successful or refused, the fee data is read again (somebody else may have acted meanwhile). */
function useRefresh() {
  const client = useQueryClient();
  const { school } = useSchool();
  return () => void client.invalidateQueries({ queryKey: fk.all(school.id) });
}

/** The count: the cashier's own, or (with a reason) somebody else's for a cashier who cannot. */
function CountDialog({ session, forCashier = false, onClose }: { session: CashSession; forCashier?: boolean; onClose: () => void }) {
  const t = useTranslations("school.fees.cash");
  const { school } = useSchool();
  const problem = useProblemMessage();
  const refresh = useRefresh();
  const once = useOnce();
  const [text, setText] = useState("");
  const [reason, setReason] = useState<CashDifferenceReason | "">("");
  const [error, setError] = useState<CashAmountError | null>(null);
  const [absence, setAbsence] = useState<CashAbsenceReason | "">("");
  const [absenceMissing, setAbsenceMissing] = useState(false);
  const close = useSubmit({
    mutationFn: async (request: CashSessionCloseRequest | CashSessionCloseForCashierRequest, idempotencyKey) => {
      const options = { params: { path: { schoolId: school.id, sessionId: session.id } }, headers: { "Idempotency-Key": idempotencyKey } };
      return "absenceReasonCode" in request
        ? unwrap(await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/cash-sessions/{sessionId}/close-for-cashier", { ...options, body: request }))
        : unwrap(await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/cash-sessions/{sessionId}/close", { ...options, body: request }));
    },
    invalidate: [fk.all(school.id)],
    successMessage: t("closeDone"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: onClose,
  });

  function submit() {
    const amount = parseCashAmount(text, session.currencyCode);
    setError(amount.error);
    setAbsenceMissing(forCashier && !absence);
    if (amount.minor === null || (forCashier && !absence)) return;
    const request = forCashier && absence ? closeForCashierRequest(amount.minor, reason, absence) : closeRequest(amount.minor, reason);
    once.run(() => close.mutate(request, { onError: refresh, onSettled: once.release }));
  }

  return (
    <FormDialog
      icon={CalculatorIcon}
      title={forCashier ? t("closeForCashierTitle") : t("closeTitle")}
      description={forCashier ? t("closeForCashierBody") : t("closeBody")}
      submitLabel={t("submitCount")}
      pending={close.isPending}
      error={close.isError ? problem(close.error, t("saveFailed")) : null}
      onSubmit={submit}
      onClose={onClose}
    >
      <FormField label={t("countedAmount", { currency: session.currencyCode })} hint={t("countedHint")} error={error ? t(`errors.${error}`) : null}>
        {(props) => <Input {...props} inputMode="decimal" autoComplete="off" value={text} onChange={(e) => setText(e.target.value)} />}
      </FormField>
      <SelectField
        label={t("reasonForDifference")}
        hint={t("reasonForDifferenceHint")}
        value={reason}
        onChange={(value) => setReason(value as CashDifferenceReason | "")}
        noneLabel={t("noDifference")}
        options={CASH_DIFFERENCE_REASONS.map((code) => ({ value: code, label: t(`differenceReasons.${code}`) }))}
      />
      {forCashier ? (
        <SelectField
          label={t("absenceReason")}
          value={absence}
          onChange={(value) => setAbsence(value as CashAbsenceReason | "")}
          placeholder={t("pickReason")}
          error={absenceMissing ? t("pickReason") : null}
          options={CASH_ABSENCE_REASONS.map((code) => ({ value: code, label: t(`absenceReasons.${code}`) }))}
        />
      ) : null}
    </FormDialog>
  );
}

function SignOffDialog({ session, count, onClose }: { session: CashSession; count: CashCount; onClose: () => void }) {
  const t = useTranslations("school.fees.cash");
  const { school } = useSchool();
  const money = useMoney();
  const problem = useProblemMessage();
  const refresh = useRefresh();
  const once = useOnce();
  // The count the person is looking at: a background re-read must not swap it under the dialog.
  const [seen] = useState(count);
  const signOff = useSubmit({
    mutationFn: async () =>
      unwrap(
        await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/cash-sessions/{sessionId}/sign-off", {
          params: { path: { schoolId: school.id, sessionId: session.id } },
          body: { countId: seen.id },
        }),
      ),
    invalidate: [fk.all(school.id)],
    successMessage: t("signOffDone"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: onClose,
  });
  return (
    <ConfirmDialog
      destructive={false}
      title={t("signOffTitle")}
      description={t("signOffBody", {
        counted: money(seen.countedMinor, session.currencyCode),
        expected: money(seen.expectedMinor, session.currencyCode),
        difference: money(seen.differenceMinor, session.currencyCode),
      })}
      confirmLabel={t("signOff")}
      pending={signOff.isPending}
      error={signOff.isError ? problem(signOff.error, t("saveFailed")) : null}
      onConfirm={() => once.run(() => signOff.mutate(undefined, { onError: refresh, onSettled: once.release }))}
      onClose={onClose}
    />
  );
}

function RejectDialog({ sessionId, countId, onClose }: { sessionId: string; countId: string; onClose: () => void }) {
  const t = useTranslations("school.fees.cash");
  const { school } = useSchool();
  const problem = useProblemMessage();
  const refresh = useRefresh();
  const once = useOnce();
  const [seen] = useState(countId);
  const [reason, setReason] = useState("");
  const [missing, setMissing] = useState(false);
  const reject = useSubmit({
    mutationFn: async (code: CashRejectionReason) =>
      unwrap(
        await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/cash-sessions/{sessionId}/reject", {
          params: { path: { schoolId: school.id, sessionId } },
          body: { countId: seen, reasonCode: code },
        }),
      ),
    invalidate: [fk.all(school.id)],
    successMessage: t("rejectDone"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: onClose,
  });

  function submit() {
    setMissing(!reason);
    if (!reason) return;
    once.run(() => reject.mutate(reason as CashRejectionReason, { onError: refresh, onSettled: once.release }));
  }

  return (
    <FormDialog
      icon={Undo2Icon}
      title={t("rejectTitle")}
      description={t("rejectBody")}
      submitLabel={t("reject")}
      pending={reject.isPending}
      error={reject.isError ? problem(reject.error, t("saveFailed")) : null}
      onSubmit={submit}
      onClose={onClose}
    >
      <SelectField
        label={t("reason")}
        value={reason}
        onChange={setReason}
        placeholder={t("pickReason")}
        error={missing ? t("pickReason") : null}
        options={CASH_REJECTION_REASONS.map((code) => ({ value: code, label: t(`rejectionReasons.${code}`) }))}
      />
    </FormDialog>
  );
}
