/**
 * The names the builder shows next to ids (classes, subjects, teachers, rooms), read from the school's own lists, and the
 * helper that reads a keyset-paginated list to its end. Pure apart from the loader the caller passes.
 */
import type { ClassView, StaffView, Subject } from "@/lib/school/queries";
import type { Room } from "./queries";

/** Reads every page of a keyset list (`items`, `nextCursor`), at most `maxPages` of them (a safety stop, never a filter). */
export async function readAllPages<T>(load: (cursor?: string) => Promise<{ items: T[]; nextCursor?: string }>, maxPages = 20): Promise<T[]> {
  const out: T[] = [];
  let cursor: string | undefined;
  for (let page = 0; page < maxPages; page++) {
    const result = await load(cursor);
    out.push(...result.items);
    if (!result.nextCursor || result.nextCursor === cursor) break;
    cursor = result.nextCursor;
  }
  return out;
}

export interface Lookups {
  classes: ClassView[];
  subjects: Subject[];
  /** Active teachers, by user id (what a lesson's `teacherId` is). */
  teachers: { id: string; name: string }[];
  rooms: Room[];
}

/** Teachers a lesson can name: ACTIVE staff of type TEACHER; the lesson's `teacherId` is the person's user id. */
export function teacherOptions(staff: readonly StaffView[]): { id: string; name: string }[] {
  return staff
    .filter((s) => s.staffType === "TEACHER" && s.status === "ACTIVE")
    .map((s) => ({ id: s.userId, name: s.displayName }))
    .sort((a, b) => a.name.localeCompare(b.name) || a.id.localeCompare(b.id));
}

export interface NameIndex {
  className: (id: string | undefined) => string | undefined;
  subjectName: (id: string | undefined) => string | undefined;
  teacherName: (id: string | undefined) => string | undefined;
  roomName: (id: string | undefined) => string | undefined;
}

export function nameIndex(lookups: Pick<Lookups, "classes" | "subjects" | "teachers" | "rooms">): NameIndex {
  const classes = new Map(lookups.classes.map((c) => [c.id, c.name]));
  const subjects = new Map(lookups.subjects.map((s) => [s.id, s.name]));
  const teachers = new Map(lookups.teachers.map((t) => [t.id, t.name]));
  const rooms = new Map(lookups.rooms.map((r) => [r.id, r.name]));
  return {
    className: (id) => (id ? classes.get(id) : undefined),
    subjectName: (id) => (id ? subjects.get(id) : undefined),
    teacherName: (id) => (id ? teachers.get(id) : undefined),
    roomName: (id) => (id ? rooms.get(id) : undefined),
  };
}

/** The subjects of one class, in name order (a class's `subjectIds` against the school's subjects). */
export function subjectsOfClass(cls: Pick<ClassView, "subjectIds"> | undefined, subjects: readonly Subject[]): Subject[] {
  if (!cls) return [];
  const ids = new Set(cls.subjectIds);
  return subjects.filter((s) => ids.has(s.id)).sort((a, b) => a.name.localeCompare(b.name));
}
