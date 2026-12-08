"use client";

import { Loader2Icon, PlayIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { errorMessage } from "@/lib/console/errors";
import { examDeviceKeys } from "@/lib/exams/student/device-keys";
import { isAccessCodeInvalid, isAttemptClosed, isUnconfirmed, retryAfterSeconds } from "@/lib/exams/student/errors";
import { examActions } from "@/lib/exams/student/model";
import { startExam } from "@/lib/exams/student/queries";
import { fetchSignedInUserId, startForPageUser } from "@/lib/exams/student/start";
import type { ExamCard, ExamSession } from "@/lib/exams/student/types";
import { AfterExam } from "./after-exam";

export interface Started {
  session: ExamSession;
  /** The monotonic clock when the answer arrived. */
  receivedAt: number;
  deviceKey: string;
}

/**
 * Before the exam: what it is, what the student should know, the access code, and the start. Starting asks first (the time
 * begins). The code stays in this component's state and goes only in the request body.
 */
export function ExamIntro({
  userId,
  schoolId,
  card,
  onStarted,
  onRefresh,
}: {
  userId: string;
  schoolId: string;
  card: ExamCard;
  onStarted: (started: Started) => void;
  onRefresh: () => void;
}) {
  const t = useTranslations("family.exams");
  const format = useFormatInstant(card.timeZone);
  const actions = examActions(card);
  const [code, setCode] = useState("");
  const [busy, setBusy] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [until, setUntil] = useState<number | null>(null);
  const [now, setNow] = useState(0);

  useEffect(() => {
    if (until === null) return;
    const timer = setInterval(() => setNow(performance.now()), 1000);
    return () => clearInterval(timer);
  }, [until]);
  const cooling = until !== null && now < until;
  const needsCode = card.accessCodeRequired && !actions.resume;

  async function start() {
    setBusy(true);
    setError(null);
    try {
      const result = await startForPageUser(userId, fetchSignedInUserId, async () => {
        const deviceKey = examDeviceKeys().forSitting(userId, card.sittingId);
        const session = await startExam(schoolId, card.sittingId, deviceKey, code.trim() || undefined);
        return { session, receivedAt: performance.now(), deviceKey };
      });
      if (result.kind === "otherUser") {
        // Somebody else signed in since this page was built: load it again for them.
        window.location.reload();
        return;
      }
      setConfirming(false);
      if (result.kind === "unchecked") {
        setError(errorMessage(result.error, t("intro.startFailed")));
        return;
      }
      setCode("");
      onStarted(result.value);
    } catch (failure) {
      setConfirming(false);
      const wait = retryAfterSeconds(failure);
      if (wait !== undefined) {
        setNow(performance.now());
        setUntil(performance.now() + wait * 1000);
      }
      if (isAccessCodeInvalid(failure)) setCode("");
      if (isAttemptClosed(failure)) examDeviceKeys().discard(userId, card.sittingId);
      // Without a definitive answer the exam may have started: say so, and look at the list again.
      setError(isUnconfirmed(failure) ? t("intro.startUnconfirmed") : errorMessage(failure, t("intro.startFailed")));
      if (isAttemptClosed(failure) || isUnconfirmed(failure)) onRefresh();
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="flex flex-col gap-4" data-testid="exam-intro">
      <div className="flex flex-col gap-3 rounded-2xl border bg-card p-4">
        <div className="flex flex-wrap items-center gap-2">
          <Badge variant={card.state === "OPEN" ? "default" : "outline"}>{t(`state.${card.state}`)}</Badge>
          {card.attempt === "NOT_STARTED" ? null : <Badge variant="secondary">{t(`attempt.${card.attempt}`)}</Badge>}
        </div>
        <h1 className="text-2xl font-bold break-words">{card.title}</h1>
        {card.subjectName ? <p className="text-muted-foreground">{card.subjectName}</p> : null}
        <ul className="flex flex-col gap-1 text-sm">
          <li>{t("opens", { time: format(card.opensAt) })}</li>
          <li>{t("closes", { time: format(card.closesAt) })}</li>
          <li>{t("duration", { minutes: card.durationMinutes })}</li>
        </ul>
      </div>

      {actions.over ? (
        <div className="flex flex-col gap-3 rounded-2xl bg-muted p-4">
          <p>{t("intro.over")}</p>
          <AfterExam schoolId={schoolId} quizId={card.quizId} />
        </div>
      ) : (
        <div className="flex flex-col gap-2 rounded-2xl border bg-card p-4">
          <h2 className="font-bold">{t("intro.knowTitle")}</h2>
          <ul className="flex list-disc flex-col gap-1 ps-5">
            <li>{t("intro.keepOpen")}</li>
            {card.singleDevice ? <li>{t("intro.oneDevice")}</li> : null}
            <li>{t("intro.privacy")}</li>
          </ul>
        </div>
      )}

      {card.state === "SCHEDULED" ? (
        <div className="flex flex-wrap items-center gap-3">
          <p className="text-muted-foreground">{t("intro.notOpen", { time: format(card.opensAt) })}</p>
          <Button type="button" variant="outline" onClick={onRefresh}>
            {t("intro.checkAgain")}
          </Button>
        </div>
      ) : null}

      {actions.open ? (
        <form
          autoComplete="off"
          className="flex flex-col gap-3"
          onSubmit={(event) => {
            event.preventDefault();
            if (busy || cooling || (needsCode && code.trim() === "")) return;
            setError(null);
            if (actions.resume) void start();
            else setConfirming(true);
          }}
        >
          {card.accessCodeRequired ? (
            <FormField label={t("intro.codeLabel")} hint={t(needsCode ? "intro.codeHint" : "intro.codeHintContinue")}>
              {(props) => (
                <Input
                  {...props}
                  dir="ltr"
                  className="max-w-xs font-mono text-lg tracking-widest uppercase"
                  value={code}
                  maxLength={20}
                  autoComplete="off"
                  autoCapitalize="characters"
                  autoCorrect="off"
                  spellCheck={false}
                  disabled={busy}
                  onChange={(e) => setCode(e.target.value)}
                />
              )}
            </FormField>
          ) : null}
          {error ? (
            <p role="alert" className="rounded-2xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
              {error}
            </p>
          ) : null}
          <Button type="submit" className="min-h-11 self-start" disabled={busy || cooling || (needsCode && code.trim() === "")} data-testid="exam-start">
            {busy ? <Loader2Icon className="size-4 animate-spin" aria-hidden /> : <PlayIcon aria-hidden />}
            {t(actions.resume ? "continue" : "intro.start")}
          </Button>
        </form>
      ) : error ? (
        <p role="alert" className="rounded-2xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
          {error}
        </p>
      ) : null}

      {confirming ? (
        <ConfirmDialog
          title={t("intro.confirmTitle")}
          description={t("intro.confirmBody", { minutes: card.durationMinutes })}
          confirmLabel={t("intro.confirm")}
          destructive={false}
          pending={busy}
          onConfirm={() => void start()}
          onClose={() => setConfirming(false)}
        />
      ) : null}
    </div>
  );
}
