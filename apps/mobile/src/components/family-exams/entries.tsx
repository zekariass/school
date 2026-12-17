import { router } from 'expo-router';
import { useTranslations } from 'use-intl';

import { useChildExamsOffered } from '@/lib/family-exams/queries';

/**
 * "Exams" on a guardian's child page: the link allows academics and one of the child's schools answered a one-item read of the
 * exam list with an exam (exams off, or none scheduled, offers nothing).
 */
export function useChildExamTile(child: { studentId: string; givenName: string; permissions: { canViewAcademics: boolean }; schools: readonly { schoolId: string; status?: string }[] } | undefined) {
  const t = useTranslations();
  const offered = useChildExamsOffered(child);
  if (!child || !offered) return null;
  return {
    key: 'exams',
    label: t('mobile.familyExams.open', { name: child.givenName }),
    icon: { ios: 'doc.text', android: 'assignment' } as const,
    tone: 'warning' as const,
    onPress: () => router.push({ pathname: '/family-exams/[studentId]', params: { studentId: child.studentId } }),
  };
}
