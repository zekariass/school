"use client";

import { useInfiniteQuery, useMutation, useQuery } from "@tanstack/react-query";
import { BadgeCheckIcon, CheckIcon, EyeIcon, EyeOffIcon, FileSearchIcon, PencilIcon, PlusIcon, ReceiptIcon, SearchCheckIcon, Undo2Icon, WalletIcon, XIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { useAmount } from "@/components/lessons/hooks";
import { LessonReasonDialog } from "@/components/lessons/reason-dialog";
import { ChipGroup } from "@/components/moderation/chips";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { FormDialog } from "@/components/school/form-dialog";
import { ToneBadge, useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Switch } from "@/components/ui/switch";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import {
  ACCOUNT_REJECT_REASONS,
  ACCOUNT_STATUSES,
  MARKETPLACE_GC_MS,
  PAYOUT_FAIL_REASONS,
  PAYOUT_KINDS,
  PAYOUT_REJECT_REASONS,
  PAYOUT_STATUSES,
  approvePayout,
  fetchPayoutAccountNumber,
  fetchPayoutAccounts,
  fetchPayoutMethods,
  fetchPayouts,
  markPayoutFailed,
  markPayoutPaid,
  mk,
  putPayoutMethod,
  rejectPayout,
  rejectPayoutAccount,
  reviewPayout,
  secondApprovePayout,
  verifyPayoutAccount,
  type AccountFilters,
  type AccountRejectReason,
  type AccountStatus,
  type Payout,
  type PayoutAccount,
  type PayoutFailReason,
  type PayoutFilters,
  type PayoutKind,
  type PayoutMethod,
  type PayoutRejectReason,
  type PayoutStatus,
} from "@/lib/console/marketplace";
import { codeFilter } from "@/lib/console/marketplace-access";
import {
  METHOD_NAME_MAX,
  METHOD_PATTERN_MAX,
  canRevealNumber,
  methodProblems,
  payoutActions,
  rejectReasonsFor,
  transferReferenceProblem,
  TRANSFER_REFERENCE_MAX,
  type MethodDraft,
  type PayoutAction,
} from "@/lib/console/marketplace-payouts";
import { shortId } from "@/lib/short-id";
import { knownOr, type Tone } from "@/lib/tutors/view";
import { useConsole } from "./console-context";
import { FormField } from "./form-field";
import { CountrySelect, Fact, MarketplaceFrame, TutorIdFilter, useRefreshMarketplace } from "./marketplace-parts";
import { ProblemNotice } from "./problem-notice";
import { EmptyNotice, LoadMore, LoadingRows } from "./states";

/**
 * `/platform/marketplace/payouts` (finance, `platform.tutoring.finance`): tutors' payout requests, their payout accounts and the
 * payout methods of each country. A payout is a record: finance reviews and approves it (two people above the second-approval
 * amount), transfers the money outside the system and records the transfer reference, or rejects it; a transfer that comes back is
 * marked failed and the amount is available again. Nobody decides their own payout. The API checks every step and its sentence is
 * shown in the dialog. None of these acts sends an `Idempotency-Key` (they are not creates).
 */
export function MarketplacePayoutsView() {
  const t = useTranslations("console.marketplace.payouts");
  return (
    <MarketplaceFrame page="payouts" title={t("title")} description={t("subtitle")}>
      <Tabs defaultValue="requests">
        <TabsList aria-label={t("tabsLabel")} className="h-auto w-full justify-start gap-1 overflow-x-auto sm:w-fit">
          <TabsTrigger value="requests" className="min-h-11 shrink-0 px-4">
            {t("tabs.requests")}
          </TabsTrigger>
          <TabsTrigger value="accounts" className="min-h-11 shrink-0 px-4">
            {t("tabs.accounts")}
          </TabsTrigger>
          <TabsTrigger value="methods" className="min-h-11 shrink-0 px-4">
            {t("tabs.methods")}
          </TabsTrigger>
        </TabsList>
        <TabsContent value="requests" className="mt-4 flex flex-col gap-4">
          <PayoutRequests />
        </TabsContent>
        <TabsContent value="accounts" className="mt-4 flex flex-col gap-4">
          <PayoutAccounts />
        </TabsContent>
        <TabsContent value="methods" className="mt-4 flex flex-col gap-4">
          <PayoutMethods />
        </TabsContent>
      </Tabs>
    </MarketplaceFrame>
  );
}

function payoutTone(status: string | undefined): Tone {
  if (status === "PAID") return "good";
  if (status === "REJECTED" || status === "FAILED") return "bad";
  return "neutral";
}

// --- requests -------------------------------------------------------------------------------------------------------

export function PayoutRequests() {
  const t = useTranslations("console.marketplace");
  const ts = useTranslations("console.marketplace.payouts.status");
  const [status, setStatus] = useState<PayoutStatus>("REQUESTED");
  const [currencyText, setCurrencyText] = useState("");
  const [currency, setCurrency] = useState("");
  const [currencyProblem, setCurrencyProblem] = useState(false);
  const [tutorId, setTutorId] = useState("");
  const filters: PayoutFilters = { status, ...(currency ? { currencyCode: currency } : {}), ...(tutorId ? { tutorId } : {}) };
  const query = useInfiniteQuery({
    queryKey: mk.payouts(filters),
    queryFn: ({ pageParam }) => fetchPayouts(filters, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    gcTime: MARKETPLACE_GC_MS,
    refetchOnWindowFocus: false,
    retry: false,
  });
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];
  function applyCurrency() {
    const parsed = codeFilter(currencyText, 3);
    setCurrencyProblem(parsed === null);
    if (parsed !== null) setCurrency(parsed);
  }
  return (
    <>
      <div className="flex flex-col gap-4 rounded-2xl border bg-card p-3">
        <ChipGroup<PayoutStatus>
          label={t("filters.status")}
          testId="payout-filter-status"
          value={status}
          options={PAYOUT_STATUSES.map((value) => ({ value, label: ts(value) }))}
          onChange={setStatus}
        />
        <div className="flex flex-wrap items-start gap-4">
          <form
            noValidate
            className="flex flex-wrap items-end gap-3"
            onSubmit={(event) => {
              event.preventDefault();
              applyCurrency();
            }}
          >
            <FormField label={t("filters.currency")} hint={t("filters.currencyHint")} error={currencyProblem ? t("filters.currencyInvalid") : null} className="w-44">
              {(props) => <Input {...props} autoComplete="off" spellCheck={false} maxLength={3} value={currencyText} onChange={(e) => setCurrencyText(e.target.value)} onBlur={applyCurrency} />}
            </FormField>
          </form>
          <div className="min-w-72 flex-1">
            <TutorIdFilter onApply={setTutorId} />
          </div>
        </div>
      </div>
      {query.isPending ? <LoadingRows rows={4} /> : null}
      {query.isError ? <ProblemNotice error={query.error} fallback={t("loadFailed")} /> : null}
      {query.isSuccess && items.length === 0 ? <EmptyNotice icon={WalletIcon}>{t("payouts.empty")}</EmptyNotice> : null}
      <ul className="flex flex-col gap-3" data-testid="payouts">
        {items.map((payout) => (
          <PayoutRow key={payout.id} payout={payout} />
        ))}
      </ul>
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </>
  );
}

const ACTION_ICONS: Record<PayoutAction, typeof CheckIcon> = {
  review: SearchCheckIcon,
  approve: CheckIcon,
  secondApprove: BadgeCheckIcon,
  reject: XIcon,
  paid: ReceiptIcon,
  failed: Undo2Icon,
};

/** One payout: the amount, the tutor, the account (masked), where it stands and the steps its status allows this viewer. */
export function PayoutRow({ payout }: { payout: Payout }) {
  const t = useTranslations("console.marketplace.payouts");
  const ts = useTranslations("console.marketplace.payouts.status");
  const tr = useTranslations("console.marketplace.payouts.rejectReasons");
  const tf = useTranslations("console.marketplace.payouts.failReasons");
  const amount = useAmount();
  const formatInstant = useFormatInstant();
  const { userId } = useConsole();
  const [dialog, setDialog] = useState<PayoutAction | null>(null);
  const status = knownOr<PayoutStatus | "">(payout.status, PAYOUT_STATUSES, "");
  const actions = payoutActions(payout, userId);
  const reject = knownOr<PayoutRejectReason | "">(payout.rejectReasonCode, PAYOUT_REJECT_REASONS, "");
  const fail = knownOr<PayoutFailReason | "">(payout.failReasonCode, PAYOUT_FAIL_REASONS, "");
  return (
    <li className="flex flex-col gap-3 rounded-2xl border bg-card p-4" data-testid="payout-row" data-status={payout.status}>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0">
          <p className="text-lg font-bold tabular-nums" data-testid="payout-amount">
            {amount(payout.amountMinor, payout.currencyCode)}
          </p>
          <p className="text-sm text-muted-foreground">
            {t("tutor", { id: shortId(payout.tutorId ?? "") })}
            {payout.countryCode ? ` · ${payout.countryCode}` : ""}
          </p>
        </div>
        <div className="flex flex-col items-end gap-1">
          <ToneBadge tone={payoutTone(payout.status)} testId="payout-status">
            {status ? ts(status) : payout.status}
          </ToneBadge>
          {payout.secondApprovalRequired ? (
            <span className="text-xs text-muted-foreground" data-testid="payout-second">
              {t("secondApproval")}
            </span>
          ) : null}
        </div>
      </div>
      <dl className="grid gap-1 sm:grid-cols-2">
        <Fact label={t("account")}>
          {payout.methodName ?? ""} {payout.accountMasked ? <span className="font-mono">{payout.accountMasked}</span> : null}
        </Fact>
        {payout.requestedAt ? <Fact label={t("requested")}>{formatInstant(payout.requestedAt)}</Fact> : null}
        {payout.availableMinor !== undefined && payout.availableMinor !== null ? (
          <Fact label={t("available")} testId="payout-available">
            {amount(payout.availableMinor, payout.currencyCode)}
          </Fact>
        ) : null}
        {payout.approvedBy ? <Fact label={t("approvedBy")}>{`${shortId(payout.approvedBy)}${payout.approvedAt ? ` · ${formatInstant(payout.approvedAt)}` : ""}`}</Fact> : null}
        {payout.secondApprovedBy ? (
          <Fact label={t("secondApprovedBy")}>{`${shortId(payout.secondApprovedBy)}${payout.secondApprovedAt ? ` · ${formatInstant(payout.secondApprovedAt)}` : ""}`}</Fact>
        ) : null}
        {payout.paidAt ? <Fact label={t("paidAt")}>{formatInstant(payout.paidAt)}</Fact> : null}
        {payout.transferReference ? (
          <Fact label={t("reference")} testId="payout-reference">
            {payout.transferReference}
          </Fact>
        ) : null}
        {payout.rejectReasonCode ? <Fact label={t("rejectReason")}>{reject ? tr(reject) : payout.rejectReasonCode}</Fact> : null}
        {payout.failReasonCode ? <Fact label={t("failReason")}>{fail ? tf(fail) : payout.failReasonCode}</Fact> : null}
      </dl>
      {actions.length > 0 ? (
        <div className="flex flex-wrap gap-2" data-testid="payout-actions">
          {actions.map((action) => {
            const Icon = ACTION_ICONS[action];
            return (
              <Button
                key={action}
                type="button"
                variant={action === "reject" || action === "failed" ? "outline" : "default"}
                className="min-h-11"
                onClick={() => setDialog(action)}
                data-testid={`payout-${action}`}
              >
                <Icon aria-hidden />
                {t(`actions.${action}`)}
              </Button>
            );
          })}
        </div>
      ) : null}
      {dialog === "review" || dialog === "approve" || dialog === "secondApprove" ? <PayoutConfirm payout={payout} act={dialog} onClose={() => setDialog(null)} /> : null}
      {dialog === "reject" ? <PayoutRejectDialog payout={payout} onClose={() => setDialog(null)} /> : null}
      {dialog === "failed" ? <PayoutFailedDialog payout={payout} onClose={() => setDialog(null)} /> : null}
      {dialog === "paid" ? <PayoutPaidDialog payout={payout} onClose={() => setDialog(null)} /> : null}
    </li>
  );
}

function PayoutConfirm({ payout, act, onClose }: { payout: Payout; act: "review" | "approve" | "secondApprove"; onClose: () => void }) {
  const t = useTranslations("console.marketplace.payouts");
  const problemText = useProblemText();
  const amount = useAmount();
  const refresh = useRefreshMarketplace();
  const step = useMutation({
    gcTime: 0,
    mutationFn: () => {
      const id = payout.id ?? "";
      return act === "review" ? reviewPayout(id) : act === "approve" ? approvePayout(id) : secondApprovePayout(id);
    },
    onSuccess: async () => {
      await refresh();
      onClose();
    },
  });
  return (
    <ConfirmDialog
      destructive={false}
      title={t(`${act}.title`)}
      description={t(`${act}.body`, { amount: amount(payout.amountMinor, payout.currencyCode) })}
      confirmLabel={t(`${act}.confirm`)}
      pending={step.isPending}
      error={step.isError ? problemText(step.error, t("actionFailed")) : null}
      onConfirm={() => step.mutate()}
      onClose={onClose}
    />
  );
}

function PayoutRejectDialog({ payout, onClose }: { payout: Payout; onClose: () => void }) {
  const t = useTranslations("console.marketplace.payouts");
  const tr = useTranslations("console.marketplace.payouts.rejectReasons");
  const problemText = useProblemText();
  const amount = useAmount();
  const refresh = useRefreshMarketplace();
  const reject = useMutation({
    gcTime: 0,
    mutationFn: (code: PayoutRejectReason) => rejectPayout(payout.id ?? "", code),
    onSuccess: async () => {
      await refresh();
      onClose();
    },
  });
  return (
    <LessonReasonDialog<PayoutRejectReason>
      title={t("reject.title")}
      description={t("reject.body", { amount: amount(payout.amountMinor, payout.currencyCode) })}
      confirmLabel={t("reject.confirm")}
      reasonLabel={t("reason")}
      codes={rejectReasonsFor(payout)}
      codeText={(code) => tr(code)}
      pending={reject.isPending}
      error={reject.isError ? problemText(reject.error, t("actionFailed")) : null}
      onSubmit={(code) => reject.mutate(code)}
      onClose={onClose}
    />
  );
}

function PayoutFailedDialog({ payout, onClose }: { payout: Payout; onClose: () => void }) {
  const t = useTranslations("console.marketplace.payouts");
  const tf = useTranslations("console.marketplace.payouts.failReasons");
  const problemText = useProblemText();
  const amount = useAmount();
  const refresh = useRefreshMarketplace();
  const failed = useMutation({
    gcTime: 0,
    mutationFn: (code: PayoutFailReason) => markPayoutFailed(payout.id ?? "", code),
    onSuccess: async () => {
      await refresh();
      onClose();
    },
  });
  return (
    <LessonReasonDialog<PayoutFailReason>
      icon={Undo2Icon}
      title={t("failed.title")}
      description={t("failed.body", { amount: amount(payout.amountMinor, payout.currencyCode) })}
      confirmLabel={t("failed.confirm")}
      reasonLabel={t("reason")}
      codes={PAYOUT_FAIL_REASONS}
      codeText={(code) => tf(code)}
      pending={failed.isPending}
      error={failed.isError ? problemText(failed.error, t("actionFailed")) : null}
      onSubmit={(code) => failed.mutate(code)}
      onClose={onClose}
    />
  );
}

export function PayoutPaidDialog({ payout, onClose }: { payout: Payout; onClose: () => void }) {
  const t = useTranslations("console.marketplace.payouts");
  const problemText = useProblemText();
  const amount = useAmount();
  const refresh = useRefreshMarketplace();
  const [reference, setReference] = useState("");
  const [shown, setShown] = useState(false);
  const problem = transferReferenceProblem(reference);
  const paid = useMutation({
    gcTime: 0,
    mutationFn: (value: string) => markPayoutPaid(payout.id ?? "", value),
    onSuccess: async () => {
      await refresh();
      onClose();
    },
  });
  return (
    <FormDialog
      icon={ReceiptIcon}
      title={t("paid.title")}
      description={t("paid.body", { amount: amount(payout.amountMinor, payout.currencyCode) })}
      submitLabel={t("paid.confirm")}
      pending={paid.isPending}
      error={paid.isError ? problemText(paid.error, t("actionFailed")) : null}
      onClose={onClose}
      onSubmit={() => {
        setShown(true);
        if (!problem) paid.mutate(reference.trim());
      }}
    >
      <FormField label={t("paid.reference")} hint={t("paid.referenceHint", { max: TRANSFER_REFERENCE_MAX })} error={shown && problem ? t(`paid.problems.${problem}`, { max: TRANSFER_REFERENCE_MAX }) : null}>
        {(props) => <Input {...props} value={reference} maxLength={TRANSFER_REFERENCE_MAX * 2} autoComplete="off" onChange={(e) => setReference(e.target.value)} data-testid="payout-reference-input" />}
      </FormField>
    </FormDialog>
  );
}

// --- accounts -------------------------------------------------------------------------------------------------------

export function PayoutAccounts() {
  const t = useTranslations("console.marketplace");
  const ts = useTranslations("console.marketplace.accounts.status");
  const [status, setStatus] = useState<AccountStatus>("UNVERIFIED");
  const [tutorId, setTutorId] = useState("");
  const filters: AccountFilters = { status, ...(tutorId ? { tutorId } : {}) };
  const query = useInfiniteQuery({
    queryKey: mk.accounts(filters),
    queryFn: ({ pageParam }) => fetchPayoutAccounts(filters, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    gcTime: MARKETPLACE_GC_MS,
    refetchOnWindowFocus: false,
    retry: false,
  });
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <>
      <div className="flex flex-col gap-4 rounded-2xl border bg-card p-3">
        <ChipGroup<AccountStatus>
          label={t("filters.status")}
          testId="account-filter-status"
          value={status}
          options={ACCOUNT_STATUSES.map((value) => ({ value, label: ts(value) }))}
          onChange={setStatus}
        />
        <TutorIdFilter onApply={setTutorId} />
      </div>
      {query.isPending ? <LoadingRows rows={4} /> : null}
      {query.isError ? <ProblemNotice error={query.error} fallback={t("loadFailed")} /> : null}
      {query.isSuccess && items.length === 0 ? <EmptyNotice icon={FileSearchIcon}>{t("accounts.empty")}</EmptyNotice> : null}
      <ul className="flex flex-col gap-3" data-testid="payout-accounts">
        {items.map((account) => (
          <AccountRow key={account.id} account={account} />
        ))}
      </ul>
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </>
  );
}

/** One payout account: the method, the holder, the masked number and its state; finance checks it with the bank, then decides. */
export function AccountRow({ account }: { account: PayoutAccount }) {
  const t = useTranslations("console.marketplace.accounts");
  const ts = useTranslations("console.marketplace.accounts.status");
  const tk = useTranslations("console.marketplace.kind");
  const tr = useTranslations("console.marketplace.accounts.rejectReasons");
  const formatInstant = useFormatInstant();
  const [dialog, setDialog] = useState<"verify" | "reject" | null>(null);
  const status = knownOr<AccountStatus | "">(account.status, ACCOUNT_STATUSES, "");
  const kind = knownOr<PayoutKind | "">(account.kind, PAYOUT_KINDS, "");
  const reason = knownOr<AccountRejectReason | "">(account.rejectReasonCode, ACCOUNT_REJECT_REASONS, "");
  const undecided = account.status === "UNVERIFIED" && !account.removed;
  return (
    <li className="flex flex-col gap-3 rounded-2xl border bg-card p-4" data-testid="payout-account" data-status={account.status}>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0">
          <p className="font-semibold">
            {account.methodName} {kind ? <span className="text-sm font-normal text-muted-foreground">· {tk(kind)}</span> : null}
          </p>
          <p className="text-sm text-muted-foreground">
            {t("tutor", { id: shortId(account.tutorId ?? "") })}
            {account.countryCode ? ` · ${account.countryCode}` : ""}
          </p>
        </div>
        <div className="flex flex-col items-end gap-1">
          <ToneBadge tone={account.status === "VERIFIED" ? "good" : account.status === "REJECTED" ? "bad" : "neutral"}>{status ? ts(status) : account.status}</ToneBadge>
          {account.removed ? <span className="text-xs text-muted-foreground">{t("removed")}</span> : null}
        </div>
      </div>
      <dl className="grid gap-1 sm:grid-cols-2">
        {account.holderName ? <Fact label={t("holder")}>{account.holderName}</Fact> : null}
        <Fact label={t("number")} testId="account-masked">
          <span className="font-mono">{account.accountMasked}</span>
        </Fact>
        {account.createdAt ? <Fact label={t("added")}>{formatInstant(account.createdAt)}</Fact> : null}
        {account.verifiedAt ? <Fact label={t("verifiedAt")}>{formatInstant(account.verifiedAt)}</Fact> : null}
        {account.rejectReasonCode ? <Fact label={t("rejectReason")}>{reason ? tr(reason) : account.rejectReasonCode}</Fact> : null}
      </dl>
      {canRevealNumber(account.status, account.removed) && account.id ? <AccountNumberReveal accountId={account.id} /> : null}
      <div className="flex flex-wrap gap-2">
        {undecided ? (
          <Button type="button" className="min-h-11" onClick={() => setDialog("verify")} data-testid="account-verify">
            <CheckIcon aria-hidden />
            {t("verify.action")}
          </Button>
        ) : null}
        {account.status !== "REJECTED" && !account.removed ? (
          <Button type="button" variant="outline" className="min-h-11" onClick={() => setDialog("reject")} data-testid="account-reject">
            <XIcon aria-hidden />
            {t("reject.action")}
          </Button>
        ) : null}
      </div>
      {dialog === "verify" ? <AccountVerifyDialog account={account} onClose={() => setDialog(null)} /> : null}
      {dialog === "reject" ? <AccountRejectDialog account={account} onClose={() => setDialog(null)} /> : null}
    </li>
  );
}

/**
 * The full number of an undecided account, to check it with the bank or the wallet. A secret: read only when the button is pressed
 * (audited and rate limited by the API), through a mutation that is dropped at once; the answer lives in this component's state while
 * it is shown, is never put in a query, a URL, storage, a toast or the title, and is gone on Hide or when the row closes.
 */
export function AccountNumberReveal({ accountId }: { accountId: string }) {
  const t = useTranslations("console.marketplace.accounts");
  const problemText = useProblemText();
  const [shown, setShown] = useState<{ holderName?: string; accountNumber?: string } | null>(null);
  const reveal = useMutation({ gcTime: 0, mutationFn: () => fetchPayoutAccountNumber(accountId) });
  function hide() {
    setShown(null);
    reveal.reset();
  }
  return (
    <div className="flex flex-col gap-2 rounded-2xl bg-muted/50 p-3" data-testid="account-reveal">
      {shown ? (
        <>
          <p className="text-sm text-muted-foreground">{t("fullNumber")}</p>
          <p className="font-mono text-lg font-bold tracking-wider break-all" data-testid="account-full-number">
            {shown.accountNumber}
          </p>
          {shown.holderName ? <p className="text-sm">{t("holderLine", { name: shown.holderName })}</p> : null}
          <div>
            <Button type="button" variant="outline" className="min-h-11" onClick={hide} data-testid="account-hide">
              <EyeOffIcon aria-hidden />
              {t("hide")}
            </Button>
          </div>
        </>
      ) : (
        <div className="flex flex-wrap items-center gap-3">
          <Button
            type="button"
            variant="outline"
            className="min-h-11"
            disabled={reveal.isPending}
            onClick={() =>
              reveal.mutate(undefined, {
                onSuccess: (data) => {
                  setShown({ holderName: data.holderName, accountNumber: data.accountNumber });
                  reveal.reset();
                },
              })
            }
            data-testid="account-show"
          >
            <EyeIcon aria-hidden />
            {t("show")}
          </Button>
          <p className="text-sm text-muted-foreground">{t("revealNote")}</p>
        </div>
      )}
      {reveal.isError ? <p role="alert" className="text-sm font-medium text-destructive">{problemText(reveal.error, t("revealFailed"))}</p> : null}
    </div>
  );
}

function AccountVerifyDialog({ account, onClose }: { account: PayoutAccount; onClose: () => void }) {
  const t = useTranslations("console.marketplace.accounts");
  const problemText = useProblemText();
  const refresh = useRefreshMarketplace();
  const verify = useMutation({
    gcTime: 0,
    mutationFn: () => verifyPayoutAccount(account.id ?? ""),
    onSuccess: async () => {
      await refresh();
      onClose();
    },
  });
  return (
    <ConfirmDialog
      destructive={false}
      title={t("verify.title")}
      description={t("verify.body")}
      confirmLabel={t("verify.confirm")}
      pending={verify.isPending}
      error={verify.isError ? problemText(verify.error, t("actionFailed")) : null}
      onConfirm={() => verify.mutate()}
      onClose={onClose}
    />
  );
}

function AccountRejectDialog({ account, onClose }: { account: PayoutAccount; onClose: () => void }) {
  const t = useTranslations("console.marketplace.accounts");
  const tr = useTranslations("console.marketplace.accounts.rejectReasons");
  const problemText = useProblemText();
  const refresh = useRefreshMarketplace();
  const reject = useMutation({
    gcTime: 0,
    mutationFn: (code: AccountRejectReason) => rejectPayoutAccount(account.id ?? "", code),
    onSuccess: async () => {
      await refresh();
      onClose();
    },
  });
  return (
    <LessonReasonDialog<AccountRejectReason>
      title={t("reject.title")}
      description={t("reject.body")}
      confirmLabel={t("reject.confirm")}
      reasonLabel={t("reason")}
      codes={ACCOUNT_REJECT_REASONS}
      codeText={(code) => tr(code)}
      pending={reject.isPending}
      error={reject.isError ? problemText(reject.error, t("actionFailed")) : null}
      onSubmit={(code) => reject.mutate(code)}
      onClose={onClose}
    />
  );
}

// --- methods --------------------------------------------------------------------------------------------------------

export function PayoutMethods() {
  const t = useTranslations("console.marketplace");
  const [country, setCountry] = useState("");
  const [editing, setEditing] = useState<PayoutMethod | "new" | null>(null);
  const query = useQuery({ queryKey: mk.methods(country), queryFn: () => fetchPayoutMethods(country), gcTime: MARKETPLACE_GC_MS, refetchOnWindowFocus: false, retry: false });
  const items = query.data ?? [];
  return (
    <>
      <div className="flex flex-wrap items-end justify-between gap-4 rounded-2xl border bg-card p-3">
        <CountrySelect value={country} onChange={setCountry} label={t("filters.country")} anyLabel={t("filters.anyCountry")} />
        <Button type="button" className="min-h-11" onClick={() => setEditing("new")} data-testid="method-add">
          <PlusIcon aria-hidden />
          {t("methods.add")}
        </Button>
      </div>
      <p className="text-sm text-muted-foreground">{t("methods.intro")}</p>
      {query.isPending ? <LoadingRows rows={3} /> : null}
      {query.isError ? <ProblemNotice error={query.error} fallback={t("loadFailed")} /> : null}
      {query.isSuccess && items.length === 0 ? <EmptyNotice icon={WalletIcon}>{t("methods.empty")}</EmptyNotice> : null}
      <ul className="flex flex-col gap-2" data-testid="payout-methods">
        {items.map((method) => (
          <MethodRow key={`${method.countryCode}:${method.code}`} method={method} onEdit={() => setEditing(method)} />
        ))}
      </ul>
      {editing ? <MethodDialog method={editing === "new" ? null : editing} defaultCountry={country} onClose={() => setEditing(null)} /> : null}
    </>
  );
}

function MethodRow({ method, onEdit }: { method: PayoutMethod; onEdit: () => void }) {
  const t = useTranslations("console.marketplace.methods");
  const tk = useTranslations("console.marketplace.kind");
  const kind = knownOr<PayoutKind | "">(method.kind, PAYOUT_KINDS, "");
  return (
    <li className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border bg-card p-3" data-testid="payout-method">
      <div className="min-w-0">
        <p className="font-semibold">
          {method.name} <span className="font-mono text-xs text-muted-foreground">{method.code}</span>
        </p>
        <p className="text-sm text-muted-foreground">
          {method.countryCode} · {kind ? tk(kind) : method.kind} · {t("sortValue", { order: method.sortOrder ?? 0 })}
          {method.accountPattern ? (
            <>
              {" · "}
              <span className="font-mono">{method.accountPattern}</span>
            </>
          ) : null}
        </p>
      </div>
      <div className="flex items-center gap-2">
        <ToneBadge tone={method.enabled ? "good" : "neutral"}>{method.enabled ? t("on") : t("off")}</ToneBadge>
        <Button type="button" variant="outline" className="min-h-11" onClick={onEdit} aria-label={t("editLabel", { name: method.name ?? method.code ?? "" })}>
          <PencilIcon aria-hidden />
          {t("edit")}
        </Button>
      </div>
    </li>
  );
}

/** Add a payout method of a country or change one (its country is fixed once it exists). `PUT` is not a create: no `Idempotency-Key`. */
function MethodDialog({ method, defaultCountry, onClose }: { method: PayoutMethod | null; defaultCountry: string; onClose: () => void }) {
  const t = useTranslations("console.marketplace.methods");
  const tk = useTranslations("console.marketplace.kind");
  const problemText = useProblemText();
  const refresh = useRefreshMarketplace();
  const [draft, setDraft] = useState<MethodDraft>({
    code: method?.code ?? "",
    countryCode: method?.countryCode ?? defaultCountry,
    kind: method?.kind ?? "BANK",
    name: method?.name ?? "",
    accountPattern: method?.accountPattern ?? "",
    enabled: method?.enabled ?? true,
    sortOrder: method?.sortOrder !== undefined ? String(method.sortOrder) : "",
  });
  const [shown, setShown] = useState(false);
  const problems = methodProblems(draft);
  const has = (p: (typeof problems)[number]) => shown && problems.includes(p);
  const save = useMutation({
    gcTime: 0,
    mutationFn: () =>
      putPayoutMethod(draft.code.trim(), {
        countryCode: draft.countryCode.trim(),
        kind: draft.kind as PayoutKind,
        name: draft.name.trim(),
        ...(draft.accountPattern.trim() ? { accountPattern: draft.accountPattern.trim() } : {}),
        enabled: draft.enabled,
        ...(draft.sortOrder.trim() ? { sortOrder: Number(draft.sortOrder.trim()) } : {}),
      }),
    onSuccess: async () => {
      await refresh();
      onClose();
    },
  });
  const set = (patch: Partial<MethodDraft>) => setDraft((d) => ({ ...d, ...patch }));
  return (
    <FormDialog
      icon={WalletIcon}
      title={method ? t("editTitle") : t("addTitle")}
      description={t("formBody")}
      submitLabel={t("save")}
      pending={save.isPending}
      error={save.isError ? problemText(save.error, t("saveFailed")) : null}
      onClose={onClose}
      onSubmit={() => {
        setShown(true);
        if (problems.length === 0) save.mutate();
      }}
    >
      <FormField label={t("code")} hint={t("codeHint")} error={has("code") ? t("problems.code") : null}>
        {(props) => (
          <Input {...props} value={draft.code} disabled={!!method} autoComplete="off" spellCheck={false} maxLength={40} onChange={(e) => set({ code: e.target.value.toUpperCase() })} data-testid="method-code" />
        )}
      </FormField>
      {method ? (
        <p className="text-sm text-muted-foreground">{t("countryFixed", { country: method.countryCode ?? "" })}</p>
      ) : (
        <div className="flex flex-col gap-1">
          <CountrySelect value={draft.countryCode} onChange={(code) => set({ countryCode: code })} label={t("country")} />
          {has("country") ? (
            <p role="alert" className="text-sm font-medium text-destructive">
              {t("problems.country")}
            </p>
          ) : null}
        </div>
      )}
      <FormField label={t("kindLabel")} error={has("kind") ? t("problems.kind") : null}>
        {(props) => (
          <Select value={draft.kind} onValueChange={(kind) => set({ kind })}>
            <SelectTrigger {...props} className="w-full">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {PAYOUT_KINDS.map((kind) => (
                <SelectItem key={kind} value={kind}>
                  {tk(kind)}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        )}
      </FormField>
      <FormField label={t("name")} error={has("name") ? t("problems.name", { max: METHOD_NAME_MAX }) : null}>
        {(props) => <Input {...props} value={draft.name} maxLength={METHOD_NAME_MAX * 2} autoComplete="off" onChange={(e) => set({ name: e.target.value })} />}
      </FormField>
      <FormField label={t("pattern")} hint={t("patternHint")} error={has("pattern") ? t("problems.pattern", { max: METHOD_PATTERN_MAX }) : null}>
        {(props) => <Input {...props} value={draft.accountPattern} maxLength={METHOD_PATTERN_MAX * 2} autoComplete="off" spellCheck={false} onChange={(e) => set({ accountPattern: e.target.value })} />}
      </FormField>
      <FormField label={t("sortOrder")} error={has("sortOrder") ? t("problems.sortOrder") : null}>
        {(props) => <Input {...props} inputMode="numeric" value={draft.sortOrder} autoComplete="off" onChange={(e) => set({ sortOrder: e.target.value })} />}
      </FormField>
      <div className="flex min-h-11 items-center gap-3">
        <Switch id="method-enabled" checked={draft.enabled} onCheckedChange={(enabled) => set({ enabled })} />
        <label htmlFor="method-enabled" className="text-sm font-medium">
          {t("enabled")}
        </label>
      </div>
    </FormDialog>
  );
}
