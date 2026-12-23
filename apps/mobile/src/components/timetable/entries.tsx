import { useTranslations } from 'use-intl';

import { useCapabilitiesOf, useTimetableSchools } from '@/lib/timetable/queries';

import { EntryCard } from '../grading/entry-card';

/**
 * "My lessons" for a teacher (Classes tab) or a student (home): a card that shows only when one of the person's schools has the
 * timetable switched on (the capabilities say so; it ships off). There is no timetable tab: each role already has its tabs.
 */
export function MyLessonsEntry() {
  const t = useTranslations();
  const { schools } = useTimetableSchools();
  if (schools.length === 0) return null;
  return (
    <EntryCard
      title={t('mobile.timetable.entry.title')}
      body={t('mobile.timetable.entry.body')}
      icon={{ ios: 'calendar.badge.clock', android: 'calendar_clock' }}
      href="/timetable"
    />
  );
}

/**
 * Whether a guardian's child page offers the child's lessons: the link allows viewing academics and one of the child's schools has
 * the timetable on (both from the API; the lessons themselves are asked again with the child's id).
 */
export function useChildHasTimetable(child: { permissions: { canViewAcademics: boolean }; schools: readonly { schoolId: string; schoolName: string }[] } | undefined): boolean {
  const refs = child?.permissions.canViewAcademics ? child.schools.map((school) => ({ id: school.schoolId, name: school.schoolName })) : [];
  const { capabilities } = useCapabilitiesOf(refs);
  return refs.some((school) => capabilities.get(school.id)?.enabled === true);
}
