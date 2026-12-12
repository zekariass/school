"use client";

import { useQuery } from "@tanstack/react-query";
import { FilterIcon, SearchIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useId, useState } from "react";
import { FormField } from "@/components/console/form-field";
import { ChoiceSelect } from "@/components/tutor-directory/choice-select";
import { ChoiceChips } from "@/components/tutoring/choice-chips";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { activeGroupFilters, EMPTY_GROUP_FILTERS, groupFilterProblems, toGroupParams, type GroupFilterDraft } from "@/lib/groups/rules";
import type { GroupSearchParams } from "@/lib/groups/queries";
import { DIRECTORY_GC_MS, REFERENCE_STALE_MS, dk, fetchCurriculum } from "@/lib/tutor-directory/queries";
import { AGE_GROUPS, DAYS } from "@/lib/tutor-directory/types";
import { TIME_MARKS, dayName, levelsOf, localName } from "@/lib/tutor-directory/view";
import { MEDIA_FORMATS } from "@/lib/tutoring/types";
import { cn } from "@/lib/utils";

/**
 * The filters column of "Group classes": words, subject, level, who it is for (adults or children's age groups: a class is one
 * or the other, D64), the classroom (video or audio), price, day and time window, only classes with places left. What is typed
 * or chosen lives in the page's state only: never in an address, storage or a title; no field has a `name`, and the words are
 * not remembered by the browser. A search is asked for with the button (the API counts searches per person and per day); the
 * subject chips above the results are the one shortcut and ask at once. On a phone the column folds behind a "Filters" button.
 */
