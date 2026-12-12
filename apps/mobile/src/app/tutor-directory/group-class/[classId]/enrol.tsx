import { useLocalSearchParams } from 'expo-router';

import { EnrolView } from '@/components/groups/enrol-view';
import { DirectoryGate } from '@/components/tutor-directory/gate';
import { NothingHere } from '@/components/tutor-directory/states';
import { Screen } from '@/components/ui';
import { parseEnrolParams } from '@/lib/groups/rules';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * Confirm an enrolment. The route holds two ids and nothing else: the class and the weekly time (checked, else "nothing here" and no
 * request is made). Never a name, a child, a price or a time.
 */
export default function EnrolScreen() {
  const { spacing } = useAppTheme();
  const { classId, section } = useLocalSearchParams<{ classId: string; section?: string }>();
  const link = parseEnrolParams({ classId, section });
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <DirectoryGate>{() => (link ? <EnrolView key={`${link.classId}:${link.sectionId}`} classId={link.classId} sectionId={link.sectionId} /> : <NothingHere />)}</DirectoryGate>
    </Screen>
  );
}
