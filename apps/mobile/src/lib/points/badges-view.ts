/**
 * What the badges section of a student shows, from the points the API returned: the earned badges and, only when the API's
 * `certificatesAvailable` says so, the ids that the certificate button needs (docs/Certificate_Rules.md C3). Null when
 * there is nothing to show (no answer, or no badge), so screens that are not about points stay quiet.
 */
export function badgesView<B>(
  points: { badges: readonly B[]; certificatesAvailable: boolean } | undefined,
  ids: { schoolId: string | undefined; studentId: string | undefined },
): { badges: readonly B[]; certificates: { schoolId: string; studentId: string } | undefined } | null {
  if (!points || points.badges.length === 0) return null;
  const { schoolId, studentId } = ids;
  return {
    badges: points.badges,
    certificates: points.certificatesAvailable && schoolId && studentId ? { schoolId, studentId } : undefined,
  };
}
