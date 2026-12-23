"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { KeyRoundIcon, ShieldCheckIcon, ShieldOffIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useId, useState } from "react";
import { toast } from "sonner";
import { parseSecondFactorCode } from "@school/validation/second-factor";
import { FormDialog } from "@/components/school/form-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogIcon, DialogTitle } from "@/components/ui/dialog";
import {
  disableSecondFactor,
  failureText,
  fetchSecondFactorState,
  replaceRecoveryCodes,
  sfk,
} from "@/lib/second-factor";
import { SecondFactorCodeField } from "./code-field";
import { EnrolFlow, RecoveryCodes } from "./enrol-flow";

/**
 * The account's second factor (U-51): on or off, whether the person's role needs it, the recovery codes left; set it up, get new
 * recovery codes or turn it off (both with a fresh code). Secrets and codes stay in the dialogs' state.
 */
export function SecondFactorCard() {
  const t = useTranslations("secondFactor.account");
  const queryClient = useQueryClient();
  const state = useQuery({ queryKey: sfk.state, queryFn: fetchSecondFactorState, gcTime: 60_000 });
  const [dialog, setDialog] = useState<"enrol" | "disable" | "codes" | null>(null);
  const refresh = () => queryClient.invalidateQueries({ queryKey: sfk.state });
  const s = state.data;

  return (
    <>
      <Card>
        <CardHeader>
          <CardTitle className="flex flex-wrap items-center gap-2">
            {t("title")}
            {s?.required ? <Badge variant="outline">{t("required")}</Badge> : null}
          </CardTitle>
          <CardDescription role="status">{s ? (s.enrolled ? t("on") : t("off")) : null}</CardDescription>
        </CardHeader>
        <CardContent className="flex flex-col gap-3">
          {s?.enrolled ? <p className="text-sm text-muted-foreground">{t("recoveryLeft", { count: s.recoveryCodesLeft })}</p> : null}
          <div className="flex flex-wrap gap-2">
            {s && !s.enrolled ? (
              <Button variant="outline" onClick={() => setDialog("enrol")}>
                <ShieldCheckIcon aria-hidden />
                {t("setUp")}
              </Button>
            ) : null}
            {s?.enrolled ? (
              <>
                <Button variant="outline" onClick={() => setDialog("codes")}>
                  <KeyRoundIcon aria-hidden />
                  {t("newCodes")}
                </Button>
                <Button variant="ghost" onClick={() => setDialog("disable")}>
                  <ShieldOffIcon aria-hidden />
                  {t("turnOff")}
                </Button>
              </>
            ) : null}
          </div>
        </CardContent>
      </Card>

      {dialog === "enrol" ? (
        <Dialog open onOpenChange={(open) => !open && setDialog(null)}>
          <DialogContent className="max-h-[90dvh] overflow-y-auto">
            <div className="mb-1 flex items-start gap-3">
              <DialogIcon icon={ShieldCheckIcon} />
              <DialogHeader className="min-w-0 flex-1 justify-center self-stretch">
                <DialogTitle>{t("enrolTitle")}</DialogTitle>
                <DialogDescription>{t("on")}</DialogDescription>
              </DialogHeader>
            </div>
            <EnrolFlow
              onDone={() => {
                setDialog(null);
                toast.success(t("enabled"));
                void refresh();
              }}
            />
          </DialogContent>
        </Dialog>
      ) : null}
      {dialog === "disable" ? (
        <CodeDialog
          title={t("disableTitle")}
          description={s?.required ? `${t("disableBody")} ${t("disableRequired")}` : t("disableBody")}
          submitLabel={t("disableConfirm")}
          action={async (code) => {
            await disableSecondFactor(code);
            return null;
          }}
          onClose={() => setDialog(null)}
          onDone={() => {
            setDialog(null);
            toast.success(t("disabled"));
            void refresh();
          }}
        />
      ) : null}
      {dialog === "codes" ? (
        <CodeDialog
          title={t("newCodesTitle")}
          description={t("newCodesBody")}
          submitLabel={t("newCodesConfirm")}
          action={replaceRecoveryCodes}
          onClose={() => setDialog(null)}
          onDone={() => {
            setDialog(null);
            void refresh();
          }}
        />
      ) : null}
    </>
  );
}

/** A code, then the action; when the action returns recovery codes they are shown once before the dialog closes. */
function CodeDialog({
  title,
  description,
  submitLabel,
  action,
  onClose,
  onDone,
}: {
  title: string;
  description: string;
  submitLabel: string;
  action: (code: string) => Promise<string[] | null>;
  onClose: () => void;
  onDone: () => void;
}) {
  const t = useTranslations("secondFactor.account");
  const id = useId();
  const [code, setCode] = useState("");
  const [recovery, setRecovery] = useState(false);
  const [codes, setCodes] = useState<string[] | null>(null);
  const run = useMutation({
    gcTime: 0,
    mutationFn: action,
    onSuccess: (result) => (result ? setCodes(result) : onDone()),
    onError: () => setCode(""),
  });

  if (codes) {
    return (
      <Dialog open onOpenChange={(open) => !open && onDone()}>
        <DialogContent className="max-h-[90dvh] overflow-y-auto">
          <DialogHeader>
            <DialogTitle>{title}</DialogTitle>
          </DialogHeader>
          <RecoveryCodes codes={codes} onDone={onDone} />
        </DialogContent>
      </Dialog>
    );
  }
  return (
    <FormDialog
      title={title}
      description={description}
      icon={KeyRoundIcon}
      submitLabel={submitLabel}
      pending={run.isPending}
      error={run.isError ? failureText(run.error, t("failed")) : null}
      onSubmit={() => {
        const parsed = parseSecondFactorCode(code);
        if (parsed) run.mutate(parsed.code);
      }}
      onClose={onClose}
    >
      <SecondFactorCodeField
        id={`${id}-code`}
        label={t("codeLabel")}
        value={code}
        recovery={recovery}
        onChange={setCode}
        onRecoveryChange={setRecovery}
        disabled={run.isPending}
        invalid={run.isError}
        autoFocus
      />
    </FormDialog>
  );
}
