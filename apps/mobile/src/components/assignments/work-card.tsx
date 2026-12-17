import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { shownDeadline } from '@/lib/assignments/deadline';
import { STATUS_LABEL, TYPE_LABEL } from '@/lib/assignments/labels';
import { dueState } from '@/lib/assignments/model';
import type { RosterState } from '@/lib/assignments/model';
import { useHandInEntry } from '@/lib/assignments/runtime';
import type { Assignment, Submission } from '@/lib/assignments/types';
import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { usePlaceOfSchool } from '@/lib/country/place';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

import { StateBadge } from './state-badge';

/**
 * One assignment in a list: its title, what kind of work it is, the deadline (on the school's clock) and the state of the child's
 * latest attempt. A hand-in that is still on its way (the memory-only outbox) is said so. Everything shown is what the API sent.
 */
export function WorkCard({
  assignment,
  latest,
  forStudentId,
  studentId,
  classMode = false,
  onPress,
}: {
  assignment: Assignment;
  latest?: Submission | undefined;
  /** Set when a guardian looks at a child's work: names the child's line in the outbox. */
  forStudentId?: string | undefined;
  /** Whose list this is (a student's own or a child's): names the deadline that applies. */
  studentId?: string | undefined;
  /** A teacher's class list: the assignment's own status instead of a child's state. */
  classMode?: boolean;
  onPress: () => void;
}) {
  const t = useTranslations();
  const { colors, radii, spacing } = useAppTheme();
  const zone = usePlaceOfSchool(assignment.schoolId)?.timeZone;
  const formatInstant = useFormatInstant(zone);
  const pending = useHandInEntry(assignment.id, forStudentId);
  const deadline = shownDeadline(assignment, { teacher: classMode, studentId });
  const due = deadline?.dueAt ? dueState(deadline.dueAt, new Date()) : 'none';
  const state: RosterState = latest ? latest.status : 'NOT_STARTED';
  const dueText = !deadline ? null : deadline.dueAt ? t('mobile.assignments.dueOn', { when: formatInstant(deadline.dueAt) }) : t('mobile.assignments.noDue');
  const label = [assignment.title, assignment.className, dueText].filter(Boolean).join(', ');

  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      onPress={onPress}
      style={({ pressed }) => ({
        gap: spacing[2],
        padding: spacing[4],
        borderRadius: radii.xl,
        borderWidth: 1,
        borderColor: colors.border,
        backgroundColor: pressed ? colors.muted : colors.card,
      })}>
      <Text variant="heading" numberOfLines={2}>
        {assignment.title}
      </Text>
      <Text variant="caption" numberOfLines={1}>
        {[assignment.className, t(TYPE_LABEL[assignment.assignmentType]), assignment.subjectName].filter(Boolean).join(' · ')}
      </Text>
      {dueText ? (
        <Text variant="caption" tone={due === 'overdue' && state === 'NOT_STARTED' ? 'destructive' : 'muted'}>
          {dueText}
        </Text>
      ) : null}
      {deadline?.extended ? (
        <Text variant="caption" tone="primary">
          {t('mobile.assignments.moreTime')}
        </Text>
      ) : null}
      {assignment.groupWork ? <Text variant="caption">{t('mobile.assignments.team.work')}</Text> : null}
      <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: spacing[2], alignItems: 'center' }}>
        {classMode ? (
          <Text variant="label">{t(STATUS_LABEL[assignment.status])}</Text>
        ) : (
          <StateBadge state={state} />
        )}
        {pending && pending.status !== 'sent' ? (
          <Text variant="caption" tone="primary">
            {pending.status === 'failed' ? t('mobile.assignments.outbox.cardFailed') : t('mobile.assignments.outbox.cardWaiting')}
          </Text>
        ) : null}
      </View>
    </Pressable>
  );
}
