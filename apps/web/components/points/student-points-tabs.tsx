"use client";

import { useTranslations } from "next-intl";
import { useState } from "react";
import { AttendanceHistory } from "@/components/attendance/attendance-history";
import { EmptyNotice } from "@/components/console/states";
import { SelectField } from "@/components/school/fields";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { StudentPointsView } from "./student-points-view";

export interface PointsSchool {
  schoolId: string;
  schoolName: string;
  studentId: string;
}

/**
 * A student's own points page: School points, Home points, Badges and Attendance as tabs (one thing at a time, never added
 * together), for the school picked when the student belongs to several.
 */
export function StudentPointsTabs({ schools }: { schools: readonly PointsSchool[] }) {
  const t = useTranslations("family.points");
  const [studentId, setStudentId] = useState(schools[0]?.studentId ?? "");
  const school = schools.find((s) => s.studentId === studentId) ?? schools[0];
  if (!school) return <EmptyNotice>{t("noSchool")}</EmptyNotice>;
  const { schoolId } = school;
  return (
    <div className="flex flex-col gap-4" data-testid="student-points-tabs">
      {schools.length > 1 ? (
        <SelectField label={t("schoolPicker")} value={school.studentId} onChange={setStudentId} options={schools.map((s) => ({ value: s.studentId, label: s.schoolName }))} className="max-w-sm" />
      ) : null}
      <Tabs key={school.studentId} defaultValue="school" className="gap-4">
        <TabsList aria-label={t("tabs.label")} className="h-11 w-full sm:w-fit">
          <TabsTrigger value="school" className="min-h-9 px-4">
            {t("tabs.school")}
          </TabsTrigger>
          <TabsTrigger value="home" className="min-h-9 px-4">
            {t("tabs.home")}
          </TabsTrigger>
          <TabsTrigger value="badges" className="min-h-9 px-4">
            {t("tabs.badges")}
          </TabsTrigger>
          <TabsTrigger value="attendance" className="min-h-9 px-4">
            {t("tabs.attendance")}
          </TabsTrigger>
        </TabsList>
        <TabsContent value="school">
          <StudentPointsView schoolId={schoolId} studentId={school.studentId} audience="student" only="school" />
        </TabsContent>
        <TabsContent value="home">
          <StudentPointsView schoolId={schoolId} studentId={school.studentId} audience="student" only="home" />
        </TabsContent>
        <TabsContent value="badges">
          <StudentPointsView schoolId={schoolId} studentId={school.studentId} audience="student" only="badges" />
        </TabsContent>
        <TabsContent value="attendance">
          <AttendanceHistory schoolId={schoolId} studentId={school.studentId} audience="student" />
        </TabsContent>
      </Tabs>
    </div>
  );
}
