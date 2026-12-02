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
import { LIBRARY_GC_MS, lk, replaceObjectives, searchObjectives } from "@/lib/library/queries";
import type { Objective, ObjectiveTag } from "@/lib/library/types";
import { localizedName } from "@/lib/library/view";
import { useDebounced } from "@/lib/school/use-debounced";
import { useResourceObjectives } from "./use-library";

const MIN_QUERY = 2;
const MAX_TAGS = 50;

/** What an objective is called on screen: its code when it has one, then its description in the viewer's language. */
function ObjectiveLine({ objective, locale }: { objective: Objective; locale: string }) {
  return (
    <span className="min-w-0 flex-1 text-sm">
      {objective.code ? <span className="me-2 font-mono text-xs font-semibold">{objective.code}</span> : null}
      {localizedName(objective.description, locale)}
    </span>
  );
}

/** The search box and results of the curriculum, shared by the tagging dialog and the browse filter. */
function ObjectiveSearch({
  schoolId,
  chosenIds,
  disabled,
  onPick,
  pickLabel,
  pickedLabel,
}: {
  schoolId: string;
  chosenIds: ReadonlySet<string>;
  disabled?: boolean;
  onPick: (objective: Objective) => void;
  pickLabel: string;
  pickedLabel: string;
}) {
  const t = useTranslations("school.library.objectives");
  const locale = useLocale();
  const [text, setText] = useState("");
  const q = useDebounced(text.trim());
  const search = useQuery({
    queryKey: lk.objectiveSearch(schoolId, q),
    queryFn: () => searchObjectives(schoolId, q),
    enabled: q.length >= MIN_QUERY,
    staleTime: 60_000,
    gcTime: LIBRARY_GC_MS,
    retry: false,
  });
  return (
    <div className="flex flex-col gap-3">
      <FormField label={t("search")} hint={t("searchHint", { min: MIN_QUERY })}>
        {(props) => <Input {...props} value={text} onChange={(e) => setText(e.target.value)} data-testid="library-objective-search" />}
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
          <ul className="flex max-h-56 flex-col gap-1.5 overflow-y-auto" data-testid="library-objective-results">
            {search.data.items.map((objective) => (
              <li key={objective.id} className="flex items-start gap-2 rounded-xl border p-2.5">
                <ObjectiveLine objective={objective} locale={locale} />
                <Button type="button" variant="outline" size="sm" disabled={disabled || chosenIds.has(objective.id)} onClick={() => onPick(objective)}>
                  <PlusIcon aria-hidden />
                  {chosenIds.has(objective.id) ? pickedLabel : pickLabel}
                </Button>
              </li>
            ))}
          </ul>
        )
      ) : null}
    </div>
  );
}

/**
 * The curriculum objectives of a resource (empty, and so not shown to readers, while the school's curriculum feature is off).
 * Editors tag it with the picker; the list is replaced as a whole.
 */
export function ObjectiveList({ schoolId, resourceId, canEdit }: { schoolId: string; resourceId: string; canEdit: boolean }) {
  const t = useTranslations("school.library.objectives");
  const locale = useLocale();
  const [editing, setEditing] = useState(false);
  const tags = useResourceObjectives(schoolId, resourceId);
  if (tags.isPending || tags.isError) return null;
  if (tags.data.length === 0 && !canEdit) return null;
  return (
    <section aria-labelledby="library-objectives-title" className="flex flex-col gap-2" data-testid="library-objectives">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 id="library-objectives-title" className="text-lg font-bold">
          {t("title")}
        </h2>
        {canEdit ? (
          <Button type="button" variant="outline" size="sm" onClick={() => setEditing(true)} data-testid="library-objectives-edit">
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
      {editing ? <ObjectivesDialog schoolId={schoolId} resourceId={resourceId} current={tags.data} onClose={() => setEditing(false)} /> : null}
    </section>
  );
}

function ObjectivesDialog({ schoolId, resourceId, current, onClose }: { schoolId: string; resourceId: string; current: readonly ObjectiveTag[]; onClose: () => void }) {
  const t = useTranslations("school.library.objectives");
  const locale = useLocale();
  const queryClient = useQueryClient();
  const [chosen, setChosen] = useState<Objective[]>(() => current.map((tag) => tag.objective));
  const [error, setError] = useState<string | null>(null);
  const chosenIds = new Set(chosen.map((o) => o.id));

  const save = useMutation({
    gcTime: 0,
    mutationFn: () => replaceObjectives(schoolId, resourceId, chosen.map((o) => o.id)),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: lk.objectives(schoolId, resourceId) });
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
      <div className="flex flex-col gap-4" data-testid="library-objectives-dialog">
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
        <ObjectiveSearch
          schoolId={schoolId}
          chosenIds={chosenIds}
          disabled={chosen.length >= MAX_TAGS}
          onPick={(objective) => setChosen([...chosen, objective])}
          pickLabel={t("add")}
          pickedLabel={t("added")}
        />
      </div>
    </FormDialog>
  );
}

/**
 * The browse filter "by curriculum objective": one objective at a time. What is chosen (its code and text) stays in the
 * screen's memory; only its id goes to the API.
 */
export function ObjectiveFilter({
  schoolId,
  objectiveId,
  onChange,
}: {
  schoolId: string;
  objectiveId: string;
  onChange: (objective: Objective | null) => void;
}) {
  const t = useTranslations("school.library.objectives");
  const locale = useLocale();
  const [open, setOpen] = useState(false);
  const [label, setLabel] = useState("");
  return (
    <div className="flex flex-col gap-1.5">
      <span className="text-sm leading-none font-medium">{t("filter")}</span>
      <div className="flex min-h-11 items-center gap-2">
        {objectiveId ? (
          <span className="inline-flex min-h-11 items-center gap-1 rounded-xl border ps-3 pe-1 text-sm" data-testid="library-objective-chip">
            <span className="max-w-48 truncate">{label || t("chosenOne")}</span>
            <Button type="button" variant="ghost" size="icon-sm" aria-label={t("clearFilter")} onClick={() => onChange(null)}>
              <XIcon aria-hidden />
            </Button>
          </span>
        ) : (
          <Button type="button" variant="outline" className="min-h-11" onClick={() => setOpen(true)} data-testid="library-objective-filter">
            <TargetIcon aria-hidden />
            {t("pick")}
          </Button>
        )}
      </div>
      {open ? (
        <FormDialog title={t("filterTitle")} description={t("filterHelp")} icon={TargetIcon} submitLabel={t("done")} onSubmit={() => setOpen(false)} onClose={() => setOpen(false)} className="sm:max-w-xl">
          <ObjectiveSearchOne
            schoolId={schoolId}
            onPick={(objective) => {
              setLabel([objective.code, localizedName(objective.description, locale)].filter(Boolean).join(" "));
              onChange(objective);
              setOpen(false);
            }}
          />
        </FormDialog>
      ) : null}
    </div>
  );
}

function ObjectiveSearchOne({ schoolId, onPick }: { schoolId: string; onPick: (objective: Objective) => void }) {
  const t = useTranslations("school.library.objectives");
  return <ObjectiveSearch schoolId={schoolId} chosenIds={new Set()} onPick={onPick} pickLabel={t("use")} pickedLabel={t("added")} />;
}
