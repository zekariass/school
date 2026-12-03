import { Stack } from 'expo-router';
import { useTranslations } from 'use-intl';

import { HeaderBack } from '@/components/header-back';
import { useStackHeader } from '@/components/use-stack-header';

/**
 * Grading: the published results a student or guardian reads. A stack above the tabs of every role (there is no tab for it, and
 * a notification can open a screen first, so every screen has its own back button). Titles are fixed: no name, subject or mark.
 */
export default function GradingStack() {
  const t = useTranslations();
  const header = useStackHeader();
  return (
    <Stack screenOptions={{ ...header, title: '', headerLeft: () => <HeaderBack /> }}>
      <Stack.Screen name="results" options={{ title: t('family.grading.title') }} />
    </Stack>
  );
}
