import { Stack } from 'expo-router';
import { useTranslations } from 'use-intl';

import { HeaderBack } from '@/components/header-back';
import { useStackHeader } from '@/components/use-stack-header';

/** A student's quizzes: the list, one attempt and the released review. Titles are fixed: no quiz name in a header. */
export default function QuizzesStack() {
  const t = useTranslations();
  const header = useStackHeader();
  return (
    <Stack screenOptions={{ ...header, title: '', headerLeft: () => <HeaderBack /> }}>
      <Stack.Screen name="mine" options={{ title: t('family.quizzes.title') }} />
      <Stack.Screen name="attempt/[attemptId]" options={{ title: t('family.quizzes.title') }} />
      <Stack.Screen name="review/[quizId]" options={{ title: t('family.quizzes.title') }} />
    </Stack>
  );
}
