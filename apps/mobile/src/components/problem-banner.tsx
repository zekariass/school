import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { isTransportFailure, problemOf } from '@/lib/api-error';

import { Button, Notice, Text } from './ui';

export interface ProblemBannerProps {
  error: unknown;
  /** Shown when the failure has no server-provided problem (offline, timeout, 5xx without a body); the body is replaced by the shared "no connection or too slow" sentence when the call never got an answer. */
  fallbackTitle: string;
  fallbackBody: string;
  onRetry?: () => void;
}

/**
 * Renders a failed API call honestly, as a danger notice: the server's localized problem title/detail and
 * stable code when it sent one, otherwise the given fallback copy.
 */
export function ProblemBanner({ error, fallbackTitle, fallbackBody, onRetry }: ProblemBannerProps) {
  const t = useTranslations();
  const problem = problemOf(error);
  const title = problem?.title ?? fallbackTitle;
  const body = problem?.detail ?? (isTransportFailure(error) ? t('mobile.network.noConnection') : fallbackBody);
  useAnnounce(`${title}. ${body}`);

  return (
    <Notice
      tone="danger"
      title={title}
      accessibilityRole="alert"
      accessibilityLiveRegion="polite"
      action={onRetry ? <Button variant="ghost" size="dense" fullWidth={false} label={t('common.retry')} onPress={onRetry} /> : undefined}>
      <Text variant="callout">{body}</Text>
      {problem?.code ? (
        <Text variant="caption" selectable>
          {t('status.errorCode', { code: problem.code })}
        </Text>
      ) : null}
    </Notice>
  );
}
