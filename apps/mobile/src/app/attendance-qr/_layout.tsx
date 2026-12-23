import { Stack } from 'expo-router';
import { useTranslations } from 'use-intl';

import { HeaderBack } from '@/components/header-back';
import { useStackHeader } from '@/components/use-stack-header';

/**
 * QR check-in outside a class: a student or staff member scanning the class or staff code, a manager showing the staff code
 * and scanning staff cards. Every screen has its own back button (it is a stack above the role tabs).
 */
export default function AttendanceQrStack() {
  const t = useTranslations();
  const header = useStackHeader();
  return (
    <Stack screenOptions={{ ...header, title: '', headerLeft: () => <HeaderBack /> }}>
      <Stack.Screen name="scan" options={{ headerTitle: '', title: t('mobile.attendanceQr.checkIn.title') }} />
      <Stack.Screen name="staff-code" options={{ headerTitle: '', title: t('mobile.attendanceQr.staffCode.title') }} />
      <Stack.Screen name="staff-cards" options={{ headerTitle: '', title: t('mobile.attendanceQr.staffCards.title') }} />
    </Stack>
  );
}
