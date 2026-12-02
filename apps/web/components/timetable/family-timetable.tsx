"use client";

import { useQueries, useQuery } from "@tanstack/react-query";
import { CalendarClockIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { SelectField } from "@/components/school/fields";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { familyKeys, fetchMyChildren } from "@/lib/family/queries";
import { withActiveSchools } from "@/lib/family/schools";
import { fetchCapabilities, TIMETABLE_GC_MS, tk } from "@/lib/timetable/queries";
import { startDate } from "@/lib/timetable/week";
import { useCapabilitiesOf, useToday } from "./use-timetable";
import { MyLessons } from "./week-screens";

/**
 * A guardian's view of a child's lessons: pick the child (and the school, when the child is at more than one), then the week.
 * What the child's classes are, and whether the school has the timetable on, is the API's answer; a child whose link does not
 * allow academics is not offered.
 */
export function FamilyTimetable({ initialDate, studentId }: { initialDate?: string | null; studentId?: string | null }) {
  const t = useTranslations("school.timetable.family");
  const children = useQuery({ queryKey: familyKeys.children, queryFn: fetchMyChildren });
  const [childId, setChildId] = useState(studentId ?? "");
  const [schoolId, setSchoolId] = useState("");

  if (children.isPending) return <LoadingRows rows={3} />;
  if (children.isError) return <ErrorNotice message={errorMessage(children.error, t("loadFailed"))} onRetry={() => void children.refetch()} />;
  const eligible = children.data.children.map(withActiveSchools).filter((c) => c.permissions.canViewAcademics && c.schools.length > 0);
  if (eligible.length === 0) return <EmptyNotice icon={CalendarClockIcon}>{t("none")}</EmptyNotice>;
  const child = eligible.find((c) => c.studentId === childId) ?? eligible[0]!;
  const school = child.schools.find((s) => s.schoolId === schoolId) ?? child.schools[0]!;

  return (
    <div className="flex flex-col gap-4">
      <h1 className="flex items-center gap-3 text-2xl font-bold">
        <CalendarClockIcon className="size-6 text-primary" aria-hidden />
        {t("title")}
      </h1>
      <div className="flex flex-wrap gap-4">
        {eligible.length > 1 ? (
          <SelectField
            label={t("child")}
            value={child.studentId}
            onChange={(v) => {
              setChildId(v);
              setSchoolId("");
            }}
            options={eligible.map((c) => ({ value: c.studentId, label: c.displayName }))}
            className="w-64 max-w-full"
          />
        ) : null}
        {child.schools.length > 1 ? (
          <SelectField
            label={t("school")}
            value={school.schoolId}
            onChange={setSchoolId}
            options={child.schools.map((s) => ({ value: s.schoolId, label: s.schoolName }))}
            className="w-64 max-w-full"
          />
        ) : null}
      </div>
      <ChildWeek key={`${child.studentId}-${school.schoolId}`} schoolId={school.schoolId} studentId={child.studentId} initialDate={initialDate ?? null} />
    </div>
  );
}

function ChildWeek({ schoolId, studentId, initialDate }: { schoolId: string; studentId: string; initialDate: string | null }) {
  const t = useTranslations("school.timetable.family");
  const caps = useCapabilitiesOf(schoolId);
  const zone = caps.data?.timeZone ?? "UTC";
  const today = useToday(zone);
  if (caps.isPending) return <LoadingRows rows={3} />;
  if (caps.isError) return <ErrorNotice message={errorMessage(caps.error, t("loadFailed"))} onRetry={() => void caps.refetch()} />;
  if (!caps.data.enabled) return <EmptyNotice icon={CalendarClockIcon}>{t("off")}</EmptyNotice>;
  return <MyLessons schoolId={schoolId} studentId={studentId} initialDate={startDate(initialDate, zone, new Date())} today={today} timeZone={zone} />;
}

/**
 * A link from a child's page to the child's lessons, shown only when one of the child's schools has the timetable on (the
 * API's capabilities answer; the feature ships off).
 */
export function FamilyTimetableLink({ schoolIds, studentId }: { schoolIds: readonly string[]; studentId: string }) {
  const t = useTranslations("school.timetable.family");
  const answers = useQueries({
    queries: schoolIds.map((id) => ({ queryKey: tk.capabilities(id), queryFn: () => fetchCapabilities(id), gcTime: TIMETABLE_GC_MS, retry: false })),
  });
  if (!answers.some((a) => a.data?.enabled)) return null;
  return (
    <Link
      href={`/family/timetable?child=${studentId}`}
      className="inline-flex min-h-11 items-center gap-2 self-start rounded-xl border px-4 text-sm font-semibold hover:bg-accent"
      data-testid="child-timetable-link"
    >
      <CalendarClockIcon className="size-4" aria-hidden />
      {t("link")}
    </Link>
  );
}
