"use client";

import { FlagIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { ReportDialog } from "@/components/moderation/report-dialog";
import { Button } from "@/components/ui/button";

/**
 * "Report this lesson": the one `ReportDialog` with the target `TUTORING_LESSON` and the booking's id (the only thing that leaves
 * this component). A lesson has one open case for the platform, which reads the reports of both sides; the thank-you is the
 * platform's own (the report goes to the platform's reviewers, not to a school) and says only that the report arrived. Offered on
 * the family's lesson page and on the tutor's lessons, for a paid lesson (never a hold that nobody paid).
 */
export function ReportLesson({ bookingId }: { bookingId: string }) {
  const t = useTranslations("lessons.report");
  const [open, setOpen] = useState(false);
  return (
    <>
      <Button type="button" variant="ghost" className="min-h-11" onClick={() => setOpen(true)} data-testid="report-lesson">
        <FlagIcon aria-hidden />
        {t("button")}
      </Button>
      {open ? <ReportDialog target={{ type: "TUTORING_LESSON", id: bookingId }} platform onClose={() => setOpen(false)} /> : null}
    </>
  );
}
