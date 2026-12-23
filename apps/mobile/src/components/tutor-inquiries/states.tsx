import { useTranslations } from 'use-intl';

import { isTransportFailure } from '@/lib/api-error';

import { ProblemBanner } from '../problem-banner';
import { Button, EmptyState } from '../ui';

/** A page that is not there, or not for this person: the same words whatever the reason (the API answers 404 alike). */
export function NothingHere({ onBack }: { onBack?: () => void }) {
  const t = useTranslations();
  return (
    <EmptyState icon={{ ios: 'questionmark.circle', android: 'help' }} title={t('mobile.tutorInquiries.nothing.title')} body={t('mobile.tutorInquiries.nothing.body')}>
      {onBack ? <Button variant="secondary" label={t('common.back')} onPress={onBack} /> : null}
    </EmptyState>
  );
}

export function NeedsConnection({ onRetry }: { onRetry: () => void }) {
  const t = useTranslations();
  return (
    <EmptyState icon={{ ios: 'wifi.slash', android: 'wifi_off' }} title={t('mobile.tutorInquiries.offline.title')} body={t('mobile.tutorInquiries.offline.body')}>
      <Button variant="secondary" label={t('common.retry')} onPress={onRetry} />
    </EmptyState>
  );
}

/** A failed read: no connection, or the API's own words (a limit, an outage). */
export function Failure({ error, onRetry }: { error: unknown; onRetry: () => void }) {
  const t = useTranslations();
  if (isTransportFailure(error)) return <NeedsConnection onRetry={onRetry} />;
  return <ProblemBanner error={error} fallbackTitle={t('mobile.tutorInquiries.loadFailed')} fallbackBody={t('mobile.tutorInquiries.tryAgain')} onRetry={onRetry} />;
}
