import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { STATUS_LABEL, TYPE_LABEL } from '@/lib/assignments/labels';
import type { Assignment } from '@/lib/assignments/types';
import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { usePlaceOfSchool } from '@/lib/country/place';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

import { FilesView } from './files-view';

/**
 * What was set: the title, the kind of work, the deadline on the school's clock, the late-work rule as the API sent it, the
 * instructions (plain text, no links) and the teacher's files. Whether work is accepted now is the API's `acceptingSubmissions`.
 */
export function AssignmentInfo({ assignment, showStatus = false }: { assignment: Assignment; showStatus?: boolean }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const formatInstant = useFormatInstant(usePlaceOfSchool(assignment.schoolId)?.timeZone);
  return (
    <View style={{ gap: spacing[2] }}>
      <Text variant="title">{assignment.title}</Text>
      <Text variant="caption">
        {[assignment.className, t(TYPE_LABEL[assignment.assignmentType]), assignment.subjectName, showStatus ? t(STATUS_LABEL[assignment.status]) : null].filter(Boolean).join(' · ')}
      </Text>
      <Text>{assignment.dueAt ? t('mobile.assignments.dueOn', { when: formatInstant(assignment.dueAt) }) : t('mobile.assignments.noDue')}</Text>
      {assignment.dueAt ? (
        <Text variant="caption">
          {!assignment.allowLate
            ? t('mobile.assignments.late.off')
            : assignment.lateUntil
              ? t('mobile.assignments.late.until', { when: formatInstant(assignment.lateUntil) })
              : t('mobile.assignments.late.on')}
        </Text>
      ) : null}
      {assignment.maxAttempts && assignment.maxAttempts > 1 ? <Text variant="caption">{t('mobile.assignments.attemptsAllowed', { max: assignment.maxAttempts })}</Text> : null}
      {assignment.status === 'PUBLISHED' && assignment.acceptingSubmissions === false ? <Text variant="caption">{t('mobile.assignments.notAccepting')}</Text> : null}
      {assignment.status === 'CLOSED' ? <Text variant="caption">{t('mobile.assignments.closedNote')}</Text> : null}
      {assignment.instructions ? (
        <View style={{ gap: 2, marginTop: spacing[2] }}>
          <Text variant="label">{t('mobile.assignments.instructions')}</Text>
          <Text>{assignment.instructions}</Text>
        </View>
      ) : null}
      <FilesView files={assignment.files} title={assignment.title} />
    </View>
  );
}
