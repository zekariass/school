"use client";

import { AwardIcon, FileCheckIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice } from "@/components/console/states";
import { FormField } from "@/components/console/form-field";
import { ImageUploader } from "@/components/media/image-uploader";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { FormDialog } from "@/components/school/form-dialog";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { fieldErrors } from "@/lib/console/errors";
import { addQualification, deleteQualification, updateQualification } from "@/lib/tutors/queries";
import { QUALIFICATION_TYPES, type QualificationType, type TutorProfile, type TutorQualification } from "@/lib/tutors/types";
import {
  EMPTY_QUALIFICATION,
  knownOr,
  qualificationCreateBody,
  qualificationDraftOf,
  qualificationProblems,
  qualificationTone,
  qualificationUpdateBody,
  isEmptyPatch,
  type QualificationDraft,
} from "@/lib/tutors/view";
import { ReasonLine, ToneBadge, useApplyProfile, useProblemText, useRefreshProfile, useTutorMutation } from "./shared";

/** The qualifications of a tutor: add, change, remove. The reviewer's decision is shown as a status and a reason code. */
export function QualificationsTab({ profile, userId }: { profile: TutorProfile; userId: string }) {
  const t = useTranslations("tutors");
  const [dialog, setDialog] = useState<{ mode: "add" } | { mode: "edit"; item: TutorQualification } | null>(null);
  const [removing, setRemoving] = useState<TutorQualification | null>(null);
  const refresh = useRefreshProfile();
  const problemText = useProblemText();
  const items = profile.qualifications ?? [];

  const remove = useTutorMutation(
    async (id: string) => {
      await deleteQualification(id);
    },
    async () => {
      setRemoving(null);
      await refresh();
    },
  );

  return (
    <Card>
      <CardHeader>
        <CardTitle>{t("qualifications.title")}</CardTitle>
        <CardDescription>{t("qualifications.hint")}</CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {items.length === 0 ? (
          <EmptyNotice icon={AwardIcon}>{t("qualifications.empty")}</EmptyNotice>
        ) : (
          <ul className="flex flex-col gap-3" data-testid="tutor-qualifications">
            {items.map((q) => (
              <li key={q.id} className="flex flex-col gap-2 rounded-2xl border p-4" data-testid="tutor-qualification">
                <div className="flex flex-wrap items-start justify-between gap-2">
                  <div className="min-w-0">
                    <p className="font-semibold">{q.title}</p>
                    <p className="text-sm text-muted-foreground">
                      {t(`qualificationType.${knownOr(q.type, QUALIFICATION_TYPES, "CERTIFICATE")}`)}
                      {q.institution ? ` · ${q.institution}` : ""}
                      {q.yearAwarded ? ` · ${t("qualifications.year", { year: q.yearAwarded })}` : ""}
                    </p>
                  </div>
                  <ToneBadge tone={qualificationTone(q.status)}>{t(`status.qualification.${q.status ?? "PENDING"}`)}</ToneBadge>
                </div>
                <p className="flex items-center gap-2 text-sm text-muted-foreground">
                  <FileCheckIcon className="size-4" aria-hidden />
                  {q.documentMediaId ? t("qualifications.withDocument") : t("qualifications.noDocument")}
                </p>
                {q.status === "REJECTED" ? <ReasonLine code={q.reasonCode} /> : null}
                <div className="flex flex-wrap gap-2">
                  <Button type="button" variant="outline" size="sm" onClick={() => setDialog({ mode: "edit", item: q })}>
                    {t("qualifications.edit")}
                  </Button>
                  <Button type="button" variant="ghost" size="sm" onClick={() => setRemoving(q)}>
                    {t("qualifications.delete")}
                  </Button>
                </div>
              </li>
            ))}
          </ul>
        )}
        <div>
          <Button type="button" onClick={() => setDialog({ mode: "add" })}>
            {t("qualifications.add")}
          </Button>
        </div>
      </CardContent>
      {dialog ? (
        <QualificationDialog
          // A fresh dialog (and fresh state) for each qualification.
          key={dialog.mode === "edit" ? dialog.item.id : "add"}
          userId={userId}
          item={dialog.mode === "edit" ? dialog.item : null}
          onClose={() => setDialog(null)}
        />
      ) : null}
      {removing ? (
        <ConfirmDialog
          title={t("qualifications.deleteTitle")}
          description={t("qualifications.deleteBody")}
          confirmLabel={t("qualifications.deleteConfirm")}
          pending={remove.isPending}
          error={remove.isError ? problemText(remove.error, t("saveFailed")) : null}
          onConfirm={() => removing.id && remove.mutate(removing.id)}
          onClose={() => setRemoving(null)}
        />
      ) : null}
    </Card>
  );
}

