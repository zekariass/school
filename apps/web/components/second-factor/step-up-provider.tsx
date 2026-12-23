"use client";

import { useMutation } from "@tanstack/react-query";
import { ShieldCheckIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useId, useState } from "react";
import type { StepUpReason } from "@school/api-client";
import { parseSecondFactorCode } from "@school/validation/second-factor";
import { FormDialog } from "@/components/school/form-dialog";
import { failureText, verifySession } from "@/lib/second-factor";
import { registerStepUpPrompt } from "@/lib/step-up";
import { SecondFactorCodeField } from "./code-field";

/**
 * Mounted by the signed-in layouts (U-51): when the API refuses a call with `mfa.step_up_required` (a sensitive action needs a fresh
 * second factor) or `mfa.verification_required`, this asks for a code, sends it to `POST /me/mfa/verify` and lets the refused call be
 * sent again (`lib/step-up.ts`). Closing the dialog gives the refusal back to the screen, which shows it like any other problem.
 */
export function StepUpProvider({ children }: { children: React.ReactNode }) {
  const [request, setRequest] = useState<{ reason: StepUpReason; resolve: (proved: boolean) => void } | null>(null);

  useEffect(
    () =>
      registerStepUpPrompt(
        (reason) =>
          new Promise<boolean>((resolve) => {
            setRequest({ reason, resolve });
          }),
      ),
    [],
  );

  return (
    <>
      {children}
      {request ? (
        <StepUpDialog
          reason={request.reason}
          onDone={(proved) => {
            request.resolve(proved);
            setRequest(null);
          }}
        />
      ) : null}
    </>
  );
}

function StepUpDialog({ reason, onDone }: { reason: StepUpReason; onDone: (proved: boolean) => void }) {
  const t = useTranslations("secondFactor.stepUp");
  const ts = useTranslations("secondFactor.signIn");
  const id = useId();
  const [code, setCode] = useState("");
  const [recovery, setRecovery] = useState(false);
  const verify = useMutation({
    gcTime: 0,
    mutationFn: verifySession,
    onSuccess: () => onDone(true),
    onError: () => setCode(""),
  });

  const send = (value: string) => {
    const parsed = parseSecondFactorCode(value);
    if (parsed && !verify.isPending) verify.mutate(parsed.code);
  };

  return (
    <FormDialog
      title={t("title")}
      description={reason === "step_up" ? t("body") : t("sessionBody")}
      icon={ShieldCheckIcon}
      submitLabel={verify.isPending ? t("confirming") : t("confirm")}
      pending={verify.isPending}
      error={verify.isError ? failureText(verify.error, ts("failed")) : null}
      onSubmit={() => send(code)}
      onClose={() => onDone(false)}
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
    </FormDialog>
  );
}
