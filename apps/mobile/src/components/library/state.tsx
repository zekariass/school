import { ActivityIndicator } from 'react-native';
import { useTranslations } from 'use-intl';

import { needsConnection } from '@/lib/portfolio/model';
import { ApiRequestError } from '@/lib/api-error';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ProblemBanner } from '../problem-banner';
import { Button, EmptyState } from '../ui';

/** What a library screen shows while it has nothing: loading, no connection, "not found" (also 403) or the API's problem. */
export function LibraryState({ error, paused, onRetry }: { error: unknown; paused: boolean; onRetry: () => void }) {
  const t = useTranslations();
  const { colors } = useAppTheme();
  if (paused || needsConnection(error)) {
    return (
      <EmptyState icon={{ ios: 'wifi.slash', android: 'wifi_off' }} title={t('mobile.library.offlineTitle')} body={t('mobile.library.offlineBody')}>
        <Button variant="ghost" label={t('common.retry')} onPress={onRetry} />
      </EmptyState>
    );
  }
  if (!error) return <ActivityIndicator color={colors.primary} />;
  if (error instanceof ApiRequestError && (error.status === 404 || error.status === 403)) {
    return <EmptyState icon={{ ios: 'books.vertical', android: 'library_books' }} title={t('mobile.library.notFoundTitle')} body={t('mobile.library.notFoundBody')} />;
  }
  return <ProblemBanner error={error} fallbackTitle={t('mobile.library.failedTitle')} fallbackBody={t('mobile.library.failedBody')} onRetry={onRetry} />;
}
