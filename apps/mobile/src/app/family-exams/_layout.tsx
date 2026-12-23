import { Stack } from 'expo-router';
import { useTranslations } from 'use-intl';

import { HeaderBack } from '@/components/header-back';
import { useStackHeader } from '@/components/use-stack-header';

/** A guardian's view of a child's exams. The title is fixed: no exam name in a header. */
export default function FamilyExamsStack() {
  const t = useTranslations();
  const header = useStackHeader();
  return (
    <Stack screenOptions={{ ...header, title: '', headerLeft: () => <HeaderBack /> }}>
      <Stack.Screen name="[studentId]" options={{ headerTitle: '', title: t('mobile.familyExams.title') }} />
    </Stack>
  );
}
