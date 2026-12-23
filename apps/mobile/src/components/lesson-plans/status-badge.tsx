import { useTranslations } from 'use-intl';

import { STATUS_LABEL } from '@/lib/lesson-plans/labels';
import type { LessonPlanStatus } from '@/lib/lesson-plans/types';

import { Tag } from '../ui';

const TONE = {
  APPROVED: 'success',
  CHANGES_REQUESTED: 'danger',
  SUBMITTED: 'warning',
} as const;

/** The status of a plan as a status tag (soft tone, a dot): the word carries the meaning, the colour only helps. */
export function PlanStatusBadge({ status }: { status: LessonPlanStatus }) {
  const t = useTranslations();
  return <Tag label={t(STATUS_LABEL[status])} tone={status in TONE ? TONE[status as keyof typeof TONE] : 'neutral'} />;
}
