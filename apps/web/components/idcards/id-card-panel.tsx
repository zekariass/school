"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { CreditCardIcon, PrinterIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { useFormatDate, useFormatInstant } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { ImageUploader } from "@/components/media/image-uploader";
import { MediaImage } from "@/components/media/media-image";
import { SelectField } from "@/components/school/fields";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { canHaveCard, defaultTemplate, idCardsPath, isEndReason, latestCard, liveCard, type IdCard } from "@/lib/idcards/cards";
import { isFeatureOff } from "@/lib/idcards/problems";
import { fetchStaffCards, fetchStudentCards, ik, IDCARDS_GC_MS, issueCard, setCardPhoto, type CardSubject } from "@/lib/idcards/queries";
import { SP } from "@/lib/school/access";
import { IssuedIdCardDialog, ReplaceIdCardDialog, RevokeIdCardDialog, type Issued } from "./card-dialogs";
import { useTemplates } from "./use-idcards";

/**
 * The ID card of one student (or staff member), for holders of `school.idcards.manage`: the card's state and photo, issue,
 * replace (with a reason) and revoke, and the photo upload (purpose ID_PHOTO). The QR token of a new card is shown once, in a
 * dialog, and lives only in this component's memory: it is drawn in the browser, never stored, never in a URL or the query
 * cache (the mutations use `gcTime: 0`) and never sent with an `Idempotency-Key`. A school without the feature, or a person
 * who may not manage cards, sees nothing (the API answers 403 and decides again on every call).
 */
export function IdCardPanel({ subject, name, backPath, status }: { subject: CardSubject; name: string; backPath: string; /** The student's status; staff pass nothing. */ status?: string }) {
  const { permissions } = useSchool();
  if (!permissions.has(SP.idcardsManage)) return null;
  return <PanelBody subject={subject} name={name} backPath={backPath} status={status} />;
}

