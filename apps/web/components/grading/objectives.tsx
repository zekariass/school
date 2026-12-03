"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { PlusIcon, TargetIcon, XIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { FormDialog } from "@/components/school/form-dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { errorMessage } from "@/lib/console/errors";
import { gk, GRADING_GC_MS, replaceObjectives, searchObjectives } from "@/lib/grading/queries";
import type { Objective, ObjectiveTag } from "@/lib/grading/types";
import { localizedText } from "@/lib/grading/view";
import { useDebounced } from "@/lib/school/use-debounced";
import { useAssessmentObjectives } from "./use-grading";

const MIN_QUERY = 2;
const MAX_TAGS = 50;

/** What an objective is called on screen: its code when it has one, then its description in the viewer's language. */
function ObjectiveLine({ objective, locale }: { objective: Objective; locale: string }) {
  return (
    <span className="min-w-0 flex-1 text-sm">
      {objective.code ? <span className="me-2 font-mono text-xs font-semibold">{objective.code}</span> : null}
      {localizedText(objective.description, locale)}
    </span>
  );
}

/**
 * The learning objectives an assessment is tagged with. The list is empty (and so the section is shown only to someone who may
 * edit) while the school's curriculum feature is off; a tag cannot change once the results are published (the API's 409 is shown).
 */
export function AssessmentObjectives({ schoolId, classId, assessmentId, canEdit }: { schoolId: string; classId: string; assessmentId: string; canEdit: boolean }) {
  const t = useTranslations("school.grading.objectives");
  const locale = useLocale();
  const [editing, setEditing] = useState(false);
  const tags = useAssessmentObjectives(schoolId, classId, assessmentId);
  if (tags.isPending || tags.isError) return null;
  if (tags.data.length === 0 && !canEdit) return null;
  return (
    <section aria-labelledby="assessment-objectives-title" className="flex flex-col gap-2" data-testid="assessment-objectives">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 id="assessment-objectives-title" className="text-base font-bold">
          {t("title")}
        </h3>
        {canEdit ? (
          <Button type="button" variant="outline" size="sm" onClick={() => setEditing(true)} data-testid="assessment-objectives-edit">
            <TargetIcon aria-hidden />
            {t("edit")}
          </Button>
        ) : null}
      </div>
      {tags.data.length === 0 ? (
        <p className="text-sm text-muted-foreground">{t("none")}</p>
      ) : (
        <ul className="flex flex-col gap-1.5">
          {tags.data.map((tag) => (
            <li key={tag.objective.id} className="flex items-start gap-2 rounded-xl border p-2.5">
              <ObjectiveLine objective={tag.objective} locale={locale} />
            </li>
          ))}
        </ul>
      )}
      {editing ? <ObjectivesDialog schoolId={schoolId} classId={classId} assessmentId={assessmentId} current={tags.data} onClose={() => setEditing(false)} /> : null}
    </section>
  );
}

/** Tag the assessment: search the curriculum the school may use (2 characters at least), add or remove, then save the whole list. */
function ObjectivesDialog({
  schoolId,
  classId,
  assessmentId,
  current,
  onClose,
}: {
  schoolId: string;
  classId: string;
  assessmentId: string;
  current: readonly ObjectiveTag[];
  onClose: () => void;
}) {
  const t = useTranslations("school.grading.objectives");
  const locale = useLocale();
  const queryClient = useQueryClient();
  const [chosen, setChosen] = useState<Objective[]>(() => current.map((tag) => tag.objective));
  const [text, setText] = useState("");
  const [error, setError] = useState<string | null>(null);
  const q = useDebounced(text.trim());
  const search = useQuery({
    queryKey: gk.objectiveSearch(schoolId, q),
    queryFn: () => searchObjectives(schoolId, q),
    enabled: q.length >= MIN_QUERY,
    staleTime: 60_000,
    gcTime: GRADING_GC_MS,
    retry: false,
  });
  const chosenIds = new Set(chosen.map((o) => o.id));

  const save = useMutation({
    gcTime: 0,
    mutationFn: () => replaceObjectives(schoolId, classId, assessmentId, chosen.map((o) => o.id)),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: gk.objectives(schoolId, classId, assessmentId) });
      toast.success(t("saved"));
      onClose();
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });

  return (
    <FormDialog
      title={t("dialogTitle")}
      description={t("dialogHelp")}
      icon={TargetIcon}
      pending={save.isPending}
      error={error}
      onSubmit={() => {
        setError(null);
        save.mutate();
      }}
      onClose={onClose}
      className="sm:max-w-xl"
    >
      <div className="flex flex-col gap-4" data-testid="assessment-objectives-dialog">
        <div className="flex flex-col gap-1.5">
          <p className="text-sm font-medium">{t("chosen", { count: chosen.length, max: MAX_TAGS })}</p>
          {chosen.length === 0 ? (
            <p className="text-sm text-muted-foreground">{t("none")}</p>
          ) : (
            <ul className="flex flex-col gap-1.5">
              {chosen.map((objective) => (
                <li key={objective.id} className="flex items-start gap-2 rounded-xl border p-2.5">
                  <ObjectiveLine objective={objective} locale={locale} />
                  <Button type="button" variant="ghost" size="icon-sm" aria-label={t("remove")} onClick={() => setChosen(chosen.filter((o) => o.id !== objective.id))}>
                    <XIcon aria-hidden />
                  </Button>
                </li>
              ))}
            </ul>
          )}
        </div>
        <FormField label={t("search")} hint={t("searchHint", { min: MIN_QUERY })}>
          {(props) => <Input {...props} value={text} onChange={(e) => setText(e.target.value)} data-testid="assessment-objective-search" />}
        </FormField>
        {q.length >= MIN_QUERY ? (
          search.isPending ? (
            <p role="status" className="text-sm text-muted-foreground">
              {t("searching")}
            </p>
          ) : search.isError ? (
            <p role="alert" className="text-sm font-medium text-destructive">
              {errorMessage(search.error, t("searchFailed"))}
            </p>
          ) : search.data.items.length === 0 ? (
            <p role="status" className="text-sm text-muted-foreground">
              {t("noResults")}
            </p>
          ) : (
            <ul className="flex max-h-56 flex-col gap-1.5 overflow-y-auto" data-testid="assessment-objective-results">
              {search.data.items.map((objective) => (
                <li key={objective.id} className="flex items-start gap-2 rounded-xl border p-2.5">
                  <ObjectiveLine objective={objective} locale={locale} />
                  <Button type="button" variant="outline" size="sm" disabled={chosenIds.has(objective.id) || chosen.length >= MAX_TAGS} onClick={() => setChosen([...chosen, objective])}>
                    <PlusIcon aria-hidden />
                    {chosenIds.has(objective.id) ? t("added") : t("add")}
                  </Button>
                </li>
              ))}
            </ul>
          )
        ) : null}
      </div>
    </FormDialog>
  );
}
