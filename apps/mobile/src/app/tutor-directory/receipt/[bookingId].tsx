import { useLocalSearchParams } from 'expo-router';

import { ReceiptView } from '@/components/lessons/receipt-view';
import { DirectoryGate } from '@/components/tutor-directory/gate';
import { NothingHere } from '@/components/tutor-directory/states';
import { Screen } from '@/components/ui';
import { isUuid } from '@/lib/lessons/rules';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** The receipt of one paid lesson (`GET /tutoring/bookings/{id}/receipt`). The route holds the booking id only (checked, else "nothing here"). */
export default function LessonReceiptScreen() {
  const { spacing } = useAppTheme();
  const { bookingId } = useLocalSearchParams<{ bookingId: string }>();
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <DirectoryGate>{() => (isUuid(bookingId) ? <ReceiptView key={bookingId} bookingId={bookingId} /> : <NothingHere />)}</DirectoryGate>
    </Screen>
  );
}
