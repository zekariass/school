"use client";

import { useMutation } from "@tanstack/react-query";
import { ShieldCheckIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useId, useState } from "react";
import { parseSecondFactorCode } from "@school/validation/second-factor";
import { AuthCardTitle } from "@/components/auth/auth-card-title";
import { AuthStage } from "@/components/auth/auth-stage";
import { SiteHeader } from "@/components/site-header";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { failureText, verifySession } from "@/lib/second-factor";
import { signOut } from "@/lib/sign-out";
import { SecondFactorCodeField } from "./code-field";
import { EnrolFlow } from "./enrol-flow";

/**
 * Shown by the signed-in layouts instead of the page (U-51), from `GET /me.secondFactor`:
 * - `enrol`: the account's role needs a second factor and has none; until it is set up the API refuses every other call
 *   (`mfa.enrolment_required`), so this is a step and not a wall of errors;
 * - `verify`: the account has a second factor and this session has not proved it (a sign-in that did not ask, e.g. an invitation).
 * The address stays the page that was asked for, so the reload afterwards opens it. Signing out is always offered.
 */
export function SecondFactorGate({ mode }: { mode: "enrol" | "verify" }) {
  const t = useTranslations("secondFactor.gate");
  const locale = useLocale();
  const [leaving, setLeaving] = useState(false);
  return (
    <>
      <SiteHeader fluid />
      <AuthStage>
        <Card className="w-full max-w-md shadow-md">
          <AuthCardTitle
            icon={ShieldCheckIcon}
            title={mode === "enrol" ? t("enrolTitle") : t("verifyTitle")}
            description={mode === "enrol" ? t("enrolBody") : t("verifyBody")}
          />
          <CardContent className="flex flex-col gap-4">
            {/* A full reload: the layout asks the API again and now renders the page that was asked for. */}
            {mode === "enrol" ? <EnrolFlow onDone={() => window.location.reload()} /> : <VerifyForm onDone={() => window.location.reload()} />}
            <Button
              type="button"
              variant="ghost"
              className="self-start"
              disabled={leaving}
              onClick={async () => {
                setLeaving(true);
                if (!(await signOut(locale, async () => true))) setLeaving(false);
              }}
            >
              {t("signOut")}
            </Button>
          </CardContent>
        </Card>
      </AuthStage>
    </>
  );
}

function VerifyForm({ onDone }: { onDone: () => void }) {
  const t = useTranslations("secondFactor.stepUp");
  const ts = useTranslations("secondFactor.signIn");
  const id = useId();
  const [code, setCode] = useState("");
  const [recovery, setRecovery] = useState(false);
  const verify = useMutation({ gcTime: 0, mutationFn: verifySession, onSuccess: onDone, onError: () => setCode("") });
  const send = (value: string) => {
    const parsed = parseSecondFactorCode(value);
    if (parsed && !verify.isPending) verify.mutate(parsed.code);
  };
  return (
    <form
      noValidate
      className="flex flex-col gap-4"
      onSubmit={(event) => {
        event.preventDefault();
        send(code);
      }}
    >
      <SecondFactorCodeField
        id={`${id}-code`}
        value={code}
        recovery={recovery}
        onChange={setCode}
        onRecoveryChange={setRecovery}
        onComplete={(value) => {
          if (!recovery) send(value);
        }}
        disabled={verify.isPending}
        invalid={verify.isError}
        autoFocus
      />
      {verify.isError ? (
        <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
          {failureText(verify.error, ts("failed"))}
        </p>
      ) : null}
      <Button type="submit" size="lg" disabled={verify.isPending || !parseSecondFactorCode(code)}>
        {verify.isPending ? t("confirming") : t("confirm")}
      </Button>
    </form>
  );
}
