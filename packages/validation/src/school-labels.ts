/** The part of `GET /me` that names the person's schools. */
export interface SchoolNamesSource {
  memberships?: ReadonlyArray<{ schoolId: string; schoolName: string }>;
  scopes?: ReadonlyArray<{ schoolName?: string | null; scope?: { schoolId?: string | null } }>;
  roleAssignments?: ReadonlyArray<{ schoolName?: string | null; scope?: { schoolId?: string | null } }>;
}

/**
 * Which school a notification comes from, for people who belong to several schools: school id to the name `/me` already
 * carries. Empty when the person belongs to one school or none (nothing is labelled then), so a one-school person sees
 * no change. Names are never invented: a school `/me` does not name gets no label.
 */
export function schoolLabelsFor(me: SchoolNamesSource | null | undefined): ReadonlyMap<string, string> {
  const names = new Map<string, string>();
  if (!me) return names;
  for (const m of me.memberships ?? []) {
    if (m.schoolId && m.schoolName) names.set(m.schoolId, m.schoolName);
  }
  for (const group of [me.scopes ?? [], me.roleAssignments ?? []]) {
    for (const s of group) {
      const id = s.scope?.schoolId;
      if (id && s.schoolName && !names.has(id)) names.set(id, s.schoolName);
    }
  }
  return names.size > 1 ? names : new Map();
}

/** The label of one notification, or null (no school id, one school, or an unknown school). */
export function schoolLabelOf(labels: ReadonlyMap<string, string>, schoolId: string | null | undefined): string | null {
  return (schoolId ? labels.get(schoolId) : undefined) ?? null;
}
