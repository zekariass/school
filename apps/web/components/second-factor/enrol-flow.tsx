"use client";

import { useMutation } from "@tanstack/react-query";
import { CopyIcon, PrinterIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useId, useRef, useState, useSyncExternalStore } from "react";
import { TOTP_CODE_LENGTH } from "@school/validation/second-factor";
import { QrCode } from "@/components/school/qr-code";
import { Button } from "@/components/ui/button";
import { confirmEnrolment, failureText, recoveryCodesText, startEnrolment, type SecondFactorEnrolment } from "@/lib/second-factor";
import { formatCountdown, secondsUntil } from "@/lib/problem";
import { SecondFactorCodeField } from "./code-field";

function subscribeToClock(onTick: () => void) {
  const id = window.setInterval(onTick, 1000);
  return () => window.clearInterval(id);
}

const readClock = () => Math.floor(Date.now() / 1000) * 1000;

/**
 * Switching the second factor on (U-51): the API makes a secret and shows it once; the QR code is drawn here, in the browser (no
 * service ever sees the secret), with the key to type for an app that cannot scan; the person proves it with a first code and then
 * sees the recovery codes once. The secret and the codes live in this component's state only and are gone when it unmounts.
 */
export function EnrolFlow({ onDone }: { onDone: () => void }) {
  const t = useTranslations("secondFactor.account");
  const id = useId();
  const [enrolment, setEnrolment] = useState<{ value: SecondFactorEnrolment; expiresAt: number } | null>(null);
  const [codes, setCodes] = useState<string[] | null>(null);
  const [code, setCode] = useState("");
  const [showKey, setShowKey] = useState(false);
  const started = useRef(false);
  const now = useSyncExternalStore(subscribeToClock, readClock, () => 0);

  const start = useMutation({
    gcTime: 0,
    mutationFn: startEnrolment,
    onSuccess: (value) => setEnrolment({ value, expiresAt: Date.now() + value.expiresIn * 1000 }),
  });
  const confirm = useMutation({
    gcTime: 0,
    mutationFn: confirmEnrolment,
    onSuccess: (recovery) => {
      setEnrolment(null);
      setCodes(recovery);
    },
    onError: () => setCode(""),
  });

  useEffect(() => {
    if (started.current) return;
    started.current = true;
    start.mutate();
  }, [start]);

  if (codes) return <RecoveryCodes codes={codes} onDone={onDone} />;

  if (!enrolment) {
    return (
      <div className="flex flex-col gap-3" role="status">
        {start.isError ? (
          <>
            <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
              {failureText(start.error, t("failed"))}
            </p>
            <Button type="button" variant="outline" className="self-start" onClick={() => start.mutate()}>
              {t("setUp")}
            </Button>
          </>
        ) : (
          <p className="text-sm text-muted-foreground">{t("confirming")}</p>
        )}
      </div>
    );
  }

  const left = now === 0 ? enrolment.value.expiresIn : secondsUntil(enrolment.expiresAt, now);
  const key = enrolment.value.secret.replace(/(.{4})/g, "$1 ").trim();
  return (
    <form
      noValidate
      className="flex flex-col gap-5"
      onSubmit={(event) => {
        event.preventDefault();
        if (code.length === TOTP_CODE_LENGTH && !confirm.isPending) confirm.mutate(code);
      }}
    >
      <p className="text-sm text-muted-foreground">{t("scanBody")}</p>
      <div className="w-48 self-center rounded-xl border bg-white p-2">
        <QrCode value={enrolment.value.otpauthUri} size="fluid" label={t("qrLabel")} />
      </div>
      <div className="flex flex-col gap-2">
        <Button type="button" variant="ghost" className="self-start" aria-expanded={showKey} onClick={() => setShowKey((open) => !open)}>
          {t("showKey")}
        </Button>
        {showKey ? (
          <div className="flex flex-col gap-1">
            <p className="text-sm font-medium">{t("keyLabel")}</p>
            <p className="rounded-xl bg-muted p-3 font-mono text-sm break-all">{key}</p>
          </div>
        ) : null}
      </div>
      <SecondFactorCodeField
        id={`${id}-code`}
        label={t("confirmLabel")}
        value={code}
        recovery={false}
        onChange={setCode}
        onComplete={(value) => {
          if (!confirm.isPending) confirm.mutate(value);
        }}
        disabled={confirm.isPending || left === 0}
        invalid={confirm.isError}
      />
      <p className="text-sm text-muted-foreground" role="status">
        {t("expiresIn", { time: formatCountdown(left) })}
      </p>
      {confirm.isError ? (
        <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
          {failureText(confirm.error, t("failed"))}
        </p>
      ) : null}
      <Button type="submit" size="lg" disabled={confirm.isPending || code.length !== TOTP_CODE_LENGTH || left === 0}>
        {confirm.isPending ? t("confirming") : t("confirm")}
      </Button>
    </form>
  );
}

/** The recovery codes, shown once: copy, print, then "I have saved them". */
export function RecoveryCodes({ codes, onDone }: { codes: readonly string[]; onDone: () => void }) {
  const t = useTranslations("secondFactor.account");
  const [copied, setCopied] = useState(false);
  return (
    <div className="flex flex-col gap-4">
      <div>
        <p className="font-semibold">{t("codesTitle")}</p>
        <p className="text-sm text-muted-foreground">{t("codesBody")}</p>
      </div>
      <ol className="grid grid-cols-2 gap-2 rounded-xl border bg-muted/40 p-3 font-mono text-sm">
        {codes.map((code) => (
          <li key={code}>{code}</li>
        ))}
      </ol>
      <div className="flex flex-wrap gap-2">
        <Button
          type="button"
          variant="outline"
          onClick={() => {
            void navigator.clipboard?.writeText(recoveryCodesText(codes)).then(() => setCopied(true), () => setCopied(false));
          }}
        >
          <CopyIcon aria-hidden />
          {copied ? t("copied") : t("copy")}
        </Button>
        <Button type="button" variant="outline" onClick={() => window.print()}>
          <PrinterIcon aria-hidden />
          {t("print")}
        </Button>
      </div>
      <Button type="button" size="lg" onClick={onDone}>
        {t("saved")}
      </Button>
    </div>
  );
}
