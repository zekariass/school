"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { ClipboardCheckIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { Textarea } from "@/components/ui/textarea";
import { errorMessage } from "@/lib/console/errors";
import { buildReviewBody, DECISIONS, MAX_NOTE, noteProblem } from "@/lib/portfolio/actions";
import { pfk, reviewCollection, type PortfolioCollection, type PortfolioDecision, type PortfolioVisibility } from "@/lib/portfolio/queries";
import { reviewVisibilityChoices } from "@/lib/portfolio/view";
import { cn } from "@/lib/utils";

/**
 * A reviewing teacher's decision on a submitted collection: approve (optionally for a narrower audience), ask for changes
 * or reject, the last two with a note the student reads. Approving a collection never approves or shares the work inside:
 * each piece keeps its own review and audience, so the dialog says so.
 */
export function CollectionReviewDialog({ schoolId, collection, onClose }: { schoolId: string; collection: PortfolioCollection; onClose: () => void }) {
  const t = useTranslations("school.portfolio.collections.review");
  const tr = useTranslations("school.portfolio.review");
  const tp = useTranslations("school.portfolio.problems");
  const tv = useTranslations("school.portfolio.visibility");
  const queryClient = useQueryClient();
  const [decision, setDecision] = useState<PortfolioDecision>("APPROVE");
  const [note, setNote] = useState("");
  const [visibility, setVisibility] = useState<PortfolioVisibility>(collection.visibility);
  const [error, setError] = useState<string | null>(null);
  const [tried, setTried] = useState(false);
  const choices = reviewVisibilityChoices(collection.visibility);
  const problem = noteProblem(decision, note);

  const save = useMutation({
    gcTime: 0,
    mutationFn: () => reviewCollection(schoolId, collection.id, buildReviewBody(collection, decision, note, visibility)),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: pfk.all });
      toast.success(tr(`done.${decision}`));
      onClose();
    },
    onError: (caught) => setError(errorMessage(caught, tr("failed"))),
  });

  return (
    <FormDialog
      title={t("title")}
      description={t("help")}
      icon={ClipboardCheckIcon}
      submitLabel={tr(`send.${decision}`)}
      pending={save.isPending}
      error={error}
      onSubmit={() => {
        setError(null);
        setTried(true);
        if (!problem) save.mutate();
      }}
      onClose={onClose}
      className="sm:max-w-lg"
    >
      <div className="flex flex-col gap-4" data-testid="portfolio-collection-review">
        <fieldset className="flex flex-col gap-2">
          <legend className="mb-1 text-sm font-medium">{tr("decision")}</legend>
          {DECISIONS.map((value) => (
            <label key={value} className={cn("flex min-h-12 cursor-pointer items-start gap-3 rounded-xl border p-3 text-sm", decision === value ? "border-primary bg-primary/5" : "hover:bg-accent/50")}>
              <input
                type="radio"
                name="portfolio-collection-decision"
                className="mt-0.5 size-5 shrink-0 accent-primary"
                checked={decision === value}
                onChange={() => setDecision(value)}
                data-testid={`portfolio-decision-${value}`}
              />
              <span>
                <span className="block font-medium">{tr(`decisions.${value}`)}</span>
                <span className="text-muted-foreground">{t(`decisionHelp.${value}`)}</span>
              </span>
            </label>
          ))}
        </fieldset>
        {decision === "APPROVE" && choices.length > 1 ? (
          <SelectField
            label={tr("audience")}
            value={visibility}
            onChange={(value) => setVisibility(value as PortfolioVisibility)}
            options={choices.map((v) => ({ value: v, label: tv(v) }))}
            hint={tr("audienceHelp")}
            disabled={save.isPending}
          />
        ) : null}
        <FormField
          label={decision === "APPROVE" ? tr("noteOptional") : tr("note")}
          hint={tr("noteHelp", { count: note.length, max: MAX_NOTE })}
          error={tried && problem ? tp(`note.${problem}`) : null}
        >
          {(props) => <Textarea {...props} rows={3} value={note} maxLength={MAX_NOTE} onChange={(event) => setNote(event.target.value)} disabled={save.isPending} />}
        </FormField>
      </div>
    </FormDialog>
  );
}
