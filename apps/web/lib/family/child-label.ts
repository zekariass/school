/**
 * How a guardian's screens name a child where they must tell two apart (the pickers of the family pages). A given name is not
 * enough (two children can both be "Abel"), so the label is the display name the API returns for the guardian ("Abel Tesfaye").
 * Should two children still carry the very same display name, a number is added to the later ones, so the buttons never read
 * alike. Pure and shared by every family picker.
 */
export interface NamedChild {
  studentId: string;
  displayName: string;
  givenName?: string;
}

const nameOf = (child: NamedChild): string => child.displayName.trim() || child.givenName?.trim() || "";

/** The label of `child` among `siblings` (the list the picker shows, in its order). */
export function childLabel(child: NamedChild, siblings: readonly NamedChild[]): string {
  const name = nameOf(child);
  const same = siblings.filter((s) => nameOf(s) === name);
  if (same.length < 2) return name;
  const position = same.findIndex((s) => s.studentId === child.studentId);
  return position <= 0 ? name : `${name} (${position + 1})`;
}
