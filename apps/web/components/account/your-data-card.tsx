"use client";

import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { DownloadIcon, FileDownIcon, ShieldCheckIcon, Trash2Icon, UserRoundXIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { useSubmit } from "@/components/console/use-submit";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { StatusBadge, useModuleLabel, useProblemText } from "@/components/governance/parts";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { FormDialog } from "@/components/school/form-dialog";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { familyKeys, fetchMyChildren } from "@/lib/family/queries";
import { cancelRequest, createRequest, downloadExport, fetchMyRequests, GOVERNANCE_GC_MS, gk } from "@/lib/governance/queries";
import { signInAgain } from "@/lib/governance/reauth";
import type { DataRequest, RequestType } from "@/lib/governance/types";
import {
  KEPT_ON_ERASURE,
  canCancel,
  canDownload,
  exportFileName,
  filingChoices,
  isReauthRequired,
  isRequestsDisabled,
  notYetModules,
  subjectOf,
  type FilingChoice,
} from "@/lib/governance/view";

interface Account {
  id: string;
  accountType: "STANDARD" | "MANAGED";
}

/**
 * "Your data" on the account page: ask for a copy of one's data (export) or for it to be erased, for oneself or, as a guardian,
 * for a child one may act for; follow the requests, cancel one, download a ready export. Everything here is personal: the
 * requests are read with `gcTime` 0 and never stored; the archive is saved from a button press and never kept; nothing is put
 * in an address, a title or a toast beyond a generic sentence.
 */
export function YourDataCard({ account }: { account: Account }) {
  const t = useTranslations("account.data");
  const [dialog, setDialog] = useState<RequestType | null>(null);
  // Learned from the API (409 `governance.requests_disabled`): there is no switch to read beforehand.
  const [unavailable, setUnavailable] = useState(false);

  const children = useQuery({ queryKey: familyKeys.children, queryFn: fetchMyChildren, gcTime: GOVERNANCE_GC_MS });
  const choices = filingChoices(account, children.data?.children ?? []);

  return (
    <Card data-testid="your-data-card">
      <CardHeader>
        <CardTitle className="flex items-center gap-2">
          <ShieldCheckIcon aria-hidden className="size-5 text-primary" />
          {t("title")}
        </CardTitle>
        <CardDescription>{t("description")}</CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-6">
        {unavailable ? (
          <p role="status" className="rounded-xl bg-muted p-3 text-sm" data-testid="data-unavailable">
            {t("unavailable")}
          </p>
        ) : choices.length > 0 ? (
          <div className="flex flex-wrap gap-2">
            <Button variant="outline" className="min-h-11" onClick={() => setDialog("EXPORT")} data-testid="request-export">
              <FileDownIcon aria-hidden className="size-4" />
              {t("exportButton")}
            </Button>
            <Button variant="outline" className="min-h-11" onClick={() => setDialog("ERASURE")} data-testid="request-erasure">
              <UserRoundXIcon aria-hidden className="size-4" />
              {t("erasureButton")}
            </Button>
          </div>
        ) : children.isSuccess ? (
          <p className="text-sm text-muted-foreground">{t("managedAccount")}</p>
        ) : null}

        <KeptOnErasure />
        <RequestList account={account} known={children.data?.children ?? []} onUnavailable={() => setUnavailable(true)} />
      </CardContent>
      {dialog ? (
        <RequestDialog
          type={dialog}
          choices={choices}
          onClose={() => setDialog(null)}
          onUnavailable={() => {
            setDialog(null);
            setUnavailable(true);
          }}
        />
      ) : null}
    </Card>
  );
}

/** What an erasure always leaves in place, in plain words. A hold is never named: "where the law requires it" covers it. */
export function KeptOnErasure() {
  const t = useTranslations("account.data.kept");
  return (
    <details className="rounded-2xl border p-3" data-testid="kept-on-erasure">
      <summary className="min-h-6 cursor-pointer font-semibold">{t("title")}</summary>
      <p className="mt-2 text-sm text-muted-foreground">{t("intro")}</p>
      <ul className="mt-2 flex list-disc flex-col gap-1.5 ps-5 text-sm">
        {KEPT_ON_ERASURE.map((key) => (
          <li key={key}>{t(`items.${key}`)}</li>
        ))}
      </ul>
      <p className="mt-2 text-sm text-muted-foreground">{t("outro")}</p>
    </details>
  );
}

/** The dialog that files a request. Erasure asks for an explicit confirmation; both name whose data it is. */
export function RequestDialog({
  type,
  choices,
  onClose,
  onUnavailable,
}: {
  type: RequestType;
  choices: readonly FilingChoice[];
  onClose: () => void;
  onUnavailable: () => void;
}) {
  const t = useTranslations("account.data");
  const locale = useLocale();
  const problemText = useProblemText();
  const [choice, setChoice] = useState(choices[0] ? keyOf(choices[0]) : "");
  const [understood, setUnderstood] = useState(false);
  const [showErrors, setShowErrors] = useState(false);
  const selected = choices.find((c) => keyOf(c) === choice);
  const needsConfirm = type === "ERASURE" && !understood;

  const file = useSubmit<void, DataRequest>({
    mutationFn: (_vars, idempotencyKey) => createRequest(type, selected?.subjectUserId, idempotencyKey),
    invalidate: [[...gk.mine]],
    successMessage: t("filed"),
    errorFallback: t("fileFailed"),
    toastOnError: false,
    gcTime: 0,
    onSuccess: () => onClose(),
  });

  return (
    <FormDialog
      icon={type === "ERASURE" ? Trash2Icon : FileDownIcon}
      title={t(`dialog.${type}.title`)}
      description={t(`dialog.${type}.body`)}
      submitLabel={t(`dialog.${type}.submit`)}
      pending={file.isPending}
      error={file.isError && !isRequestsDisabled(file.error) ? problemText(file.error, t("fileFailed")) : null}
      onClose={onClose}
      onSubmit={() => {
        setShowErrors(true);
        if (!selected || needsConfirm) return;
        file.mutate(undefined, { onError: (error) => isRequestsDisabled(error) && onUnavailable() });
      }}
    >
      {choices.length > 1 ? (
        <FormField label={t("dialog.forWhom")}>
          {(props) => (
            <Select value={choice} onValueChange={setChoice}>
              <SelectTrigger {...props} className="w-full" data-testid="request-subject">
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                {choices.map((c) => (
                  <SelectItem key={keyOf(c)} value={keyOf(c)}>
                    {c.kind === "SELF" ? t("dialog.myself") : (c.name ?? t("dialog.aChild"))}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          )}
        </FormField>
      ) : selected?.kind === "CHILD" ? (
        <p className="text-sm">{t("dialog.forChild", { name: selected.name ?? t("dialog.aChild") })}</p>
      ) : null}
      {type === "ERASURE" ? (
        <>
          <KeptOnErasure />
          <div className="flex items-start gap-3">
            <input
              id="erasure-understood"
              type="checkbox"
              className="mt-1 size-5 shrink-0 accent-primary"
              checked={understood}
              onChange={(event) => setUnderstood(event.target.checked)}
              aria-describedby={showErrors && needsConfirm ? "erasure-understood-error" : undefined}
              data-testid="erasure-understood"
            />
            <div className="flex flex-col gap-1">
              <label htmlFor="erasure-understood" className="cursor-pointer text-sm font-medium">
                {t("dialog.ERASURE.understood")}
              </label>
              {showErrors && needsConfirm ? (
                <p id="erasure-understood-error" role="alert" className="text-sm font-medium text-destructive">
                  {t("dialog.ERASURE.understoodRequired")}
                </p>
              ) : null}
            </div>
          </div>
        </>
      ) : null}
      {file.isError && isReauthRequired(file.error) ? (
        <div className="flex flex-col items-start gap-2 rounded-2xl bg-muted p-3">
          <p className="text-sm">{t("reauth.body")}</p>
          <Button type="button" variant="outline" className="min-h-11" onClick={() => void signInAgain(locale)} data-testid="sign-in-again">
            {t("reauth.button")}
          </Button>
        </div>
      ) : null}
    </FormDialog>
  );
}

const keyOf = (choice: FilingChoice) => choice.subjectUserId ?? "self";

function RequestList({
  account,
  known,
  onUnavailable,
}: {
  account: Account;
  known: readonly { studentId: string; displayName: string }[];
  onUnavailable: () => void;
}) {
  const t = useTranslations("account.data");
  const query = useInfiniteQuery({
    queryKey: gk.mine,
    queryFn: ({ pageParam }) => fetchMyRequests(pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    // Who the requests are about is personal: nothing stays in memory once the screen is left.
    gcTime: 0,
    retry: false,
  });
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];
  const modules = notYetModules(items);

  return (
    <section aria-labelledby="your-requests" className="flex flex-col gap-3">
      <h3 id="your-requests" className="text-base font-bold">
        {t("requests.title")}
      </h3>
      {query.isPending ? <LoadingRows rows={2} /> : null}
      {query.isError ? <ErrorNotice message={t("requests.loadFailed")} onRetry={() => void query.refetch()} /> : null}
      {query.isSuccess && items.length === 0 ? <EmptyNotice icon={ShieldCheckIcon}>{t("requests.empty")}</EmptyNotice> : null}
      <ul className="flex flex-col gap-2" data-testid="my-requests">
        {items.map((request) => (
          <RequestRow key={request.id} request={request} account={account} known={known} onUnavailable={onUnavailable} />
        ))}
      </ul>
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
      {modules.length > 0 ? <NotYetIncluded modules={modules} /> : null}
    </section>
  );
}

/** The modules that cannot export or erase yet, as the API lists them. */
export function NotYetIncluded({ modules }: { modules: readonly string[] }) {
  const t = useTranslations("account.data.notYet");
  const moduleLabel = useModuleLabel();
  return (
    <div className="rounded-2xl bg-muted/60 p-3 text-sm" data-testid="not-yet-included">
      <p className="font-semibold">{t("title")}</p>
      <p className="mt-1 text-muted-foreground">{t("body")}</p>
      <ul className="mt-2 flex flex-wrap gap-2">
        {modules.map((code) => (
          <li key={code} className="rounded-full bg-background px-2.5 py-0.5 text-xs font-semibold">
            {moduleLabel(code)}
          </li>
        ))}
      </ul>
    </div>
  );
}

/** One request: what, for whom, its public status (a hold shows as "in review"), the times, and what the API lets the person do. */
export function RequestRow({
  request,
  account,
  known,
  onUnavailable,
}: {
  request: DataRequest;
  account: Account;
  known: readonly { studentId: string; displayName: string }[];
  onUnavailable?: () => void;
}) {
  const t = useTranslations("account.data");
  const tr = useTranslations("governance.reason");
  const formatInstant = useFormatInstant();
  const problemText = useProblemText();
  const [now] = useState(() => new Date());
  const [confirmCancel, setConfirmCancel] = useState(false);
  const subject = subjectOf(request, account, known);

  const cancel = useSubmit<void, DataRequest>({
    mutationFn: () => cancelRequest(request.id),
    invalidate: [[...gk.mine]],
    successMessage: t("cancelled"),
    errorFallback: t("cancelFailed"),
    toastOnError: false,
    gcTime: 0,
    onSuccess: () => setConfirmCancel(false),
  });
  const [downloadError, setDownloadError] = useState<unknown>(null);
  const [downloading, setDownloading] = useState(false);

  async function download() {
    setDownloading(true);
    setDownloadError(null);
    try {
      await downloadExport(request.id, exportFileName(request.id));
    } catch (error) {
      if (isRequestsDisabled(error)) onUnavailable?.();
      setDownloadError(error);
    } finally {
      setDownloading(false);
    }
  }

  return (
    <li className="flex flex-col gap-2 rounded-2xl border bg-card p-3" data-testid="my-request" data-status={request.status} data-type={request.type}>
      <div className="flex flex-wrap items-center gap-2">
        <span className="font-semibold">{t(`requests.type.${request.type}`)}</span>
        <StatusBadge kind="public" status={request.status} testId="my-request-status" />
        <span className="text-sm text-muted-foreground">
          {subject.kind === "SELF" ? t("requests.forMe") : t("requests.forChild", { name: subject.name ?? t("dialog.aChild") })}
        </span>
      </div>
      <p className="text-sm text-muted-foreground">{t(`requests.statusHint.${request.status}`)}</p>
      <p className="text-sm text-muted-foreground">
        {t("requests.filedOn", { when: formatInstant(request.createdAt) })}
        {request.completedAt ? ` · ${t("requests.finishedOn", { when: formatInstant(request.completedAt) })}` : ""}
      </p>
      {request.type === "EXPORT" && request.status === "READY" ? (
        <p className="text-sm text-muted-foreground">
          {request.expiresAt ? t("requests.availableUntil", { when: formatInstant(request.expiresAt) }) : null}
          {request.downloadsLeft !== undefined ? ` ${t("requests.downloadsLeft", { count: request.downloadsLeft })}` : ""}
        </p>
      ) : null}
      {request.status === "REFUSED" && request.refusalCode ? (
        <p className="text-sm">{t("requests.refusedBecause", { reason: tr(request.refusalCode) })}</p>
      ) : null}
      {downloadError ? (
        <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
          {problemText(downloadError, t("downloadFailed"))}
        </p>
      ) : null}
      {canDownload(request, now) || canCancel(request) ? (
        <div className="flex flex-wrap gap-2">
          {canDownload(request, now) ? (
            <Button className="min-h-11" onClick={() => void download()} disabled={downloading} data-testid="download-export">
              <DownloadIcon aria-hidden className="size-4" />
              {downloading ? t("requests.downloading") : t("requests.download")}
            </Button>
          ) : null}
          {canCancel(request) ? (
            <Button variant="outline" className="min-h-11" onClick={() => setConfirmCancel(true)} data-testid="cancel-request">
              {t("requests.cancel")}
            </Button>
          ) : null}
        </div>
      ) : null}
      {confirmCancel ? (
        <ConfirmDialog
          title={t("requests.cancelTitle")}
          description={t("requests.cancelBody")}
          confirmLabel={t("requests.cancelConfirm")}
          destructive={false}
          pending={cancel.isPending}
          error={cancel.isError ? problemText(cancel.error, t("cancelFailed")) : null}
          onConfirm={() => cancel.mutate()}
          onClose={() => setConfirmCancel(false)}
        />
      ) : null}
    </li>
  );
}
