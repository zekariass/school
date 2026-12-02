"use client";

import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice } from "@/components/console/states";
import { SelectField } from "@/components/school/fields";
import { assignmentPath } from "@/lib/assignments/paths";
import { WorkList } from "./work-list";

export interface StudentSchool {
  schoolId: string;
  schoolName: string;
  studentId: string;
}

/** "My work": a student's assignments in each of their schools, with what the teacher said. Nothing here is filtered or guessed. */
export function StudentWork({ schools }: { schools: readonly StudentSchool[] }) {
  const t = useTranslations("family.assignments.student");
  const [schoolId, setSchoolId] = useState(schools[0]?.schoolId ?? "");
  const school = schools.find((s) => s.schoolId === schoolId) ?? schools[0];
  if (!school) return <EmptyNotice>{t("notStudent")}</EmptyNotice>;
  return (
    <div className="flex flex-col gap-6">
      <header className="flex flex-col gap-1">
        <h1 className="text-3xl font-bold">{t("title")}</h1>
        <p className="text-muted-foreground">{t("subtitle")}</p>
      </header>
      {schools.length > 1 ? (
        <SelectField label={t("school")} value={school.schoolId} onChange={setSchoolId} options={schools.map((s) => ({ value: s.schoolId, label: s.schoolName }))} className="max-w-sm" />
      ) : (
        <p className="text-sm font-medium text-muted-foreground">{school.schoolName}</p>
      )}
      <WorkList key={school.schoolId} schoolId={school.schoolId} studentId={school.studentId} hrefFor={(a) => assignmentPath(a.schoolId, a.id)} testId="student-work" />
    </div>
  );
}
