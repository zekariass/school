import { Stack } from 'expo-router';
import { useTranslations } from 'use-intl';

import { HeaderBack } from '@/components/header-back';
import { useStackHeader } from '@/components/use-stack-header';

/** The Tutors area for adults: the four segments (find, group classes, saved, my children) and one profile. Titles are fixed: no tutor's name in a header. */
export default function TutorDirectoryStack() {
  const t = useTranslations();
  const header = useStackHeader();
  return <Stack screenOptions={{ ...header, title: t('mobile.tutoring.title'), headerLeft: () => <HeaderBack /> }} />;
}
