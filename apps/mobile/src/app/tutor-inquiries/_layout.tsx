import { Stack } from 'expo-router';
import { useTranslations } from 'use-intl';

import { HeaderBack } from '@/components/header-back';
import { useStackHeader } from '@/components/use-stack-header';

/**
 * Contacting a tutor: the inquiry list, one conversation, the first message to a tutor and the block list. A notification can open
 * the conversation first, so each screen has its own back button. Titles are fixed: no name of a tutor or a child in a header.
 * Nothing here is persisted.
 */
export default function TutorInquiriesStack() {
  const t = useTranslations();
  const header = useStackHeader();
  return (
    <Stack screenOptions={{ ...header, title: '', headerLeft: () => <HeaderBack /> }}>
      <Stack.Screen name="index" options={{ title: t('mobile.tutorInquiries.title') }} />
      <Stack.Screen name="[inquiryId]" options={{ title: t('mobile.tutorInquiries.conversation.title') }} />
      <Stack.Screen name="new/[tutorId]" options={{ title: t('mobile.tutorInquiries.start.title') }} />
      <Stack.Screen name="blocked" options={{ title: t('mobile.tutorInquiries.blocks.title') }} />
    </Stack>
  );
}
