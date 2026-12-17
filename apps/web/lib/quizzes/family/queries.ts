import { getBrowserApi } from "@/lib/api-client";
import { unwrap } from "@/lib/api-error";

/**
 * A guardian's call: the released review of one child's counted attempt. The API releases it only after the quiz is over and released
 * its answers, its marks are published and the child handed in (otherwise 403 `quiz.review_unavailable`, the same for every missing
 * condition), and for an ACTIVE, unrestricted link that allows academics. Every successful read is recorded by the API, so it is asked
 * only when the guardian opens the page.
 */
export const fetchChildReview = async (schoolId: string, quizId: string, studentId: string) =>
  unwrap(await getBrowserApi().GET("/api/v1/schools/{schoolId}/quizzes/{quizId}/review", { params: { path: { schoolId, quizId }, query: { studentId } } }));
