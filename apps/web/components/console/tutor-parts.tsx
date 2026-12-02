"use client";

import { useMutation } from "@tanstack/react-query";
import { BanIcon, ExternalLinkIcon, Loader2Icon, RotateCcwIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useProblemText } from "@/components/tutors/shared";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { openDocument, reinstateTutor, suspendTutor } from "@/lib/tutors/queries";
import type { VerificationStatus } from "@/lib/tutors/types";
import { canReinstate, canSuspend, documentKind } from "@/lib/tutors/view";
import { ReasonDialog } from "./tutor-dialogs";

/**
 * Opens one document in a new tab, on a button press only (nothing is prefetched and no link is kept). Every opening is
 * audited by the API. The file is never drawn into this page.
 */
export function OpenFileButton({ mediaId, mimeType }: { mediaId: string; mimeType?: string }) {
  const t = useTranslations("console.tutors.document");
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState<string | null>(null);

  async function open() {
    setBusy(true);
    setProblem(null);
    try {
      await openDocument(mediaId, documentKind(mimeType));
    } catch (error) {
      setProblem(errorMessage(error, t("openFailed")));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="flex flex-col gap-1">
      <Button type="button" variant="outline" size="sm" onClick={() => void open()} disabled={busy} data-testid="tutor-open-file">
        {busy ? <Loader2Icon className="size-4 animate-spin" aria-hidden /> : <ExternalLinkIcon className="size-4" aria-hidden />}
        {t("open")}
        <span className="text-muted-foreground">({documentKind(mimeType) === "pdf" ? t("pdf") : t("image")})</span>
      </Button>
      {problem ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {problem}
        </p>
      ) : null}
    </div>
  );
}

/** Suspend (with a reason code) or reinstate a tutor; the buttons follow the profile status the API sent. */
export function SuspendControls({ tutorId, status, onDone }: { tutorId: string; status: VerificationStatus | undefined; onDone: () => void | Promise<void> }) {
  const t = useTranslations("console.tutors");
  const problemText = useProblemText();
  const [dialog, setDialog] = useState<"suspend" | "reinstate" | null>(null);

  const suspend = useMutation({
    gcTime: 0,
    mutationFn: async (reasonCode: Parameters<typeof suspendTutor>[1]) => suspendTutor(tutorId, reasonCode),
    onSuccess: async () => {
      setDialog(null);
      await onDone();
    },
  });
  const reinstate = useMutation({
    gcTime: 0,
    mutationFn: async () => reinstateTutor(tutorId),
    onSuccess: async () => {
      setDialog(null);
      await onDone();
    },
  });

  return (
    <>
      <div className="flex flex-wrap gap-2">
        {canSuspend(status) ? (
          <Button type="button" variant="destructive" size="sm" onClick={() => setDialog("suspend")} data-testid="tutor-suspend">
            <BanIcon className="size-4" aria-hidden />
            {t("account.suspend")}
          </Button>
        ) : null}
        {canReinstate(status) ? (
          <Button type="button" variant="outline" size="sm" onClick={() => setDialog("reinstate")} data-testid="tutor-reinstate">
            <RotateCcwIcon className="size-4" aria-hidden />
            {t("account.reinstate")}
          </Button>
        ) : null}
      </div>
      {dialog === "suspend" ? (
        <ReasonDialog
          icon={BanIcon}
          title={t("account.suspendTitle")}
          description={t("account.suspendBody")}
          confirmLabel={t("account.suspendConfirm")}
          pending={suspend.isPending}
          error={suspend.isError ? problemText(suspend.error, t("loadFailed")) : null}
          onSubmit={(reason) => reason && suspend.mutate(reason)}
          onClose={() => setDialog(null)}
        />
      ) : null}
      {dialog === "reinstate" ? (
        <ConfirmDialog
          destructive={false}
          title={t("account.reinstateTitle")}
          description={t("account.reinstateBody")}
          confirmLabel={t("account.reinstateConfirm")}
          pending={reinstate.isPending}
          error={reinstate.isError ? problemText(reinstate.error, t("loadFailed")) : null}
          onConfirm={() => reinstate.mutate()}
          onClose={() => setDialog(null)}
        />
      ) : null}
    </>
  );
}
