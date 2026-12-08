import { router } from 'expo-router';
import { useMemo } from 'react';
import { useTranslations } from 'use-intl';

import { EntryCard } from '@/components/grading/entry-card';
import { useChildHasResults } from '@/components/grading/entries';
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

/**
 * "Quizzes" on a guardian's child page: the link allows academics and the grading capabilities (which carry the quizzes) of one
 * of the child's schools answered that the feature is on for a guardian.
 */
export function useChildQuizTile(child: { studentId: string; givenName: string; permissions: { canViewAcademics: boolean }; schools: readonly { schoolId: string }[] } | undefined) {
  const t = useTranslations();
  const offered = useChildHasResults(child);
  if (!child || !offered) return null;
  return {
    key: 'quizzes',
    label: t('mobile.quizzes.guardian.open', { name: child.givenName }),
    icon: { ios: 'questionmark.circle', android: 'quiz' } as const,
    tone: 'info' as const,
    onPress: () => router.push({ pathname: '/quizzes/child/[studentId]', params: { studentId: child.studentId } }),
  };
}
