import { Stack } from 'expo-router';
import { useTranslations } from 'use-intl';

import { HeaderBack } from '@/components/header-back';
import { useStackHeader } from '@/components/use-stack-header';

/** A student's exams: the list and one exam. Titles are fixed: no exam name in a header. */
export default function ExamsStack() {
  const t = useTranslations();
  const header = useStackHeader();
  return (
    <Stack screenOptions={{ ...header, title: '', headerLeft: () => <HeaderBack /> }}>
      <Stack.Screen name="mine" options={{ headerTitle: '', title: t('mobile.exams.title') }} />
      <Stack.Screen name="sitting/[sittingId]" options={{ title: t('mobile.exams.title') }} />
    </Stack>
  );
}
