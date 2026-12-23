import { Stack } from 'expo-router';
import { useTranslations } from 'use-intl';

import { HeaderBack } from '@/components/header-back';
import { useStackHeader } from '@/components/use-stack-header';

/**
 * The timetable views above the tabs (there is no timetable tab: every role already has its tabs): "my lessons" and one class's
 * week. A notification can open either first, so each screen has its own back button.
 */
export default function TimetableStack() {
  const t = useTranslations();
  const header = useStackHeader();
  return (
    <Stack screenOptions={{ ...header, title: '', headerLeft: () => <HeaderBack /> }}>
      <Stack.Screen name="index" options={{ headerTitle: '', title: t('mobile.timetable.title') }} />
      <Stack.Screen name="classes/[classId]" options={{ headerTitle: '', title: t('mobile.timetable.classTitle') }} />
    </Stack>
  );
}
