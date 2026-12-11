import { useLocalSearchParams } from 'expo-router';

import { LessonDetail } from '@/components/lessons/lesson-detail';
import { DirectoryGate } from '@/components/tutor-directory/gate';
import { NothingHere } from '@/components/tutor-directory/states';
import { Screen } from '@/components/ui';
import { isUuid } from '@/lib/lessons/rules';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** One lesson of the family: its status, the pay step, Join, Cancel and Dispute. The route holds the booking id only (checked, else "nothing here"). */
export default function LessonScreen() {
  const { spacing } = useAppTheme();
  const { bookingId } = useLocalSearchParams<{ bookingId: string }>();
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <DirectoryGate>{() => (isUuid(bookingId) ? <LessonDetail key={bookingId} bookingId={bookingId} /> : <NothingHere />)}</DirectoryGate>
    </Screen>
  );
}