export function GroupFilters({
  draft,
  onDraft,
  currency,
  onSearch,
}: {
  draft: GroupFilterDraft;
  onDraft: (next: GroupFilterDraft) => void;
  currency: string | undefined;
  onSearch: (params: GroupSearchParams, draft: GroupFilterDraft) => void;
}) {
  const t = useTranslations("tutoring.groups.filters");
  const tf = useTranslations("tutorDirectory.filters");
  const ta = useTranslations("tutorDirectory.age");
  const locale = useLocale();
  const panelId = useId();
  const [folded, setFolded] = useState(true);
  const curriculum = useQuery({ queryKey: dk.curriculum, queryFn: fetchCurriculum, gcTime: DIRECTORY_GC_MS, staleTime: REFERENCE_STALE_MS, retry: false });
  const problems = groupFilterProblems(draft, currency);
  const set = (patch: Partial<GroupFilterDraft>) => onDraft({ ...draft, ...patch });
  const active = activeGroupFilters(draft);

  const subjects = (curriculum.data?.subjects ?? []).flatMap((s) => (s.id ? [{ value: s.id, label: localName(s.name, locale) || s.code || s.id, versionId: s.versionId }] : []));
  const version = subjects.find((s) => s.value === draft.subjectId)?.versionId;
  const levels = levelsOf(curriculum.data?.levels, version).flatMap((l) => (l.id ? [{ value: l.id, label: localName(l.name, locale) || l.code || l.id }] : []));

  return (
    <div className="flex flex-col gap-3" data-testid="group-filters">
      <Button type="button" variant="outline" className="min-h-11 self-start lg:hidden" aria-expanded={!folded} aria-controls={panelId} onClick={() => setFolded((f) => !f)}>
        <FilterIcon className="size-4" aria-hidden />
        {tf("toggle")}
        {active > 0 ? <span className="ms-1 rounded-full bg-primary px-2 text-xs font-bold text-primary-foreground">{active}</span> : null}
      </Button>
      <form
        id={panelId}
        noValidate
        role="search"
        aria-label={t("label")}
        autoComplete="off"
        className={cn("flex-col gap-5 rounded-2xl border bg-card p-4 lg:flex", folded ? "hidden" : "flex")}
        onSubmit={(event) => {
          event.preventDefault();
          if (problems.q || problems.price || problems.time) return;
          onSearch(toGroupParams(draft, currency), draft);
          setFolded(true);
        }}
      >
        <FormField label={t("words")} hint={tf("wordsHint")} error={problems.q ? tf(`problem.${problems.q}`) : null}>
          {(props) => <Input {...props} type="search" autoComplete="off" value={draft.q} onChange={(e) => set({ q: e.target.value })} />}
        </FormField>

        {subjects.length > 0 ? (
          <FormField label={tf("subject")}>
            {(props) => <ChoiceSelect {...props} value={draft.subjectId} noneLabel={tf("any")} options={subjects} onChange={(subjectId) => set({ subjectId, levelId: "" })} />}
          </FormField>
        ) : null}
        {levels.length > 0 ? (
          <FormField label={tf("level")}>
            {(props) => <ChoiceSelect {...props} value={draft.levelId} noneLabel={tf("any")} options={levels} onChange={(levelId) => set({ levelId })} />}
          </FormField>
        ) : null}

        <Block title={t("audience")}>
          <ChoiceChips
            label={t("audience")}
            value={draft.ageGroup}
            options={[...AGE_GROUPS].reverse().map((group) => ({ value: group, label: ta(group) }))}
            onChange={(value) => set({ ageGroup: value as GroupFilterDraft["ageGroup"] })}
          />
          <p className="text-sm text-muted-foreground">{t("audienceHint")}</p>
        </Block>

        <Block title={t("where")}>
          <ChoiceChips
            label={t("where")}
            value={draft.delivery}
            options={[
              { value: "ONLINE", label: t("whereOption.ONLINE") },
              { value: "HOME", label: t("whereOption.HOME") },
            ]}
            onChange={(value) => set({ delivery: value as GroupFilterDraft["delivery"] })}
          />
          <p className="text-sm text-muted-foreground">{t("whereHint")}</p>
        </Block>

        <Block title={t("classroom")}>
          <ChoiceChips
            label={t("classroom")}
            value={draft.mediaFormat}
            options={MEDIA_FORMATS.map((format) => ({ value: format, label: tf(`mediaOption.${format}`) }))}
            onChange={(value) => set({ mediaFormat: value as GroupFilterDraft["mediaFormat"] })}
          />
          <p className="text-sm text-muted-foreground">{t("onlineOnly")}</p>
        </Block>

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
            <p className="text-sm text-muted-foreground">{t("priceHint")}</p>
          </Block>
        ) : null}

        <Block title={tf("when")}>
          <FormField label={tf("day")}>
            {(props) => <ChoiceSelect {...props} value={draft.day} noneLabel={tf("any")} options={DAYS.map((day) => ({ value: String(day), label: dayName(day, locale) }))} onChange={(day) => set({ day })} />}
          </FormField>
          <div className="grid grid-cols-2 gap-3">
            <FormField label={tf("timeFrom")} error={problems.time ? tf(`problem.${problems.time}`) : null}>
              {(props) => <ChoiceSelect {...props} value={draft.timeFrom} noneLabel={tf("any")} options={TIME_MARKS.map((mark) => ({ value: mark, label: mark }))} onChange={(timeFrom) => set({ timeFrom })} />}
            </FormField>
            <FormField label={tf("timeTo")}>
              {(props) => <ChoiceSelect {...props} value={draft.timeTo} noneLabel={tf("any")} options={TIME_MARKS.map((mark) => ({ value: mark, label: mark }))} onChange={(timeTo) => set({ timeTo })} />}
            </FormField>
          </div>
          <p className="text-sm text-muted-foreground">{t("whenHint")}</p>
        </Block>

        <label className="flex min-h-11 items-center gap-3 text-sm font-medium">
          <input type="checkbox" className="size-5 accent-primary" checked={draft.seatsAvailable} onChange={(e) => set({ seatsAvailable: e.target.checked })} />
          {t("seatsAvailable")}
        </label>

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
              onDraft(EMPTY_GROUP_FILTERS);
              onSearch({}, EMPTY_GROUP_FILTERS);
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
