"use client";

import { useQuery } from "@tanstack/react-query";
import { RepeatIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { SelectField } from "@/components/school/fields";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { canChangeOn } from "@/lib/timetable/lessons";
import type { Lookups } from "@/lib/timetable/lookups";
import { fetchClassWeek, fetchMyLessons, fetchRoomWeek, fetchTeacherWeek, TIMETABLE_GC_MS, tk, type Lesson } from "@/lib/timetable/queries";
import { fetchClasses } from "@/lib/school/queries";
import { readAllPages } from "@/lib/timetable/lookups";
import { OverrideDialog, type OverridePreset } from "./override-dialog";
import { WeekPanel } from "./week-view";

/** The caller's own lessons (those they teach or take over, or the classes they study in); a guardian names a child. */
export function MyLessons({
  schoolId,
  studentId = null,
  initialDate,
  today,
  timeZone,
}: {
  schoolId: string;
  studentId?: string | null;
  initialDate: string;
  today: string;
  timeZone: string;
}) {
  const t = useTranslations("school.timetable.my");
  return (
    <WeekPanel
      // a different child is a different screen: the week starts again
      key={studentId ?? "me"}
      initialDate={initialDate}
      today={today}
      displayZone={timeZone}
      queryKey={(from, to) => tk.my(schoolId, from, to, studentId)}
      load={(from, to) => fetchMyLessons(schoolId, from, to, studentId)}
      showClass
      emptyText={studentId ? t("emptyChild") : t("empty")}
    />
  );
}

/** The classes the caller may see (a teacher's own, a manager's all), for the class week's picker. */
export function useVisibleClasses() {
  const { school } = useSchool();
  return useQuery({
    queryKey: [...tk.all(school.id), "lookup", "classes"] as const,
    queryFn: () => readAllPages((cursor) => fetchClasses(school.id, { status: "ACTIVE" }, cursor, 100)),
    gcTime: TIMETABLE_GC_MS,
  });
}

/**
 * One class's week. A manager also gets "Change this lesson" on every lesson from today on (the substitute, the cancelled
 * lesson, the other room), which opens the override dialog.
 */
export function ClassWeek({
  initialDate,
  today,
  timeZone,
  canManage,
  lookups,
}: {
  initialDate: string;
  today: string;
  timeZone: string;
  canManage: boolean;
  lookups: Lookups;
}) {
  const t = useTranslations("school.timetable.classWeek");
  const tw = useTranslations("school.timetable.week");
  const { school } = useSchool();
  const classes = useVisibleClasses();
  const [classId, setClassId] = useState("");
  const [override, setOverride] = useState<OverridePreset | null>(null);

  if (classes.isPending) return <LoadingRows rows={2} />;
  if (classes.isError) return <ErrorNotice message={errorMessage(classes.error, t("loadFailed"))} onRetry={() => void classes.refetch()} />;
  if (classes.data.length === 0) return <EmptyNotice>{t("noClasses")}</EmptyNotice>;
  const current = classId || classes.data[0]!.id;

  return (
    <div className="flex flex-col gap-4">
      <SelectField
        label={t("class")}
        value={current}
        onChange={setClassId}
        options={classes.data.map((c) => ({ value: c.id, label: c.name }))}
        className="max-w-sm"
      />
      <WeekPanel
        key={current}
        initialDate={initialDate}
        today={today}
        displayZone={timeZone}
        // the API answers the week that holds the date it is given
        queryKey={(from) => tk.classWeek(school.id, current, from)}
        load={(from) => fetchClassWeek(school.id, current, from)}
        showClass={false}
        emptyText={t("empty")}
        renderAction={
          canManage
            ? (lesson: Lesson) =>
                canChangeOn(lesson.date, today) ? (
                  <Button
                    size="sm"
                    variant="outline"
                    className="min-h-11 self-start"
                    onClick={() => setOverride({ classId: lesson.classId, entryId: lesson.entryId, date: lesson.date })}
                  >
                    <RepeatIcon className="size-4" aria-hidden />
                    {tw("change")}
                  </Button>
                ) : null
            : undefined
        }
      />
      {override ? <OverrideDialog lookups={lookups} today={today} preset={override} onClose={() => setOverride(null)} /> : null}
    </div>
  );
}

/** One teacher's lessons and substitutions (managers; a teacher reads their own in "My lessons"). */
export function TeacherWeek({ initialDate, today, timeZone, lookups }: { initialDate: string; today: string; timeZone: string; lookups: Lookups }) {
  const t = useTranslations("school.timetable.teacherWeek");
  const { school } = useSchool();
  const [teacherId, setTeacherId] = useState("");
  if (lookups.teachers.length === 0) return <EmptyNotice>{t("noTeachers")}</EmptyNotice>;
  const current = teacherId || lookups.teachers[0]!.id;
  return (
    <div className="flex flex-col gap-4">
      <SelectField label={t("teacher")} value={current} onChange={setTeacherId} options={lookups.teachers.map((x) => ({ value: x.id, label: x.name }))} className="max-w-sm" />
      <WeekPanel
        key={current}
        initialDate={initialDate}
        today={today}
        displayZone={timeZone}
        queryKey={(from, to) => tk.teacherWeek(school.id, current, from, to)}
        load={(from, to) => fetchTeacherWeek(school.id, current, from, to)}
        showClass
        emptyText={t("empty")}
      />
    </div>
  );
}

/** One room's lessons, room changes included (managers). */
export function RoomWeek({ initialDate, today, timeZone, lookups }: { initialDate: string; today: string; timeZone: string; lookups: Lookups }) {
  const t = useTranslations("school.timetable.roomWeek");
  const { school } = useSchool();
  const [roomId, setRoomId] = useState("");
  const rooms = lookups.rooms.filter((r) => r.active);
  if (rooms.length === 0) return <EmptyNotice>{t("noRooms")}</EmptyNotice>;
  const current = roomId || rooms[0]!.id;
  return (
    <div className="flex flex-col gap-4">
      <SelectField label={t("room")} value={current} onChange={setRoomId} options={rooms.map((r) => ({ value: r.id, label: r.name }))} className="max-w-sm" />
      <WeekPanel
        key={current}
        initialDate={initialDate}
        today={today}
        displayZone={timeZone}
        queryKey={(from, to) => tk.roomWeek(school.id, current, from, to)}
        load={(from, to) => fetchRoomWeek(school.id, current, from, to)}
        showClass
        emptyText={t("empty")}
      />
    </div>
  );
}
