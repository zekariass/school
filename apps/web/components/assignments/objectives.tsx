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
import { useDebounced } from "@/lib/school/use-debounced";
import { ak, ASSIGNMENTS_GC_MS, replaceObjectives, searchObjectives } from "@/lib/assignments/queries";
import type { Objective, ObjectiveTag } from "@/lib/assignments/types";
import { localizedText } from "@/lib/assignments/view";
import { useAssignmentObjectives } from "./use-assignments";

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

/** The learning objectives an assignment is tagged with (empty, and so not shown, while the school's curriculum feature is off). */
export function ObjectiveList({ schoolId, assignmentId, canEdit }: { schoolId: string; assignmentId: string; canEdit: boolean }) {
  const t = useTranslations("school.assignments.objectives");
  const locale = useLocale();
  const [editing, setEditing] = useState(false);
  const tags = useAssignmentObjectives(schoolId, assignmentId);
  if (tags.isPending || tags.isError) return null;
  if (tags.data.length === 0 && !canEdit) return null;
  return (
    <section aria-labelledby="assignment-objectives-title" className="flex flex-col gap-2" data-testid="assignment-objectives">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 id="assignment-objectives-title" className="text-lg font-bold">
          {t("title")}
        </h2>
        {canEdit ? (
          <Button type="button" variant="outline" size="sm" onClick={() => setEditing(true)} data-testid="assignment-objectives-edit">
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
      {editing ? <ObjectivesDialog schoolId={schoolId} assignmentId={assignmentId} current={tags.data} onClose={() => setEditing(false)} /> : null}
    </section>
  );
}

/**
 * Tag the assignment with learning objectives: search the curriculum the school may use (2 characters at least), add or remove,
 * then save. The list is replaced as a whole (`PUT .../objectives`); a school without the curriculum feature gets the API's
 * own sentence.
 */
function ObjectivesDialog({ schoolId, assignmentId, current, onClose }: { schoolId: string; assignmentId: string; current: readonly ObjectiveTag[]; onClose: () => void }) {
  const t = useTranslations("school.assignments.objectives");
  const locale = useLocale();
  const queryClient = useQueryClient();
  const [chosen, setChosen] = useState<Objective[]>(() => current.map((tag) => tag.objective));
  const [text, setText] = useState("");
  const [error, setError] = useState<string | null>(null);
  const q = useDebounced(text.trim());
  const search = useQuery({
    queryKey: ak.objectiveSearch(schoolId, q),
    queryFn: () => searchObjectives(schoolId, q),
    enabled: q.length >= MIN_QUERY,
    staleTime: 60_000,
    gcTime: ASSIGNMENTS_GC_MS,
    retry: false,
  });
  const chosenIds = new Set(chosen.map((o) => o.id));

  const save = useMutation({
    gcTime: 0,
    mutationFn: () => replaceObjectives(schoolId, assignmentId, chosen.map((o) => o.id)),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ak.objectives(schoolId, assignmentId) });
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
      <div className="flex flex-col gap-4" data-testid="assignment-objectives-dialog">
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
          {(props) => <Input {...props} value={text} onChange={(e) => setText(e.target.value)} data-testid="assignment-objective-search" />}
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
            <ul className="flex max-h-56 flex-col gap-1.5 overflow-y-auto" data-testid="assignment-objective-results">
              {search.data.items.map((objective) => (
                <li key={objective.id} className="flex items-start gap-2 rounded-xl border p-2.5">
                  <ObjectiveLine objective={objective} locale={locale} />
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    disabled={chosenIds.has(objective.id) || chosen.length >= MAX_TAGS}
                    onClick={() => setChosen([...chosen, objective])}
                  >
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
