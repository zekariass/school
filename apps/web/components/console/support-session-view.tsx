"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeftIcon, RefreshCwIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { Link, useRouter } from "@/i18n/navigation";
import { ApiRequestError, ensureOk } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";
import { fetchSupportAccount, pak, type LockHistoryItem, type SupportAccountView } from "@/lib/console/platform-admin";
import { formatCountdown, hasEnded, isEnding, secondsLeft } from "@/lib/console/support";
import { shortId } from "@/lib/short-id";
import { ProblemNotice } from "./problem-notice";
import { ErrorNotice, LoadingRows } from "./states";

/** A clock that ticks once a second (the support countdown). */
function useNow(intervalMs = 1000): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), intervalMs);
    return () => clearInterval(timer);
  }, [intervalMs]);
  return now;
}

/** The lock reasons the API names (the support view sends the latest one as a plain string). */
type LockReasonKey = LockHistoryItem["reasonCode"];

const isNotFound =(error: unknown) => error instanceof ApiRequestError && error.status === 404;

/**
 * One support view: the account exactly as the API answers, for as long as the time box lasts. Everything read here is
 * kept in the query cache with `gcTime` 0 (gone when the screen is left), is removed the moment the window ends or is
 * closed, and appears nowhere but on screen (the address holds the session id only; no storage, title, toast or log).
 */
export function SupportSessionView({ sessionId }: { sessionId: string }) {
  const t = useTranslations("console");
  const router = useRouter();
  const queryClient = useQueryClient();
  const now = useNow();
  const [closedByMe, setClosedByMe] = useState(false);

  const account = useQuery({
    queryKey: pak.account(sessionId),
    queryFn: () => fetchSupportAccount(sessionId),
    // Each read is counted and audited: no automatic refetching, and nothing is kept once nobody looks at it.
    gcTime: 0,
    staleTime: Infinity,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    retry: false,
    enabled: !closedByMe,
  });
  const expiresAt = account.data?.session.expiresAt;
  const over = closedByMe || (expiresAt !== undefined && hasEnded(expiresAt, now));

  // When the window passes, the data leaves the cache (it is not shown from this render on either).
  useEffect(() => {
    if (over) queryClient.removeQueries({ queryKey: pak.account(sessionId) });
  }, [over, queryClient, sessionId]);

  const close = useMutation({
    gcTime: 0,
    mutationFn: async () =>
      ensureOk(
        await getBrowserApi().POST("/api/v1/platform/support/sessions/{sessionId}/close", {
          params: { path: { sessionId } },
        }),
      ),
    onSuccess: async () => {
      setClosedByMe(true);
      queryClient.removeQueries({ queryKey: pak.account(sessionId) });
      await queryClient.invalidateQueries({ queryKey: pak.mySessions });
      router.push("/platform/support");
    },
    onError: (error) => {
      // Already over (or never ours): the same ending.
      if (isNotFound(error)) setClosedByMe(true);
    },
  });

  const back = (
    <Link
      href="/platform/support"
      className="inline-flex w-fit items-center gap-2 text-sm font-semibold text-muted-foreground hover:text-foreground"
    >
      <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
      {t("support.back")}
    </Link>
  );

  if (over) {
    return (
      <div className="flex flex-col gap-4">
        {back}
        <SupportEnded message={t("support.ended")} />
      </div>
    );
  }
  if (account.isPending) {
    return (
      <div className="flex flex-col gap-4">
        {back}
        <LoadingRows rows={3} />
      </div>
    );
  }
  if (account.isError) {
    return (
      <div className="flex flex-col gap-4">
        {back}
        {isNotFound(account.error) ? (
          <SupportEnded message={t("support.endedOrNotYours")} />
        ) : account.error instanceof ApiRequestError && account.error.problem ? (
          <ProblemNotice error={account.error} fallback={t("loadFailed")} />
        ) : (
          <ErrorNotice message={t("loadFailed")} onRetry={() => void account.refetch()} />
        )}
      </div>
    );
  }

  return (
    <div className="flex flex-col gap-6">
      {back}
      <SupportAccountPanel
        view={account.data}
        seconds={secondsLeft(account.data.session.expiresAt, now)}
        busy={account.isFetching || close.isPending}
        onRefresh={() => void account.refetch()}
        onClose={() => close.mutate()}
        error={close.isError && !isNotFound(close.error) ? <ProblemNotice error={close.error} fallback={t("saveFailed")} /> : null}
      />
    </div>
  );
}

export function SupportEnded({ message }: { message: string }) {
  return (
    <p role="status" className="rounded-xl border border-dashed p-8 text-center text-muted-foreground">
      {message}
    </p>
  );
}

