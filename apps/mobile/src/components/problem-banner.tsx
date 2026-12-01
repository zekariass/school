import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { isTransportFailure, problemOf } from '@/lib/api-error';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, Text } from './ui';

export interface ProblemBannerProps {
  error: unknown;
  /** Shown when the failure has no server-provided problem (offline, timeout, 5xx without a body); the body is replaced by the shared "no connection or too slow" sentence when the call never got an answer. */
  fallbackTitle: string;
  fallbackBody: string;
  onRetry?: () => void;
}

/**
 * Renders a failed API call honestly: the server's localized problem title/detail and
 * stable code when it sent one, otherwise the given fallback copy.
 */
export function ProblemBanner({ error, fallbackTitle, fallbackBody, onRetry }: ProblemBannerProps) {
  const t = useTranslations();
  const { colors, radii, spacing } = useAppTheme();
  const problem = problemOf(error);
  const title = problem?.title ?? fallbackTitle;
  const body = problem?.detail ?? (isTransportFailure(error) ? t('mobile.network.noConnection') : fallbackBody);
  useAnnounce(`${title}. ${body}`);

  return (
    <View
      accessibilityRole="alert"
      accessibilityLiveRegion="polite"
      style={{
        gap: spacing[2],
        padding: spacing[4],
        borderRadius: radii.xl,
        borderWidth: 1,
        borderColor: colors.destructive,
        backgroundColor: colors.muted,
      }}>
      <Text variant="heading" tone="destructive">
        {title}
      </Text>
      <Text>{body}</Text>
      {problem?.code ? (
        <Text variant="caption" selectable>
          {t('status.errorCode', { code: problem.code })}
        </Text>
      ) : null}
      {onRetry ? <Button variant="ghost" fullWidth={false} label={t('common.retry')} onPress={onRetry} /> : null}
    </View>
  );
}
