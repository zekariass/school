import { Pressable } from 'react-native';
import { useTranslations } from 'use-intl';

import { Tag } from '@/components/ui';
import { syncEngine, usePendingOperations } from '@/lib/sync/runtime';

/**
 * "3 waiting to send": everything this teacher queued for the class (marks and awards). Tap to try now. Hidden
 * when nothing waits.
 */
export function QueueIndicator({ classId }: { classId: string }) {
  const t = useTranslations();
  const waiting = usePendingOperations().filter((item) => item.classId === classId).length;
  if (waiting === 0) return null;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={t('mobile.sync.waiting', { count: waiting })}
      accessibilityHint={t('mobile.sync.retryHint')}
      onPress={() => void syncEngine.flush(true)}
      hitSlop={8}
      style={{ alignSelf: 'flex-start' }}>
      <Tag tone="warning" label={t('mobile.sync.waiting', { count: waiting })} />
    </Pressable>
  );
}
