"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ExpandIcon, ShrinkIcon, WifiOffIcon, XIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useCallback, useEffect, useState } from "react";
import { toast } from "sonner";
import { useFormatDate } from "@/components/calendar-preference";
import { ErrorNotice } from "@/components/console/states";
import { useSlotLabel } from "@/components/attendance/date-slot-bar";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { QrCode } from "@/components/school/qr-code";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { Link, useRouter } from "@/i18n/navigation";
import { clock, minutesLeft } from "@/lib/attendance/qr-codes";
import { mergeLive, type LiveEntry } from "@/lib/attendance/qr-live";
import { closeQrSession, fetchQrSession, qk, removeQrEntry } from "@/lib/attendance/qr-queries";
import { qrProblemKind, secondsUntilClose, sessionIsOpen, type SessionDetail } from "@/lib/attendance/qr";
import { useQrProblemText } from "./hooks";
import { LiveList } from "./live-list";
import { ProgressRing } from "./progress-ring";
import { useRotatingCodes } from "./use-rotating-codes";
import { useWakeLock } from "./use-wake-lock";

/** The live list is polled this often while the tab is visible. */
const POLL_MS = 3_000;
/** Names of children and staff stay in memory this long after the screen is left. */
const LIVE_GC_MS = 5 * 60_000;

export interface RunnerLinks {
  /** Where "Leave" and Esc go (the class, or the attendance page). */
  leave: string;
  /** The manual roll, the fallback (the class's attendance tab, or the attendance page). */
  roll: string;
  /** The form that opens another code. */
  fresh: string;
}

/**
 * The full-screen display of a rotating code (M7e-b): a big QR that follows the rotation, a countdown ring, the live list
 * of who checked in (polled) with the right to remove an entry, and closing the code. It covers the workspace chrome,
 * Esc leaves, and the screen is kept awake where the browser allows. The codes live in React state only (see
 * `useRotatingCodes`); this component never writes one anywhere. The manual roll stays one tap away as the fallback.
 */
