import { useMemo } from 'react';
import { useTranslations } from 'use-intl';

import { studentRefs } from '@/lib/assignments/model';
import { useMe } from '@/lib/auth/use-me';
import { classOffersProgress } from '@/lib/curriculum/model';
import { useCapabilities, useGuardianProgressOffered, useStudentProgressOffered } from '@/lib/curriculum/queries';

import { EntryCard } from '../grading/entry-card';

/**
 * "My progress" on a student's home screen. It shows only when `GET .../curriculum/capabilities` of one of the student's schools
 * answered that the curriculum is on, so a school that has not turned it on shows nothing.
 */
export function MyProgressEntry() {
  const t = useTranslations();
  const me = useMe();
  const schoolIds = useMemo(() => studentRefs(me.data?.memberships).map((ref) => ref.schoolId), [me.data?.memberships]);
  const offered = useStudentProgressOffered(schoolIds);
  if (!offered) return null;
  return <EntryCard title={t('mobile.curriculum.entry.title')} body={t('mobile.curriculum.entry.body')} icon={{ ios: 'chart.bar.fill', android: 'bar_chart' }} href="/progress" />;
}

/**
 * Whether a guardian's child page offers the child's progress: the link allows viewing academics and one of the child's schools
 * answered a read of the child's levels (a school without the feature answers 403 and offers nothing).
 */
export function useChildHasProgress(child: { studentId: string; permissions: { canViewAcademics: boolean }; schools: readonly { schoolId: string }[] } | undefined): boolean {
  const targets = child?.permissions.canViewAcademics ? child.schools.map((school) => ({ schoolId: school.schoolId, studentId: child.studentId })) : [];
  return useGuardianProgressOffered(targets);
}

/**
 * Whether a class page offers "Learning progress" to its teacher: an active class the person teaches, in a school whose
 * capabilities say the curriculum is on and that the person may browse. Nothing is offered until the API answered.
 */
export function useClassProgressTile(cls: { schoolId: string; role: string; status: string } | undefined): boolean {
  const capabilities = useCapabilities(cls?.role === 'TEACHER' ? cls.schoolId : undefined);
  return classOffersProgress(cls, capabilities.data);
}
