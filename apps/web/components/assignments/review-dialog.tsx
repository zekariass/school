"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { MessageSquareTextIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { useFormatInstant } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { FormDialog } from "@/components/school/form-dialog";
import { Textarea } from "@/components/ui/textarea";
import { errorMessage } from "@/lib/console/errors";
import { ak, reviewSubmission } from "@/lib/assignments/queries";
import type { ReviewAction, Submission } from "@/lib/assignments/types";
import { MAX_FEEDBACK } from "@/lib/assignments/view";
import { cn } from "@/lib/utils";
import { AttemptBadge } from "./badges";
import { Contributions } from "./contributions";
import { FilesView } from "./files-view";
import { ChipCheck } from "@/components/ui/chip";

const ACTIONS: readonly ReviewAction[] = ["RETURN", "REQUEST_RESUBMISSION"];

/**
 * A reviewing teacher reads one handed-in attempt (text and files, exactly as the API sent them), then returns it with
 * feedback or asks for another attempt. A group's shared hand-in is one attempt with one feedback for the whole group, and
 * shows who contributed. The API refuses a resubmission request when no attempts are left (the sentence is shown and the
 * feedback is kept); the feedback is plain text and stays in this dialog's memory only.
 */
export function ReviewDialog({
  schoolId,
  assignmentId,
  name,
  attempt,
  timeZone,
  onClose,
}: {
  schoolId: string;
  assignmentId: string;
  /** The student's name, or the group's label. */
  name?: string;
  attempt: Submission;
  timeZone: string;
  onClose: () => void;
}) {
  const t = useTranslations("school.assignments.review");
  const format = useFormatInstant(timeZone);
  const queryClient = useQueryClient();
  const [action, setAction] = useState<ReviewAction>("RETURN");
  const [feedback, setFeedback] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [tried, setTried] = useState(false);
  const tooLong = feedback.trim().length > MAX_FEEDBACK;
  const group = !!attempt.groupId;

  const save = useMutation({
    gcTime: 0,
    mutationFn: () => reviewSubmission(schoolId, assignmentId, attempt.id, action, feedback.trim() || undefined),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ak.all });
      toast.success(t(`done.${action}`));
      onClose();
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });

  function send() {
    setError(null);
    setTried(true);
    if (tooLong) return;
    save.mutate();
  }

  return (
    <FormDialog
      title={t("title", { name: name ?? t("student") })}
      description={group ? t("helpGroup") : t("help")}
      icon={MessageSquareTextIcon}
      submitLabel={t(`submit.${action}`)}
      pending={save.isPending}
      error={error}
      onSubmit={send}
      onClose={onClose}
      className="sm:max-w-2xl"
    >
      <div className="flex flex-col gap-4" data-testid="assignment-review">
        <div className="flex flex-wrap items-center gap-2">
          <AttemptBadge latest={attempt} />
          <span className="text-sm text-muted-foreground">{t("attempt", { number: attempt.attemptNumber ?? 1 })}</span>
        </div>
        {attempt.textContent ? (
          <div className="flex flex-col gap-1">
            <p className="text-sm font-medium">{t("work")}</p>
            <p className="max-h-64 overflow-y-auto rounded-lg border bg-muted/40 p-3 text-sm whitespace-pre-wrap" data-testid="assignment-review-text">
              {attempt.textContent}
            </p>
          </div>
        ) : null}
        <FilesView files={attempt.files} label={t("files")} />
        {!attempt.textContent && attempt.files.length === 0 ? <p className="text-sm text-muted-foreground">{t("nothing")}</p> : null}
        <Contributions items={attempt.contributions} format={format} />

        <div role="radiogroup" aria-label={t("decision")} className="flex flex-wrap gap-2">
          {ACTIONS.map((value) => (
            <button
              key={value}
              type="button"
              role="radio"
              aria-checked={action === value}
              onClick={() => setAction(value)}
              data-testid={`assignment-review-${value}`}
              className={cn("inline-flex min-h-11 items-center justify-center gap-2 rounded-md border-[1.5px] px-4 text-sm font-medium", action === value ? "border-2 border-primary bg-primary-soft text-brand" : "border-input bg-raised hover:bg-pressed")}
            >
              <ChipCheck selected={action === value} />
              {t(`choice.${value}`)}
            </button>
          ))}
        </div>
        <p className="text-sm text-muted-foreground">{t(group ? `choiceHelpGroup.${action}` : `choiceHelp.${action}`)}</p>
        <FormField label={t("feedback")} hint={group ? t("feedbackHintGroup") : t("feedbackHint")} error={tried && tooLong ? t("tooLong", { max: MAX_FEEDBACK }) : null}>
          {(props) => <Textarea {...props} rows={5} value={feedback} onChange={(e) => setFeedback(e.target.value)} data-testid="assignment-feedback" />}
        </FormField>
      </div>
    </FormDialog>
  );
}
