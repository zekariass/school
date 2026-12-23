import { Stack } from 'expo-router';
import { useTranslations } from 'use-intl';

import { HeaderBack } from '@/components/header-back';
import { useStackHeader } from '@/components/use-stack-header';

/**
 * Issued report cards and transcripts: what a student or guardian reads. A stack above the tabs of every role (there is no tab
 * for it, and a notification can open the screen first, so it has its own back button). The title is fixed: no name, school,
 * class or serial number.
 */
export default function DocumentsStack() {
  const t = useTranslations();
  const header = useStackHeader();
  return (
    <Stack screenOptions={{ ...header, title: '', headerLeft: () => <HeaderBack /> }}>
      <Stack.Screen name="index" options={{ headerTitle: '', title: t('mobile.reportcards.title') }} />
    </Stack>
  );
}
