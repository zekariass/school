import { useTranslations } from 'use-intl';

import { Button, EmptyState } from '../ui';

/** An exam is taken online: without a connection there is nothing to show, and nothing of it is kept on the phone. */
export function NeedsConnection({ onRetry }: { onRetry?: () => void }) {
  const t = useTranslations();
  return (
    <EmptyState icon={{ ios: 'wifi.slash', android: 'wifi_off' }} title={t('mobile.exams.offline.title')} body={t('mobile.exams.offline.body')}>
      {onRetry ? <Button variant="ghost" label={t('common.retry')} onPress={onRetry} /> : null}
    </EmptyState>
  );
}
