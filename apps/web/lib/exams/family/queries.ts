import type { components } from "@school/api-client";
import { getBrowserApi } from "@/lib/api-client";
import { unwrap } from "@/lib/api-error";

/**
 * A guardian's one read of a child's online exams (`GET /schools/{id}/exams/family?studentId=`): title, time, state, whether
 * the child sat the exam and whether the marks are published. Never anything of a question, a solution or an access code. The
 * answers live in memory only, for a few minutes, under the `exams` root; the child's id is in the request and in the family
 * route's own `studentId` segment, nothing else is in an address.
 */
export type FamilyExamCard = components["schemas"]["FamilyExamCard"];

export const FAMILY_EXAM_PAGE_SIZE = 20;
export const FAMILY_EXAM_GC_MS = 3 * 60_000;

export const familyExamKeys = {
  cards: (schoolId: string, studentId: string) => ["exams", "family", schoolId, studentId, "cards"] as const,
  any: (schoolId: string, studentId: string) => ["exams", "family", schoolId, studentId, "any"] as const,
};

export const fetchFamilyExams = async (schoolId: string, studentId: string, cursor?: string, limit = FAMILY_EXAM_PAGE_SIZE) =>
  unwrap(await getBrowserApi().GET("/api/v1/schools/{schoolId}/exams/family", { params: { path: { schoolId }, query: { studentId, cursor, limit } } }));
