"use client";

import { useQuery } from "@tanstack/react-query";
import { useMemo } from "react";
import { useSchool } from "@/components/school/school-context";
import { fetchClasses, fetchStaff, fetchSubjects } from "@/lib/school/queries";
import { nameIndex, readAllPages, teacherOptions, type Lookups, type NameIndex } from "@/lib/timetable/lookups";
import { fetchCapabilities, fetchRooms, TIMETABLE_GC_MS, tk } from "@/lib/timetable/queries";
import { localDateIn } from "@/lib/timetable/week";

const PAGE = 100;

/** A school's timetable switches: on or off, whether the caller manages it, and the school's zone (also for a guardian's child's school). */
export function useCapabilitiesOf(schoolId: string, enabled = true) {
  return useQuery({ queryKey: tk.capabilities(schoolId), queryFn: () => fetchCapabilities(schoolId), enabled, gcTime: TIMETABLE_GC_MS });
}

/** The workspace school's timetable switches. */
export function useCapabilities() {
  const { school } = useSchool();
  return useCapabilitiesOf(school.id);
}

/** Today's date in a school's zone (the capabilities' zone), read once per zone. */
export function useToday(timeZone: string): string {
  return useMemo(() => localDateIn(timeZone, new Date()), [timeZone]);
}

const lookupKey = (schoolId: string, name: string) => [...tk.all(schoolId), "lookup", name] as const;

/**
 * The lists the builder and the manager's pickers need: the school's active classes, its subjects, its active teachers and
 * its rooms. Only managers ask (`enabled`), because they are the people who build and change the timetable.
 */
export function useLookups(enabled: boolean): { lookups: Lookups; names: NameIndex; pending: boolean; failed: boolean; refetch: () => void } {
  const { school } = useSchool();
  const classes = useQuery({
    queryKey: lookupKey(school.id, "classes"),
    queryFn: () => readAllPages((cursor) => fetchClasses(school.id, { status: "ACTIVE" }, cursor, PAGE)),
    enabled,
    gcTime: TIMETABLE_GC_MS,
  });
  const subjects = useQuery({ queryKey: lookupKey(school.id, "subjects"), queryFn: () => fetchSubjects(school.id), enabled, gcTime: TIMETABLE_GC_MS });
  const staff = useQuery({
    queryKey: lookupKey(school.id, "teachers"),
    queryFn: () => readAllPages((cursor) => fetchStaff(school.id, { staffType: "TEACHER", status: "ACTIVE" }, cursor, PAGE)),
    enabled,
    gcTime: TIMETABLE_GC_MS,
  });
  const rooms = useQuery({ queryKey: tk.rooms(school.id), queryFn: () => fetchRooms(school.id), enabled, gcTime: TIMETABLE_GC_MS });

  const lookups = useMemo<Lookups>(
    () => ({
      classes: classes.data ?? [],
      subjects: subjects.data ?? [],
      teachers: teacherOptions(staff.data ?? []),
      rooms: rooms.data ?? [],
    }),
    [classes.data, subjects.data, staff.data, rooms.data],
  );
  const names = useMemo(() => nameIndex(lookups), [lookups]);
  const all = [classes, subjects, staff, rooms];
  return {
    lookups,
    names,
    pending: enabled && all.some((q) => q.isPending),
    failed: all.some((q) => q.isError),
    refetch: () => all.forEach((q) => void q.refetch()),
  };
}
