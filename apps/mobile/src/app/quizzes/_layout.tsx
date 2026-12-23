import { Stack } from 'expo-router';
import { useTranslations } from 'use-intl';

import { HeaderBack } from '@/components/header-back';
import { useStackHeader } from '@/components/use-stack-header';

/** Quizzes: a student's list, one attempt and the released review; a guardian's list for a child. Titles are fixed: no quiz name in a header. */
export default function QuizzesStack() {
  const t = useTranslations();
  const header = useStackHeader();
  return (
    <Stack screenOptions={{ ...header, title: '', headerLeft: () => <HeaderBack /> }}>
      <Stack.Screen name="child/[studentId]" options={{ headerTitle: '', title: t('family.quizzes.title') }} />
      <Stack.Screen name="mine" options={{ headerTitle: '', title: t('family.quizzes.title') }} />
      <Stack.Screen name="attempt/[attemptId]" options={{ title: t('family.quizzes.title') }} />
      <Stack.Screen name="review/[quizId]" options={{ headerTitle: '', title: t('family.quizzes.title') }} />
    </Stack>
  );
}
