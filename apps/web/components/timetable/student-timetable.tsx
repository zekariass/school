"use client";

import { CalendarClockIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { SelectField } from "@/components/school/fields";
import { errorMessage } from "@/lib/console/errors";
import { startDate } from "@/lib/timetable/week";
import { useCapabilitiesOf, useToday } from "./use-timetable";
import { useTimetableSchools } from "./use-timetable-available";
import { MyLessons } from "./week-screens";

export interface TimetableSchool {
  schoolId: string;
  schoolName: string;
}

/**
 * A student's own week of lessons (`GET /schools/{id}/timetable/my`, the classes they study in), per school they belong to and
 * where the school has the timetable on. The week starts on today in the school's zone, or on the date a "lesson changed"
 * notification named. What the lessons are is the API's answer; nothing here is stored or put in an address.
 */
export function StudentTimetable({ schools, initialDate }: { schools: readonly TimetableSchool[]; initialDate?: string | null }) {
  const t = useTranslations("school.timetable.student");
  const enabled = useTimetableSchools(schools.map((s) => s.schoolId));
  const [picked, setPicked] = useState("");
  const options = schools.filter((s) => enabled.includes(s.schoolId));
  const school = options.find((s) => s.schoolId === picked) ?? options[0];

  return (
    <section className="flex flex-col gap-4" aria-labelledby="student-timetable-title" data-testid="student-timetable">
      <header className="flex flex-col gap-1">
        <h1 id="student-timetable-title" className="flex items-center gap-3 text-3xl font-bold">
          <CalendarClockIcon className="size-7 text-primary" aria-hidden />
          {t("title")}
        </h1>
        <p className="text-muted-foreground">{t("subtitle")}</p>
      </header>
      {!school ? (
        <EmptyNotice icon={CalendarClockIcon}>{t("off")}</EmptyNotice>
      ) : (
        <>
          {options.length > 1 ? (
            <SelectField label={t("school")} value={school.schoolId} onChange={setPicked} options={options.map((s) => ({ value: s.schoolId, label: s.schoolName }))} className="max-w-sm" />
          ) : (
            <p className="text-sm font-medium text-muted-foreground">{school.schoolName}</p>
          )}
          <SchoolWeek key={school.schoolId} schoolId={school.schoolId} initialDate={initialDate ?? null} />
        </>
      )}
    </section>
  );
}

function SchoolWeek({ schoolId, initialDate }: { schoolId: string; initialDate: string | null }) {
  const t = useTranslations("school.timetable.student");
  const caps = useCapabilitiesOf(schoolId);
  const zone = caps.data?.timeZone ?? "UTC";
  const today = useToday(zone);
  if (caps.isPending) return <LoadingRows rows={3} />;
  if (caps.isError) return <ErrorNotice message={errorMessage(caps.error, t("loadFailed"))} onRetry={() => void caps.refetch()} />;
  if (!caps.data.enabled) return <EmptyNotice icon={CalendarClockIcon}>{t("off")}</EmptyNotice>;
  return <MyLessons schoolId={schoolId} initialDate={startDate(initialDate, zone, new Date())} today={today} timeZone={zone} />;
}
