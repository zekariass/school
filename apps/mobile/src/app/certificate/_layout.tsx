import { Stack } from 'expo-router';
import { useTranslations } from 'use-intl';

import { HeaderBack } from '@/components/header-back';
import { useStackHeader } from '@/components/use-stack-header';

/**
 * Badge certificates: one student's, opened from the badges of a student's or child's points. A stack above the tabs of every
 * role. The title is fixed: no name, school or badge.
 */
export default function CertificateStack() {
  const t = useTranslations();
  const header = useStackHeader();
  return (
    <Stack screenOptions={{ ...header, title: '', headerLeft: () => <HeaderBack /> }}>
      <Stack.Screen name="[schoolId]/[studentId]/[badgeId]" options={{ title: t('mobile.certificates.title') }} />
    </Stack>
  );
}
