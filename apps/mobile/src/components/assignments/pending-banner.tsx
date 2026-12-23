import { useTranslations } from 'use-intl';

import { useHandInEntries } from '@/lib/assignments/runtime';

import { Notice } from '../ui';

/** "N hand-ins are waiting to be sent": shown above the lists while the memory-only outbox holds something that is not sent. */
export function PendingBanner() {
  const t = useTranslations();
  const waiting = useHandInEntries().filter((entry) => entry.status !== 'sent').length;
  if (waiting === 0) return null;
  return (
    <Notice tone="warning" title={t('mobile.assignments.pending.title', { count: waiting })} accessibilityRole="alert" accessibilityLiveRegion="polite">
      {t('mobile.assignments.pending.body')}
    </Notice>
  );
}
