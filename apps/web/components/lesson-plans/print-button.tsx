"use client";

import { useMutation } from "@tanstack/react-query";
import { PrinterIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { downloadPlanPdf, planPdfFileName } from "@/lib/lesson-plans/print";
import { saveBlob } from "@/lib/points/queries";

/**
 * "Print / PDF" of one plan: the API lays it out in its format (headings in the person's language, activities with their minutes,
 * the sample notice on a sample format) and the browser saves the file to print or keep. Shown to everybody who can read the plan:
 * the API decides who may print and its sentence is shown.
 */
export function PrintPlanButton({ planId }: { planId: string }) {
  const t = useTranslations("school.lessonPlans.detail");
  const language = useLocale();
  const { school } = useSchool();
  const print = useMutation({
    gcTime: 0,
    mutationFn: async () => saveBlob(await downloadPlanPdf({ schoolId: school.id, planId, language }), planPdfFileName(planId)),
  });

  return (
    <div className="flex flex-col items-start gap-1">
      <Button type="button" variant="outline" className="min-h-11" disabled={print.isPending} onClick={() => print.mutate()} data-testid="lesson-plan-print">
        <PrinterIcon aria-hidden />
        {print.isPending ? t("preparingPdf") : t("print")}
      </Button>
      {print.isError ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {errorMessage(print.error, t("pdfFailed"))}
        </p>
      ) : null}
    </div>
  );
}
