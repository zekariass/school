import { isCivilDate } from './week';

/**
 * Timetable notifications. The push names no subject, class, child, teacher or room, only the school: its `data.path` is
 * `/timetable` (`TIMETABLE_PUBLISHED`), `/timetable?date=YYYY-MM-DD` (`TIMETABLE_LESSON_CHANGED` to a substitute) or
 * `/timetable/classes/{classId}?date=YYYY-MM-DD` (`TIMETABLE_LESSON_CHANGED` to the class's guardians), and `data.schoolId`.
 * Pure: `lib/notifications/routes.ts` uses it.
 */

const UUID = '[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}';
export const TIMETABLE_PATH = '/timetable';
const CLASS_WEEK_PATH = new RegExp(`^/timetable/classes/(${UUID})$`);
const DATE_PARAM = /(?:^|[?&])date=([^&#]*)/;

/** The plain date a path's query names, or null (anything but `YYYY-MM-DD` is dropped, never followed). */
export function dateFromPath(path: string): string | null {
  const query = path.split('#')[0]?.split('?')[1];
  if (!query) return null;
  const value = DATE_PARAM.exec(`?${query}`)?.[1];
  return value && isCivilDate(value) ? value : null;
}

/** Whether a notification path (without its query) is a timetable path. */
export const isTimetablePath = (pathWithoutQuery: string): boolean => pathWithoutQuery === TIMETABLE_PATH || CLASS_WEEK_PATH.test(pathWithoutQuery);

function queryOf(entries: readonly (readonly [string, string | null])[]): string {
  const parts = entries.filter((entry): entry is readonly [string, string] => entry[1] !== null).map(([key, value]) => `${key}=${value}`);
  return parts.length ? `?${parts.join('&')}` : '';
}

/**
 * The screen a timetable path opens: "my lessons" for `/timetable`, one class's week for `/timetable/classes/{id}`, each with the
 * date (when the path has a real one) and the school (when the push names it, so the screen need not look). Null when the person
 * has no role to open it in, and for a path that is not a timetable path. Nothing about a lesson is put in the route.
 */
export function timetableRoute(rawPath: string, pathWithoutQuery: string, homeRoute: string | null, schoolId: string | null): string | null {
  if (!homeRoute) return null;
  const date = dateFromPath(rawPath);
  if (pathWithoutQuery === TIMETABLE_PATH) return `/timetable${queryOf([['date', date], ['schoolId', schoolId]])}`;
  const week = CLASS_WEEK_PATH.exec(pathWithoutQuery);
  if (week) return `/timetable/classes/${week[1]}${queryOf([['date', date], ['schoolId', schoolId]])}`;
  return null;
}
