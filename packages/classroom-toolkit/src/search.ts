/**
 * The name search of the points wall. It shows only from this many students up: a small class fits on one screen
 * and a search box would just be in the way.
 */
export const WALL_SEARCH_MIN_STUDENTS = 13;

/** Whether the wall offers a name search for a class of this size. */
export function wallSearchShown(studentCount: number): boolean {
  return studentCount >= WALL_SEARCH_MIN_STUDENTS;
}

/** Lower case with accents removed, so "zoe" finds "Zoë" and "ABEBE" finds "Abebe". Ethiopic letters stay as they are. */
export function foldName(text: string): string {
  return text.normalize("NFD").replace(/[̀-ͯ]/g, "").toLocaleLowerCase();
}

/**
 * The students whose name contains every typed word (in any order), keeping their order. An empty or blank query
 * keeps everybody. Purely a display filter: the roster already came from the API for this teacher.
 */
export function filterByName<T>(items: readonly T[], query: string, nameOf: (item: T) => string): readonly T[] {
  const words = foldName(query).split(/\s+/).filter(Boolean);
  if (words.length === 0) return items;
  return items.filter((item) => {
    const name = foldName(nameOf(item));
    return words.every((word) => name.includes(word));
  });
}
