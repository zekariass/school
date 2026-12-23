import { useMemo } from 'react';
import { useTranslations } from 'use-intl';

import { studentRefs } from '@/lib/assignments/model';
import { useAnyAssignmentsAvailable } from '@/lib/assignments/queries';
import { useMe } from '@/lib/auth/use-me';

import { EntryCard } from '../grading/entry-card';

/**
 * "My work" on a student's home screen (there is no assignments tab: five tabs at most). The card shows only after the API
 * answered for one of the student's schools, so a school that has not turned assignments on shows nothing.
 */
export function MyWorkEntry() {
  const t = useTranslations();
  const me = useMe();
  const refs = useMemo(() => studentRefs(me.data?.memberships), [me.data?.memberships]);
  const available = useAnyAssignmentsAvailable(refs);
  if (!available) return null;
  return (
    <EntryCard
      title={t('mobile.assignments.entry.title')}
      body={t('mobile.assignments.entry.body')}
      icon={{ ios: 'checklist', android: 'assignment' }}
      href="/assignments/mine"
    />
  );
}

/**
 * Whether a guardian's child page offers the child's work: the link allows viewing academics and one of the child's schools has
 * assignments on (the API answered the one-item read).
 */
export function useChildHasAssignments(child: { studentId: string; permissions: { canViewAcademics: boolean }; schools: readonly { schoolId: string }[] } | undefined): boolean {
  const targets = child?.permissions.canViewAcademics ? child.schools.map((school) => ({ schoolId: school.schoolId, studentId: child.studentId })) : [];
  return useAnyAssignmentsAvailable(targets);
}
