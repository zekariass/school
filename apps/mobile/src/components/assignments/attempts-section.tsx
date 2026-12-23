import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { STATE_HINT } from '@/lib/assignments/labels';
import type { Submission } from '@/lib/assignments/types';
import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { usePlaceOfSchool } from '@/lib/country/place';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Card, SectionLabel, Text } from '../ui';

import { AttemptsContributions } from './contributions';
import { FilesView } from './files-view';
import { StateBadge } from './state-badge';

/**
 * The attempts a person may read, newest first: what was handed in (words and pictures, exactly as the API sent them, plain text,
 * no links) and the teacher's feedback. Whether it was late, who handed it in and the state come from the API.
 */
export function AttemptsSection({ attempts, schoolId, title }: { attempts: readonly Submission[]; schoolId: string; title: string }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const formatInstant = useFormatInstant(usePlaceOfSchool(schoolId)?.timeZone);
  if (attempts.length === 0) return null;
  const newestFirst = [...attempts].reverse();
  return (
    <View style={{ gap: spacing[3] }}>
      <SectionLabel label={t('mobile.assignments.attempts.title')} />
      {newestFirst.map((attempt) => (
        <Card key={attempt.id} accessibilityLabel={t('mobile.assignments.attempts.attempt', { n: attempt.attemptNumber ?? 1 })}>
          <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: spacing[2] }}>
            <Text variant="label">{t('mobile.assignments.attempts.attempt', { n: attempt.attemptNumber ?? 1 })}</Text>
            <StateBadge state={attempt.status} />
          </View>
          <Text variant="caption">{t(STATE_HINT[attempt.status])}</Text>
          {attempt.submittedAt ? (
            <Text variant="caption">
              {attempt.late
                ? t('mobile.assignments.attempts.submittedLate', { when: formatInstant(attempt.submittedAt) })
                : t('mobile.assignments.attempts.submittedOn', { when: formatInstant(attempt.submittedAt) })}
            </Text>
          ) : null}
          {attempt.submittedByRole === 'GUARDIAN' ? <Text variant="caption">{t('mobile.assignments.attempts.byGuardian')}</Text> : null}
          {attempt.textContent ? <Text>{attempt.textContent}</Text> : null}
          <FilesView files={attempt.files} title={title} />
          <AttemptsContributions attempt={attempt} schoolId={schoolId} />
          {attempt.feedback ? (
            <View accessible style={{ gap: 2 }}>
              <Text variant="label">{t('mobile.assignments.attempts.feedback')}</Text>
              <Text>{attempt.feedback}</Text>
            </View>
          ) : null}
        </Card>
      ))}
    </View>
  );
}
