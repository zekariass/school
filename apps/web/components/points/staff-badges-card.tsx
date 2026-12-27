"use client";

import { useQuery } from "@tanstack/react-query";
import { fetchStudentPoints, pk } from "@/lib/points/queries";
import { BadgesEarned } from "./badges-earned";

/**
 * The badges a student earned, on the staff student page, each with its "Certificate" link when the API's
 * `certificatesAvailable` says the caller may print this student's certificates (the student's teachers and points managers
 * and readers; docs/Certificate_Rules.md C3). It shows nothing while loading, when the student has no badge, or when the
 * caller may not read the student's points (403, 404, points switched off): the rest of the page is not about points, so a
 * refusal here is not an error to show. Nothing is decided on the client.
 */
export function StaffBadgesCard({ schoolId, studentId }: { schoolId: string; studentId: string }) {
  const points = useQuery({
    queryKey: pk.student(schoolId, studentId),
    queryFn: () => fetchStudentPoints(schoolId, studentId),
    staleTime: 20_000,
    retry: false,
  });
  const data = points.data;
  if (!data || data.badges.length === 0) return null;
  return <BadgesEarned badges={data.badges} certificates={data.certificatesAvailable ? { schoolId, studentId } : null} />;
}
