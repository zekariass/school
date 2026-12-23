import { Stack } from 'expo-router';
import { useTranslations } from 'use-intl';

import { HeaderBack } from '@/components/header-back';
import { useStackHeader } from '@/components/use-stack-header';

/**
 * Curriculum progress (M16): the levels a teacher recorded for a student (their own, or a guardian's child), and a teacher's
 * view of one class. A stack above the tabs of every role (there is no tab for it), so every screen has its own back button.
 * Titles are fixed: no name, school, class or objective.
 */
export default function ProgressStack() {
  const t = useTranslations();
  const header = useStackHeader();
  return (
    <Stack screenOptions={{ ...header, title: '', headerLeft: () => <HeaderBack /> }}>
      <Stack.Screen name="index" options={{ headerTitle: '', title: t('mobile.curriculum.title') }} />
      <Stack.Screen name="class/[classId]" options={{ headerTitle: '', title: t('mobile.curriculum.title') }} />
    </Stack>
  );
}
