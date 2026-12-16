"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { EyeIcon, EyeOffIcon, LandmarkIcon, SendIcon, WalletIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { ListBody, Money, ToneBadge, useFeeList } from "@/components/fees/fees-ui";
import { ExportButton } from "@/components/fees/report-parts";
import { NothingHere } from "@/components/moderation/nothing-here";
import { CheckboxField, SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { AccountStatusBadge, PayoutStatusBadge } from "@/components/settlements/school-payouts";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { errorMessage } from "@/lib/console/errors";
import { P } from "@/lib/console/permissions";
import {
  ACCOUNT_REJECT_REASONS,
  ACCOUNT_STATUSES,
  canRevealNumber,
  FAIL_REASONS,
  PAYOUT_STATUSES,
  payoutActions,
  rejectReasonsFor,
  transferReferenceProblem,
  type AccountRejectReason,
  type AccountStatus,
  type PayoutAction,
  type PayoutFailReason,
  type PayoutRejectReason,
  type PayoutStatus,
} from "@/lib/settlements/core";
import {
  approvePayout,
  createPayout,
  downloadBalancesCsv,
  fetchAccountNumber,
  fetchAccounts,
  fetchBalances,
  fetchQueue,
  markFailed,
  markPaid,
  rejectAccount,
  rejectPayout,
  secondApprovePayout,
  sp,
  verifyAccount,
  type Account,
  type Balance,
  type Payout,
} from "@/lib/settlements/queries";
import { useCan, useConsole } from "./console-context";
import { FormField } from "./form-field";
import { SECTION_ICONS } from "./section-icons";
import { useSubmit } from "./use-submit";

/**
 * `/platform/school-payouts` (D46): platform finance pays schools out of the money families paid in the app. Balances per school and
 * currency (never added across currencies) with their CSV, the payout queue and the schools' accounts to check. Every act is a
 * `useMutation({ gcTime: 0 })` whose refusal is the API's sentence; buttons come only from `payoutActions`. A full account number is
 * read on a button press, held in component state while shown and dropped by Hide or when the row goes; never a query, a key, a URL,
 * storage, a toast, a title or a log.
 */
export function SchoolPayoutsView() {
  const t = useTranslations("console.schoolPayouts");
  const can = useCan(P.schoolPayoutsManage);
  if (!can) return <NothingHere homeHref="/platform" />;
  return (
    <div className={pageContainerClass("wide")}>
      <PageHeader icon={SECTION_ICONS.schoolPayouts} title={t("title")} description={t("subtitle")} />
      <p className="max-w-3xl text-sm text-muted-foreground">{t("recordedNote")}</p>
      <Tabs defaultValue="balances">
        <TabsList aria-label={t("tabsLabel")} className="h-auto w-full justify-start gap-1 overflow-x-auto sm:w-fit">
          {(["balances", "payouts", "accounts"] as const).map((tab) => (
            <TabsTrigger key={tab} value={tab} className="min-h-11 shrink-0 px-4">
              {t(`tabs.${tab}`)}
            </TabsTrigger>
          ))}
        </TabsList>
        <TabsContent value="balances" className="mt-4">
          <Balances />
        </TabsContent>
        <TabsContent value="payouts" className="mt-4">
          <Queue />
        </TabsContent>
        <TabsContent value="accounts" className="mt-4">
          <Accounts />
        </TabsContent>
      </Tabs>
    </div>
  );
}

/** An act on a payout or an account: nothing kept (`gcTime: 0`), the lists read again, the API's sentence on a refusal. */
function useAct<V>(fn: (vars: V) => Promise<unknown>, done: string) {
  const t = useTranslations("console.schoolPayouts");
  const queryClient = useQueryClient();
  return useMutation({
    gcTime: 0,
    mutationFn: fn,
    onSuccess: async () => {
      toast.success(done);
      await queryClient.invalidateQueries({ queryKey: sp.all });
    },
    onError: (error) => toast.error(errorMessage(error, t("actFailed"))),
  });
}

function Balances() {
  const t = useTranslations("console.schoolPayouts.balances");
  const [owing, setOwing] = useState(true);
  const list = useFeeList(sp.balances(owing), (cursor) => fetchBalances(owing, cursor));
  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-end justify-between gap-3">
        <CheckboxField label={t("owingOnly")} checked={owing} onChange={setOwing} />
        <ExportButton fetchFile={() => downloadBalancesCsv(owing)} fileName="school-settlement-balances.csv" />
      </div>
      <ListBody list={list} loadFailed={t("loadFailed")} empty={t("empty")} emptyIcon={WalletIcon}>
        {(rows: Balance[]) => (
          <div className="rounded-2xl border">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>{t("school")}</TableHead>
                  <TableHead className="text-end">{t("pending")}</TableHead>
                  <TableHead className="text-end">{t("available")}</TableHead>
                  <TableHead className="text-end">{t("payable")}</TableHead>
                  <TableHead>{t("account")}</TableHead>
                  <TableHead>{t("payout")}</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {rows.map((b) => (
                  <TableRow key={`${b.schoolId}-${b.currencyCode}`}>
                    <TableCell className="whitespace-normal font-semibold">{b.schoolName}</TableCell>
                    <TableCell className="text-end">
                      <Money minor={b.pendingMinor} currency={b.currencyCode} />
                    </TableCell>
                    <TableCell className="text-end">
                      <Money minor={b.availableMinor} currency={b.currencyCode} />
                    </TableCell>
                    <TableCell className="text-end font-semibold">
                      <Money minor={b.payableNowMinor} currency={b.currencyCode} />
                    </TableCell>
                    <TableCell>{b.accountStatus ? <AccountStatusBadge status={b.accountStatus as AccountStatus} /> : t("noAccount")}</TableCell>
                    <TableCell>
                      {b.openPayoutStatus ? (
                        <PayoutStatusBadge status={b.openPayoutStatus as PayoutStatus} />
                      ) : b.payableNowMinor > 0 && b.accountStatus === "VERIFIED" ? (
                        <PrepareButton schoolId={b.schoolId} />
                      ) : (
                        "—"
                      )}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        )}
      </ListBody>
    </div>
  );
}

/** Prepares a payout of one school: one `Idempotency-Key` per button, kept while the same request is retried. */
function PrepareButton({ schoolId }: { schoolId: string }) {
  const t = useTranslations("console.schoolPayouts.balances");
  const create = useSubmit<string, unknown>({
    mutationFn: (id, key) => createPayout(id, key),
    invalidate: [sp.all],
    successMessage: t("created"),
    errorFallback: t("createFailed"),
    gcTime: 0,
  });
  return (
    <Button size="sm" className="min-h-11" disabled={create.isPending} onClick={() => create.mutate(schoolId)}>
      <SendIcon className="size-4" aria-hidden />
      {t("prepare")}
    </Button>
  );
}

function Queue() {
  const t = useTranslations("console.schoolPayouts.queue");
  const ts = useTranslations("settlements.payoutStatus");
  const [status, setStatus] = useState<PayoutStatus | "">("CREATED");
  const list = useFeeList(sp.queue(status), (cursor) => fetchQueue(status, cursor));
  return (
    <div className="flex flex-col gap-4">
      <SelectField
        className="w-full sm:w-64"
        label={t("status")}
        value={status}
        onChange={(value) => setStatus(value as PayoutStatus | "")}
        noneLabel={t("all")}
        options={PAYOUT_STATUSES.map((s) => ({ value: s, label: ts(s) }))}
      />
      <ListBody list={list} loadFailed={t("loadFailed")} empty={t("empty")} emptyIcon={SendIcon}>
        {(rows: Payout[]) => (
          <ul className="flex flex-col gap-3">
            {rows.map((p) => (
              <PayoutRow key={p.id} payout={p} />
            ))}
          </ul>
        )}
      </ListBody>
    </div>
  );
}

function PayoutRow({ payout }: { payout: Payout }) {
  const t = useTranslations("console.schoolPayouts.queue");
  const { userId } = useConsole();
  const [dialog, setDialog] = useState<PayoutAction | null>(null);
  const approve = useAct(approvePayout, t("done.approve"));
  const second = useAct(secondApprovePayout, t("done.secondApprove"));
  const actions = payoutActions(
    { status: payout.status as PayoutStatus, createdBy: payout.createdBy, approvedBy: payout.approvedBy, secondApprovedBy: payout.secondApprovedBy },
    userId,
  );
  const busy = approve.isPending || second.isPending;
  return (
    <li className="flex flex-col gap-3 rounded-2xl border p-4">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="flex min-w-0 flex-col">
          <span className="font-semibold">{payout.schoolName}</span>
          <span className="text-sm text-muted-foreground">
            {payout.bankName} · <span className="tabular-nums">{payout.accountMasked}</span> · {t("lines", { count: payout.lineCount })}
          </span>
        </div>
        <div className="flex flex-col items-end gap-1">
          <span className="text-lg font-bold">
            <Money minor={payout.amountMinor} currency={payout.currencyCode} />
          </span>
          <PayoutStatusBadge status={payout.status as PayoutStatus} />
        </div>
      </div>
      {payout.status === "UNDER_REVIEW" && !actions.includes("secondApprove") ? <ToneBadge tone="warn">{t("waitingForAnother")}</ToneBadge> : null}
      {payout.availableMinor != null ? (
        <p className="text-sm text-muted-foreground">
          {t("availableNow")} <Money minor={payout.availableMinor} currency={payout.currencyCode} />
        </p>
      ) : null}
      {actions.length > 0 ? (
        <div className="flex flex-wrap gap-2">
          {actions.map((a) => (
            <Button
              key={a}
              variant={a === "reject" || a === "failed" ? "outline" : "default"}
              className="min-h-11"
              disabled={busy}
              onClick={() => {
                if (a === "approve") approve.mutate(payout.id);
                else if (a === "secondApprove") second.mutate(payout.id);
                else setDialog(a);
              }}
            >
              {t(`actions.${a}`)}
            </Button>
          ))}
        </div>
      ) : null}
      {dialog === "reject" ? <RejectPayoutDialog payout={payout} onClose={() => setDialog(null)} /> : null}
      {dialog === "paid" ? <PaidDialog payout={payout} onClose={() => setDialog(null)} /> : null}
      {dialog === "failed" ? <FailedDialog payout={payout} onClose={() => setDialog(null)} /> : null}
    </li>
  );
}

function RejectPayoutDialog({ payout, onClose }: { payout: Payout; onClose: () => void }) {
  const t = useTranslations("console.schoolPayouts.queue");
  const tr = useTranslations("settlements.rejectReason");
  const reasons = rejectReasonsFor(payout.status as PayoutStatus);
  const [reason, setReason] = useState<PayoutRejectReason>(reasons[0] ?? "OTHER");
  const act = useAct((r: PayoutRejectReason) => rejectPayout(payout.id, r), t("done.reject"));
  return (
    <FormDialog
      icon={SendIcon}
      title={t("rejectTitle")}
      description={payout.status === "APPROVED" ? t("rejectApprovedNote") : t("rejectNote")}
      submitLabel={t("actions.reject")}
      pending={act.isPending}
      error={act.isError ? errorMessage(act.error, t("actFailedShort")) : null}
      onClose={onClose}
      onSubmit={() => act.mutate(reason, { onSuccess: onClose })}
    >
      <SelectField label={t("reason")} value={reason} onChange={(v) => setReason(v as PayoutRejectReason)} options={reasons.map((r) => ({ value: r, label: tr(r) }))} />
    </FormDialog>
  );
}

function PaidDialog({ payout, onClose }: { payout: Payout; onClose: () => void }) {
  const t = useTranslations("console.schoolPayouts.queue");
  const [reference, setReference] = useState("");
  const [tried, setTried] = useState(false);
  const problem = transferReferenceProblem(reference);
  const act = useAct((ref: string) => markPaid(payout.id, ref), t("done.paid"));
  return (
    <FormDialog
      icon={SendIcon}
      title={t("paidTitle")}
      description={t("paidNote")}
      submitLabel={t("actions.paid")}
      pending={act.isPending}
      error={act.isError ? errorMessage(act.error, t("actFailedShort")) : null}
      onClose={onClose}
      onSubmit={() => {
        setTried(true);
        if (!problem) act.mutate(reference.trim(), { onSuccess: onClose });
      }}
    >
      <FormField label={t("reference")} error={tried && problem ? t(`referenceProblems.${problem}`) : null}>
        {(props) => <Input {...props} className="h-11 rounded-xl" autoComplete="off" maxLength={100} value={reference} onChange={(e) => setReference(e.target.value)} />}
      </FormField>
    </FormDialog>
  );
}

function FailedDialog({ payout, onClose }: { payout: Payout; onClose: () => void }) {
  const t = useTranslations("console.schoolPayouts.queue");
  const tr = useTranslations("settlements.failReason");
  const [reason, setReason] = useState<PayoutFailReason>("RETURNED_BY_BANK");
  const act = useAct((r: PayoutFailReason) => markFailed(payout.id, r), t("done.failed"));
  return (
    <FormDialog
      icon={SendIcon}
      title={t("failedTitle")}
      description={t("failedNote")}
      submitLabel={t("actions.failed")}
      pending={act.isPending}
      error={act.isError ? errorMessage(act.error, t("actFailedShort")) : null}
      onClose={onClose}
      onSubmit={() => act.mutate(reason, { onSuccess: onClose })}
    >
      <SelectField label={t("reason")} value={reason} onChange={(v) => setReason(v as PayoutFailReason)} options={FAIL_REASONS.map((r) => ({ value: r, label: tr(r) }))} />
    </FormDialog>
  );
}

function Accounts() {
  const t = useTranslations("console.schoolPayouts.accounts");
  const ts = useTranslations("settlements.accountStatus");
  const [status, setStatus] = useState<AccountStatus | "">("UNVERIFIED");
  const list = useFeeList(sp.accounts(status), (cursor) => fetchAccounts(status, cursor));
  return (
    <div className="flex flex-col gap-4">
      <SelectField
        className="w-full sm:w-64"
        label={t("status")}
        value={status}
        onChange={(value) => setStatus(value as AccountStatus | "")}
        noneLabel={t("all")}
        options={ACCOUNT_STATUSES.map((s) => ({ value: s, label: ts(s) }))}
      />
      <ListBody list={list} loadFailed={t("loadFailed")} empty={t("empty")} emptyIcon={LandmarkIcon}>
        {(rows: Account[]) => (
          <ul className="flex flex-col gap-3">
            {rows.map((a) => (
              <AccountRow key={a.id} account={a} />
            ))}
          </ul>
        )}
      </ListBody>
    </div>
  );
}

function AccountRow({ account }: { account: Account }) {
  const t = useTranslations("console.schoolPayouts.accounts");
  const [shown, setShown] = useState<string | null>(null);
  const [rejecting, setRejecting] = useState(false);
  const reveal = useMutation({ gcTime: 0, mutationFn: () => fetchAccountNumber(account.id) });
  const verify = useAct(() => verifyAccount(account.id), t("done.verify"));
  const status = account.status as AccountStatus;
  return (
    <li className="flex flex-col gap-3 rounded-2xl border p-4">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="flex min-w-0 flex-col">
          <span className="font-semibold">{account.schoolName}</span>
          <span className="text-sm text-muted-foreground">
            {account.bankName} · {account.holderName} · <span className="tabular-nums">{account.accountMasked}</span>
          </span>
        </div>
        <AccountStatusBadge status={status} />
      </div>
      {shown ? (
        <p className="rounded-xl bg-muted p-3 font-mono text-lg tabular-nums" aria-live="polite">
          {shown}
        </p>
      ) : null}
      {reveal.isError ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {errorMessage(reveal.error, t("revealFailed"))}
        </p>
      ) : null}
      <div className="flex flex-wrap gap-2">
        {canRevealNumber(status) ? (
          shown ? (
            <Button variant="outline" className="min-h-11" onClick={() => setShown(null)}>
              <EyeOffIcon className="size-4" aria-hidden />
              {t("hide")}
            </Button>
          ) : (
            <Button
              variant="outline"
              className="min-h-11"
              disabled={reveal.isPending}
              onClick={() =>
                reveal.mutate(undefined, {
                  onSuccess: (data) => {
                    setShown(data.accountNumber ?? null);
                    reveal.reset();
                  },
                })
              }
            >
              <EyeIcon className="size-4" aria-hidden />
              {t("reveal")}
            </Button>
          )
        ) : null}
        {status === "UNVERIFIED" ? (
          <Button
            className="min-h-11"
            disabled={verify.isPending}
            onClick={() => verify.mutate(undefined, { onSuccess: () => setShown(null) })}
          >
            {t("verify")}
          </Button>
        ) : null}
        {status !== "REJECTED" ? (
          <Button variant="outline" className="min-h-11" onClick={() => setRejecting(true)}>
            {t("reject")}
          </Button>
        ) : null}
      </div>
      {rejecting ? (
        <RejectAccountDialog
          account={account}
          onClose={() => {
            setRejecting(false);
            setShown(null);
          }}
        />
      ) : null}
    </li>
  );
}

function RejectAccountDialog({ account, onClose }: { account: Account; onClose: () => void }) {
  const t = useTranslations("console.schoolPayouts.accounts");
  const tr = useTranslations("settlements.accountRejectReason");
  const [reason, setReason] = useState<AccountRejectReason>("NAME_MISMATCH");
  const act = useAct((r: AccountRejectReason) => rejectAccount(account.id, r), t("done.reject"));
  return (
    <FormDialog
      icon={LandmarkIcon}
      title={t("rejectTitle")}
      description={t("rejectNote")}
      submitLabel={t("reject")}
      pending={act.isPending}
      error={act.isError ? errorMessage(act.error, t("revealFailed")) : null}
      onClose={onClose}
      onSubmit={() => act.mutate(reason, { onSuccess: onClose })}
    >
      <SelectField
        label={t("reason")}
        value={reason}
        onChange={(v) => setReason(v as AccountRejectReason)}
        options={ACCOUNT_REJECT_REASONS.map((r) => ({ value: r, label: tr(r) }))}
      />
    </FormDialog>
  );
}
