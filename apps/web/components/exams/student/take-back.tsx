"use client";

import { Loader2Icon, MonitorSmartphoneIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useState } from "react";
import { FormField } from "@/components/console/form-field";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { errorMessage } from "@/lib/console/errors";
import { isAccessCodeInvalid, isSignedOut, isUnconfirmed, retryAfterSeconds } from "@/lib/exams/student/errors";

/**
 * Another tab or device holds the attempt. Nothing typed here is lost: it waits in memory. Continuing here asks the API to bind
 * the attempt to this tab again (with the access code when the exam has one).
 */
export function TakeBackCard({
  detail,
  accessCodeRequired,
  onTakeBack,
}: {
  detail: string | undefined;
  accessCodeRequired: boolean;
  onTakeBack: (code: string | undefined) => Promise<void>;
}) {
  const t = useTranslations("family.exams");
  const [code, setCode] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [until, setUntil] = useState<number | null>(null);
  const [now, setNow] = useState(0);
  useEffect(() => {
    if (until === null) return;
    const timer = setInterval(() => setNow(performance.now()), 1000);
    return () => clearInterval(timer);
  }, [until]);
  const cooling = until !== null && now < until;

  async function takeBack() {
    setBusy(true);
    setError(null);
    try {
      await onTakeBack(code.trim() || undefined);
    } catch (failure) {
      const wait = retryAfterSeconds(failure);
      if (wait !== undefined) {
        setNow(performance.now());
        setUntil(performance.now() + wait * 1000);
      }
      if (isAccessCodeInvalid(failure)) setCode("");
      setError(isSignedOut(failure) ? t("run.signedOut") : isUnconfirmed(failure) ? t("run.takeBackFailed") : errorMessage(failure, t("run.takeBackFailed")));
    } finally {
      setBusy(false);
    }
  }

  return (
    <form
      role="alert"
      autoComplete="off"
      className="flex flex-col gap-3 rounded-2xl border border-destructive/40 bg-card p-4"
      data-testid="exam-held"
      onSubmit={(event) => {
        event.preventDefault();
        if (!busy && !cooling && !(accessCodeRequired && code.trim() === "")) void takeBack();
      }}
    >
      <p className="flex items-start gap-2 font-bold">
        <MonitorSmartphoneIcon aria-hidden className="mt-0.5 size-5 shrink-0" />
        {t("run.deviceHeldTitle")}
      </p>
      <p>{detail ?? t("run.deviceHeldBody")}</p>
      {accessCodeRequired ? (
        <FormField label={t("intro.codeLabel")}>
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
      {error ? <p className="text-sm font-medium text-destructive">{error}</p> : null}
      <Button type="submit" className="min-h-11 self-start" disabled={busy || cooling || (accessCodeRequired && code.trim() === "")}>
        {busy ? <Loader2Icon className="size-4 animate-spin" aria-hidden /> : null}
        {t("run.takeBack")}
      </Button>
    </form>
  );
}
