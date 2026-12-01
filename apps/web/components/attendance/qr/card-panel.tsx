"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { CreditCardIcon, PrinterIcon, TriangleAlertIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { useFormatInstant } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { useRouter } from "@/i18n/navigation";
import { CARDS_PRINT_SEGMENT, sheetFromIssued } from "@/lib/attendance/cards";
import {
  DEFAULT_TTL_DAYS,
  REISSUE_REASONS,
  REVOKE_REASONS,
  expiresSoon,
  isSuspected,
  liveCredential,
  parseTtlDays,
  type CredentialReason,
  type CredentialView,
} from "@/lib/attendance/qr";
import { fetchStaffCards, fetchStudentCards, issueCard, qk, reissueCard, revokeCard, type CardSubject } from "@/lib/attendance/qr-queries";
import { QrCode } from "@/components/school/qr-code";
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { useIssuedCards } from "./issued-cards-context";
import { useMethods, useQrProblemText } from "./hooks";
import { LimitsNotice } from "./limits-notice";

type Issued = { qrPayload: string; credential: CredentialView };

/**
 * The attendance card of one student (or staff member): the live card's state, issue, replace and revoke. The QR of a new
 * card is shown once, in a dialog, and lives only in this component's memory: it is drawn in the browser from the token,
 * never stored, never in a URL or the query cache (the mutations use `gcTime: 0`) and never sent with an `Idempotency-Key`.
 * What the person may do is decided by the caller (`studentCredentialAccess`); the API answers 403 or 404 otherwise.
 */
export function AttendanceCardPanel({ subject, name, backPath, inactive = false }: { subject: CardSubject; name: string; backPath: string; inactive?: boolean }) {
  const t = useTranslations("school.attendanceQr.card");
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const formatInstant = useFormatInstant();
  const problemText = useQrProblemText();
  const methods = useMethods();
  const [ttl, setTtl] = useState("");
  const [ttlInvalid, setTtlInvalid] = useState(false);
  const [dialog, setDialog] = useState<null | "revoke" | "replace">(null);
  const [issued, setIssued] = useState<Issued | null>(null);

  const key = subject.kind === "STUDENT" ? qk.studentCards(school.id, subject.id) : qk.staffCards(school.id, subject.id);
  const cards = useQuery({
    queryKey: key,
    queryFn: () => (subject.kind === "STUDENT" ? fetchStudentCards(school.id, subject.id) : fetchStaffCards(school.id, subject.id)),
    retry: false,
  });
  const refresh = () => Promise.all([queryClient.invalidateQueries({ queryKey: key }), queryClient.invalidateQueries({ queryKey: qk.allCardLists(school.id) }), queryClient.invalidateQueries({ queryKey: qk.suspected(school.id) })]);

  const issue = useMutation({
    gcTime: 0,
    mutationFn: async (ttlDays: number | undefined): Promise<Issued> => {
      const answer = await issueCard(school.id, subject, ttlDays);
      return { qrPayload: answer.qrPayload, credential: answer.credential };
    },
    onSuccess: (answer) => {
      setIssued(answer);
      void refresh();
    },
  });

  const live = liveCredential(cards.data);
  const latest = live ?? cards.data?.[0];
  const days = parseTtlDays(ttl);

  function startIssue() {
    if (!days.ok) {
      setTtlInvalid(true);
      return;
    }
    setTtlInvalid(false);
    issue.mutate(days.ttlDays, { onSettled: () => issue.reset() });
  }

  return (
    <Card>
      <CardHeader>
        <CardTitle className="flex items-center gap-2 text-lg">
          <CreditCardIcon className="size-5" aria-hidden />
          {t("title")}
        </CardTitle>
      </CardHeader>
      <CardContent className="flex flex-col gap-4" data-testid="attendance-card-panel">
        <p className="text-sm text-muted-foreground">{t("intro")}</p>
        {cards.isPending ? (
          <LoadingRows rows={1} />
        ) : cards.isError ? (
          <ErrorNotice message={problemText(cards.error, t("loadFailed"))} onRetry={() => void cards.refetch()} />
        ) : latest ? (
          <CardState card={latest} formatInstant={formatInstant} />
        ) : (
          <EmptyNotice>{t("none")}</EmptyNotice>
        )}

        {cards.isSuccess && !inactive ? (
          live ? (
            <div className="flex flex-wrap gap-2">
              <Button onClick={() => setDialog("replace")} data-testid="card-replace">
                <PrinterIcon className="size-4" aria-hidden />
                {t("replace")}
              </Button>
              <Button variant="outline" className="text-destructive" onClick={() => setDialog("revoke")} data-testid="card-revoke">
                {t("revoke")}
              </Button>
            </div>
          ) : (
            <div className="flex flex-wrap items-start gap-3">
              <FormField label={t("ttl")} hint={t("ttlHint", { days: DEFAULT_TTL_DAYS })} error={ttlInvalid ? t("ttlInvalid") : null} className="w-56">
                {(props) => <Input {...props} inputMode="numeric" autoComplete="off" placeholder={String(DEFAULT_TTL_DAYS)} value={ttl} onChange={(e) => setTtl(e.target.value)} />}
              </FormField>
              <Button className="mt-6" disabled={issue.isPending} onClick={startIssue} data-testid="card-issue">
                <PrinterIcon className="size-4" aria-hidden />
                {t("issue")}
              </Button>
            </div>
          )
        ) : null}
        {cards.isSuccess && inactive ? <p className="rounded-xl bg-muted/60 p-3 text-sm text-muted-foreground">{t("needsActive")}</p> : null}
        {issue.isError ? (
          <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
            {problemText(issue.error, t("failed"))}
          </p>
        ) : null}
        <LimitsNotice context="cards" methods={methods.data?.methods} />
      </CardContent>

      {dialog === "revoke" ? (
        <RevokeCardDialog
          subject={subject}
          name={name}
          onClose={() => setDialog(null)}
          onDone={() => {
            setDialog(null);
            toast.success(t("revoked"));
            void refresh();
          }}
        />
      ) : null}
      {dialog === "replace" ? (
        <ReplaceDialog
          subject={subject}
          name={name}
          onClose={() => setDialog(null)}
          onIssued={(answer) => {
            setDialog(null);
            setIssued(answer);
            void refresh();
          }}
        />
      ) : null}
      {issued ? (
        <IssuedCardDialog
          issued={issued}
          name={name}
          studentId={subject.kind === "STUDENT" ? subject.id : null}
          backPath={backPath}
          onClose={() => setIssued(null)}
        />
      ) : null}
    </Card>
  );
}

