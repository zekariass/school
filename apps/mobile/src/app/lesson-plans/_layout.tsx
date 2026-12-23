import { Stack } from 'expo-router';
import { useTranslations } from 'use-intl';

import { HeaderBack } from '@/components/header-back';
import { useStackHeader } from '@/components/use-stack-header';

/**
 * The lesson plans above the tabs (there is no lesson-plans tab: the teacher's tabs are already five at most): the list and one
 * plan. A notification can open a plan first, so each screen has its own back button.
 */
export default function LessonPlansStack() {
  const t = useTranslations();
  const header = useStackHeader();
  return (
    <Stack screenOptions={{ ...header, title: '', headerLeft: () => <HeaderBack /> }}>
      <Stack.Screen name="index" options={{ headerTitle: '', title: t('mobile.lessonPlans.title') }} />
      <Stack.Screen name="new" options={{ title: t('mobile.lessonPlans.newPlan.title') }} />
      <Stack.Screen name="[planId]"options={{ title: t('mobile.lessonPlans.plan.title') }} />
    </Stack>
  );
}
