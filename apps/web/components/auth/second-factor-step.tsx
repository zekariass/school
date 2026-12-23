"use client";

import { ShieldCheckIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useId, useRef, useState, useSyncExternalStore } from "react";
import { parseSecondFactorCode } from "@school/validation/second-factor";
import { AuthCardTitle } from "@/components/auth/auth-card-title";
import { SecondFactorCodeField } from "@/components/second-factor/code-field";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { getBrowserApi } from "@/lib/api-client";
import { resolvePostSignInPath } from "@/lib/post-sign-in";
import { readProblem, retryAfterSeconds, secondsUntil } from "@/lib/problem";

function subscribeToClock(onTick: () => void) {
  const id = window.setInterval(onTick, 1000);
  return () => window.clearInterval(id);
}

const readClock = () => Math.floor(Date.now() / 1000) * 1000;

/**
 * The second step of a sign-in (U-51): the first step (a code or a password) was right and the account has a second factor. The
 * challenge waits in an httpOnly cookie (never in this page's JavaScript); the person types the code of their authenticator app,
 * or a recovery code, and `POST /api/auth/mfa/verify` sets the session cookies. A spent or expired challenge means signing in
 * again (`onStartOver`).
 */
export function SecondFactorStep({
  expiresAt,
  next,
  onStartOver,
}: {
  expiresAt: number;
  /** The page asked for before signing in (the sign-in page's `next`), resolved like after any sign-in. */
  next: string | null;
  onStartOver: () => void;
}) {
  const t = useTranslations("secondFactor.signIn");
  const ta = useTranslations("auth");
  const locale = useLocale();
  const id = useId();
  const inputRef = useRef<HTMLInputElement>(null);
  const [code, setCode] = useState("");
  const [recovery, setRecovery] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);
  const [over, setOver] = useState(false);
  const [blockedUntil, setBlockedUntil] = useState<number | null>(null);
  const [pending, setPending] = useState(false);
  const now = useSyncExternalStore(subscribeToClock, readClock, () => 0);
  const blockedFor = blockedUntil === null ? 0 : secondsUntil(blockedUntil, now);
  const expired = over || (now > 0 && secondsUntil(expiresAt, now) === 0);

  async function verify(value: string) {
    const parsed = parseSecondFactorCode(value);
    if (!parsed || pending || expired || blockedFor > 0) return;
    setFailure(null);
    setPending(true);
    try {
      const response = await fetch("/api/auth/mfa/verify", {
        method: "POST",
        headers: { "content-type": "application/json", "accept-language": locale },
        body: JSON.stringify({ code: parsed.code }),
      });
      if (!response.ok) {
        const problem = await readProblem(response);
        if (problem?.code === "mfa.challenge_invalid") {
          setOver(true);
        } else {
          setFailure(problem?.detail ?? problem?.title ?? t("failed"));
        }
        if (response.status === 429) {
          const wait = retryAfterSeconds(response.headers.get("retry-after"));
          if (wait !== null) setBlockedUntil(Date.now() + wait * 1000);
        }
        setCode("");
        setPending(false);
        inputRef.current?.focus();
        return;
      }
      const { data: me } = await getBrowserApi().GET("/api/v1/me");
      const destination = me ? resolvePostSignInPath({ me, locale, next }) : `/${locale}/no-access`;
      window.location.assign(destination);
    } catch {
      setFailure(t("failed"));
      setPending(false);
    }
  }

  return (
    <Card className="w-full max-w-md shadow-md">
      <AuthCardTitle icon={ShieldCheckIcon} title={t("title")} description={recovery ? t("recoverySubtitle") : t("subtitle")} />
      <CardContent>
        <form
          noValidate
          className="flex flex-col gap-5"
          onSubmit={(event) => {
            event.preventDefault();
            void verify(code);
          }}
        >
          <SecondFactorCodeField
            ref={inputRef}
            id={`${id}-code`}
            value={code}
            recovery={recovery}
            onChange={setCode}
            onRecoveryChange={setRecovery}
            onComplete={(value) => {
              if (!recovery) void verify(value);
            }}
            disabled={pending || expired}
            invalid={!!failure}
            autoFocus
          />
          <Button type="submit" size="lg" disabled={pending || expired || blockedFor > 0 || !parseSecondFactorCode(code)}>
            {pending ? t("verifying") : blockedFor > 0 ? ta("tryAgainIn", { seconds: blockedFor }) : t("verify")}
          </Button>
          <div aria-live="polite" className="flex flex-col gap-2 empty:hidden">
            {failure ? (
              <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
                {failure}
              </p>
            ) : null}
            {expired ? (
              <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
                {t("expired")}
              </p>
            ) : null}
          </div>
          {expired ? (
            <Button type="button" variant="outline" onClick={onStartOver}>
              {t("startOver")}
            </Button>
          ) : null}
        </form>
      </CardContent>
    </Card>
  );
}
