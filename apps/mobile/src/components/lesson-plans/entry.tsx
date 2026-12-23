import { useTranslations } from 'use-intl';

import { useLessonPlanSchools } from '@/lib/lesson-plans/queries';

import { EntryCard } from '../grading/entry-card';

/**
 * "Lesson plans" for a teacher (Classes tab): a card that shows only when one of the person's schools has lesson planning on and
 * the API says they write plans or may decide them (it ships off). It is a stack screen above the tabs, not a tab: every role
 * already has its (at most five) tabs.
 */
export function LessonPlansEntry() {
  const t = useTranslations();
  const { schools } = useLessonPlanSchools();
  if (schools.length === 0) return null;
  return (
    <EntryCard
      title={t('mobile.lessonPlans.entry.title')}
      body={t('mobile.lessonPlans.entry.body')}
      icon={{ ios: 'list.clipboard.fill', android: 'assignment' }}
      href="/lesson-plans"
    />
  );
}
