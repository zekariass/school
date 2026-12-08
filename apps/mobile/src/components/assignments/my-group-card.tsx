import { useTranslations } from 'use-intl';

import type { AssignmentGroup } from '@/lib/assignments/types';

import { Card, Text } from '../ui';

/**
 * The group of the student, or of a guardian's child, as the API shows it: a student sees the members' names, a guardian only
 * their own child and that the group's work itself is not shown.
 */
export function MyGroupCard({ group, guardian }: { group: AssignmentGroup | undefined; guardian: boolean }) {
  const t = useTranslations();
  return (
    <Card>
      <Text variant="heading">{group ? t('mobile.assignments.team.title', { name: group.name }) : t('mobile.assignments.team.none')}</Text>
      {group && !guardian ? <Text>{group.members.map((member) => member.displayName ?? t('mobile.assignments.team.someone')).join(', ')}</Text> : null}
      {guardian ? (
        <Text variant="caption">{t('mobile.assignments.team.guardian')}</Text>
      ) : (
        <Text variant="caption">{group ? t('mobile.assignments.team.shared') : t('mobile.assignments.team.noneBody')}</Text>
      )}
    </Card>
  );
}