export function SessionRunner({ kind, sessionId, title, links }: { kind: "class" | "staff"; sessionId: string; title: string; links: RunnerLinks }) {
  const t = useTranslations("school.attendanceQr.run");
  const tLive = useTranslations("school.attendanceQr.live");
  const { school } = useSchool();
  const router = useRouter();
  const queryClient = useQueryClient();
  const formatDate = useFormatDate();
  const slotLabel = useSlotLabel();
  const problemText = useQrProblemText();
  const codes = useRotatingCodes(school.id, sessionId);
  const key = qk.session(school.id, sessionId);

  const detail = useQuery({
    queryKey: key,
    queryFn: () => fetchQrSession(school.id, sessionId),
    gcTime: LIVE_GC_MS,
    retry: 1,
    refetchOnWindowFocus: true,
    refetchInterval: (query) => (query.state.data && !sessionIsOpen(query.state.data.session) ? false : POLL_MS),
  });

  // The merged live list: a removal is permanent even if an older answer arrives late.
  const [live, setLive] = useState<LiveEntry[]>([]);
  const [lastData, setLastData] = useState<SessionDetail | undefined>(undefined);
  if (detail.data && detail.data !== lastData) {
    setLastData(detail.data);
    setLive(mergeLive(live, detail.data.entries));
  }

  const session = detail.data?.session;
  const open = session ? sessionIsOpen(session) : true;
  const ended = codes.status === "closed" || (!!session && !open);
  const showing = !ended && codes.status !== "denied";
  const wake = useWakeLock(showing);
  const [fullscreen, setFullscreen] = useState(false);
  const [closing, setClosing] = useState(false);
  const [removing, setRemoving] = useState<LiveEntry | null>(null);

  const leave = useCallback(() => router.push(links.leave), [router, links.leave]);

  // Esc leaves (a dialog that is open takes the key first and marks it handled).
  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if (event.key === "Escape" && !event.defaultPrevented) leave();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [leave]);

  useEffect(() => {
    const onChange = () => setFullscreen(!!document.fullscreenElement);
    document.addEventListener("fullscreenchange", onChange);
    return () => document.removeEventListener("fullscreenchange", onChange);
  }, []);

  function toggleFullscreen() {
    if (document.fullscreenElement) void document.exitFullscreen().catch(() => undefined);
    else void document.documentElement.requestFullscreen?.().catch(() => undefined);
  }

  const close = useMutation({
    mutationFn: () => closeQrSession(school.id, sessionId),
    onSuccess: (view) => {
      queryClient.setQueryData<SessionDetail>(key, (old) => (old ? { ...old, session: view } : { session: view, entries: [] }));
      setClosing(false);
    },
  });

  const remove = useMutation({
    mutationFn: (entry: LiveEntry) => removeQrEntry(school.id, sessionId, entry.checkinId),
    onSuccess: (answer, entry) => {
      queryClient.setQueryData(key, answer);
      setRemoving(null);
      toast.success(tLive("removed", { name: entry.displayName }));
    },
    onError: (error) => {
      // The entry vanished or its mark changed: show the API's words and refresh the list so the screen is true again.
      const problem = qrProblemKind(error);
      if (problem === "notFound" || problem === "changed") void detail.refetch();
    },
  });

  // The rolls, the dashboard and the staff day this code writes to change with every check-in: mark them stale so
  // they are fresh when the teacher leaves for the roll (nothing is fetched for screens that are not on display).
  const count = live.filter((e) => !e.removed).length;
  useEffect(() => {
    for (const kind of ["roll", "dashboard"]) void queryClient.invalidateQueries({ queryKey: ["school", school.id, "attendance", kind] });
    void queryClient.invalidateQueries({ queryKey: ["school", school.id, "attendance", "staff", "day"] });
  }, [count, queryClient, school.id]);

  if (detail.isError && !detail.data) {
    return (
      <Overlay>
        <div className="mx-auto flex max-w-xl flex-col gap-4 p-6">
          <ErrorNotice message={problemText(detail.error, t("sessionLoadFailed"))} onRetry={() => void detail.refetch()} />
          <Button variant="outline" asChild>
            <Link href={links.leave}>{t("leave")}</Link>
          </Button>
        </div>
      </Overlay>
    );
  }

  const secondsLeft = session ? secondsUntilClose(session, codes.nowMs) : null;
  const timeZone = session?.timeZone ?? school.timezone;
  const subtitle = session ? [session.slot ? slotLabel(session.slot) : null, formatDate(session.date)].filter(Boolean).join(" · ") : "";

  return (
    <Overlay>
      <header className="sticky top-0 z-10 flex flex-wrap items-center gap-x-4 gap-y-2 border-b bg-background/95 px-4 py-3 backdrop-blur">
        <div className="min-w-0 flex-1">
          <h1 className="truncate text-xl font-bold">{kind === "class" ? title : t("staffTitle")}</h1>
          <p className="text-sm text-muted-foreground">
            {kind === "staff" ? [title, subtitle].filter(Boolean).join(" · ") : subtitle}
          </p>
        </div>
        {showing && secondsLeft !== null ? (
          <p className="text-sm font-semibold tabular-nums" data-testid="time-left">
            {t("timeLeft", { time: clock(secondsLeft) })}
          </p>
        ) : null}
        <div className="flex flex-wrap items-center gap-2">
          <Button variant="outline" className="h-11" onClick={toggleFullscreen} aria-pressed={fullscreen} data-testid="fullscreen">
            {fullscreen ? <ShrinkIcon className="size-4" aria-hidden /> : <ExpandIcon className="size-4" aria-hidden />}
            {fullscreen ? t("exitFullscreen") : t("fullscreen")}
          </Button>
          {showing ? (
            <Button variant="outline" className="h-11" onClick={() => setClosing(true)} data-testid="close-session">
              {t("close")}
            </Button>
          ) : null}
          <Button variant="secondary" className="h-11" onClick={leave} data-testid="leave" aria-keyshortcuts="Escape">
            <XIcon className="size-4" aria-hidden />
            {t("leave")}
            <kbd className="ms-1 rounded border px-1 text-xs text-muted-foreground">{t("leaveHint")}</kbd>
          </Button>
        </div>
      </header>

      <div className="mx-auto grid max-w-6xl gap-6 p-4 lg:grid-cols-[minmax(0,1fr)_minmax(0,26rem)] lg:p-6">
        <section aria-label={t("scanLine")} className="flex min-w-0 flex-col items-center gap-4">
          {ended ? (
            <ClosedPanel kind={kind} count={count} links={links} />
          ) : codes.status === "denied" ? (
            <ErrorNotice message={t("sessionLoadFailed")} />
          ) : (
            <CodePanel kind={kind} codes={codes} wake={wake} />
          )}
        </section>
        <div className="min-w-0">
          {detail.data ? (
            <LiveList entries={live} timeZone={timeZone} kind={kind} disabled={remove.isPending} onRemove={(entry) => setRemoving(entry)} />
          ) : (
            <Skeleton className="h-64 rounded-2xl" />
          )}
          {detail.isError && detail.data ? (
            <p role="status" className="mt-2 text-sm text-muted-foreground">
              {t("pollFailed")}
            </p>
          ) : null}
          {showing ? (
            <p className="mt-4 text-sm text-muted-foreground">
              {t("leaveNote")}{" "}
              <Link href={links.roll} className="font-semibold text-primary hover:underline" data-testid="manual-roll-link">
                {t("openRoll")}
              </Link>
            </p>
          ) : null}
        </div>
      </div>

      {closing ? (
        <ConfirmDialog
          title={t("closeTitle")}
          description={t("closeBody")}
          confirmLabel={t("closeConfirm")}
          pending={close.isPending}
          error={close.isError ? problemText(close.error, t("closeFailed")) : null}
          onConfirm={() => close.mutate()}
          onClose={() => setClosing(false)}
        />
      ) : null}
      {removing ? (
        <ConfirmDialog
          title={tLive("removeTitle", { name: removing.displayName })}
          description={tLive("removeBody", { name: removing.displayName })}
          confirmLabel={tLive("removeConfirm")}
          pending={remove.isPending}
          error={remove.isError ? problemText(remove.error, tLive("removeFailed")) : null}
          onConfirm={() => remove.mutate(removing)}
          onClose={() => {
            setRemoving(null);
            remove.reset();
          }}
        />
      ) : null}
    </Overlay>
  );
}

