import { Stack } from 'expo-router';
import { useTranslations } from 'use-intl';

import { HeaderBack } from '@/components/header-back';
import { useStackHeader } from '@/components/use-stack-header';

/** The tutor directory for parents: search and one profile. Titles are fixed: no tutor's name in a header. */
export default function TutorDirectoryStack() {
  const t = useTranslations();
  const header = useStackHeader();
  return <Stack screenOptions={{ ...header, title: t('tutorDirectory.title'), headerLeft: () => <HeaderBack /> }} />;
}
