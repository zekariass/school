"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeftIcon, BanknoteIcon, ClockIcon, LandmarkIcon, SendIcon, WalletIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { ExportButton } from "@/components/fees/report-parts";
import { ListBody, Money, ToneBadge, useFeeList } from "@/components/fees/fees-ui";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { StatTile } from "@/components/school/stat-tile";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { accountProblems, accountTone, payoutTone, type AccountDraft, type AccountStatus, type EntryType, type PayoutStatus } from "@/lib/settlements/core";
import {
  downloadStatementCsv,
  fetchEntries,
  fetchOverview,
  fetchSchoolPayout,
  fetchSchoolPayoutLines,
  fetchSchoolPayouts,
  registerAccount,
  SETTLEMENT_GC_MS,
  sp,
  type Entry,
  type Line,
  type Payout,
} from "@/lib/settlements/queries";

/** A payout's status as a soft pill with its word (the colour never carries the meaning alone). */
export function PayoutStatusBadge({ status }: { status: PayoutStatus }) {
  const t = useTranslations("settlements.payoutStatus");
  return <ToneBadge tone={payoutTone(status)}>{t(status)}</ToneBadge>;
}

export function AccountStatusBadge({ status }: { status: AccountStatus }) {
  const t = useTranslations("settlements.accountStatus");
  return <ToneBadge tone={accountTone(status)}>{t(status)}</ToneBadge>;
}

/**
 * The school's payout page (D46): what the platform owes it, its bank account, its payouts and its settlement ledger. The figures come
 * from the API as they are (never added up here); the account number is typed once into the dialog and never shown again (masked).
 */
