"use client";

import { useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { errorMessage } from "@/lib/console/errors";
import { familyKeys, fetchMyChildren, type MyChild } from "@/lib/family/queries";
import { withActiveSchools } from "@/lib/family/schools";
import { familyAssignmentPath, familyWorkPath } from "@/lib/assignments/paths";
import { childShortName } from "@/lib/family/names";
import { cn } from "@/lib/utils";
import { WorkAssignment } from "./work-assignment";
import { WorkList } from "./work-list";
import { ChipCheck } from "@/components/ui/chip";

/** The children whose academics the guardian may see (the API sends the flag; the screen only follows it). */
function useChildren() {
  const children = useQuery({ queryKey: familyKeys.children, queryFn: fetchMyChildren });
  // A school that marked the child transferred offers nothing of its work (M35).
  return { children, kids: children.data?.children.filter((c) => c.permissions.canViewAcademics).map(withActiveSchools) ?? [] };
}

/**
 * A guardian's view of a child's work: the child's assignments in each of their schools, newest first, with the teacher's
 * feedback one tap away. With several children a chip picks one. What the API does not send (a restricted link, no academics
 * permission) is not here and is not guessed.
 */
export function FamilyWork({ initialStudentId }: { initialStudentId?: string }) {
  const t = useTranslations("family.assignments");
  const { children, kids } = useChildren();
  const [picked, setPicked] = useState<string | null>(initialStudentId ?? null);

  if (children.isPending) return <LoadingRows rows={3} />;
  if (children.isError) return <ErrorNotice message={errorMessage(children.error, t("loadFailed"))} onRetry={() => void children.refetch()} />;
  if (kids.length === 0) return <EmptyNotice>{t("noChildren")}</EmptyNotice>;
  const child = kids.find((k) => k.studentId === picked) ?? kids[0]!;

  return (
    <section aria-labelledby="family-work-title" className="flex flex-col gap-4" data-testid="family-work">
      <header className="flex flex-col gap-1">
        <h1 id="family-work-title" className="text-title1">
          {t("title")}
        </h1>
        <p className="text-muted-foreground">{t("subtitle")}</p>
      </header>
      {kids.length > 1 ? <ChildChips kids={kids} selected={child.studentId} onPick={setPicked} label={t("filter")} /> : null}
      {child.schools.length === 0 ? (
        <EmptyNotice>{t("noSchools")}</EmptyNotice>
      ) : (
        child.schools.map((school) => (
          <div key={`${child.studentId}-${school.schoolId}`} className="flex flex-col gap-3">
            {child.schools.length > 1 ? <h2 className="text-heading">{school.schoolName}</h2> : null}
            <WorkList
              schoolId={school.schoolId}
              studentId={child.studentId}
              hrefFor={(a) => familyAssignmentPath(child.studentId, a.schoolId, a.id)}
              testId={`family-work-${school.schoolId}`}
            />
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
          data-testid={`work-child-${child.studentId}`}
          className={cn("inline-flex min-h-10 items-center justify-center gap-2 rounded-md border-[1.5px] px-4 text-sm font-medium", selected === child.studentId ? "border-2 border-primary bg-primary-soft text-brand" : "border-input bg-raised hover:bg-pressed")}
        >
          <ChipCheck selected={selected === child.studentId} />
          {childShortName(child, kids)}
        </button>
      ))}
    </div>
  );
}

/**
 * The page a notification opens for a guardian (`/assignments/{schoolId}/{assignmentId}`, no child named): the guardian's
 * children of that school; with one the work opens, with several a chip picks the child. The API still decides what the
 * child's page shows.
 */
export function FamilyAssignmentResolver({ schoolId, assignmentId }: { schoolId: string; assignmentId: string }) {
  const t = useTranslations("family.assignments");
  const { children, kids } = useChildren();
  const [picked, setPicked] = useState<string | null>(null);

  if (children.isPending) return <LoadingRows rows={3} />;
  if (children.isError) return <ErrorNotice message={errorMessage(children.error, t("loadFailed"))} onRetry={() => void children.refetch()} />;
  const here = kids.filter((k) => k.schools.some((s) => s.schoolId === schoolId));
  if (here.length === 0) return <EmptyNotice>{t("noChildren")}</EmptyNotice>;
  const child = here.find((k) => k.studentId === picked) ?? here[0]!;
  return (
    <div className="flex flex-col gap-4">
      {here.length > 1 ? <ChildChips kids={here} selected={child.studentId} onPick={setPicked} label={t("filter")} /> : null}
      <WorkAssignment key={child.studentId} schoolId={schoolId} assignmentId={assignmentId} studentId={child.studentId} forChild backHref={familyWorkPath(child.studentId)} backLabel={t("back")} />
    </div>
  );
}
