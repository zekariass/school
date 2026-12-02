import { useTranslations } from 'use-intl';

import { useHandInEntries } from '@/lib/assignments/runtime';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Card, Text } from '../ui';

/** "N hand-ins are waiting to be sent": shown above the lists while the memory-only outbox holds something that is not sent. */
export function PendingBanner() {
  const t = useTranslations();
  const { colors } = useAppTheme();
  const waiting = useHandInEntries().filter((entry) => entry.status !== 'sent').length;
  if (waiting === 0) return null;
  return (
    <Card accessibilityRole="alert" accessibilityLiveRegion="polite" style={{ borderWidth: 1, borderColor: colors.warning }}>
      <Text variant="label">{t('mobile.assignments.pending.title', { count: waiting })}</Text>
      <Text variant="caption">{t('mobile.assignments.pending.body')}</Text>
    </Card>
  );
}
