import { useState } from 'react';
import { useTranslations } from 'use-intl';

import { Button } from '../ui';
import { ReportSheet } from '../moderation/report-sheet';

/**
 * "Report this lesson": the one `ReportSheet` with the target `TUTORING_LESSON` and the booking's id (the only thing that leaves this
 * component). A lesson has one open case for the platform, which reads the reports of both sides; the thank-you is generic and says
 * only that the report arrived (the report goes to the platform's reviewers, not to a school, hence no school id). Offered on the
 * family's lesson screen, on the tutor's lessons and in the classroom's way out, for a paid lesson (never a hold that nobody paid).
 */
export function ReportLesson({ bookingId }: { bookingId: string }) {
  const t = useTranslations();
  const [open, setOpen] = useState(false);
  return (
    <>
      <Button variant="ghost" label={t('mobile.lessons.report.button')} onPress={() => setOpen(true)} />
      <ReportSheet target={open ? { type: 'TUTORING_LESSON', id: bookingId, schoolId: null } : null} onClose={() => setOpen(false)} />
    </>
  );
}
