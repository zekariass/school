import { Stack } from 'expo-router';
import { useTranslations } from 'use-intl';

import { HeaderBack } from '@/components/header-back';
import { useStackHeader } from '@/components/use-stack-header';

/**
 * The assignments: a student's own work, a guardian's page for one child, a teacher's class list and one assignment. A stack above
 * the tabs of every role (there is no assignments tab: a notification can open an assignment first, so every screen has its own
 * back button).
 */
export default function AssignmentsStack() {
  const t = useTranslations();
  const header = useStackHeader();
  return (
    <Stack screenOptions={{ ...header, title: '', headerLeft: () => <HeaderBack /> }}>
      <Stack.Screen name="mine" options={{ headerTitle: '', title: t('mobile.assignments.mine.title') }} />
      <Stack.Screen name="child/[studentId]" options={{ headerTitle: '', title: t('mobile.assignments.child.title') }} />
      <Stack.Screen name="class/[classId]" options={{ headerTitle: '', title: t('mobile.assignments.class.title') }} />
      <Stack.Screen name="item/[assignmentId]" options={{ headerTitle: '', title: t('mobile.assignments.item.title') }} />
    </Stack>
  );
}
