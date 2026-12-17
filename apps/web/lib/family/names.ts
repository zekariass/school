type Named = { studentId: string; givenName?: string | null; displayName: string };

/**
 * The short name of a child on a chip or button that picks one of the family's children: the given name, and the full name when
 * another child of the family has the same given name (two chips that read the same cannot be told apart).
 */
export function childShortName(child: Named, kids: readonly Named[]): string {
  const given = child.givenName?.trim();
  if (!given) return child.displayName;
  const shared = kids.some((other) => other.studentId !== child.studentId && other.givenName?.trim() === given);
  return shared ? child.displayName : given;
}
