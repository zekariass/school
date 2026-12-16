"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { FileCheckIcon, Loader2Icon, ShieldCheckIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useFormatDate } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { ImageUploader } from "@/components/media/image-uploader";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { errorMessage } from "@/lib/console/errors";
import { TUTOR_GC_MS, attachDocument, detachDocument, fetchVerification, submitVerification, tk } from "@/lib/tutors/queries";
import type { TutorRequirement, TutorVerification } from "@/lib/tutors/types";
import { documentState, documentTone, missingMandatory, verificationStage } from "@/lib/tutors/view";
import { InlineProblem, ReasonLine, ToneBadge, useRefreshProfile, useTutorMutation } from "./shared";

/**
 * The tutor's verification: the requirements of the country as the API returns them, one document per requirement
 * (a VERIFICATION_DOC upload of the tutor's own account), and the request's state. The tutor never sees a reviewer's
 * note, only a status and a reason code. A file is never shown back here: only a reviewer opens a document.
 */
export function VerificationTab({ userId }: { userId: string }) {
  const t = useTranslations("tutors");
  const verification = useQuery({ queryKey: tk.verification, queryFn: fetchVerification, gcTime: TUTOR_GC_MS, retry: false });

  if (verification.isError) {
    return <ErrorNotice message={errorMessage(verification.error, t("loadFailed"))} onRetry={() => void verification.refetch()} />;
  }
  if (!verification.data) return <LoadingRows rows={3} />;
  return <VerificationPanel view={verification.data} userId={userId} />;
}

export function VerificationPanel({ view, userId }: { view: TutorVerification; userId: string }) {
  const t = useTranslations("tutors");
  const queryClient = useQueryClient();
  const refreshProfile = useRefreshProfile();
  const stage = verificationStage(view);
  const requirements = view.requirements ?? [];
  const missing = missingMandatory(requirements);

  const put = (next: TutorVerification) => queryClient.setQueryData(tk.verification, next);
  const submit = useTutorMutation(async () => submitVerification(), async (next) => {
    put(next);
    await refreshProfile();
  });

  return (
    <Card>
      <CardHeader>
        <CardTitle>{t("verification.title")}</CardTitle>
        <CardDescription>{t("verification.hint")}</CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <div className="flex flex-col gap-1 rounded-2xl bg-accent/50 p-4" role="status" data-testid="tutor-stage" data-stage={stage}>
          <p className="flex items-center gap-2 font-semibold">
            <ShieldCheckIcon className="size-5 text-primary" aria-hidden />
            {t(`verification.stage.${stage}`)}
          </p>
          {stage === "needsInfo" || stage === "rejected" ? <ReasonLine code={view.reasonCode} /> : null}
        </div>

        {requirements.length === 0 ? (
          <EmptyNotice icon={FileCheckIcon}>{t("verification.noRequirements")}</EmptyNotice>
        ) : (
          <ul className="flex flex-col gap-3" data-testid="tutor-requirements">
            {requirements.map((requirement) => (
              <RequirementRow key={requirement.code} requirement={requirement} editable={!!view.canEditDocuments} userId={userId} onChanged={put} />
            ))}
          </ul>
        )}

        {!view.canEditDocuments && stage === "waiting" ? <p className="text-sm text-muted-foreground">{t("verification.locked")}</p> : null}
        {view.canEditDocuments && missing.length > 0 ? (
          <p className="text-sm text-muted-foreground" data-testid="tutor-missing">
            {t("verification.missingHint", { names: missing.map((r) => r.name).join(", ") })}
          </p>
        ) : null}
        {submit.isError ? <InlineProblem error={submit.error} fallback={t("saveFailed")} /> : null}
        {view.canSubmit ? (
          <div className="flex flex-col gap-2">
            <p className="text-sm text-muted-foreground">{t("verification.submitHint")}</p>
            <div>
              <Button type="button" onClick={() => submit.mutate()} disabled={submit.isPending} data-testid="tutor-submit-verification">
                {submit.isPending ? <Loader2Icon className="size-4 animate-spin" aria-hidden /> : null}
                {t("verification.submit")}
              </Button>
            </div>
          </div>
        ) : null}
      </CardContent>
    </Card>
  );
}

function RequirementRow({
  requirement,
  editable,
  userId,
  onChanged,
}: {
  requirement: TutorRequirement;
  editable: boolean;
  userId: string;
  onChanged: (view: TutorVerification) => void;
}) {
  const t = useTranslations("tutors");
  const formatDate = useFormatDate();
  const state = documentState(requirement);
  const code = requirement.code ?? "";
  const expiresOn = requirement.document?.expiresOn;
  const attach = useTutorMutation(async (mediaId: string) => attachDocument(code, mediaId), onChanged);
  const detach = useTutorMutation(async () => detachDocument(code), onChanged);

  return (
    <li className="flex flex-col gap-3 rounded-2xl border p-4" data-testid="tutor-requirement" data-state={state}>
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div className="min-w-0">
          <p className="font-semibold">{requirement.name}</p>
          <p className="text-sm text-muted-foreground">
            {[
              requirement.mandatory ? t("verification.mandatory") : t("verification.optional"),
              requirement.requiredForMinors ? t("verification.minorsRequired") : undefined,
              requirement.validityMonths ? t("verification.validity", { months: requirement.validityMonths }) : undefined,
            ]
              .filter(Boolean)
              .join(" · ")}
          </p>
        </div>
        <ToneBadge tone={documentTone(state)}>{t(`verification.document.${state}`)}</ToneBadge>
      </div>
      {state === "rejected" ? <ReasonLine code={requirement.document?.reasonCode} /> : null}
      {expiresOn && (state === "accepted" || state === "expired") ? (
        <p className="text-sm text-muted-foreground" data-testid="tutor-document-expiry">
          {state === "expired" ? t("verification.expiredOn", { date: formatDate(expiresOn) }) : t("verification.expiresOn", { date: formatDate(expiresOn) })}
        </p>
      ) : null}
      {state === "expired" ? <p className="text-sm font-medium text-destructive">{t("verification.expiredHint")}</p> : null}
      {state === "rejected" && requirement.document?.reasonCode === "EXPIRED" ? <p className="text-sm text-muted-foreground">{t("verification.expiredHint")}</p> : null}
      {state !== "missing" ? (
        <p className="flex items-center gap-2 text-sm text-muted-foreground">
          <FileCheckIcon className="size-4" aria-hidden />
          {t("verification.attached")}
        </p>
      ) : null}
      {editable && requirement.requiresDocument ? (
        <ImageUploader
          purpose="VERIFICATION_DOC"
          context={{ type: "USER", id: userId }}
          hasImage={state !== "missing"}
          labels={{
            choose: t("verification.choose"),
            change: state === "expired" || requirement.document?.reasonCode === "EXPIRED" ? t("verification.renew") : t("verification.replace"),
            remove: t("verification.remove"),
          }}
          onUploaded={async (mediaId) => {
            await attach.mutateAsync(mediaId);
          }}
          onRemove={state === "missing" ? undefined : async () => {
            await detach.mutateAsync();
          }}
        />
      ) : null}
    </li>
  );
}
