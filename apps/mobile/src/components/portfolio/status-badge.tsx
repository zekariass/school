import { useTranslations } from 'use-intl';

import { STATUS_LABEL } from '@/lib/portfolio/labels';
import type { PortfolioStatus } from '@/lib/portfolio/types';

import { Tag, type TagProps } from '../ui';

const TONE: Record<PortfolioStatus, NonNullable<TagProps['tone']>> = {
  APPROVED: 'success',
  CHANGES_REQUESTED: 'danger',
  REJECTED: 'danger',
  SUBMITTED: 'warning',
  DRAFT: 'neutral',
  ARCHIVED: 'neutral',
};

/** The status of an item as a status tag (soft tone, a dot): the word carries the meaning, the colour only helps. */
export function StatusBadge({ status }: { status: PortfolioStatus }) {
  const t = useTranslations();
  return <Tag label={t(STATUS_LABEL[status])} tone={TONE[status]} />;
}
