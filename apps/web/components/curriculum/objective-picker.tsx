"use client";

import { PlusIcon, SearchIcon, TargetIcon, XIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useMemo, useState } from "react";
import { FormField } from "@/components/console/form-field";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { errorMessage } from "@/lib/console/errors";
import { schoolSource } from "@/lib/curriculum/source";
import { pickText } from "@/lib/curriculum/text";
import { LIMITS, type Objective } from "@/lib/curriculum/types";
import { useDebounced } from "@/lib/school/use-debounced";
import { ObjectiveText, TopicTree } from "./topic-tree";
import { useLevels, useObjectiveSearch, useSchoolVersions, useSubjects } from "./use-curriculum";

/** Most objectives one thing may carry (the tagging port's limit); a screen may ask for fewer. */
export const MAX_OBJECTIVES = 50;

export interface ObjectivePickerProps {
  schoolId: string;
  /** What is chosen now. The picker keeps nothing of its own: the parent holds the list. */
  selected: readonly Objective[];
  onChange: (next: Objective[]) => void;
  /** `single` replaces the choice each time; `multiple` (the default) adds up to `max`. */
  mode?: "single" | "multiple";
  max?: number;
}

/**
 * Search or browse the school's curriculum and choose objectives. One component for every screen that tags or filters by
 * objective (assignments, assessments, the library, portfolio items, mastery): the parent owns the list and decides what
 * a choice means. The versions offered are those the API lists for the school (ACTIVE and in force); a search needs two
 * characters and goes to `GET .../objectives/search`; browsing opens the tree one topic at a time. What is typed and what
 * was found lives in this component's memory (and the short query cache) only.
 */
