import { useTranslations } from 'use-intl';

import { problemOf } from '@/lib/api-error';
import { problemKind } from '@/lib/calendar/problems';

import { Notice, Text } from '../ui';

/**
 * A failed action, in the API's own localized words (`problem.detail`: the 409, 422 and 429 of the calendar all carry one), kept
 * next to what failed. Offline and bodiless failures get the catalog's wording. The form or screen stays as it was.
 */
export function InlineError({ error }: { error: unknown }) {
  const t = useTranslations();
  if (!error) return null;
  const problem = problemOf(error);
  const kind = problemKind(error);
  const text = problem?.detail ?? (kind === 'offline' ? t('mobile.calendar.offlineAction') : t('mobile.calendar.actionFailed'));
  return (
    <Notice tone="danger" accessibilityRole="alert" accessibilityLiveRegion="polite">
      <Text variant="callout">{text}</Text>
      {problem?.code ? (
        <Text variant="caption" selectable>
          {t('status.errorCode', { code: problem.code })}
        </Text>
      ) : null}
    </Notice>
  );
}
