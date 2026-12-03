import { useMemo } from 'react';
import { useTranslations } from 'use-intl';

import { studentRefs } from '@/lib/assignments/model';
import { useMe } from '@/lib/auth/use-me';
import { useResultsOffered } from '@/lib/grading/queries';

import { EntryCard } from './entry-card';

/**
 * "My results" on a student's home screen. It shows only when `GET .../grading/capabilities` of one of the student's schools
 * answered that grading is on for them, so a school that has not turned it on shows nothing.
 */
export function MyResultsEntry() {
  const t = useTranslations();
  const me = useMe();
  const schoolIds = useMemo(() => studentRefs(me.data?.memberships).map((ref) => ref.schoolId), [me.data?.memberships]);
  const offered = useResultsOffered(schoolIds, 'student');
  if (!offered) return null;
  return <EntryCard title={t('mobile.grading.entry.title')} body={t('mobile.grading.entry.body')} icon={{ ios: 'graduationcap', android: 'school' }} href="/grading/results" />;
}

/**
 * Whether a guardian's child page offers the child's results: the link allows viewing academics and the capabilities of one of
 * the child's schools answered that grading is on for a guardian.
 */
export function useChildHasResults(child: { permissions: { canViewAcademics: boolean }; schools: readonly { schoolId: string }[] } | undefined): boolean {
  const schoolIds = child?.permissions.canViewAcademics ? child.schools.map((school) => school.schoolId) : [];
  return useResultsOffered(schoolIds, 'guardian');
}
