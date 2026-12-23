import { Stack } from 'expo-router';
import { useTranslations } from 'use-intl';

import { HeaderBack } from '@/components/header-back';
import { useStackHeader } from '@/components/use-stack-header';

/**
 * Grading: the published results a student or guardian reads, and a teacher's marks of a class. A stack above the tabs of every
 * role (there is no tab for it, and a notification can open a screen first, so every screen has its own back button). Titles are
 * fixed: no name, subject or mark.
 */
export default function GradingStack() {
  const t = useTranslations();
  const header = useStackHeader();
  return (
    <Stack screenOptions={{ ...header, title: '', headerLeft: () => <HeaderBack /> }}>
      <Stack.Screen name="results" options={{ headerTitle: '', title: t('family.grading.title') }} />
      <Stack.Screen name="class/[classId]" options={{ headerTitle: '', title: t('mobile.grading.teacher.title') }} />
      <Stack.Screen name="assessment/[assessmentId]" options={{ headerTitle: '', title: t('mobile.grading.teacher.assessment') }} />
    </Stack>
  );
}
