import { useMemo } from 'react';
import { useTranslations } from 'use-intl';

import { EntryCard } from '@/components/grading/entry-card';
import { studentRefs } from '@/lib/assignments/model';
import { useMe } from '@/lib/auth/use-me';
import { useResultsOffered } from '@/lib/grading/queries';

/**
 * "Quizzes" on a student's home screen: only when the grading capabilities of one of the student's schools answered that the
 * feature (which carries the quizzes) is on for them.
 */
export function MyQuizzesEntry() {
  const t = useTranslations();
  const me = useMe();
  const schoolIds = useMemo(() => studentRefs(me.data?.memberships).map((ref) => ref.schoolId), [me.data?.memberships]);
  const offered = useResultsOffered(schoolIds, 'student');
  if (!offered) return null;
  return <EntryCard title={t('mobile.quizzes.entry.title')} body={t('mobile.quizzes.entry.body')} icon={{ ios: 'questionmark.circle', android: 'quiz' }} href="/quizzes/mine" />;
}
