"use client";

import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice } from "@/components/console/states";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { byTerm, newestFirst, subjectSections, type SubjectSection, type TermGroup } from "@/lib/grading/family";
import type { FamilyPeriodGrade, FamilyPeriodResult, FamilyResult } from "@/lib/grading/types";
import { cn } from "@/lib/utils";
import { PeriodLine, PeriodResultCard, ResultCard } from "./result-cards";
import { ChipCheck } from "@/components/ui/chip";

export type ResultsTab = "terms" | "subjects" | "latest";

/**
 * What was published, three ways to read it instead of one long page: by term (one term at a time, with the school's result for
 * the period and each subject's marks in it), by subject (one subject at a time, with every term's line) and the latest results
 * across subjects. It starts on the terms when the school has published anything for a term, otherwise on the subjects. All three
 * read the same data exactly as the API sent it; nothing is filtered, summed or ranked here.
 */
export function ResultsTabs({
  results,
  lines,
  overall,
  defaultTab,
  defaultKey,
}: {
  results: readonly FamilyResult[];
  lines: readonly FamilyPeriodGrade[];
  overall: readonly FamilyPeriodResult[];
  /** The tab to open (tests and links); otherwise terms when a term has anything, else subjects. */
  defaultTab?: ResultsTab;
  /** The term or subject to open in that tab; otherwise the newest term, or the first subject. */
  defaultKey?: string;
}) {
  const t = useTranslations("family.grading.tabs");
  const terms = byTerm(results, lines, overall);
  const subjects = subjectSections(results, lines);
  const hasTerms = terms.some((g) => g.key !== "");
  const tab = defaultTab ?? (hasTerms ? "terms" : "subjects");
  const [termKey, setTermKey] = useState(tab === "terms" ? defaultKey : undefined);
  const [subjectKey, setSubjectKey] = useState(tab === "subjects" ? defaultKey : undefined);
  const latest = newestFirst(results);

  return (
    <Tabs defaultValue={tab} className="gap-4" data-testid="results-tabs">
      <TabsList aria-label={t("label")} className="h-11 w-full sm:w-fit">
        <TabsTrigger value="terms" className="min-h-9 px-4" data-testid="results-tab-terms">
          {t("terms")}
        </TabsTrigger>
        <TabsTrigger value="subjects" className="min-h-9 px-4" data-testid="results-tab-subjects">
          {t("subjects")}
        </TabsTrigger>
        <TabsTrigger value="latest" className="min-h-9 px-4" data-testid="results-tab-latest">
          {t("latest")}
        </TabsTrigger>
      </TabsList>

      <TabsContent value="terms" className="flex flex-col gap-4">
        <TermsView terms={terms} selected={termKey} onSelect={setTermKey} />
      </TabsContent>
      <TabsContent value="subjects" className="flex flex-col gap-4">
        <SubjectsView subjects={subjects} selected={subjectKey} onSelect={setSubjectKey} />
      </TabsContent>
      <TabsContent value="latest" className="flex flex-col gap-3">
        {latest.length === 0 ? (
          <EmptyNotice>{t("noResultsYet")}</EmptyNotice>
        ) : (
          <ul className="grid gap-3 md:grid-cols-2" data-testid="results-latest">
            {latest.map((result) => (
              <ResultCard key={result.assessmentId} result={result} showSubject />
            ))}
          </ul>
        )}
      </TabsContent>
    </Tabs>
  );
}

function TermsView({ terms, selected, onSelect }: { terms: readonly TermGroup[]; selected: string | undefined; onSelect: (key: string) => void }) {
  const t = useTranslations("family.grading");
  const term = terms.find((g) => g.key === selected) ?? terms[0];
  if (!term) return <EmptyNotice>{t("tabs.noTermYet")}</EmptyNotice>;
  const sections = subjectSections(term.results, term.lines);
  const name = (g: TermGroup) => (g.key === "" ? t("tabs.otherResults") : (g.name ?? t("period.unnamed")));
  return (
    <>
      {terms.length > 1 ? <Chips label={t("tabs.termPicker")} items={terms.map((g) => ({ key: g.key, label: name(g) }))} selected={term.key} onPick={onSelect} testId="term-chip" /> : null}
      <div className="flex flex-col gap-6" data-testid="results-term">
        {term.overall.length > 0 ? (
          <ul className="grid gap-3 md:grid-cols-2">
            {term.overall.map((r) => (
              <PeriodResultCard key={`${r.classId}-${r.academicPeriodId}`} result={r} />
            ))}
          </ul>
        ) : null}
        {sections.length === 0 && term.overall.length === 0 ? <EmptyNotice>{t("tabs.noTermResults")}</EmptyNotice> : null}
        {sections.map((section) => (
          <SubjectBlock key={section.key || "none"} section={section} />
        ))}
      </div>
    </>
  );
}

function SubjectsView({ subjects, selected, onSelect }: { subjects: readonly SubjectSection[]; selected: string | undefined; onSelect: (key: string) => void }) {
  const t = useTranslations("family.grading");
  const subject = subjects.find((s) => s.key === selected) ?? subjects[0];
  if (!subject) return <EmptyNotice>{t("tabs.noResultsYet")}</EmptyNotice>;
  return (
    <>
      {subjects.length > 1 ? (
        <Chips label={t("tabs.subjectPicker")} items={subjects.map((s) => ({ key: s.key, label: s.name ?? t("noSubject") }))} selected={subject.key} onPick={onSelect} testId="subject-chip" />
      ) : null}
      <SubjectBlock section={subject} />
    </>
  );
}

/** One subject: its period lines (the school's grade for a term), then the assessments. */
function SubjectBlock({ section }: { section: SubjectSection }) {
  const t = useTranslations("family.grading");
  const id = `subject-${section.key || "none"}`;
  return (
    <section aria-labelledby={id} className="flex flex-col gap-3" data-testid="results-subject">
      <h2 id={id} className="text-heading">
        {section.name ?? t("noSubject")}
      </h2>
      {section.lines.map((line) => (
        <PeriodLine key={`${line.classId}-${line.academicPeriodId}`} line={line} />
      ))}
      {section.results.length > 0 ? (
        <ul className="grid gap-3 md:grid-cols-2">
          {section.results.map((result) => (
            <ResultCard key={result.assessmentId} result={result} />
          ))}
        </ul>
      ) : null}
    </section>
  );
}

/** A row of choices that scrolls sideways on a phone; one is always picked. */
function Chips({ label, items, selected, onPick, testId }: { label: string; items: readonly { key: string; label: string }[]; selected: string; onPick: (key: string) => void; testId: string }) {
  return (
    <div role="group" aria-label={label} className="-mx-1 flex gap-2 overflow-x-auto px-1 pb-1">
      {items.map((item) => (
        <button
          key={item.key || "none"}
          type="button"
          aria-pressed={selected === item.key}
          onClick={() => onPick(item.key)}
          data-testid={testId}
          className={cn(
            "inline-flex min-h-11 items-center justify-center gap-2 shrink-0 rounded-md border-[1.5px] px-4 text-sm font-medium whitespace-nowrap",
            selected === item.key ? "border-2 border-primary bg-primary-soft text-brand" : "border-input bg-raised hover:bg-pressed",
          )}
        >
          <ChipCheck selected={selected === item.key} />
          {item.label}
        </button>
      ))}
    </div>
  );
}