export function SchoolPayoutsView() {
  const t = useTranslations("settlements.school");
  const te = useTranslations("settlements.entryType");
  const { school } = useSchool();
  const formatInstant = useFormatInstant(school.timezone);
  const [registering, setRegistering] = useState(false);
  const overview = useQuery({ queryKey: sp.overview(school.id), queryFn: () => fetchOverview(school.id), gcTime: SETTLEMENT_GC_MS });
  const payouts = useFeeList(sp.payouts(school.id), (cursor) => fetchSchoolPayouts(school.id, cursor));
  const entries = useFeeList(sp.entries(school.id), (cursor) => fetchEntries(school.id, cursor));
  const base = `/s/${school.slug}/fees/payouts`;

  if (overview.isPending) return <LoadingRows rows={4} />;
  if (overview.isError) return <ErrorNotice message={errorMessage(overview.error, t("loadFailed"))} onRetry={() => void overview.refetch()} />;
  const o = overview.data;
  if (!o.enabled || !o.currencyCode) return <EmptyNotice icon={LandmarkIcon}>{t("notEnabled")}</EmptyNotice>;
  const currency = o.currencyCode;

  return (
    <div className="flex flex-col gap-6">
      <p className="max-w-3xl text-muted-foreground">{t("intro", { days: o.holdDays ?? 0 })}</p>
      <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
        <StatTile icon={ClockIcon} tone="sunshine" label={t("pending")} value={<Money minor={o.pendingMinor ?? 0} currency={currency} />} />
        <StatTile icon={WalletIcon} tone="meadow" label={t("available")} value={<Money minor={o.availableMinor ?? 0} currency={currency} />} />
        <StatTile icon={SendIcon} tone="sky" label={t("inPayout")} value={<Money minor={o.inOpenPayoutMinor ?? 0} currency={currency} />} />
        <StatTile icon={BanknoteIcon} tone="grape" label={t("paidOut")} value={<Money minor={o.paidOutMinor ?? 0} currency={currency} />} />
      </div>

      <section aria-labelledby="payout-account" className="flex flex-col gap-3">
        <h2 id="payout-account" className="text-lg font-bold">
          {t("account.title")}
        </h2>
        {o.account ? (
          <Card className="shadow-sm">
            <CardContent className="flex flex-wrap items-center justify-between gap-3 px-4 py-4">
              <div className="flex min-w-0 flex-col">
                <span className="font-semibold">{o.account.bankName}</span>
                <span className="text-muted-foreground">
                  {o.account.holderName} · <span className="tabular-nums">{o.account.accountMasked}</span>
                </span>
              </div>
              <div className="flex flex-wrap items-center gap-3">
                <AccountStatusBadge status={o.account.status as AccountStatus} />
                <Button variant="outline" onClick={() => setRegistering(true)} disabled={!!o.openPayoutId}>
                  {t("account.change")}
                </Button>
              </div>
            </CardContent>
          </Card>
        ) : (
          <EmptyNotice
            icon={LandmarkIcon}
            action={<Button onClick={() => setRegistering(true)}>{t("account.register")}</Button>}
          >
            {t("account.none")}
          </EmptyNotice>
        )}
        {o.openPayoutId ? <p className="text-sm text-muted-foreground">{t("account.lockedWhilePayout")}</p> : null}
        <p className="max-w-3xl text-sm text-muted-foreground">{t("account.note")}</p>
      </section>

      <section aria-labelledby="payout-list" className="flex flex-col gap-3">
        <h2 id="payout-list" className="text-lg font-bold">
          {t("payouts.title")}
        </h2>
        <ListBody list={payouts} loadFailed={t("loadFailed")} empty={t("payouts.empty")} emptyIcon={SendIcon}>
          {(rows: Payout[]) => (
            <div className="rounded-2xl border">
              <Table>
                <TableHeader>
                  <TableRow>
                    <TableHead>{t("payouts.created")}</TableHead>
                    <TableHead className="text-end">{t("payouts.amount")}</TableHead>
                    <TableHead>{t("payouts.status")}</TableHead>
                    <TableHead>{t("payouts.paid")}</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {rows.map((p) => (
                    <TableRow key={p.id}>
                      <TableCell>
                        <Link href={`${base}/${p.id}`} className="inline-flex min-h-11 items-center font-semibold text-primary underline-offset-4 hover:underline">
                          {formatInstant(p.createdAt)}
                        </Link>
                      </TableCell>
                      <TableCell className="text-end font-semibold">
                        <Money minor={p.amountMinor} currency={p.currencyCode} />
                      </TableCell>
                      <TableCell>
                        <PayoutStatusBadge status={p.status} />
                      </TableCell>
                      <TableCell>{p.paidAt ? formatInstant(p.paidAt) : "—"}</TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </div>
          )}
        </ListBody>
      </section>

      <section aria-labelledby="payout-ledger" className="flex flex-col gap-3">
        <h2 id="payout-ledger" className="text-lg font-bold">
          {t("ledger.title")}
        </h2>
        <ListBody list={entries} loadFailed={t("loadFailed")} empty={t("ledger.empty")} emptyIcon={WalletIcon}>
          {(rows: Entry[]) => (
            <div className="rounded-2xl border">
              <Table>
                <TableHeader>
                  <TableRow>
                    <TableHead>{t("ledger.date")}</TableHead>
                    <TableHead>{t("ledger.type")}</TableHead>
                    <TableHead>{t("ledger.receipt")}</TableHead>
                    <TableHead>{t("ledger.availableFrom")}</TableHead>
                    <TableHead className="text-end">{t("ledger.amount")}</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {rows.map((e) => (
                    <TableRow key={e.id}>
                      <TableCell>{formatInstant(e.occurredAt)}</TableCell>
                      <TableCell className="whitespace-normal">{te(e.entryType as EntryType)}</TableCell>
                      <TableCell className="tabular-nums">{e.receiptNumber ?? "—"}</TableCell>
                      <TableCell>{formatInstant(e.availableAt)}</TableCell>
                      <TableCell className="text-end font-semibold">
                        <Money minor={e.amountMinor} currency={e.currencyCode} />
                      </TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </div>
          )}
        </ListBody>
      </section>

      {registering ? <AccountDialog onClose={() => setRegistering(false)} /> : null}
    </div>
  );
}

/**
 * Registers (or replaces) the school's payout account. What is typed lives in this dialog's state only and goes to the API once through a
 * mutation that keeps nothing (`gcTime: 0`, no `Idempotency-Key`: the API stores no copy of the body); closing the dialog drops it.
 */
function AccountDialog({ onClose }: { onClose: () => void }) {
  const t = useTranslations("settlements.school.account");
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const [draft, setDraft] = useState<AccountDraft>({ bankName: "", holderName: "", accountNumber: "" });
  const [tried, setTried] = useState(false);
  const problems = accountProblems(draft);
  const save = useMutation({
    gcTime: 0,
    mutationFn: () =>
      registerAccount(school.id, { bankName: draft.bankName.trim(), holderName: draft.holderName.trim(), accountNumber: draft.accountNumber }),
    onSuccess: async () => {
      setDraft({ bankName: "", holderName: "", accountNumber: "" });
      await queryClient.invalidateQueries({ queryKey: sp.overview(school.id) });
      onClose();
    },
  });
  const show = (field: (typeof problems)[number]) => (tried && problems.includes(field) ? t(`problems.${field}`) : null);

  return (
    <FormDialog
      icon={LandmarkIcon}
      title={t("dialogTitle")}
      description={t("dialogDescription")}
      submitLabel={t("submit")}
      pending={save.isPending}
      error={save.isError ? errorMessage(save.error, t("failed")) : null}
      onClose={onClose}
      onSubmit={() => {
        setTried(true);
        if (problems.length === 0) save.mutate();
      }}
    >
      <FormField label={t("bankName")} error={show("bankName")}>
        {(props) => <Input {...props} className="h-11 rounded-xl" maxLength={80} value={draft.bankName} onChange={(e) => setDraft({ ...draft, bankName: e.target.value })} />}
      </FormField>
      <FormField label={t("holderName")} error={show("holderName")}>
        {(props) => (
          <Input {...props} className="h-11 rounded-xl" maxLength={100} value={draft.holderName} onChange={(e) => setDraft({ ...draft, holderName: e.target.value })} />
        )}
      </FormField>
      <FormField label={t("accountNumber")} hint={t("accountNumberHint")} error={show("accountNumber")}>
        {(props) => (
          <Input
            {...props}
            className="h-11 rounded-xl"
            autoComplete="off"
            spellCheck={false}
            inputMode="text"
            maxLength={60}
            value={draft.accountNumber}
            onChange={(e) => setDraft({ ...draft, accountNumber: e.target.value })}
          />
        )}
      </FormField>
    </FormDialog>
  );
}

/** One payout of the school with its statement: every payment it covers (date, receipt number, amount) and the CSV to reconcile. */
export function SchoolPayoutDetail({ payoutId }: { payoutId: string }) {
  const t = useTranslations("settlements.school");
  const te = useTranslations("settlements.entryType");
  const tr = useTranslations("settlements.failReason");
  const { school } = useSchool();
  const formatInstant = useFormatInstant(school.timezone);
  const payout = useQuery({
    queryKey: sp.payout(school.id, payoutId),
    queryFn: () => fetchSchoolPayout(school.id, payoutId),
    gcTime: SETTLEMENT_GC_MS,
  });
  const lines = useFeeList(sp.lines(school.id, payoutId), (cursor) => fetchSchoolPayoutLines(school.id, payoutId, cursor));
  const back = `/s/${school.slug}/fees/payouts`;

  if (payout.isPending) return <LoadingRows rows={5} />;
  if (payout.isError) return <ErrorNotice message={errorMessage(payout.error, t("loadFailed"))} onRetry={() => void payout.refetch()} />;
  const p = payout.data;

  return (
    <div className="flex flex-col gap-6">
      <Link href={back} className="inline-flex min-h-11 items-center gap-2 self-start font-semibold text-primary underline-offset-4 hover:underline">
        <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
        {t("detail.back")}
      </Link>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0">
          <h2 className="text-2xl font-bold">
            <Money minor={p.amountMinor} currency={p.currencyCode} />
          </h2>
          <p className="text-muted-foreground">{t("detail.subtitle", { date: formatInstant(p.createdAt), account: p.accountMasked })}</p>
        </div>
        <PayoutStatusBadge status={p.status} />
      </div>
      <dl className="grid gap-3 sm:grid-cols-2">
        <div>
          <dt className="text-sm font-semibold text-muted-foreground">{t("detail.cutoff")}</dt>
          <dd>{formatInstant(p.cutoffAt)}</dd>
        </div>
        <div>
          <dt className="text-sm font-semibold text-muted-foreground">{t("detail.bank")}</dt>
          <dd>
            {p.bankName} · <span className="tabular-nums">{p.accountMasked}</span>
          </dd>
        </div>
        {p.paidAt ? (
          <div>
            <dt className="text-sm font-semibold text-muted-foreground">{t("detail.paidAt")}</dt>
            <dd>{formatInstant(p.paidAt)}</dd>
          </div>
        ) : null}
        {p.transferReference ? (
          <div>
            <dt className="text-sm font-semibold text-muted-foreground">{t("detail.reference")}</dt>
            <dd className="tabular-nums">{p.transferReference}</dd>
          </div>
        ) : null}
        {p.failReasonCode ? (
          <div>
            <dt className="text-sm font-semibold text-muted-foreground">{t("detail.failed")}</dt>
            <dd>{tr(p.failReasonCode as "RETURNED_BY_BANK")}</dd>
          </div>
        ) : null}
      </dl>
      <ExportButton fetchFile={() => downloadStatementCsv(school.id, payoutId)} fileName="payout-statement.csv" />
      <section aria-labelledby="payout-statement" className="flex flex-col gap-3">
        <h3 id="payout-statement" className="text-lg font-bold">
          {t("detail.statement", { count: p.lineCount })}
        </h3>
        <ListBody list={lines} loadFailed={t("loadFailed")} empty={t("detail.noLines")}>
          {(rows: Line[]) => (
            <div className="rounded-2xl border">
              <Table>
                <TableHeader>
                  <TableRow>
                    <TableHead>{t("ledger.date")}</TableHead>
                    <TableHead>{t("ledger.type")}</TableHead>
                    <TableHead>{t("ledger.receipt")}</TableHead>
                    <TableHead className="text-end">{t("ledger.amount")}</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {rows.map((l) => (
                    <TableRow key={l.entryId}>
                      <TableCell>{formatInstant(l.occurredAt)}</TableCell>
                      <TableCell className="whitespace-normal">{te(l.entryType as EntryType)}</TableCell>
                      <TableCell className="tabular-nums">{l.receiptNumber ?? "—"}</TableCell>
                      <TableCell className="text-end font-semibold">
                        <Money minor={l.amountMinor} currency={l.currencyCode} />
                      </TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </div>
          )}
        </ListBody>
      </section>
    </div>
  );
}
