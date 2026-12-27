import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import type { ShownDeadline } from '@/lib/assignments/deadline';
import { STATUS_LABEL, TYPE_LABEL } from '@/lib/assignments/labels';
import type { Assignment } from '@/lib/assignments/types';
import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { usePlaceOfSchool } from '@/lib/country/place';
import { useAppTheme } from '@/lib/theme/theme-provider';
import { translateAssignmentText } from '@/lib/translation/requests';

import { TranslateControl, TranslationFade } from '../translation/translate-control';
import { useContentTranslation } from '../translation/use-content-translation';
import { Card, SectionLabel, Text } from '../ui';

import { FilesView } from './files-view';

/**
 * What was set: the title, the kind of work, the deadline on the school's clock, the late-work rule as the API sent it, the
 * instructions (plain text, no links) and the teacher's files. Whether work is accepted now is the API's `acceptingSubmissions`.
 */
export function AssignmentInfo({
  assignment,
  deadline,
  showStatus = false,
}: {
  assignment: Assignment;
  /** The date that applies to who is looking (`shownDeadline`); null says nothing about a date. */
  deadline: ShownDeadline | null;
  showStatus?: boolean;
}) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const formatInstant = useFormatInstant(usePlaceOfSchool(assignment.schoolId)?.timeZone);
  // "Translate" for the title and instructions of published (or closed) work: the shared control, memory only.
  const translation = useContentTranslation({
    area: 'assignments',
    schoolId: assignment.schoolId,
    allowed: (assignment.status === 'PUBLISHED' || assignment.status === 'CLOSED') && (!!assignment.instructions?.trim() || !!assignment.title.trim()),
    itemKey: `assignment:${assignment.id}`,
    translate: (language) => translateAssignmentText(assignment.schoolId, assignment.id, language),
  });
  const title = translation.shown?.title ?? assignment.title;
  const instructions = translation.shown ? (translation.shown.body ?? assignment.instructions) : assignment.instructions;
  const hasDetails =
    !!deadline || !!assignment.groupWork || (assignment.maxAttempts ?? 0) > 1 || !!assignment.instructions || assignment.status === 'CLOSED' || (assignment.status === 'PUBLISHED' && assignment.acceptingSubmissions === false);
  return (
    <View style={{ gap: spacing[2] }}>
      <TranslationFade translation={translation}>
        <Text variant="title">{title}</Text>
      </TranslationFade>
      <Text variant="caption">
        {[assignment.className, t(TYPE_LABEL[assignment.assignmentType]), assignment.subjectName, showStatus ? t(STATUS_LABEL[assignment.status]) : null].filter(Boolean).join(' · ')}
      </Text>
      {hasDetails ? (
        <Card>
          {deadline ? <Text variant="heading">{deadline.dueAt ? t('mobile.assignments.dueOn', { when: formatInstant(deadline.dueAt) }) : t('mobile.assignments.noDue')}</Text> : null}
          {deadline?.extended ? (
            <Text variant="label" tone="primary">
              {t('mobile.assignments.moreTime')}
            </Text>
          ) : null}
          {deadline?.dueAt ? (
            <Text variant="caption">
              {!assignment.allowLate
                ? t('mobile.assignments.late.off')
                : deadline.lateUntil
                  ? t('mobile.assignments.late.until', { when: formatInstant(deadline.lateUntil) })
                  : t('mobile.assignments.late.on')}
            </Text>
          ) : null}
          {assignment.groupWork ? <Text variant="caption">{t('mobile.assignments.team.work')}</Text> : null}
          {assignment.maxAttempts && assignment.maxAttempts > 1 ? <Text variant="caption">{t('mobile.assignments.attemptsAllowed', { max: assignment.maxAttempts })}</Text> : null}
          {assignment.status === 'PUBLISHED' && assignment.acceptingSubmissions === false ? <Text variant="caption">{t('mobile.assignments.notAccepting')}</Text> : null}
          {assignment.status === 'CLOSED' ? <Text variant="caption">{t('mobile.assignments.closedNote')}</Text> : null}
          {assignment.instructions ? (
            <View style={{ gap: spacing[2], marginTop: spacing[2] }}>
              <SectionLabel label={t('mobile.assignments.instructions')} />
              <TranslationFade translation={translation}>
                <Text>{instructions}</Text>
              </TranslationFade>
            </View>
          ) : null}
        </Card>
      ) : null}
      <TranslateControl translation={translation} caution />
      <FilesView files={assignment.files} title={assignment.title} />
    </View>
  );
}
