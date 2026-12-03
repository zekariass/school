"use client";

import { useQuery } from "@tanstack/react-query";
import { SearchIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { languageLabel } from "@school/i18n/locales";
import { FormField } from "@/components/console/form-field";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { DIRECTORY_GC_MS, REFERENCE_STALE_MS, dk, fetchCurriculum } from "@/lib/tutor-directory/queries";
import { AGE_GROUPS, DAYS, DELIVERY_MODES, RATE_UNITS } from "@/lib/tutor-directory/types";
import { EMPTY_FILTERS, dayName, filterProblems, levelsOf, localName, toSearchParams, type FilterDraft, type SearchParams } from "@/lib/tutor-directory/view";
import { TUTOR_GC_MS, fetchLanguages, tk } from "@/lib/tutors/queries";
import { AreaPicker, type AreaStep } from "./area-picker";
import { ChoiceSelect } from "./choice-select";

/**
 * The search form. What is typed lives in this component's state only: never in the page's address, storage or a
 * title. No field has a `name` and the search words are not remembered by the browser (`autoComplete="off"`).
 * `currency` is the visitor's country's currency from the API; without it the amount fields are not offered.
 */
export function SearchFilters({ currency, onSearch }: { currency: string | undefined; onSearch: (params: SearchParams) => void }) {
  const t = useTranslations("tutorDirectory");
  const tf = useTranslations("tutorDirectory.filters");
  const locale = useLocale();
  const [draft, setDraft] = useState<FilterDraft>(EMPTY_FILTERS);
  const [areaPath, setAreaPath] = useState<AreaStep[]>([]);
  const [more, setMore] = useState(false);
  // Remounts the area selects on reset.
  const [round, setRound] = useState(0);
  const curriculum = useQuery({ queryKey: dk.curriculum, queryFn: fetchCurriculum, gcTime: DIRECTORY_GC_MS, staleTime: REFERENCE_STALE_MS, retry: false });
  const languages = useQuery({ queryKey: tk.languages, queryFn: fetchLanguages, gcTime: TUTOR_GC_MS, staleTime: REFERENCE_STALE_MS });
  const problems = filterProblems(draft, currency);
  const set = (patch: Partial<FilterDraft>) => setDraft((current) => ({ ...current, ...patch }));

  const subjects = (curriculum.data?.subjects ?? []).flatMap((s) => (s.id ? [{ value: s.id, label: localName(s.name, locale) || s.code || s.id, versionId: s.versionId }] : []));
  const version = subjects.find((s) => s.value === draft.subjectId)?.versionId;
  const levels = levelsOf(curriculum.data?.levels, version).flatMap((l) => (l.id ? [{ value: l.id, label: localName(l.name, locale) || l.code || l.id }] : []));

  return (
    <Card>
      <CardContent>
        <form
          noValidate
          role="search"
          aria-label={tf("label")}
          autoComplete="off"
          className="flex flex-col gap-4"
          onSubmit={(event) => {
            event.preventDefault();
            if (problems.q || problems.rate) {
              if (problems.rate) setMore(true);
              return;
            }
            onSearch(toSearchParams({ ...draft, areaId: areaPath.at(-1)?.id ?? "" }, currency));
          }}
        >
          <div className="grid gap-4 sm:grid-cols-2">
            <FormField label={tf("words")} hint={tf("wordsHint")} error={problems.q ? tf(`problem.${problems.q}`) : null} className="sm:col-span-2">
              {(props) => <Input {...props} type="search" autoComplete="off" value={draft.q} onChange={(e) => set({ q: e.target.value })} />}
            </FormField>
            {subjects.length > 0 ? (
              <FormField label={tf("subject")}>
                {(props) => <ChoiceSelect {...props} value={draft.subjectId} noneLabel={tf("any")} options={subjects} onChange={(subjectId) => set({ subjectId, levelId: "" })} />}
              </FormField>
            ) : null}
            <FormField label={tf("mode")}>
              {(props) => (
                <ChoiceSelect
                  {...props}
                  value={draft.mode}
                  noneLabel={tf("any")}
                  options={DELIVERY_MODES.map((mode) => ({ value: mode, label: t(`mode.${mode}`) }))}
                  onChange={(mode) => set({ mode: mode as FilterDraft["mode"] })}
                />
              )}
            </FormField>
            <div key={round} className="grid gap-4 sm:col-span-2 sm:grid-cols-2">
              <AreaPicker path={areaPath} onChange={setAreaPath} noneLabel={tf("any")} />
              {areaPath.length > 0 ? <p className="self-end text-sm text-muted-foreground">{tf("areaHint")}</p> : null}
            </div>
          </div>

          <div>
            <Button type="button" variant="ghost" className="min-h-11" aria-expanded={more} onClick={() => setMore((open) => !open)}>
              {more ? tf("fewer") : tf("more")}
            </Button>
          </div>

          {more ? (
            <div className="grid gap-4 sm:grid-cols-2" data-testid="directory-more-filters">
              {levels.length > 0 ? (
                <FormField label={tf("level")}>
                  {(props) => <ChoiceSelect {...props} value={draft.levelId} noneLabel={tf("any")} options={levels} onChange={(levelId) => set({ levelId })} />}
                </FormField>
              ) : null}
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
              {currency ? (
                <>
                  <FormField label={tf("minRate", { currency })} error={problems.rate ? tf(`problem.${problems.rate}`) : null}>
                    {(props) => <Input {...props} inputMode="decimal" value={draft.minRate} onChange={(e) => set({ minRate: e.target.value })} />}
                  </FormField>
                  <FormField label={tf("maxRate", { currency })}>
                    {(props) => <Input {...props} inputMode="decimal" value={draft.maxRate} onChange={(e) => set({ maxRate: e.target.value })} />}
                  </FormField>
                </>
              ) : null}
              <FormField label={tf("rateUnit")}>
                {(props) => (
                  <ChoiceSelect
                    {...props}
                    value={draft.rateUnit}
                    noneLabel={tf("any")}
                    options={RATE_UNITS.map((unit) => ({ value: unit, label: t(`rate.unit.${unit}`) }))}
                    onChange={(rateUnit) => set({ rateUnit: rateUnit as FilterDraft["rateUnit"] })}
                  />
                )}
              </FormField>
              <label className="flex min-h-11 items-center gap-3 self-end text-sm font-medium">
                <input type="checkbox" className="size-5 accent-primary" checked={draft.acceptingOnly} onChange={(e) => set({ acceptingOnly: e.target.checked })} />
                {tf("acceptingOnly")}
              </label>
            </div>
          ) : null}

          <div className="flex flex-wrap gap-2">
            <Button type="submit" className="min-h-11">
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
      </CardContent>
    </Card>
  );
}
