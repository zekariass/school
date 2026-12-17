"use client";

import { SendIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { FormDialog } from "@/components/school/form-dialog";
import { ChoiceSelect } from "@/components/tutor-directory/choice-select";
import { useProblemText } from "@/components/tutors/shared";
import { Textarea } from "@/components/ui/textarea";
import { useRouter } from "@/i18n/navigation";
import type { DirectoryProfile } from "@/lib/tutor-directory/types";
import type { InquiryCapabilities, InquirerRole } from "@/lib/tutor-inquiries/types";
import { INQUIRER_ROLES } from "@/lib/tutor-inquiries/types";
import { ageBandsFor, charsLeft, checkStart, newStartDraft, subjectChoices, withRole, type StartDraft, type StartProblem } from "@/lib/tutor-inquiries/view";
import { cn } from "@/lib/utils";
import { NoticeCard } from "./notice-card";
import { useStartInquiry } from "./use-inquiries";

/**
 * The first message to a tutor, from the tutor's public profile. The family notice comes from the API and is shown first; its
 * version goes with the request (the acceptance the API records). The form asks only whether the adult asks for a child or for
 * themself, the age band and a subject of the tutor's own list: never a name. The API's limits (first message length, links,
 * daily and weekly caps, who may write) are shown in its own words. What is typed lives in this component's state only.
 */
export function StartInquiryDialog({
  tutorId,
  profile,
  capabilities,
  onClose,
}: {
  tutorId: string;
  profile: Pick<DirectoryProfile, "subjects">;
  capabilities: InquiryCapabilities;
  onClose: () => void;
}) {
  const t = useTranslations("tutorInquiries.start");
  const router = useRouter();
  const problemText = useProblemText();
  const start = useStartInquiry();
  const [draft, setDraft] = useState<StartDraft>(() => newStartDraft());
  const [problem, setProblem] = useState<StartProblem | null>(null);
  const notice = capabilities.familyNotice;
  const max = capabilities.firstMessageMaxChars;
  const bands = ageBandsFor(draft.role, capabilities.ageBands);
  const subjects = subjectChoices(profile);
  const left = charsLeft(draft.body, max);

  function submit() {
    const check = checkStart(draft, tutorId, capabilities);
    if (!check.ok) {
      setProblem(check.problem);
      return;
    }
    setProblem(null);
    // The id is kept in state before the request goes out: a retry after a failed or lost answer is the same request.
    setDraft(check.draft);
    start.mutate(check.request, {
      onSuccess: (view) => {
        // Only an id goes into the address; the words are forgotten with this dialog.
        router.push(`/tutor-inquiries/${view.summary.id}`);
        onClose();
      },
    });
  }

  return (
    <FormDialog
      title={t("title")}
      description={t("description")}
      icon={SendIcon}
      submitLabel={t("submit")}
      pending={start.isPending}
      error={start.isError ? problemText(start.error, t("failed")) : null}
      onClose={onClose}
      onSubmit={submit}
      className="sm:max-w-xl"
    >
      {notice ? (
        <>
          <NoticeCard title={notice.title} content={notice.content} versionLabel={notice.versionLabel} lang={notice.languageCode} scroll testId="start-notice" />
          <label className="flex min-h-11 cursor-pointer items-start gap-3 rounded-xl border px-3 py-2.5" data-testid="start-notice-seen-label">
            <input
              type="checkbox"
              checked={draft.noticeSeenVersionId === notice.versionId}
              onChange={(event) => setDraft({ ...draft, noticeSeenVersionId: event.target.checked ? notice.versionId : null })}
              className="mt-0.5 size-5 shrink-0 accent-primary"
              data-testid="start-notice-seen"
              aria-describedby={problem === "noticeUnseen" ? "start-notice-problem" : undefined}
            />
            <span className="text-sm">{t("noticeSeen")}</span>
          </label>
          {problem === "noticeUnseen" ? (
            <p id="start-notice-problem" role="alert" className="text-sm font-medium text-destructive">
              {t("problems.noticeUnseen")}
            </p>
          ) : null}
        </>
      ) : (
        <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive" data-testid="start-no-notice">
          {t("problems.noNotice")}
        </p>
      )}

      <fieldset className="flex flex-col gap-2" data-testid="start-role">
        <legend className="mb-1 text-sm font-medium">{t("roleLabel")}</legend>
        {INQUIRER_ROLES.map((role: InquirerRole) => (
          <label key={role} className={cn("flex min-h-11 cursor-pointer items-center gap-3 rounded-xl border px-3", draft.role === role && "border-primary bg-primary/5")}>
            <input
              type="radio"
              name="start-role"
              value={role}
              checked={draft.role === role}
              onChange={() => setDraft(withRole(draft, role, capabilities.ageBands))}
              className="size-4 accent-primary"
              data-testid={`start-role-${role}`}
            />
            <span>{t(`role.${role}`)}</span>
          </label>
        ))}
        <p className="text-sm text-muted-foreground">{t("roleHint")}</p>
      </fieldset>

      {draft.role === "LEARNER" ? (
        <p className="text-sm" data-testid="start-age-fixed">
          <span className="font-medium">{t("ageBandLabel")}: </span>
          {bands[0] ? t(`ageBand.${bands[0]}`) : ""}
        </p>
      ) : (
        <FormField label={t("ageBandLabel")} error={problem === "ageBand" ? t("problems.ageBand") : null} hint={t("ageBandHint")}>
          {(field) => (
            <ChoiceSelect
              {...field}
              value={draft.ageBand}
              onChange={(value) => setDraft({ ...draft, ageBand: bands.find((band) => band === value) ?? "" })}
              noneLabel={t("ageBandNone")}
              options={bands.map((band) => ({ value: band, label: t(`ageBand.${band}`) }))}
            />
          )}
        </FormField>
      )}

      {subjects.length > 0 ? (
        <FormField label={t("subjectLabel")} hint={t("subjectHint")}>
          {(field) => (
            <ChoiceSelect
              {...field}
              value={draft.subject}
              onChange={(subject) => setDraft({ ...draft, subject })}
              noneLabel={t("subjectNone")}
              options={subjects.map((name) => ({ value: name, label: name }))}
            />
          )}
        </FormField>
      ) : null}

      <FormField
        label={t("messageLabel")}
        hint={left < 0 ? undefined : t("messageHint")}
        error={problem === "empty" ? t("problems.empty") : problem === "tooLong" || left < 0 ? t("problems.tooLong", { max }) : null}
      >
        {(field) => (
          <>
            <Textarea
              {...field}
              rows={5}
              value={draft.body}
              onChange={(event) => setDraft({ ...draft, body: event.target.value })}
              className="[field-sizing:fixed] [overflow-wrap:anywhere]"
              dir="auto"
              data-testid="start-body"
            />
            <p className={cn("text-end text-xs", left < 0 ? "font-medium text-destructive" : "text-muted-foreground")} data-testid="start-counter">
              {t("counter", { count: Math.max(left, 0), max })}
            </p>
          </>
        )}
      </FormField>
    </FormDialog>
  );
}
