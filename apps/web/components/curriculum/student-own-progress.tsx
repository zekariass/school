"use client";

import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice } from "@/components/console/states";
import { SelectField } from "@/components/school/fields";
import { StudentProgress } from "./student-progress";

export interface OwnSchool {
  schoolId: string;
  schoolName: string;
  studentId: string;
}

/** A student's own mastery and evidence, per school they study in. The API shows a student their own and no one else's. */
export function StudentOwnProgress({ schools }: { schools: readonly OwnSchool[] }) {
  const t = useTranslations("school.curriculum.own");
  const [schoolId, setSchoolId] = useState(schools[0]?.schoolId ?? "");
  const school = schools.find((s) => s.schoolId === schoolId) ?? schools[0];
  if (!school) return <EmptyNotice>{t("notStudent")}</EmptyNotice>;
  return (
    <div className="flex flex-col gap-5">
      <header className="flex flex-col gap-1">
        <h1 className="text-3xl font-bold">{t("title")}</h1>
        <p className="text-muted-foreground">{t("subtitle")}</p>
      </header>
      {schools.length > 1 ? (
        <SelectField label={t("school")} value={school.schoolId} onChange={setSchoolId} options={schools.map((s) => ({ value: s.schoolId, label: s.schoolName }))} className="max-w-sm" />
      ) : (
        <p className="text-sm font-medium text-muted-foreground">{school.schoolName}</p>
      )}
      <StudentProgress key={school.schoolId} schoolId={school.schoolId} studentId={school.studentId} headingLevel={2} />
    </div>
  );
}
