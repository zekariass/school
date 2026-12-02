"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { MessageSquareTextIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { FormDialog } from "@/components/school/form-dialog";
import { Textarea } from "@/components/ui/textarea";
import { errorMessage } from "@/lib/console/errors";
import { ak, reviewSubmission } from "@/lib/assignments/queries";
import type { ReviewAction, RosterEntry } from "@/lib/assignments/types";
import { MAX_FEEDBACK } from "@/lib/assignments/view";
import { cn } from "@/lib/utils";
import { AttemptBadge } from "./badges";
import { FilesView } from "./files-view";

const ACTIONS: readonly ReviewAction[] = ["RETURN", "REQUEST_RESUBMISSION"];

/**
 * A reviewing teacher reads one handed-in attempt (text and files, exactly as the API sent them), then returns it with
 * feedback or asks for another attempt. The API refuses a resubmission request when no attempts are left (the sentence is
 * shown and the feedback is kept); the feedback is plain text and stays in this dialog's memory only.
 */
export function ReviewDialog({ schoolId, assignmentId, entry, onClose }: { schoolId: string; assignmentId: string; entry: RosterEntry; onClose: () => void }) {
  const t = useTranslations("school.assignments.review");
  const queryClient = useQueryClient();
  const attempt = entry.latest;
  const [action, setAction] = useState<ReviewAction>("RETURN");
  const [feedback, setFeedback] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [tried, setTried] = useState(false);
  const tooLong = feedback.trim().length > MAX_FEEDBACK;

  const save = useMutation({
    gcTime: 0,
    mutationFn: () => reviewSubmission(schoolId, assignmentId, attempt!.id, action, feedback.trim() || undefined),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ak.all });
      toast.success(t(`done.${action}`));
      onClose();
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });

  if (!attempt) return null;

  function send() {
    setError(null);
    setTried(true);
    if (tooLong) return;
    save.mutate();
  }

  return (
    <FormDialog
      title={t("title", { name: entry.displayName ?? t("student") })}
      description={t("help")}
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
            <p className="max-h-64 overflow-y-auto rounded-xl border bg-muted/40 p-3 text-sm whitespace-pre-wrap" data-testid="assignment-review-text">
              {attempt.textContent}
            </p>
          </div>
        ) : null}
        <FilesView files={attempt.files} label={t("files")} />
        {!attempt.textContent && attempt.files.length === 0 ? <p className="text-sm text-muted-foreground">{t("nothing")}</p> : null}

        <div role="radiogroup" aria-label={t("decision")} className="flex flex-wrap gap-2">
          {ACTIONS.map((value) => (
            <button
              key={value}
              type="button"
              role="radio"
              aria-checked={action === value}
              onClick={() => setAction(value)}
              data-testid={`assignment-review-${value}`}
              className={cn("min-h-11 rounded-full border px-4 text-sm font-medium", action === value ? "border-primary bg-primary text-primary-foreground" : "hover:bg-accent")}
            >
              {t(`choice.${value}`)}
            </button>
          ))}
        </div>
        <p className="text-sm text-muted-foreground">{t(`choiceHelp.${action}`)}</p>
        <FormField label={t("feedback")} hint={t("feedbackHint")} error={tried && tooLong ? t("tooLong", { max: MAX_FEEDBACK }) : null}>
          {(props) => <Textarea {...props} rows={5} value={feedback} onChange={(e) => setFeedback(e.target.value)} data-testid="assignment-feedback" />}
        </FormField>
      </div>
    </FormDialog>
  );
}
