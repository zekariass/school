import { useMemo } from 'react';
import { useTranslations } from 'use-intl';

import { studentRefs } from '@/lib/assignments/model';
import { useMe } from '@/lib/auth/use-me';
import { useDocumentsOffered } from '@/lib/reportcards/queries';

import { EntryCard } from '../grading/entry-card';

/**
 * "Report cards and transcripts" on a student's profile. It shows only after the API answered the list of documents of one of
 * the student's schools (a school that has not turned the feature on answers 403 and shows nothing).
 */
export function MyDocumentsEntry() {
  const t = useTranslations();
  const me = useMe();
  const targets = useMemo(() => studentRefs(me.data?.memberships).map((ref) => ({ schoolId: ref.schoolId, studentId: undefined })), [me.data?.memberships]);
  const offered = useDocumentsOffered(targets);
  if (!offered) return null;
  return <EntryCard title={t('mobile.reportcards.entry.title')} body={t('mobile.reportcards.entry.body')} icon={{ ios: 'doc.text', android: 'description' }} href="/documents" />;
}

/**
 * Whether a guardian's child page offers the child's documents: the link allows viewing academics and one of the child's schools
 * answered the list of documents.
 */
export function useChildHasDocuments(child: { studentId: string; permissions: { canViewAcademics: boolean }; schools: readonly { schoolId: string }[] } | undefined): boolean {
  const targets = child?.permissions.canViewAcademics ? child.schools.map((school) => ({ schoolId: school.schoolId, studentId: child.studentId })) : [];
  return useDocumentsOffered(targets);
}
