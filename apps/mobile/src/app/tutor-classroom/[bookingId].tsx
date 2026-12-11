import { useLocalSearchParams } from 'expo-router';

import { ClassroomView, type Seat } from '@/components/lessons/classroom-view';
import { NothingHere } from '@/components/tutor-directory/states';
import { Screen } from '@/components/ui';
import { isUuid } from '@/lib/lessons/rules';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * The classroom of one lesson. The route holds the booking id and, as a plain flag, which seat is asked for: `host=1` for the tutor,
 * `watch=1` for an adult who watches (they only decide the seat asked for and where Back leads; the API gives the seat and may
 * refuse it). Nothing else is in the route: never a name, a token or a room.
 */
export default function ClassroomScreen() {
  const { spacing } = useAppTheme();
  const { bookingId, host, watch } = useLocalSearchParams<{ bookingId: string; host?: string; watch?: string }>();
  const seat: Seat = host === '1' ? 'tutor' : watch === '1' ? 'watch' : 'family';
  return (
    <Screen edges={['bottom']} contentStyle={{ gap: spacing[4], flex: 1 }}>
      {isUuid(bookingId) ? <ClassroomView key={bookingId} bookingId={bookingId} seat={seat} /> : <NothingHere />}
    </Screen>
  );
}
