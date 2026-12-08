import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { CONTRIBUTION_LABEL } from '@/lib/assignments/labels';
import type { Submission } from '@/lib/assignments/types';
import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { usePlaceOfSchool } from '@/lib/country/place';

import { Text } from '../ui';

/** Who did what on a group's shared work, exactly as the API sent it (teachers and the group's students; never guardians). */
export function AttemptsContributions({ attempt, schoolId }: { attempt: Pick<Submission, 'contributions'>; schoolId: string }) {
  const t = useTranslations();
  const formatInstant = useFormatInstant(usePlaceOfSchool(schoolId)?.timeZone);
  if (!attempt.contributions || attempt.contributions.length === 0) return null;
  return (
    <View style={{ gap: 2 }}>
      {attempt.contributions.map((contribution, index) => (
        <Text key={`${contribution.version}-${index}`} variant="caption">
          {t(CONTRIBUTION_LABEL[contribution.action], { name: contribution.displayName ?? t('mobile.assignments.team.someone'), when: formatInstant(contribution.at) })}
        </Text>
      ))}
    </View>
  );
}
