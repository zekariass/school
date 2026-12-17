import { useMemo } from 'react';
import { useTranslations } from 'use-intl';

import { EntryCard } from '@/components/grading/entry-card';
import { studentRefs } from '@/lib/assignments/model';
import { useMe } from '@/lib/auth/use-me';
import { useExamsOffered } from '@/lib/exams/queries';

/**
 * "Exams" on a student's home screen: only when a one-item read of the exam list of one of the student's schools answered with
 * an exam (exams switched off, or none scheduled, offers nothing).
 */
export function MyExamsEntry() {
  const t = useTranslations();
  const me = useMe();
  const schoolIds = useMemo(() => studentRefs(me.data?.memberships).map((ref) => ref.schoolId), [me.data?.memberships]);
  const offered = useExamsOffered(schoolIds);
  if (!offered) return null;
  return <EntryCard title={t('mobile.exams.entry.title')} body={t('mobile.exams.entry.body')} icon={{ ios: 'doc.text', android: 'assignment' }} href="/exams/mine" />;
}