/** The newest card's state: valid until, last scan, the revocation, and the possible-copy alert. */
export function CardState({ card, formatInstant }: { card: CredentialView; formatInstant: (instant: string) => string }) {
  const t = useTranslations("school.attendanceQr.card");
  const [now] = useState(() => Date.now());
  const suspected = isSuspected(card);
  return (
    <div className="flex flex-col gap-2 rounded-xl border px-3 py-2 text-sm" data-testid="card-state" data-state={card.state}>
      <div className="flex flex-wrap items-center gap-2">
        <Badge variant={card.state === "LIVE" ? "default" : card.state === "REVOKED" ? "destructive" : "outline"}>{t(`state.${card.state as "LIVE"}`)}</Badge>
        <span className="text-muted-foreground">{t("issuedOn", { date: formatInstant(card.issuedAt) })}</span>
        {card.state === "LIVE" || card.state === "EXPIRED" ? <span className={card.state === "EXPIRED" ? "font-semibold text-destructive" : "text-muted-foreground"}>{t("validUntil", { date: formatInstant(card.expiresAt) })}</span> : null}
        {expiresSoon(card, now) ? <Badge variant="secondary">{t("expiresSoon")}</Badge> : null}
        <span className="ms-auto text-muted-foreground">{card.lastUsedAt ? t("lastUsed", { date: formatInstant(card.lastUsedAt) }) : t("neverUsed")}</span>
      </div>
      {card.state === "REVOKED" && card.revokedAt ? (
        <p className="text-muted-foreground">{t("revokedOn", { date: formatInstant(card.revokedAt), reason: card.revokedReason ? t(`reason.${card.revokedReason as "LOST"}`) : "" })}</p>
      ) : null}
      {suspected ? (
        <p role="alert" className="flex items-start gap-2 rounded-lg bg-warning/15 p-2 font-medium" data-testid="suspected-copy">
          <TriangleAlertIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
          <span>
            <span className="block font-semibold">{t("suspected.title")}</span>
            {t("suspected.body")}
          </span>
        </p>
      ) : null}
    </div>
  );
}

