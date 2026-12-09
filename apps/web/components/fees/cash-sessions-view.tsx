"use client";

import { BanknoteIcon, PlusIcon, WalletIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { useSubmit } from "@/components/console/use-submit";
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
import { canRecordPayments, canVerifyPayments } from "@/lib/fees/access";
import { openRequest, parseCashAmount, type CashAmountError } from "@/lib/fees/cash";
import {
  CASH_SESSION_STATUSES,
  fetchCashSessions,
  fk,
  type CashSession,
  type CashSessionOpenRequest,
  type CashSessionStatus,
} from "@/lib/fees/queries";
import { CashStatusBadge, ListBody, Money, useFeeList, useProblemMessage } from "./fees-ui";
import { useCampuses } from "./lookups";
import { useOnce } from "./use-once";

/**
 * The cash sessions of the school. Somebody who signs off opens on the counts that wait; a cashier sees their own open
 * session on top (or the button that opens one).
 */
export function CashSessionsView() {
  const t = useTranslations("school.fees.cash");
  const ts = useTranslations("school.fees.cashStatus");
  const { school, permissions } = useSchool();
  const formatInstant = useFormatInstant(school.timezone);
  const [status, setStatus] = useState<CashSessionStatus | "">(canVerifyPayments(permissions) ? "CLOSED" : "");
  const base = `/s/${school.slug}/fees`;
  const filters = status ? { status } : {};
  const list = useFeeList(fk.cashSessions(school.id, filters), (cursor) => fetchCashSessions(school.id, filters, cursor));

  return (
    <div className="flex flex-col gap-4">
      <p className="max-w-3xl text-muted-foreground">{t("intro")}</p>
      {canRecordPayments(permissions) ? <MySession /> : null}
      <SelectField
        className="w-full sm:w-64"
        label={t("filters.status")}
        value={status}
        onChange={(value) => setStatus(value as CashSessionStatus | "")}
        noneLabel={t("filters.all")}
        options={CASH_SESSION_STATUSES.map((s) => ({ value: s, label: ts(s) }))}
      />
      <ListBody list={list} loadFailed={t("loadFailed")} empty={status === "CLOSED" ? t("emptyWaiting") : t("empty")} emptyIcon={BanknoteIcon}>
        {(rows: CashSession[]) => (
          <div className="rounded-2xl border">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>{t("columns.opened")}</TableHead>
                  <TableHead>{t("columns.cashier")}</TableHead>
                  <TableHead className="text-end">{t("columns.expected")}</TableHead>
                  <TableHead>{t("columns.status")}</TableHead>
                  <TableHead className="text-end">{t("columns.actions")}</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {rows.map((session) => (
                  <TableRow key={session.id}>
                    <TableCell>{formatInstant(session.openedAt)}</TableCell>
                    <TableCell className="font-semibold whitespace-normal">
                      {session.cashierName}
                      {session.campusName ? <span className="block text-sm font-normal text-muted-foreground">{session.campusName}</span> : null}
                    </TableCell>
                    <TableCell className="text-end font-semibold">
                      <Money minor={session.expectedMinor} currency={session.currencyCode} />
                    </TableCell>
                    <TableCell>
                      <CashStatusBadge status={session.status} />
                    </TableCell>
                    <TableCell className="text-end">
                      <Button asChild size="sm" variant="outline">
                        <Link href={`${base}/cash/${session.id}`} aria-label={t("openNamed", { name: session.cashierName })}>
                          {t("open")}
                        </Link>
                      </Button>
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

/** The cashier's own open session, and the counts sent back to them; without an open one, the button that opens it. */
function MySession() {
  const t = useTranslations("school.fees.cash");
  const { school } = useSchool();
  const [opening, setOpening] = useState(false);
  const base = `/s/${school.slug}/fees`;
  const openOnes = useFeeList(fk.cashSessions(school.id, { mine: true, status: "OPEN" }), (cursor) =>
    fetchCashSessions(school.id, { mine: true, status: "OPEN" }, cursor),
  );
  const sentBack = useFeeList(fk.cashSessions(school.id, { mine: true, status: "REJECTED" }), (cursor) =>
    fetchCashSessions(school.id, { mine: true, status: "REJECTED" }, cursor),
  );
  if (openOnes.query.isPending || openOnes.query.isError) return null;
  const current: CashSession | undefined = openOnes.rows[0];

  return (
    <>
      <Card className="shadow-none">
        <CardContent className="flex flex-wrap items-center justify-between gap-3">
          <div className="min-w-0">
            <p className="font-bold">{current ? t("mine") : t("noneOpen")}</p>
            <p className="text-sm text-muted-foreground">
              {current ? (
                <>
                  {t("expectedNow")} <Money minor={current.expectedMinor} currency={current.currencyCode} />
                </>
              ) : (
                t("noneOpenHint")
              )}
            </p>
          </div>
          {current ? (
            <Button asChild>
              <Link href={`${base}/cash/${current.id}`}>
                <WalletIcon className="size-4" aria-hidden />
                {t("goToMine")}
              </Link>
            </Button>
          ) : (
            <Button onClick={() => setOpening(true)}>
              <PlusIcon className="size-4" aria-hidden />
              {t("openSession")}
            </Button>
          )}
        </CardContent>
      </Card>
      {sentBack.rows.map((session: CashSession) => (
        <p key={session.id} className="rounded-2xl border border-dashed p-4 text-sm">
          {t("sentBack")}{" "}
          <Link href={`${base}/cash/${session.id}`} className="inline-flex min-h-11 items-center font-semibold text-primary underline-offset-4 hover:underline">
            {t("countAgain")}
          </Link>
        </p>
      ))}
      {opening ? <OpenDialog onClose={() => setOpening(false)} /> : null}
    </>
  );
}

function OpenDialog({ onClose }: { onClose: () => void }) {
  const t = useTranslations("school.fees.cash");
  const { school } = useSchool();
  const problem = useProblemMessage();
  const once = useOnce();
  const campuses = useCampuses();
  const currency = school.country.currencyCode;
  const [text, setText] = useState("");
  const [campusId, setCampusId] = useState("");
  const [error, setError] = useState<CashAmountError | null>(null);
  const options = (campuses.data?.items ?? []).filter((campus) => campus.status === "ACTIVE");
  const create = useSubmit({
    mutationFn: async (request: CashSessionOpenRequest, idempotencyKey) =>
      unwrap(
        await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/cash-sessions", {
          params: { path: { schoolId: school.id } },
          headers: { "Idempotency-Key": idempotencyKey },
          body: request,
        }),
      ),
    invalidate: [fk.all(school.id)],
    successMessage: t("openDone"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: onClose,
  });

  function submit() {
    const amount = parseCashAmount(text, currency);
    setError(amount.error);
    if (amount.minor === null) return;
    once.run(() => create.mutate(openRequest(amount.minor, campusId), { onSettled: once.release }));
  }

  return (
    <FormDialog
      icon={WalletIcon}
      title={t("openTitle")}
      description={t("openBody")}
      submitLabel={t("openSession")}
      pending={create.isPending}
      error={create.isError ? problem(create.error, t("saveFailed")) : null}
      onSubmit={submit}
      onClose={onClose}
    >
      <FormField label={t("openingFloat", { currency })} hint={t("openingFloatHint")} error={error ? t(`errors.${error}`) : null}>
        {(props) => <Input {...props} inputMode="decimal" autoComplete="off" value={text} onChange={(e) => setText(e.target.value)} />}
      </FormField>
      {options.length > 0 ? (
        <SelectField
          label={t("campus")}
          value={campusId}
          onChange={setCampusId}
          noneLabel={t("wholeSchool")}
          options={options.map((campus) => ({ value: campus.id, label: campus.name }))}
        />
      ) : null}
    </FormDialog>
  );
}