/** Covers the workspace (menu and header) so the code can be shown on a projector. */
function Overlay({ children }: { children: React.ReactNode }) {
  return (
    <div className="fixed inset-0 z-40 overflow-y-auto bg-background" data-testid="code-display">
      {children}
    </div>
  );
}

function CodePanel({ kind, codes, wake }: { kind: "class" | "staff"; codes: ReturnType<typeof useRotatingCodes>; wake: boolean }) {
  const t = useTranslations("school.attendanceQr.run");
  const { display } = codes;

  if (display.kind === "showing") {
    const seconds = display.countdown.secondsLeft;
    // The rotation (seconds), for the alternative text: the window's own length.
    const rotation = Math.max(1, Math.round((display.window.endMs - display.window.startMs) / 1000));
    return (
      <>
        <ConnectionNotice codes={codes} />
        <div className="w-[min(100%,70dvh)] rounded-3xl border-4 border-white bg-white p-1 shadow-lg" data-testid="qr-frame">
          <QrCode value={display.window.payload} size="fluid" label={t("qrLabel", { seconds: rotation })} />
        </div>
        <div className="flex items-center gap-4">
          <ProgressRing fraction={display.countdown.fraction} className="size-20 sm:size-24">
            <span className="text-2xl sm:text-3xl" data-testid="seconds-left">
              {seconds}
            </span>
          </ProgressRing>
          <div>
            <p className="text-lg font-semibold">{kind === "class" ? t("scanLine") : t("staffScanLine")}</p>
            <p className="text-muted-foreground" aria-hidden>
              {t("changesIn", { seconds })}
            </p>
            {wake ? <p className="text-xs text-muted-foreground">{t("wakeLockNote")}</p> : null}
          </div>
        </div>
      </>
    );
  }
  if (codes.status === "loading") {
    return (
      <div className="flex w-[min(100%,70dvh)] flex-col items-center gap-3" aria-busy>
        <Skeleton className="aspect-square w-full rounded-3xl" />
        <p className="text-muted-foreground">{t("loadingCodes")}</p>
      </div>
    );
  }
  if (display.kind === "waiting") {
    return (
      <div className="flex flex-col items-center gap-3 py-12 text-center">
        <ConnectionNotice codes={codes} />
        <p className="text-lg font-semibold">{t("waiting")}</p>
      </div>
    );
  }
  return (
    <div role="alert" className="flex max-w-md flex-col items-center gap-3 rounded-2xl border border-warning bg-warning/10 p-6 text-center" data-testid="codes-empty">
      <WifiOffIcon className="size-8" aria-hidden />
      <h2 className="text-lg font-bold">{t("emptyTitle")}</h2>
      <p>{t("emptyBody")}</p>
      <Button onClick={codes.reload}>{t("retry")}</Button>
    </div>
  );
}

/** "No connection: the code keeps changing for about n more minutes" and, under a minute, the urgent version. */
function ConnectionNotice({ codes }: { codes: ReturnType<typeof useRotatingCodes> }) {
  const t = useTranslations("school.attendanceQr.run");
  if (codes.connectivity === "ok") return null;
  const urgent = codes.connectivity === "ending";
  const horizon = codes.display.kind === "showing" ? codes.display.horizonMs : 0;
  return (
    <p role="status" className={`flex w-full max-w-xl items-start gap-2 rounded-xl border p-3 text-sm font-medium ${urgent ? "border-destructive bg-destructive/10" : "border-warning bg-warning/10"}`} data-testid="connection-notice">
      <WifiOffIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
      <span>
        <span className="block font-semibold">{urgent ? t("endingTitle") : t("offlineTitle")}</span>
        {urgent ? t("endingBody") : t("offlineBody", { minutes: minutesLeft(horizon) })}
      </span>
    </p>
  );
}

function ClosedPanel({ kind, count, links }: { kind: "class" | "staff"; count: number; links: RunnerLinks }) {
  const t = useTranslations("school.attendanceQr.run");
  return (
    <div className="flex max-w-md flex-col items-center gap-4 rounded-2xl border p-8 text-center" data-testid="session-closed">
      <h2 className="text-2xl font-bold">{t("closedTitle")}</h2>
      <p className="text-muted-foreground">{t("closedBody")}</p>
      <p className="font-semibold">{t("closedSummary", { count })}</p>
      <div className="flex flex-wrap justify-center gap-2">
        <Button asChild>
          <Link href={links.fresh}>{t("newCode")}</Link>
        </Button>
        <Button variant="outline" asChild>
          <Link href={links.roll}>{kind === "class" ? t("openRoll") : t("openStaff")}</Link>
        </Button>
      </div>
    </div>
  );
}
