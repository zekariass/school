import { Stack } from 'expo-router';
import { useTranslations } from 'use-intl';

import { useStackHeader } from '@/components/use-stack-header';

/**
 * The online classroom of a lesson. The title is a fixed word (never a tutor's or a child's name). There is no back button and no
 * swipe back: the room's own Leave button ends the seat, and any other way out of the screen ends it too (`room/realtime-room.tsx`).
 */
export default function TutorClassroomStack() {
  const t = useTranslations();
  const header = useStackHeader();
  return <Stack screenOptions={{ ...header, title: t('mobile.lessons.classroom.title'), headerBackVisible: false, gestureEnabled: false }} />;
}
