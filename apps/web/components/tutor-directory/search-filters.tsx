"use client";

import { useQuery } from "@tanstack/react-query";
import { FilterIcon, SearchIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useId, useState } from "react";
import { languageLabel } from "@school/i18n/locales";
import { FormField } from "@/components/console/form-field";
import { ChoiceChips } from "@/components/tutoring/choice-chips";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { DIRECTORY_GC_MS, REFERENCE_STALE_MS, dk, fetchCurriculum } from "@/lib/tutor-directory/queries";
import { AGE_GROUPS, DAYS } from "@/lib/tutor-directory/types";
import {
  EMPTY_FILTERS,
  TIME_MARKS,
  activeFilterCount,
  dayName,
  filterProblems,
  levelAfterSubjectChange,
  levelsOf,
  localName,
  toSearchParams,
  type FilterDraft,
  type SearchParams,
} from "@/lib/tutor-directory/view";
import { DELIVERY_CHOICES, MEDIA_FORMATS, TEACHING_TYPES } from "@/lib/tutoring/types";
import { TUTOR_GC_MS, fetchLanguages, tk } from "@/lib/tutors/queries";
import { cn } from "@/lib/utils";
import { AreaPicker, type AreaStep } from "./area-picker";
import { ChoiceSelect } from "./choice-select";

/**
 * The filters column of "Find a tutor". What is typed or chosen lives in this component's state only: never in the page's
 * address, storage or a title. No field has a `name` and the search words are not remembered by the browser
 * (`autoComplete="off"`). A search is asked for with the button, not on every change: the API counts searches per person.
 * `currency` is the visitor's country's currency from the API; without it the price fields are not offered. `durations` are the
 * lesson lengths the platform allows (capabilities.lessonDurations); without any the length filter is not offered. On a phone the
 * column folds behind a "Filters" button.
 */
