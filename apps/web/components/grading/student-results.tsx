"use client";

import { useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { SelectField } from "@/components/school/fields";
import { errorMessage } from "@/lib/console/errors";
import { childShortName } from "@/lib/family/names";
import { familyKeys, fetchMyChildren, type MyChild } from "@/lib/family/queries";
import { cn } from "@/lib/utils";
import { ResultsList } from "./results-list";
import { ChipCheck } from "@/components/ui/chip";

export interface StudentSchool {
  schoolId: string;
  schoolName: string;
}

/** "My results": a student's published results in each of their schools. Nothing here is filtered or guessed. */
export function StudentResults({ schools }: { schools: readonly StudentSchool[] }) {
  const t = useTranslations("family.grading.student");
  const [schoolId, setSchoolId] = useState(schools[0]?.schoolId ?? "");
  const school = schools.find((s) => s.schoolId === schoolId) ?? schools[0];
  if (!school) return <EmptyNotice>{t("notStudent")}</EmptyNotice>;
  return (
    <div className="flex flex-col gap-6" data-testid="student-results">
      <header className="flex flex-col gap-1">
        <h1 className="text-title1">{t("title")}</h1>
        <p className="text-muted-foreground">{t("subtitle")}</p>
      </header>
      {schools.length > 1 ? (
        <SelectField label={t("school")} value={school.schoolId} onChange={setSchoolId} options={schools.map((s) => ({ value: s.schoolId, label: s.schoolName }))} className="max-w-sm" />
      ) : (
        <p className="text-sm font-medium text-muted-foreground">{school.schoolName}</p>
      )}
      <ResultsList key={school.schoolId} schoolId={school.schoolId} studentId={undefined} />
    </div>
  );
}

/** The children whose academics the guardian may see (the API sends the flag; the screen only follows it). */
function useChildren() {
  const children = useQuery({ queryKey: familyKeys.children, queryFn: fetchMyChildren });
  return { children, kids: children.data?.children.filter((c) => c.permissions.canViewAcademics) ?? [] };
}

/**
 * A guardian's view of a child's results: the child's published results in each of their schools. With several children a chip
 * picks one. What the API does not send (a restricted link, no academics permission, an unpublished mark) is not here and is
 * never guessed.
 */
export function FamilyResults({ initialStudentId, onlySchoolId }: { initialStudentId?: string; onlySchoolId?: string }) {
  const t = useTranslations("family.grading");
  const { children, kids } = useChildren();
  const [picked, setPicked] = useState<string | null>(initialStudentId ?? null);

  if (children.isPending) return <LoadingRows rows={3} />;
  if (children.isError) return <ErrorNotice message={errorMessage(children.error, t("loadFailed"))} onRetry={() => void children.refetch()} />;
  if (kids.length === 0) return <EmptyNotice>{t("noChildren")}</EmptyNotice>;
  const child = kids.find((k) => k.studentId === picked) ?? kids[0]!;
  const schools = child.schools.filter((s) => !onlySchoolId || s.schoolId === onlySchoolId);

  return (
    <section aria-labelledby="family-results-title" className="flex flex-col gap-4" data-testid="family-results">
      <header className="flex flex-col gap-1">
        <h1 id="family-results-title" className="text-title1">
          {t("title")}
        </h1>
        <p className="text-muted-foreground">{t("subtitle")}</p>
      </header>
      {kids.length > 1 ? <ChildChips kids={kids} selected={child.studentId} onPick={setPicked} label={t("filter")} /> : null}
      {schools.length === 0 ? (
        <EmptyNotice>{t("noSchools")}</EmptyNotice>
      ) : (
        schools.map((school) => (
          <div key={`${child.studentId}-${school.schoolId}`} className="flex flex-col gap-3">
            {child.schools.length > 1 ? <h2 className="text-heading">{school.schoolName}</h2> : null}
            <ResultsList schoolId={school.schoolId} studentId={child.studentId} testId={`family-results-${school.schoolId}`} />
          </div>
        ))
      )}
    </section>
  );
}

function ChildChips({ kids, selected, onPick, label }: { kids: readonly MyChild[]; selected: string; onPick: (id: string) => void; label: string }) {
  return (
    <div role="group" aria-label={label} className="flex flex-wrap gap-2">
      {kids.map((child) => (
        <button
          key={child.studentId}
          type="button"
          aria-pressed={selected === child.studentId}
          onClick={() => onPick(child.studentId)}
          data-testid={`results-child-${child.studentId}`}
          className={cn("inline-flex min-h-11 items-center justify-center gap-2 rounded-md border-[1.5px] px-4 text-sm font-medium", selected === child.studentId ? "border-2 border-primary bg-primary-soft text-brand" : "border-input bg-raised hover:bg-pressed")}
        >
          <ChipCheck selected={selected === child.studentId} />
          {childShortName(child, kids)}
        </button>
      ))}
    </div>
  );
}
