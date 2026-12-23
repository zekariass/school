import { useTranslations } from 'use-intl';

import { STATE_LABEL } from '@/lib/assignments/labels';
import type { RosterState } from '@/lib/assignments/model';

import { Tag, type TagProps } from '../ui';

const TONE: Record<RosterState, NonNullable<TagProps['tone']>> = {
  NOT_STARTED: 'neutral',
  DRAFT: 'primary',
  SUBMITTED: 'info',
  RETURNED: 'success',
  EXCUSED: 'success',
  RESUBMIT_REQUESTED: 'warning',
  MISSING: 'danger',
};

/** The state of a student's work as a status tag (soft tone, a dot): the word carries the meaning, the colour only helps. */
export function StateBadge({ state }: { state: RosterState }) {
  const t = useTranslations();
  return <Tag label={t(STATE_LABEL[state])} tone={TONE[state]} />;
}
