import { Stack } from 'expo-router';
import { useTranslations } from 'use-intl';

import { HeaderBack } from '@/components/header-back';
import { useStackHeader } from '@/components/use-stack-header';

/** A tutor's own services and time off. Titles are fixed words. */
export default function TutorServicesStack() {
  const t = useTranslations();
  const header = useStackHeader();
  return (
    <Stack screenOptions={{ ...header, title: t('mobile.tutorServices.title'), headerLeft: () => <HeaderBack /> }}>
      <Stack.Screen name="index" />
      <Stack.Screen name="lessons" />
      <Stack.Screen name="wallet" />
      <Stack.Screen name="reviews" />
      <Stack.Screen name="verification" />
      <Stack.Screen name="time-off" options={{ title: t('mobile.tutorServices.timeOff.title') }} />
    </Stack>
  );
}