function QualificationDialog({ userId, item, onClose }: { userId: string; item: TutorQualification | null; onClose: () => void }) {
  const t = useTranslations("tutors");
  const apply = useApplyProfile();
  const problemText = useProblemText();
  const saved = item ? qualificationDraftOf(item) : EMPTY_QUALIFICATION;
  const [draft, setDraft] = useState<QualificationDraft>(saved);
  const [showErrors, setShowErrors] = useState(false);
  const problems = qualificationProblems(draft);

  const save = useTutorMutation(
    async (_: void, key) => {
      if (item?.id) return updateQualification(item.id, qualificationUpdateBody(draft, saved));
      return addQualification(qualificationCreateBody(draft), key);
    },
    async (profile) => {
      await apply(profile);
      onClose();
    },
  );
  const server = save.isError ? fieldErrors(save.error) : {};

  function submit() {
    setShowErrors(true);
    if (Object.keys(problems).length > 0) return;
    if (item && isEmptyPatch(qualificationUpdateBody(draft, saved))) {
      onClose();
      return;
    }
    save.mutate();
  }

  return (
    <FormDialog
      icon={AwardIcon}
      title={item ? t("qualifications.dialogEdit") : t("qualifications.dialogAdd")}
      description={t("qualifications.dialogHint")}
      submitLabel={item ? undefined : t("qualifications.submitAdd")}
      pending={save.isPending}
      error={save.isError ? problemText(save.error, t("saveFailed")) : null}
      onSubmit={submit}
      onClose={onClose}
    >
      <FormField label={t("qualifications.type")} error={showErrors && problems.type ? t(`qualificationProblem.${problems.type}`) : (server.type ?? null)}>
        {(props) => (
          <Select value={draft.type} onValueChange={(value) => setDraft({ ...draft, type: value as QualificationType })}>
            <SelectTrigger {...props} className="w-full">
              <SelectValue placeholder={t("qualifications.typeChoose")} />
            </SelectTrigger>
            <SelectContent>
              {QUALIFICATION_TYPES.map((type) => (
                <SelectItem key={type} value={type}>
                  {t(`qualificationType.${type}`)}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        )}
      </FormField>
      <FormField label={t("qualifications.name")} error={showErrors && problems.title ? t(`qualificationProblem.${problems.title}`) : (server.title ?? null)}>
        {(props) => <Input {...props} value={draft.title} onChange={(e) => setDraft({ ...draft, title: e.target.value })} />}
      </FormField>
      <FormField label={t("qualifications.institution")} error={showErrors && problems.institution ? t(`qualificationProblem.${problems.institution}`) : (server.institution ?? null)}>
        {(props) => <Input {...props} value={draft.institution} onChange={(e) => setDraft({ ...draft, institution: e.target.value })} />}
      </FormField>
      <FormField label={t("qualifications.yearAwarded")} error={showErrors && problems.year ? t(`qualificationProblem.${problems.year}`) : (server.yearAwarded ?? null)}>
        {(props) => <Input {...props} inputMode="numeric" className="max-w-40" value={draft.year} onChange={(e) => setDraft({ ...draft, year: e.target.value })} />}
      </FormField>
      <div className="flex flex-col gap-2">
        <p className="text-sm font-medium">{t("qualifications.file")}</p>
        <ImageUploader
          purpose="VERIFICATION_DOC"
          context={{ type: "USER", id: userId }}
          hasImage={!!draft.documentMediaId}
          labels={{ choose: t("qualifications.chooseFile"), change: t("qualifications.changeFile"), remove: t("qualifications.removeFile") }}
          onUploaded={async (mediaId) => setDraft((d) => ({ ...d, documentMediaId: mediaId }))}
          onRemove={async () => setDraft((d) => ({ ...d, documentMediaId: "" }))}
        />
        {draft.documentMediaId && draft.documentMediaId !== saved.documentMediaId ? (
          <p role="status" className="text-sm text-muted-foreground">
            {t("qualifications.fileReady")}
          </p>
        ) : null}
      </div>
    </FormDialog>
  );
}