export function ObjectivePicker({ schoolId, selected, onChange, mode = "multiple", max = MAX_OBJECTIVES }: ObjectivePickerProps) {
  const t = useTranslations("school.curriculum.picker");
  const locale = useLocale();
  const versions = useSchoolVersions(schoolId);
  const [pickedVersion, setPickedVersion] = useState("");
  const [subjectId, setSubjectId] = useState("");
  const [levelId, setLevelId] = useState("");
  const [text, setText] = useState("");
  const query = useDebounced(text.trim());
  const source = useMemo(() => schoolSource(schoolId), [schoolId]);

  const offered = (versions.data ?? []).filter((v) => v.status === "ACTIVE" && v.effectiveToday);
  const versionId = offered.some((v) => v.id === pickedVersion) ? pickedVersion : offered.length === 1 ? offered[0]!.id : "";
  const subjects = useSubjects(source, versionId || undefined);
  const levels = useLevels(source, versionId || undefined);
  const searching = query.length >= LIMITS.searchMin && query.length <= LIMITS.searchMax;
  const search = useObjectiveSearch(schoolId, query, { versionId: versionId || undefined, subjectId: subjectId || undefined, levelId: levelId || undefined }, searching);

  const chosenIds = new Set(selected.map((o) => o.id));
  const full = mode === "multiple" && selected.length >= max;
  const choose = (objective: Objective) => {
    if (mode === "single") return onChange([objective]);
    if (chosenIds.has(objective.id) || full) return;
    onChange([...selected, objective]);
  };
  const remove = (id: string) => onChange(selected.filter((o) => o.id !== id));

  if (versions.isPending) return <LoadingRows rows={3} />;
  if (versions.isError) return <ErrorNotice message={errorMessage(versions.error, t("failed"))} onRetry={() => void versions.refetch()} />;
  if (offered.length === 0) return <EmptyNotice icon={TargetIcon}>{t("noVersions")}</EmptyNotice>;

  const choiceButton = (objective: Objective) => {
    const picked = chosenIds.has(objective.id);
    return (
      <Button type="button" variant="outline" size="sm" className="min-h-11" disabled={mode === "multiple" && (picked || full)} onClick={() => choose(objective)} data-testid="curriculum-picker-choose">
        <PlusIcon aria-hidden />
        {mode === "single" ? (picked ? t("chosenOne") : t("use")) : picked ? t("added") : t("add")}
      </Button>
    );
  };

  return (
    <div className="flex flex-col gap-4" data-testid="curriculum-picker">
      <div className="flex flex-col gap-1.5">
        <p className="text-sm font-medium">{mode === "single" ? t("chosenTitleOne") : t("chosen", { count: selected.length, max })}</p>
        {selected.length === 0 ? (
          <p className="text-sm text-muted-foreground">{t("none")}</p>
        ) : (
          <ul className="flex flex-col gap-1.5" data-testid="curriculum-picker-chosen">
            {selected.map((objective) => (
              <li key={objective.id} className="flex items-start gap-2 rounded-xl border p-2.5">
                <ObjectiveText objective={objective} />
                <Button type="button" variant="ghost" size="icon" className="size-11" aria-label={t("remove", { name: objective.code ?? pickText(objective.description, locale) })} onClick={() => remove(objective.id)}>
                  <XIcon aria-hidden />
                </Button>
              </li>
            ))}
          </ul>
        )}
        {full ? (
          <p role="status" className="text-sm text-muted-foreground">
            {t("full", { max })}
          </p>
        ) : null}
      </div>

      <div className="grid gap-3 sm:grid-cols-3">
        {offered.length > 1 ? (
          <SelectField label={t("version")} value={versionId} onChange={(v) => { setPickedVersion(v); setSubjectId(""); setLevelId(""); }} noneLabel={t("allVersions")} options={offered.map((v) => ({ value: v.id, label: `${v.educationSystem.name}: ${v.versionLabel}` }))} />
        ) : null}
        <SelectField label={t("subject")} value={subjectId} onChange={setSubjectId} noneLabel={t("any")} disabled={!versionId} hint={!versionId ? t("pickVersionFirst") : undefined} options={(subjects.data ?? []).map((s) => ({ value: s.id, label: pickText(s.name, locale) }))} />
        <SelectField label={t("level")} value={levelId} onChange={setLevelId} noneLabel={t("any")} disabled={!versionId} options={(levels.data ?? []).map((l) => ({ value: l.id, label: pickText(l.name, locale) }))} />
      </div>

      <Tabs defaultValue="search" className="gap-3">
        <TabsList aria-label={t("tabsLabel")} className="h-auto w-fit">
          <TabsTrigger value="search" className="min-h-11 px-4" data-testid="curriculum-picker-tab-search">
            <SearchIcon aria-hidden />
            {t("tabs.search")}
          </TabsTrigger>
          <TabsTrigger value="browse" className="min-h-11 px-4" disabled={!versionId} data-testid="curriculum-picker-tab-browse">
            {t("tabs.browse")}
          </TabsTrigger>
        </TabsList>
        <TabsContent value="search" className="flex flex-col gap-3">
          <FormField label={t("search")} hint={t("searchHint", { min: LIMITS.searchMin })}>
            {(props) => <Input {...props} value={text} maxLength={LIMITS.searchMax} onChange={(e) => setText(e.target.value)} onKeyDown={(e) => e.key === "Enter" && e.preventDefault()} data-testid="curriculum-picker-search" />}
          </FormField>
          {searching ? (
            search.query.isPending ? (
              <p role="status" className="text-sm text-muted-foreground">
                {t("searching")}
              </p>
            ) : search.query.isError ? (
              <ErrorNotice message={errorMessage(search.query.error, t("searchFailed"))} onRetry={() => void search.query.refetch()} />
            ) : search.items.length === 0 ? (
              <p role="status" className="text-sm text-muted-foreground">
                {t("noResults")}
              </p>
            ) : (
              <>
                <ul className="flex max-h-72 flex-col gap-1.5 overflow-y-auto" data-testid="curriculum-picker-results">
                  {search.items.map((objective) => (
                    <li key={objective.id} className="flex flex-wrap items-start gap-2 rounded-xl border p-2.5">
                      <span className="flex min-w-0 flex-1 flex-col gap-1">
                        <ObjectiveText objective={objective} />
                        <span className="text-xs text-muted-foreground">{pickText(objective.topicTitle, locale)}</span>
                      </span>
                      {objective.standardReference ? <Badge variant="outline">{objective.standardReference}</Badge> : null}
                      {choiceButton(objective)}
                    </li>
                  ))}
                </ul>
                <LoadMore hasMore={!!search.query.hasNextPage} loading={search.query.isFetchingNextPage} onClick={() => void search.query.fetchNextPage()} />
              </>
            )
          ) : null}
        </TabsContent>
        <TabsContent value="browse" className="flex flex-col gap-3">
          {versionId ? (
            <TopicTree
              source={source}
              versionId={versionId}
              scope={{ ...(subjectId ? { subjectId } : {}), ...(levelId ? { levelId } : {}) }}
              names={{ subject: (id) => pickText((subjects.data ?? []).find((s) => s.id === id)?.name, locale), level: (id) => pickText((levels.data ?? []).find((l) => l.id === id)?.name, locale) }}
              emptyText={t("browseEmpty")}
              renderObjective={(objective) => (
                <div className="flex flex-wrap items-start gap-2 rounded-xl border p-2.5">
                  <ObjectiveText objective={objective} />
                  {choiceButton(objective)}
                </div>
              )}
            />
          ) : null}
        </TabsContent>
      </Tabs>
    </div>
  );
}

/**
 * The picker in a dialog: the parent gets the whole choice on "Done". A starting list may be passed (an item that already
 * has tags). Nothing is saved here: the parent calls its own endpoint with the ids.
 */
export function ObjectivePickerDialog({
  schoolId,
  initial = [],
  mode = "multiple",
  max,
  title,
  description,
  submitLabel,
  pending,
  error,
  onSubmit,
  onClose,
}: {
  schoolId: string;
  initial?: readonly Objective[];
  mode?: "single" | "multiple";
  max?: number;
  title: string;
  description?: string;
  submitLabel?: string;
  pending?: boolean;
  error?: string | null;
  onSubmit: (objectives: Objective[]) => void;
  onClose: () => void;
}) {
  const [selected, setSelected] = useState<Objective[]>([...initial]);
  return (
    <FormDialog icon={TargetIcon} title={title} description={description} submitLabel={submitLabel} pending={pending} error={error} onSubmit={() => onSubmit(selected)} onClose={onClose} className="sm:max-w-2xl">
      <ObjectivePicker schoolId={schoolId} selected={selected} onChange={setSelected} mode={mode} max={max} />
    </FormDialog>
  );
}
