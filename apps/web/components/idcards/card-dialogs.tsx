"use client";

import { useMutation } from "@tanstack/react-query";
import { PrinterIcon, TriangleAlertIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { QrCode } from "@/components/school/qr-code";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { useRouter } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { idCardsPrintPath, REISSUE_REASONS, REVOKE_REASONS, sheetFromIssued, type CardReason, type IdCard, type IssuedIdCard } from "@/lib/idcards/cards";
import { reissueCard, revokeCard, type CardSubject } from "@/lib/idcards/queries";
import { useIssuedIdCards } from "./issued-id-cards-context";

/** What an issue or a replacement hands back: the card and its QR token, shown once. A secret: this component's memory only. */
export type Issued = Pick<IssuedIdCard, "card" | "qrPayload">;

/** Revoking a card: the reason, then the next scan of its QR is refused and logged. Sends no token and no `Idempotency-Key`. */
export function RevokeIdCardDialog({ subject, name, initialReason = "LOST", onClose, onDone }: { subject: CardSubject; name: string; initialReason?: (typeof REVOKE_REASONS)[number]; onClose: () => void; onDone: () => void }) {
  const t = useTranslations("school.idcards.card");
  const { school } = useSchool();
  const [reason, setReason] = useState<(typeof REVOKE_REASONS)[number]>(initialReason);
  const revoke = useMutation({ gcTime: 0, mutationFn: () => revokeCard(school.id, subject, reason), onSuccess: onDone });
  return (
    <FormDialog
      title={t("revokeTitle", { name })}
      description={t("revokeBody")}
      submitLabel={t("revokeConfirm")}
      pending={revoke.isPending}
      error={revoke.isError ? errorMessage(revoke.error, t("failed")) : null}
      onSubmit={() => revoke.mutate()}
      onClose={onClose}
    >
      <SelectField label={t("reasonLabel")} value={reason} onChange={(v) => setReason(v as typeof reason)} options={REVOKE_REASONS.map((r) => ({ value: r, label: t(`reason.${r}`) }))} />
    </FormDialog>
  );
}

/**
 * Replacing a card: the old card and its QR end with the reason and a new one is issued in one step. The answer carries the
 * new token once: it goes to `onIssued` and is not kept here (`gcTime: 0`).
 */
export function ReplaceIdCardDialog({ subject, name, templateId, photoMediaId, onClose, onIssued }: { subject: CardSubject; name: string; templateId?: string; photoMediaId?: string; onClose: () => void; onIssued: (issued: Issued) => void }) {
  const t = useTranslations("school.idcards.card");
  const { school } = useSchool();
  const [reason, setReason] = useState<CardReason>("LOST");
  const replace = useMutation({
    gcTime: 0,
    mutationFn: async (): Promise<Issued> => {
      const answer = await reissueCard(school.id, subject, { reason, ...(templateId ? { templateId } : {}), ...(photoMediaId ? { photoMediaId } : {}) });
      return { card: answer.card, qrPayload: answer.qrPayload };
    },
    onSuccess: (answer) => {
      onIssued(answer);
      replace.reset();
    },
  });
  return (
    <FormDialog
      title={t("replaceTitle", { name })}
      description={t("replaceBody")}
      submitLabel={t("replaceConfirm")}
      pending={replace.isPending}
      error={replace.isError ? errorMessage(replace.error, t("failed")) : null}
      onSubmit={() => replace.mutate()}
      onClose={onClose}
    >
      <SelectField label={t("reasonLabel")} value={reason} onChange={(v) => setReason(v as CardReason)} options={REISSUE_REASONS.map((r) => ({ value: r, label: t(`reason.${r}`) }))} />
    </FormDialog>
  );
}

/** Shows the QR of a new card exactly once; "Print this card" hands it to the print page's memory and opens it. */
export function IssuedIdCardDialog({ issued, name, backPath, onClose }: { issued: Issued; name: string; backPath: string; onClose: () => void }) {
  const t = useTranslations("school.idcards.card.issued");
  const router = useRouter();
  const { school } = useSchool();
  const { put } = useIssuedIdCards();
  const formatDate = useFormatDate();
  const card: IdCard = issued.card;

  function print() {
    put(sheetFromIssued(issued, { title: name, backPath }));
    onClose();
    router.push(idCardsPrintPath(school.slug));
  }

  return (
    <Dialog open onOpenChange={(open) => !open && onClose()}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>{t("title", { name })}</DialogTitle>
          <DialogDescription>{card.validUntil ? t("validUntil", { date: formatDate(card.validUntil) }) : t("noEnd")}</DialogDescription>
        </DialogHeader>
        {card.hasQr && issued.qrPayload ? (
          <>
            <p className="flex items-start gap-2 rounded-xl bg-warning/15 p-3 text-sm font-medium" role="note">
              <TriangleAlertIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
              {t("warning")}
            </p>
            <div className="flex justify-center rounded-2xl border p-4" data-testid="issued-idcard-qr">
              <QrCode value={issued.qrPayload} size={200} label={t("qrLabel", { name })} />
            </div>
          </>
        ) : (
          <p className="rounded-xl bg-muted p-3 text-sm" role="note">
            {t("noQr")}
          </p>
        )}
        <DialogFooter>
          <Button variant="outline" onClick={print} data-testid="idcard-print-one">
            <PrinterIcon className="size-4" aria-hidden />
            {t("print")}
          </Button>
          <Button onClick={onClose}>{t("done")}</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
