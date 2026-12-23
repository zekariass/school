"use client";

import { useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSchool } from "@/components/school/school-context";
import { StudentAvatar } from "@/components/school/student-avatar";
import { errorMessage } from "@/lib/console/errors";
import { CURRICULUM_GC_MS } from "@/lib/curriculum/queries";
import { canOfferMastery } from "@/lib/curriculum/mastery";
import { fetchRoster, sk, type ClassView } from "@/lib/school/queries";
import { cn } from "@/lib/utils";
import { ChipCheck } from "@/components/ui/chip";
import { StudentProgress } from "./student-progress";
import { useCurriculumCapabilities } from "./use-curriculum";

/**
 * The curriculum tab of a class page, for the class's teachers: pick a student, see their mastery and evidence, and (for a
 * teacher who may decide) record a level. The roster is the class's own list; the person's choice lives in state only
 * (never in the address). The record button is offered only for a class the API lists in the curriculum capabilities
 * (`masteryScopes`, the write rule itself): an assistant reads and is not offered it; the API still decides each record.
 */
export function ClassMasteryTab({ cls }: { cls: ClassView }) {
  const t = useTranslations("school.curriculum.classTab");
  const { school } = useSchool();
  const roster = useQuery({ queryKey: sk.classRoster(school.id, cls.id), queryFn: () => fetchRoster(school.id, cls.id), gcTime: CURRICULUM_GC_MS });
  // The API says where the person may record mastery (the same answer the class page's tab already reads: one request, cached).
  const capabilities = useCurriculumCapabilities(school.id);
  const [studentId, setStudentId] = useState<string | null>(null);

  if (roster.isPending) return <LoadingRows rows={3} />;
  if (roster.isError) return <ErrorNotice message={errorMessage(roster.error, t("loadFailed"))} onRetry={() => void roster.refetch()} />;
  const students = roster.data;
  if (students.length === 0) return <EmptyNotice>{t("empty")}</EmptyNotice>;
  const selected = students.find((s) => s.studentId === studentId);

  return (
    <div className="flex flex-col gap-6" data-testid="class-mastery">
      <p className="text-sm text-muted-foreground">{t("help")}</p>
      <ul className="flex flex-wrap gap-2" aria-label={t("students")}>
        {students.map((student) => (
          <li key={student.studentId}>
            <button
              type="button"
              aria-pressed={studentId === student.studentId}
              onClick={() => setStudentId(student.studentId)}
              data-testid="mastery-student"
              className={cn(
                "flex min-h-11 items-center gap-2 rounded-md border-[1.5px] py-1 ps-1 pe-3 text-sm font-semibold",
                studentId === student.studentId ? "border-2 border-primary bg-primary-soft text-brand" : "border-input bg-raised hover:bg-pressed",
              )}
            >
              <StudentAvatar id={student.studentId} name={student.displayName} mediaId={student.avatar?.id} config={student.avatarConfig} size={32} />
              {student.displayName}
              <ChipCheck selected={studentId === student.studentId} />
            </button>
          </li>
        ))}
      </ul>
      {selected ? (
        <StudentProgress
          key={selected.studentId}
          schoolId={school.id}
          studentId={selected.studentId}
          studentName={selected.displayName}
          canRecord={canOfferMastery(capabilities.data, cls.id)}
          headingLevel={3}
        />
      ) : (
        <p role="status" className="text-sm text-muted-foreground">
          {t("pick")}
        </p>
      )}
    </div>
  );
}
