import { ActivityIndicator } from 'react-native';
import { useTranslations } from 'use-intl';

import { ProblemBanner } from '@/components/problem-banner';
import { Button, EmptyState } from '@/components/ui';
import type { ViewState } from '@/lib/certificates/state';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * What a certificate screen shows instead of content: loading, "needs a connection" (nothing is kept offline), a school that has
 * not switched certificates on, one generic "not found" for a 404 (never explained), or the API's own sentence for any other
 * failure (a family while the school has not allowed printing gets the API's words).
 */
export function StateNotice({ state, error, onRetry }: { state: Exclude<ViewState, 'ready'>; error: unknown; onRetry: () => void }) {
  const t = useTranslations();
  const { colors } = useAppTheme();
  if (state === 'loading') return <ActivityIndicator color={colors.primary} accessibilityLabel={t('mobile.certificates.loading')} />;
  if (state === 'offline') {
    return (
      <EmptyState icon={{ ios: 'wifi.slash', android: 'wifi_off' }} title={t('mobile.certificates.offline.title')} body={t('mobile.certificates.offline.body')}>
        <Button variant="ghost" label={t('common.retry')} onPress={onRetry} />
      </EmptyState>
    );
  }
  if (state === 'off') {
    return <EmptyState icon={{ ios: 'rosette', android: 'workspace_premium' }} title={t('mobile.certificates.off.title')} body={t('mobile.certificates.off.body')} />;
  }
  if (state === 'gone') {
    return <EmptyState icon={{ ios: 'questionmark.circle', android: 'help' }} title={t('mobile.certificates.notFound.title')} body={t('mobile.certificates.notFound.body')} />;
  }
  return (
    <ProblemBanner error={error} fallbackTitle={t('mobile.certificates.errors.loadTitle')} fallbackBody={t('mobile.certificates.errors.loadBody')} onRetry={onRetry} />
  );
}
