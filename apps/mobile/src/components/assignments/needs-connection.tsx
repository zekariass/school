import { useTranslations } from 'use-intl';

import { Button, EmptyState } from '../ui';

/**
 * What an offline phone shows instead of any assignment list or page: school work is children's own work and is never kept on the
 * phone, so without a connection there is nothing to show (and nothing old is shown in its place). A hand-in made offline is
 * kept in the app's memory and sent when the phone is back online (see the hand-in card).
 */
export function NeedsConnection({ onRetry }: { onRetry?: () => void }) {
  const t = useTranslations();
  return (
    <EmptyState icon={{ ios: 'wifi.slash', android: 'wifi_off' }} title={t('mobile.assignments.offline.title')} body={t('mobile.assignments.offline.body')}>
      {onRetry ? <Button variant="ghost" label={t('common.retry')} onPress={onRetry} /> : null}
    </EmptyState>
  );
}