export function SearchFilters({ currency, durations, onSearch }: { currency: string | undefined; durations: readonly number[] | undefined; onSearch: (params: SearchParams) => void }) {
  const t = useTranslations("tutorDirectory");
  const tf = useTranslations("tutorDirectory.filters");
  const locale = useLocale();
  const panelId = useId();
  const [draft, setDraft] = useState<FilterDraft>(EMPTY_FILTERS);
  const [areaPath, setAreaPath] = useState<AreaStep[]>([]);
  const [more, setMore] = useState(false);
  const [folded, setFolded] = useState(true);
  // Remounts the area selects on reset.
  const [round, setRound] = useState(0);
  const curriculum = useQuery({ queryKey: dk.curriculum, queryFn: fetchCurriculum, gcTime: DIRECTORY_GC_MS, staleTime: REFERENCE_STALE_MS, retry: false });
  const languages = useQuery({ queryKey: tk.languages, queryFn: fetchLanguages, gcTime: TUTOR_GC_MS, staleTime: REFERENCE_STALE_MS });
  const problems = filterProblems(draft, currency);
  const set = (patch: Partial<FilterDraft>) => setDraft((current) => ({ ...current, ...patch }));
  const active = activeFilterCount(draft);

  const subjects = (curriculum.data?.subjects ?? []).flatMap((s) => (s.id ? [{ value: s.id, label: localName(s.name, locale) || s.code || s.id, versionId: s.versionId }] : []));
  const version = subjects.find((s) => s.value === draft.subjectId)?.versionId;
  const levels = levelsOf(curriculum.data?.levels, version).flatMap((l) => (l.id ? [{ value: l.id, label: localName(l.name, locale) || l.code || l.id }] : []));
  const home = draft.deliveryMode === "HOME";

  return (
    <div className="flex flex-col gap-3" data-testid="directory-filters">
      <Button type="button" variant="outline" className="min-h-11 self-start lg:hidden" aria-expanded={!folded} aria-controls={panelId} onClick={() => setFolded((f) => !f)}>
        <FilterIcon className="size-4" aria-hidden />
        {tf("toggle")}
        {active > 0 ? <span className="ms-1 rounded-full bg-primary px-2 text-xs font-bold text-primary-foreground">{active}</span> : null}
      </Button>
      <form
        id={panelId}
        noValidate
        role="search"
        aria-label={tf("label")}
        autoComplete="off"
        className={cn("flex-col gap-5 rounded-2xl border bg-card p-4 lg:flex", folded ? "hidden" : "flex")}
        onSubmit={(event) => {
          event.preventDefault();
          if (problems.q || problems.price || problems.time) {
            if (problems.price) setMore(true);
            return;
          }
          onSearch(toSearchParams({ ...draft, areaId: areaPath.at(-1)?.id ?? "" }, currency));
          setFolded(true);
        }}
      >
        <FormField label={tf("words")} hint={tf("wordsHint")} error={problems.q ? tf(`problem.${problems.q}`) : null}>
          {(props) => <Input {...props} type="search" autoComplete="off" value={draft.q} onChange={(e) => set({ q: e.target.value })} />}
        </FormField>

        {levels.length > 0 ? (
          <FormField label={tf("level")}>
            {(props) => <ChoiceSelect {...props} value={draft.levelId} noneLabel={tf("any")} options={levels} onChange={(levelId) => set({ levelId })} />}
          </FormField>
        ) : null}
        {subjects.length > 0 ? (
          <FormField label={tf("subject")}>
            {(props) => (
              <ChoiceSelect
                {...props}
                value={draft.subjectId}
                noneLabel={tf("any")}
                options={subjects}
                onChange={(subjectId) =>
                  set({ subjectId, levelId: levelAfterSubjectChange(curriculum.data?.levels, draft.levelId, subjects.find((s) => s.value === subjectId)?.versionId) })
                }
              />
            )}
          </FormField>
        ) : null}

        <Block title={tf("delivery")}>
          <ChoiceChips
            label={tf("delivery")}
            value={draft.deliveryMode}
            options={DELIVERY_CHOICES.map((mode) => ({ value: mode, label: tf(`deliveryOption.${mode}`) }))}
            onChange={(value) => set({ deliveryMode: value as FilterDraft["deliveryMode"], ...(value === "HOME" ? { mediaFormat: "" as const } : {}) })}
          />
        </Block>

        {!home ? (
          <Block title={tf("media")}>
            <ChoiceChips
              label={tf("media")}
              value={draft.mediaFormat}
              options={MEDIA_FORMATS.map((format) => ({ value: format, label: tf(`mediaOption.${format}`) }))}
              onChange={(value) => set({ mediaFormat: value as FilterDraft["mediaFormat"] })}
            />
          </Block>
        ) : (
          <div key={round} className="flex flex-col gap-3">
            <AreaPicker path={areaPath} onChange={setAreaPath} noneLabel={tf("any")} />
            {areaPath.length > 0 ? <p className="text-sm text-muted-foreground">{tf("areaHint")}</p> : null}
          </div>
        )}

        <Block title={tf("teaching")}>
          <ChoiceChips
            label={tf("teaching")}
            value={draft.teachingType}
            options={TEACHING_TYPES.map((type) => ({ value: type, label: tf(`teachingOption.${type}`) }))}
            onChange={(value) => set({ teachingType: value as FilterDraft["teachingType"] })}
          />
          {draft.teachingType === "GROUP" ? <p className="text-sm text-muted-foreground">{tf("groupHint")}</p> : null}
        </Block>

        {(durations ?? []).length > 0 ? (
          <Block title={tf("length")}>
            <ChoiceChips
              label={tf("length")}
              value={draft.duration}
              options={(durations ?? []).map((minutes) => ({ value: String(minutes), label: tf("lengthOption", { minutes }) }))}
              onChange={(duration) => set({ duration })}
            />
          </Block>
        ) : null}

        {currency ? (
          <Block title={tf("price", { currency })}>
            <div className="grid grid-cols-2 gap-3">
              <FormField label={tf("minPrice")} error={problems.price ? tf(`problem.${problems.price}`) : null} className="col-span-2 sm:col-span-1">
                {(props) => <Input {...props} inputMode="decimal" value={draft.minPrice} onChange={(e) => set({ minPrice: e.target.value })} />}
              </FormField>
              <FormField label={tf("maxPrice")} className="col-span-2 sm:col-span-1">
                {(props) => <Input {...props} inputMode="decimal" value={draft.maxPrice} onChange={(e) => set({ maxPrice: e.target.value })} />}
              </FormField>
            </div>
            <p className="text-sm text-muted-foreground">{draft.duration ? tf("priceHintLength", { minutes: draft.duration }) : tf("priceHint")}</p>
          </Block>
        ) : null}

        <Block title={tf("when")}>
          <FormField label={tf("day")}>
            {(props) => (
              <ChoiceSelect
                {...props}
                value={draft.day}
                noneLabel={tf("any")}
                options={DAYS.map((day) => ({ value: String(day), label: dayName(day, locale) }))}
                onChange={(day) => set({ day })}
              />
            )}
          </FormField>
          <div className="grid grid-cols-2 gap-3">
            <FormField label={tf("timeFrom")} error={problems.time ? tf(`problem.${problems.time}`) : null}>
              {(props) => <ChoiceSelect {...props} value={draft.timeFrom} noneLabel={tf("any")} options={TIME_MARKS.map((mark) => ({ value: mark, label: mark }))} onChange={(timeFrom) => set({ timeFrom })} />}
            </FormField>
            <FormField label={tf("timeTo")}>
              {(props) => <ChoiceSelect {...props} value={draft.timeTo} noneLabel={tf("any")} options={TIME_MARKS.map((mark) => ({ value: mark, label: mark }))} onChange={(timeTo) => set({ timeTo })} />}
            </FormField>
          </div>
          <p className="text-sm text-muted-foreground">{tf("whenHint")}</p>
        </Block>

        <div>
          <Button type="button" variant="ghost" className="min-h-11 px-0" aria-expanded={more} onClick={() => setMore((open) => !open)}>
            {more ? tf("fewer") : tf("more")}
          </Button>
        </div>
        {more ? (
          <div className="flex flex-col gap-4" data-testid="directory-more-filters">
            <FormField label={tf("language")}>
              {(props) => (
                <ChoiceSelect
                  {...props}
                  value={draft.language}
                  noneLabel={tf("any")}
                  options={(languages.data ?? []).map((language) => ({ value: language.code, label: languageLabel(language.code, locale) }))}
                  onChange={(language) => set({ language })}
                />
              )}
            </FormField>
            <FormField label={tf("age")}>
              {(props) => (
                <ChoiceSelect
                  {...props}
                  value={draft.ageGroup}
                  noneLabel={tf("any")}
                  options={AGE_GROUPS.map((group) => ({ value: group, label: t(`age.${group}`) }))}
                  onChange={(ageGroup) => set({ ageGroup: ageGroup as FilterDraft["ageGroup"] })}
                />
              )}
            </FormField>
            <label className="flex min-h-11 items-center gap-3 text-sm font-medium">
              <input type="checkbox" className="size-5 accent-primary" checked={draft.acceptingOnly} onChange={(e) => set({ acceptingOnly: e.target.checked })} />
              {tf("acceptingOnly")}
            </label>
          </div>
        ) : null}

        <div className="flex flex-wrap gap-2">
          <Button type="submit" className="min-h-11 flex-1">
            <SearchIcon className="size-4" aria-hidden />
            {tf("search")}
          </Button>
          <Button
            type="button"
            variant="outline"
            className="min-h-11"
            onClick={() => {
              setDraft(EMPTY_FILTERS);
              setAreaPath([]);
              setRound((n) => n + 1);
              onSearch({});
            }}
          >
            {tf("reset")}
          </Button>
        </div>
      </form>
    </div>
  );
}

function Block({ title, children }: { title: string; children: React.ReactNode }) {
  return (
    <div className="flex flex-col gap-2">
      <p className="font-semibold">{title}</p>
      {children}
    </div>
  );
}
