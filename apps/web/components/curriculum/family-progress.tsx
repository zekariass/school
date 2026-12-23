"use client";

import { useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { errorMessage } from "@/lib/console/errors";
import { CURRICULUM_GC_MS } from "@/lib/curriculum/queries";
import { familyKeys, fetchMyChildren } from "@/lib/family/queries";
import { cn } from "@/lib/utils";
import { StudentProgress } from "./student-progress";
import { childShortName } from "@/lib/family/names";
import { ChipCheck } from "@/components/ui/chip";

/**
 * A guardian's view of what their children have reached: for each child they may see the academics of, the level the
 * teachers recorded on each objective and the evidence behind it. Exactly what the API answers for this guardian (the
 * teacher's note is not part of it); the page decides nothing. A guardian with several children picks one.
 */
export function FamilyProgress({ initialStudentId }: { initialStudentId?: string }) {
  const t = useTranslations("family.progress");
  const children = useQuery({ queryKey: familyKeys.children, queryFn: fetchMyChildren, gcTime: CURRICULUM_GC_MS });
  const [picked, setPicked] = useState<string | null>(initialStudentId ?? null);

  if (children.isPending) return <LoadingRows rows={3} />;
  if (children.isError) return <ErrorNotice message={errorMessage(children.error, t("loadFailed"))} onRetry={() => void children.refetch()} />;
  const kids = children.data.children.filter((c) => c.permissions.canViewAcademics);
  if (kids.length === 0) return <EmptyNotice>{t("noChildren")}</EmptyNotice>;
  const selected = kids.find((c) => c.studentId === picked) ?? (kids.length === 1 ? kids[0]! : null);

  return (
    <section aria-labelledby="family-progress-title" className="flex flex-col gap-5" data-testid="family-progress">
      <header className="flex flex-col gap-1">
        <h1 id="family-progress-title" className="text-title1">
          {t("title")}
        </h1>
        <p className="text-muted-foreground">{t("subtitle")}</p>
      </header>
      {kids.length > 1 ? (
        <div role="group" aria-label={t("filter")} className="flex flex-wrap gap-2">
          {kids.map((child) => (
            <button
              key={child.studentId}
              type="button"
              aria-pressed={selected?.studentId === child.studentId}
              onClick={() => setPicked(child.studentId)}
              data-testid={`progress-child-${child.studentId}`}
              className={cn("inline-flex min-h-11 items-center justify-center gap-2 rounded-md border-[1.5px] px-4 text-sm font-medium", selected?.studentId === child.studentId ? "border-2 border-primary bg-primary-soft text-brand" : "border-input bg-raised hover:bg-pressed")}
            >
              <ChipCheck selected={selected?.studentId === child.studentId} />
              {childShortName(child, kids)}
            </button>
          ))}
        </div>
      ) : null}
      {selected ? (
        selected.schools.length === 0 ? (
          <EmptyNotice>{t("noSchool")}</EmptyNotice>
        ) : (
          selected.schools.map((school) => (
            <div key={school.schoolId} className="flex flex-col gap-2">
              {selected.schools.length > 1 ? <p className="text-sm font-semibold text-muted-foreground">{school.schoolName}</p> : null}
              <StudentProgress schoolId={school.schoolId} studentId={selected.studentId} studentName={childShortName(selected, kids)} headingLevel={2} />
            </div>
          ))
        )
      ) : (
        <p role="status" className="text-sm text-muted-foreground">
          {t("pick")}
        </p>
      )}
    </section>
  );
}
