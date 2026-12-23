import { useTranslations } from 'use-intl';

import { isTransportFailure } from '@/lib/api-error';

import { ProblemBanner } from '../problem-banner';
import { Button, EmptyState } from '../ui';

export function NothingHere() {
  const t = useTranslations();
  return <EmptyState icon={{ ios: 'questionmark.circle', android: 'help' }} title={t('mobile.tutorDirectory.nothing.title')} body={t('mobile.tutorDirectory.nothing.body')} />;
}

export function NeedsConnection({ onRetry }: { onRetry: () => void }) {
  const t = useTranslations();
  return (
    <EmptyState icon={{ ios: 'wifi.slash', android: 'wifi_off' }} title={t('mobile.tutorDirectory.offline.title')} body={t('mobile.tutorDirectory.offline.body')}>
      <Button variant="secondary" label={t('common.retry')} onPress={onRetry} />
    </EmptyState>
  );
}

/** A failed read: no connection, or the API's own words (a limit, an outage). */
export function Failure({ error, fallback, onRetry }: { error: unknown; fallback: string; onRetry: () => void }) {
  const t = useTranslations();
  if (isTransportFailure(error)) return <NeedsConnection onRetry={onRetry} />;
  return <ProblemBanner error={error} fallbackTitle={fallback} fallbackBody={t('mobile.tutorDirectory.tryAgain')} onRetry={onRetry} />;
}