function PanelBody({ subject, name, backPath, status }: { subject: CardSubject; name: string; backPath: string; status?: string }) {
  const t = useTranslations("school.idcards.card");
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const key = subject.kind === "STUDENT" ? ik.studentCards(school.id, subject.id) : ik.staffCards(school.id, subject.id);
  const cards = useQuery({
    queryKey: key,
    queryFn: () => (subject.kind === "STUDENT" ? fetchStudentCards(school.id, subject.id) : fetchStaffCards(school.id, subject.id)),
    gcTime: IDCARDS_GC_MS,
    retry: false,
  });
  const templates = useTemplates({ enabled: cards.isSuccess });
  const [dialog, setDialog] = useState<null | "revoke" | "replace">(null);
  const [issued, setIssued] = useState<Issued | null>(null);
  const [templateId, setTemplateId] = useState("");
  // A photo uploaded before the card exists: it goes into the issue call (the API's default is the previous photo).
  const [pendingPhoto, setPendingPhoto] = useState<string | null>(null);

  const refresh = () => Promise.all([queryClient.invalidateQueries({ queryKey: key }), queryClient.invalidateQueries({ queryKey: ik.allLists(school.id) })]);

  const issue = useMutation({
    gcTime: 0,
    mutationFn: async (): Promise<Issued> => {
      const answer = await issueCard(school.id, subject, { ...(templateId ? { templateId } : {}), ...(pendingPhoto ? { photoMediaId: pendingPhoto } : {}) });
      return { card: answer.card, qrPayload: answer.qrPayload };
    },
    onSuccess: (answer) => {
      setIssued(answer);
      setPendingPhoto(null);
      issue.reset(); // the token now lives only in this component's state
      void refresh();
    },
  });
  const photo = useMutation({
    gcTime: 0,
    mutationFn: ({ cardId, mediaId }: { cardId: string; mediaId: string | null }) => setCardPhoto(school.id, cardId, mediaId),
    onSuccess: () => {
      toast.success(t("photoSaved"));
      void refresh();
    },
  });

  if (cards.isError && isFeatureOff(cards.error)) return null;

  const live = liveCard(cards.data);
  const latest = latestCard(cards.data);
  const activeTemplates = (templates.data ?? []).filter((tpl) => tpl.active && tpl.subjectType === subject.kind);
  const fallbackTemplate = defaultTemplate(templates.data, subject.kind);
  const canIssue = status === undefined || canHaveCard(status);
  const noTemplate = templates.isSuccess && activeTemplates.length === 0;

  return (
    <Card>
      <CardHeader>
        <CardTitle className="flex items-center gap-2 text-lg">
          <CreditCardIcon className="size-5" aria-hidden />
          {t("title")}
        </CardTitle>
      </CardHeader>
      <CardContent className="flex flex-col gap-4" data-testid="idcard-panel">
        <p className="text-sm text-muted-foreground">{t("intro")}</p>
        {cards.isPending ? (
          <LoadingRows rows={1} />
        ) : cards.isError ? (
          <ErrorNotice message={errorMessage(cards.error, t("loadFailed"))} onRetry={() => void cards.refetch()} />
        ) : latest ? (
          <CardState card={latest} />
        ) : (
          <EmptyNotice>{t("none")}</EmptyNotice>
        )}

        {cards.isSuccess && canIssue ? (
          <>
            <div className="flex flex-col gap-2" data-testid="idcard-photo">
              <h3 className="text-sm font-semibold">{t("photoTitle")}</h3>
              <p className="text-sm text-muted-foreground">{t("photoHint")}</p>
              {!live && pendingPhoto ? (
                <MediaImage mediaId={pendingPhoto} variant="THUMB" alt={t("photoAlt", { name })} width={72} height={90} className="h-[90px] w-[72px] rounded-lg object-cover" />
              ) : null}
              <ImageUploader
                purpose="ID_PHOTO"
                context={{ type: "SCHOOL", id: school.id }}
                hasImage={live ? !!live.photoMediaId : pendingPhoto !== null}
                onUploaded={async (mediaId) => {
                  if (live) await photo.mutateAsync({ cardId: live.id, mediaId });
                  else setPendingPhoto(mediaId);
                }}
                onRemove={async () => {
                  if (live) await photo.mutateAsync({ cardId: live.id, mediaId: null });
                  else setPendingPhoto(null);
                }}
                labels={{ choose: t("photoChoose"), change: t("photoChange"), remove: t("photoRemove") }}
                disabled={photo.isPending}
              />
              {photo.isError ? (
                <p role="alert" className="text-sm font-medium text-destructive">
                  {errorMessage(photo.error, t("failed"))}
                </p>
              ) : null}
            </div>

            {live ? (
              <div className="flex flex-wrap gap-2">
                <Button onClick={() => setDialog("replace")} data-testid="idcard-replace">
                  <PrinterIcon className="size-4" aria-hidden />
                  {t("replace")}
                </Button>
                <Button variant="outline" className="text-destructive" onClick={() => setDialog("revoke")} data-testid="idcard-revoke">
                  {t("revoke")}
                </Button>
              </div>
            ) : noTemplate ? (
              <p className="rounded-xl bg-muted/60 p-3 text-sm text-muted-foreground" data-testid="idcard-no-template">
                {t("noTemplate")}{" "}
                <Link href={idCardsPath(school.slug)} className="font-semibold text-primary hover:underline">
                  {t("goTemplates")}
                </Link>
              </p>
            ) : (
              <div className="flex flex-wrap items-end gap-3">
                {activeTemplates.length > 1 ? (
                  <SelectField
                    className="min-w-56"
                    label={t("template")}
                    value={templateId || fallbackTemplate?.id || ""}
                    onChange={setTemplateId}
                    options={activeTemplates.map((tpl) => ({ value: tpl.id, label: tpl.name }))}
                  />
                ) : null}
                <Button disabled={issue.isPending || templates.isPending} onClick={() => issue.mutate()} data-testid="idcard-issue">
                  <PrinterIcon className="size-4" aria-hidden />
                  {t("issue")}
                </Button>
              </div>
            )}
          </>
        ) : null}
        {cards.isSuccess && !canIssue ? <p className="rounded-xl bg-muted/60 p-3 text-sm text-muted-foreground">{t("needsActive")}</p> : null}
        {issue.isError ? (
          <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
            {errorMessage(issue.error, t("failed"))}
          </p>
        ) : null}
      </CardContent>

      {dialog === "revoke" ? (
        <RevokeIdCardDialog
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
        <ReplaceIdCardDialog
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
      {issued ? <IssuedIdCardDialog issued={issued} name={name} backPath={backPath} onClose={() => setIssued(null)} /> : null}
    </Card>
  );
}

/** The newest card's state: number, valid until, printed, the end reason. Never a QR (the API does not send one). */
export function CardState({ card }: { card: IdCard }) {
  const t = useTranslations("school.idcards.card");
  const formatDate = useFormatDate();
  const formatInstant = useFormatInstant();
  return (
    <div className="flex gap-3 rounded-xl border px-3 py-2 text-sm" data-testid="idcard-state" data-state={card.state}>
      <MediaImage
        mediaId={card.photoMediaId}
        variant="THUMB"
        alt={t("photoAlt", { name: card.displayName })}
        width={56}
        height={70}
        className="h-[70px] w-[56px] shrink-0 rounded-lg object-cover"
        fallback={
          <span aria-hidden className="grid h-[70px] w-[56px] shrink-0 place-items-center rounded-lg bg-muted text-xs text-muted-foreground">
            {t("noPhoto")}
          </span>
        }
      />
      <div className="flex min-w-0 flex-1 flex-col gap-1">
        <div className="flex flex-wrap items-center gap-2">
          <Badge variant={card.state === "ACTIVE" ? "default" : card.state === "REVOKED" ? "destructive" : "outline"}>{t(`state.${card.state as "ACTIVE"}`)}</Badge>
          <span className="font-mono">{card.cardNo}</span>
          {card.studentNumber ? <span className="font-mono text-muted-foreground">{card.studentNumber}</span> : null}
        </div>
        <p className="text-muted-foreground">
          {t("issuedOn", { date: formatInstant(card.issuedAt) })}
          {card.validUntil ? ` · ${t("validUntil", { date: formatDate(card.validUntil) })}` : ""}
        </p>
        <p className="text-muted-foreground">{card.printedAt ? t("printedOn", { date: formatInstant(card.printedAt) }) : t("notPrinted")}</p>
        {card.state === "REVOKED" || card.state === "REPLACED" ? (
          <p className="text-muted-foreground">{card.revokedAt ? t("endedOn", { date: formatInstant(card.revokedAt), reason: isEndReason(card.revokedReason) ? t(`reason.${card.revokedReason}`) : "" }) : ""}</p>
        ) : null}
      </div>
    </div>
  );
}