export function RevokeCardDialog({ subject, name, initialReason = "LOST", onClose, onDone }: { subject: CardSubject; name: string; initialReason?: CredentialReason; onClose: () => void; onDone: () => void }) {
  const t = useTranslations("school.attendanceQr.card");
  const { school } = useSchool();
  const problemText = useQrProblemText();
  const [reason, setReason] = useState<CredentialReason>(initialReason);
  const revoke = useMutation({ mutationFn: () => revokeCard(school.id, subject, reason), onSuccess: onDone });
  return (
    <FormDialog
      title={t("revokeTitle", { name })}
      description={t("revokeBody")}
      submitLabel={t("revokeConfirm")}
      pending={revoke.isPending}
      error={revoke.isError ? problemText(revoke.error, t("failed")) : null}
      onSubmit={() => revoke.mutate()}
      onClose={onClose}
    >
      <SelectField label={t("reasonLabel")} value={reason} onChange={(v) => setReason(v as CredentialReason)} options={REVOKE_REASONS.map((r) => ({ value: r, label: t(`reason.${r}`) }))} />
    </FormDialog>
  );
}

function ReplaceDialog({ subject, name, onClose, onIssued }: { subject: CardSubject; name: string; onClose: () => void; onIssued: (issued: Issued) => void }) {
  const t = useTranslations("school.attendanceQr.card");
  const { school } = useSchool();
  const problemText = useQrProblemText();
  const [reason, setReason] = useState<Exclude<CredentialReason, "LEFT_SCHOOL">>("LOST");
  const [ttl, setTtl] = useState("");
  const [invalid, setInvalid] = useState(false);
  const replace = useMutation({
    gcTime: 0,
    mutationFn: async (ttlDays: number | undefined): Promise<Issued> => {
      const answer = await reissueCard(school.id, subject, reason, ttlDays);
      return { qrPayload: answer.qrPayload, credential: answer.credential };
    },
    onSuccess: onIssued,
  });
  return (
    <FormDialog
      title={t("replaceTitle", { name })}
      description={t("replaceBody")}
      submitLabel={t("replaceConfirm")}
      pending={replace.isPending}
      error={replace.isError ? problemText(replace.error, t("failed")) : null}
      onSubmit={() => {
        const days = parseTtlDays(ttl);
        setInvalid(!days.ok);
        if (days.ok) replace.mutate(days.ttlDays);
      }}
      onClose={onClose}
    >
      <SelectField label={t("reasonLabel")} value={reason} onChange={(v) => setReason(v as typeof reason)} options={REISSUE_REASONS.map((r) => ({ value: r, label: t(`reason.${r}`) }))} />
      <FormField label={t("ttl")} hint={t("ttlHint", { days: DEFAULT_TTL_DAYS })} error={invalid ? t("ttlInvalid") : null}>
        {(props) => <Input {...props} inputMode="numeric" autoComplete="off" placeholder={String(DEFAULT_TTL_DAYS)} value={ttl} onChange={(e) => setTtl(e.target.value)} />}
      </FormField>
    </FormDialog>
  );
}

/** Shows the QR of a new card exactly once; "Print this card" hands it to the print page's memory and opens it. */
function IssuedCardDialog({ issued, name, studentId, backPath, onClose }: { issued: Issued; name: string; studentId: string | null; backPath: string; onClose: () => void }) {
  const t = useTranslations("school.attendanceQr.card.issued");
  const router = useRouter();
  const { school } = useSchool();
  const { put } = useIssuedCards();
  const formatInstant = useFormatInstant();

  function print() {
    put(sheetFromIssued(issued, { studentId: studentId ?? issued.credential.id, displayName: name, backPath }));
    onClose();
    router.push(`/s/${encodeURIComponent(school.slug)}/${CARDS_PRINT_SEGMENT}`);
  }

  return (
    <Dialog open onOpenChange={(open) => !open && onClose()}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>{t("title", { name })}</DialogTitle>
          <DialogDescription>{t("validUntil", { date: formatInstant(issued.credential.expiresAt) })}</DialogDescription>
        </DialogHeader>
        <p className="flex items-start gap-2 rounded-xl bg-warning/15 p-3 text-sm font-medium" role="note">
          <TriangleAlertIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
          {t("warning")}
        </p>
        <div className="flex justify-center rounded-2xl border p-4" data-testid="issued-card-qr">
          <QrCode value={issued.qrPayload} size={200} label={t("qrLabel", { name })} />
        </div>
        <DialogFooter>
          <Button variant="outline" onClick={print} data-testid="card-print">
            <PrinterIcon className="size-4" aria-hidden />
            {t("print")}
          </Button>
          <Button onClick={onClose}>{t("done")}</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