/** The account view exactly as returned. `seconds` is the time left in the window (the caller's clock). */
export function SupportAccountPanel({
  view,
  seconds,
  busy = false,
  onRefresh,
  onClose,
  error,
}: {
  view: SupportAccountView;
  seconds: number;
  busy?: boolean;
  onRefresh?: () => void;
  onClose?: () => void;
  error?: React.ReactNode;
}) {
  const t = useTranslations("console");
  const formatInstant = useFormatInstant();
  const { account, lock } = view;
  const when = (instant: string | undefined) => (instant ? formatInstant(instant) : "—");

  const details: Array<[string, React.ReactNode]> = [
    [t("users.card.phone"), account.maskedPhone ?? "—"],
    [t("users.card.email"), account.maskedEmail ?? "—"],
    [t("users.card.type"), t(`users.accountType.${account.accountType}`)],
    [t("users.card.created"), when(account.createdAt)],
    [t("support.view.lastSignIn"), when(account.lastSignInAt)],
    [t("support.view.language"), account.preferredLanguage ?? "—"],
    [t("support.view.country"), account.homeCountry ?? "—"],
  ];

  return (
    <div className="flex flex-col gap-6">
      <div
        role="timer"
        aria-live="off"
        className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border bg-card p-4"
      >
        <div>
          <div className="text-sm text-muted-foreground">{t("support.view.timeLeft")}</div>
          <div
            className={`font-mono text-3xl font-bold tabular-nums ${isEnding(seconds) ? "text-destructive" : ""}`}
            data-testid="countdown"
          >
            {formatCountdown(seconds)}
          </div>
          <p className="mt-1 text-sm text-muted-foreground">{t("support.view.readOnly")}</p>
        </div>
        <div className="flex gap-2">
          {onRefresh ? (
            <Button variant="outline" onClick={onRefresh} disabled={busy}>
              <RefreshCwIcon className="size-4" aria-hidden />
              {t("support.view.refresh")}
            </Button>
          ) : null}
          {onClose ? (
            <Button variant="destructive" onClick={onClose} disabled={busy}>
              {t("support.view.close")}
            </Button>
          ) : null}
        </div>
      </div>
      {error}

      <Card>
        <CardHeader>
          <CardTitle className="flex flex-wrap items-center gap-3">
            <span>{account.displayName}</span>
            <Badge variant={account.status === "LOCKED" ? "destructive" : account.status === "ACTIVE" ? "default" : "outline"}>
              {t(`users.status.${account.status}`)}
            </Badge>
          </CardTitle>
          <CardDescription>
            {lock.locked ? t("support.view.locked") : t("support.view.notLocked")}
            {lock.latestAction
              ? ` · ${t("support.view.latestLock", {
                  action: t(`users.history.action.${lock.latestAction}`),
                  reason: lock.latestReasonCode ? t(`users.reasonCode.${lock.latestReasonCode as LockReasonKey}`) : "—",
                  when: when(lock.latestActionAt),
                })}`
              : ""}
          </CardDescription>
        </CardHeader>
        <CardContent>
          <dl className="grid gap-x-6 gap-y-3 sm:grid-cols-2">
            {details.map(([label, value]) => (
              <div key={label} className="flex flex-col">
                <dt className="text-sm text-muted-foreground">{label}</dt>
                <dd className="font-semibold">{value}</dd>
              </div>
            ))}
          </dl>
        </CardContent>
      </Card>

      <Memberships view={view} />

      <Block title={t("support.view.devices")} empty={view.devices.length === 0} emptyText={t("support.view.noDevices")}>
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>{t("support.view.platform")}</TableHead>
              <TableHead>{t("support.view.signInMethod")}</TableHead>
              <TableHead>{t("support.view.started")}</TableHead>
              <TableHead>{t("support.view.lastSeen")}</TableHead>
              <TableHead>{t("support.view.session")}</TableHead>
              <TableHead>{t("support.view.push")}</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {view.devices.map((d, i) => (
              <TableRow key={i}>
                <TableCell>
                  {d.platform ?? "—"}
                  {d.appVersion ? <span className="ms-1 font-mono text-xs text-muted-foreground">{d.appVersion}</span> : null}
                </TableCell>
                <TableCell>{d.signInMethod ?? "—"}</TableCell>
                <TableCell>{when(d.startedAt)}</TableCell>
                <TableCell>{when(d.lastSeenAt)}</TableCell>
                <TableCell>
                  {d.sessionActive ? t("support.view.sessionActive", { until: when(d.sessionExpiresAt) }) : t("support.view.sessionInactive")}
                </TableCell>
                <TableCell>{d.pushRegistered ? t("yes") : t("no")}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </Block>

      <Block title={t("support.view.activity")} empty={view.recentActivity.length === 0} emptyText={t("support.view.noActivity")}>
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>{t("audit.when")}</TableHead>
              <TableHead>{t("audit.action")}</TableHead>
              <TableHead>{t("audit.outcome")}</TableHead>
              <TableHead>{t("support.view.relation")}</TableHead>
              <TableHead>{t("audit.school")}</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {view.recentActivity.map((e, i) => (
              <TableRow key={i}>
                <TableCell className="whitespace-nowrap">{when(e.occurredAt)}</TableCell>
                <TableCell className="font-mono text-sm">{e.action}</TableCell>
                <TableCell>
                  <Badge variant={e.outcome === "SUCCESS" ? "default" : "destructive"}>{e.outcome}</Badge>
                </TableCell>
                <TableCell>{t(`support.view.relationValue.${e.relation}`)}</TableCell>
                <TableCell className="font-mono text-xs" title={e.schoolId}>
                  {e.schoolId ? shortId(e.schoolId) : "—"}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </Block>

      <Block
        title={t("support.view.deliveries")}
        empty={view.notificationDeliveries.length === 0}
        emptyText={t("support.view.noDeliveries")}
      >
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>{t("support.view.notificationType")}</TableHead>
              <TableHead>{t("support.view.channel")}</TableHead>
              <TableHead>{t("support.view.deliveryStatus")}</TableHead>
              <TableHead>{t("support.view.created")}</TableHead>
              <TableHead>{t("support.view.sent")}</TableHead>
              <TableHead>{t("support.view.failure")}</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {view.notificationDeliveries.map((d, i) => (
              <TableRow key={i}>
                <TableCell className="font-mono text-sm">{d.notificationType}</TableCell>
                <TableCell>{d.channel}</TableCell>
                <TableCell>
                  <Badge variant={d.status === "FAILED" ? "destructive" : "outline"}>{d.status}</Badge>
                </TableCell>
                <TableCell className="whitespace-nowrap">{when(d.createdAt)}</TableCell>
                <TableCell className="whitespace-nowrap">{when(d.sentAt)}</TableCell>
                <TableCell className="font-mono text-xs">{d.failureCode ?? "—"}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </Block>
    </div>
  );
}

function Memberships({ view }: { view: SupportAccountView }) {
  const t = useTranslations("console");
  const empty = view.memberships.length === 0 && view.otherRoles.length === 0;
  return (
    <Card>
      <CardHeader>
        <CardTitle>{t("support.view.memberships")}</CardTitle>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {empty ? <p className="text-muted-foreground">{t("support.view.noMemberships")}</p> : null}
        {view.memberships.map((m, i) => (
          <div key={i} className="rounded-xl border p-3">
            <div className="font-semibold">{m.schoolName ?? "—"}</div>
            <div className="mt-1 flex flex-wrap gap-1">
              {m.roleCodes.map((role) => (
                <Badge key={role} variant="outline" className="font-mono">
                  {role}
                </Badge>
              ))}
            </div>
            <ul className="mt-2 flex flex-col gap-1 text-sm">
              {m.staff ? (
                <li>{t("support.view.staff", { type: m.staff.staffType, status: m.staff.status })}</li>
              ) : null}
              {m.student ? <li>{t("support.view.student", { status: m.student.status })}</li> : null}
              {m.guardian ? (
                <li>
                  {t("support.view.guardianChildren", { count: m.guardian.linkedChildren })}
                  {m.guardian.links.length ? (
                    <span className="ms-2 text-muted-foreground">
                      {m.guardian.links.map((l) => `${t(`support.view.linkStatus.${l.status}`)} ${l.count}`).join(" · ")}
                    </span>
                  ) : null}
                </li>
              ) : null}
            </ul>
          </div>
        ))}
        {view.otherRoles.length ? (
          <div>
            <h3 className="text-sm font-semibold">{t("support.view.otherRoles")}</h3>
            <ul className="mt-1 flex flex-wrap gap-2">
              {view.otherRoles.map((r, i) => (
                <li key={i}>
                  <Badge variant="outline" className="font-mono">
                    {r.roleCode} · {r.scopeLevel}
                  </Badge>
                </li>
              ))}
            </ul>
          </div>
        ) : null}
      </CardContent>
    </Card>
  );
}

function Block({ title, empty, emptyText, children }: { title: string; empty: boolean; emptyText: string; children: React.ReactNode }) {
  return (
    <section className="flex flex-col gap-3">
      <h2 className="text-lg font-semibold">{title}</h2>
      {empty ? <p className="text-muted-foreground">{emptyText}</p> : <div className="rounded-2xl border">{children}</div>}
    </section>
  );
}
