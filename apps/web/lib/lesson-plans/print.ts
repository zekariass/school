/**
 * The PDF of a lesson plan (`GET .../lesson-plans/{id}/pdf`), made by the API on demand in the plan's format, for exactly those who
 * may read the plan. Asked for only on a click, through the BFF, and handed to the browser as a file: never cached or kept by the
 * page. The file is named after the plan's id only (never a title or a person).
 */
import { getBrowserApi } from "@/lib/api-client";
import { unwrap } from "@/lib/api-error";

export const downloadPlanPdf = async ({ schoolId, planId, language }: { schoolId: string; planId: string; language: string }): Promise<Blob> =>
  unwrap(
    await getBrowserApi().GET("/api/v1/schools/{schoolId}/lesson-plans/{planId}/pdf", {
      params: { path: { schoolId, planId }, query: { language } },
      parseAs: "blob",
      cache: "no-store",
    }),
  ) as unknown as Blob;

export const planPdfFileName = (planId: string): string => `lesson-plan-${planId.replace(/[^A-Za-z0-9-]/g, "")}.pdf`;
