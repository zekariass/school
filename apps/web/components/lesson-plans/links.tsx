"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { LibraryBigIcon, PlusIcon, TargetIcon, XIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { ErrorNotice } from "@/components/console/states";
import { ObjectivePickerDialog } from "@/components/curriculum/objective-picker";
import { ObjectiveText } from "@/components/curriculum/topic-tree";
import { useCurriculumCapabilities } from "@/components/curriculum/use-curriculum";
import { useLibraryCapabilities } from "@/components/library/use-library";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { resourcePath } from "@/lib/library/paths";
import { KNOWN_TYPES } from "@/lib/library/view";
import { lpk, replaceObjectives, replaceResources } from "@/lib/lesson-plans/queries";
import { LIMITS, type LinkedResource, type ObjectiveTag, type Plan } from "@/lib/lesson-plans/types";
import { useDebounced } from "@/lib/school/use-debounced";
import { usePlanObjectives, useResourceSearch } from "./use-lesson-plans";

/** Asks first when the change would start a new revision (the page owns the warning), then runs `open`. */
export type BeforeChange = (open: () => void) => void;

/**
 * The curriculum objectives of the plan. Shown only where the school has the curriculum on (or the plan already has tags);
 * the author chooses them with the shared picker.
 */
export function ObjectivesSection({ plan, beforeChange }: { plan: Plan; beforeChange: BeforeChange }) {
  const t = useTranslations("school.lessonPlans.objectives");
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const curriculum = useCurriculumCapabilities(school.id);
  const tags = usePlanObjectives(plan.plan.id);
  const [editing, setEditing] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const save = useMutation({
    gcTime: 0,
    mutationFn: (ids: string[]) => replaceObjectives(school.id, plan.plan.id, ids),
    onSuccess: async (after: ObjectiveTag[]) => {
      queryClient.setQueryData(lpk.objectives(school.id, plan.plan.id), after);
      setEditing(false);
      toast.success(t("saved"));
      await queryClient.invalidateQueries({ queryKey: lpk.plan(school.id, plan.plan.id), exact: true });
      await queryClient.invalidateQueries({ queryKey: lpk.lists(school.id) });
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });

  const on = curriculum.data?.enabled === true;
  const list = tags.data ?? [];
  if (!on && list.length === 0) return null;

  return (
    <section aria-labelledby="lesson-plan-objectives-title" className="flex flex-col gap-2" data-testid="lesson-plan-objectives">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 id="lesson-plan-objectives-title" className="text-lg font-bold">
          {t("title")}
        </h2>
        {on && plan.actions.canEdit && tags.data ? (
          <Button
            type="button"
            variant="outline"
            className="min-h-11"
            onClick={() =>
              beforeChange(() => {
                setError(null);
                setEditing(true);
              })
            }
            data-testid="lesson-plan-objectives-edit"
          >
            <TargetIcon aria-hidden />
            {t("edit")}
          </Button>
        ) : null}
      </div>
      {tags.isError ? (
        <ErrorNotice message={errorMessage(tags.error, t("loadFailed"))} onRetry={() => void tags.refetch()} />
      ) : list.length === 0 ? (
        <p className="text-sm text-muted-foreground">{t("none")}</p>
      ) : (
        <ul className="flex flex-col gap-1.5">
          {list.map((tag) => (
            <li key={tag.objective.id} className="flex items-start gap-2 rounded-xl border p-2.5">
              <ObjectiveText objective={tag.objective} />
            </li>
          ))}
        </ul>
      )}
      {editing ? (
        <ObjectivePickerDialog
          schoolId={school.id}
          initial={list.map((tag) => tag.objective)}
          max={LIMITS.objectives}
          title={t("dialogTitle")}
          description={t("dialogHelp")}
          pending={save.isPending}
          error={error}
          onSubmit={(chosen) => {
            setError(null);
            save.mutate(chosen.map((o) => o.id));
          }}
          onClose={() => setEditing(false)}
        />
      ) : null}
    </section>
  );
}

function ResourceType({ type }: { type: string }) {
  const t = useTranslations("school.library.types");
  return <>{(KNOWN_TYPES as readonly string[]).includes(type) ? t(type as (typeof KNOWN_TYPES)[number]) : type}</>;
}

/**
 * Library resources linked to the plan: exactly those the API lets the viewer read, each linking to its library page. The
 * author adds and removes them where the school has the library on.
 */
export function ResourcesSection({ plan, beforeChange }: { plan: Plan; beforeChange: BeforeChange }) {
  const t = useTranslations("school.lessonPlans.resources");
  const { school } = useSchool();
  const library = useLibraryCapabilities(school.id);
  const [editing, setEditing] = useState(false);
  const on = library.data !== undefined;
  if (!on && plan.resources.length === 0) return null;

  return (
    <section aria-labelledby="lesson-plan-resources-title" className="flex flex-col gap-2" data-testid="lesson-plan-resources">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 id="lesson-plan-resources-title" className="text-lg font-bold">
          {t("title")}
        </h2>
        {on && plan.actions.canEdit ? (
          <Button type="button" variant="outline" className="min-h-11" onClick={() => beforeChange(() => setEditing(true))} data-testid="lesson-plan-resources-edit">
            <LibraryBigIcon aria-hidden />
            {t("edit")}
          </Button>
        ) : null}
      </div>
      {plan.resources.length === 0 ? (
        <p className="text-sm text-muted-foreground">{t("none")}</p>
      ) : (
        <ul className="flex flex-col gap-1.5">
          {plan.resources.map((resource) => (
            <li key={resource.resourceId}>
              {on ? (
                <Link href={resourcePath(school.slug, resource.resourceId)} className="flex min-h-11 flex-wrap items-center gap-2 rounded-xl border p-2.5 text-sm hover:bg-muted">
                  <span className="min-w-0 flex-1 font-medium">{resource.title}</span>
                  <span className="text-muted-foreground">
                    <ResourceType type={resource.resourceType} />
                  </span>
                </Link>
              ) : (
                <p className="rounded-xl border p-2.5 text-sm">{resource.title}</p>
              )}
            </li>
          ))}
        </ul>
      )}
      {editing ? <ResourcesDialog plan={plan} onClose={() => setEditing(false)} /> : null}
    </section>
  );
}

function ResourcesDialog({ plan, onClose }: { plan: Plan; onClose: () => void }) {
  const t = useTranslations("school.lessonPlans.resources");
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const [chosen, setChosen] = useState<LinkedResource[]>(() => [...plan.resources]);
  const [text, setText] = useState("");
  const [error, setError] = useState<string | null>(null);
  const q = useDebounced(text);
  const { query, searching } = useResourceSearch(q);
  const ids = new Set(chosen.map((r) => r.resourceId));
  const full = chosen.length >= LIMITS.resources;

  const save = useMutation({
    gcTime: 0,
    mutationFn: () => replaceResources(school.id, plan.plan.id, chosen.map((r) => r.resourceId)),
    onSuccess: async (after) => {
      queryClient.setQueryData(lpk.plan(school.id, plan.plan.id), after);
      toast.success(t("saved"));
      await queryClient.invalidateQueries({ queryKey: lpk.lists(school.id) });
      onClose();
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });

  return (
    <FormDialog
      title={t("dialogTitle")}
      description={t("dialogHelp", { max: LIMITS.resources })}
      icon={LibraryBigIcon}
      pending={save.isPending}
      error={error}
      onSubmit={() => {
        setError(null);
        save.mutate();
      }}
      onClose={onClose}
      className="sm:max-w-xl"
    >
      <div className="flex flex-col gap-4">
        <div className="flex flex-col gap-1.5">
          <p className="text-sm font-medium">{t("chosen", { count: chosen.length, max: LIMITS.resources })}</p>
          {chosen.length === 0 ? (
            <p className="text-sm text-muted-foreground">{t("none")}</p>
          ) : (
            <ul className="flex flex-col gap-1.5">
              {chosen.map((resource) => (
                <li key={resource.resourceId} className="flex items-center gap-2 rounded-xl border p-2.5 text-sm">
                  <span className="min-w-0 flex-1">{resource.title}</span>
                  <Button type="button" variant="ghost" size="icon" className="size-11" aria-label={t("remove", { title: resource.title })} onClick={() => setChosen(chosen.filter((r) => r.resourceId !== resource.resourceId))}>
                    <XIcon aria-hidden />
                  </Button>
                </li>
              ))}
            </ul>
          )}
        </div>
        <FormField label={t("search")} hint={t("searchHint")}>
          {(props) => <Input {...props} value={text} autoComplete="off" onChange={(e) => setText(e.target.value)} onKeyDown={(e) => e.key === "Enter" && e.preventDefault()} />}
        </FormField>
        {searching ? (
          query.isPending ? (
            <p role="status" className="text-sm text-muted-foreground">
              {t("searching")}
            </p>
          ) : query.isError ? (
            <p role="alert" className="text-sm font-medium text-destructive">
              {errorMessage(query.error, t("searchFailed"))}
            </p>
          ) : query.data.items.length === 0 ? (
            <p role="status" className="text-sm text-muted-foreground">
              {t("noResults")}
            </p>
          ) : (
            <ul className="flex max-h-56 flex-col gap-1.5 overflow-y-auto">
              {query.data.items.map((resource) => (
                <li key={resource.id} className="flex items-center gap-2 rounded-xl border p-2.5 text-sm">
                  <span className="min-w-0 flex-1">{resource.title}</span>
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    className="min-h-11"
                    disabled={ids.has(resource.id) || full}
                    onClick={() => setChosen([...chosen, { resourceId: resource.id, title: resource.title, resourceType: resource.resourceType }])}
                  >
                    <PlusIcon aria-hidden />
                    {ids.has(resource.id) ? t("added") : t("add")}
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
