import { useTranslations } from 'use-intl';

import { Button, EmptyState } from '../ui';

/** What an offline phone shows instead of the documents: they are never kept on the phone, so nothing old is shown in their place. */
export function NeedsConnection({ onRetry }: { onRetry?: () => void }) {
  const t = useTranslations();
  return (
    <EmptyState icon={{ ios: 'wifi.slash', android: 'wifi_off' }} title={t('mobile.reportcards.offline.title')} body={t('mobile.reportcards.offline.body')}>
      {onRetry ? <Button variant="secondary" label={t('common.retry')} onPress={onRetry} /> : null}
    </EmptyState>
  );
}
