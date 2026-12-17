import { useLocalSearchParams } from 'expo-router';

import { ClassroomView, type Seat } from '@/components/lessons/classroom-view';
import { NothingHere } from '@/components/tutor-directory/states';
import { Screen } from '@/components/ui';
import { isUuid } from '@/lib/groups/rules';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * The classroom of one group class session: the lessons' classroom screen in its group form (host-centred, D64). The route holds the
 * session id and, as a plain flag, which seat is asked for: `host=1` for the tutor, `watch=1` for an adult who watches (they only decide
 * the seat asked for and where Back leads; the API gives the seat and may refuse it, and decides what the seat sees). Nothing else is
 * in the route: never a name, a token or a room.
 */
export default function GroupClassroomScreen() {
  const { spacing } = useAppTheme();
  const { sessionId, host, watch } = useLocalSearchParams<{ sessionId: string; host?: string; watch?: string }>();
  const seat: Seat = host === '1' ? 'tutor' : watch === '1' ? 'watch' : 'family';
  return (
    <Screen edges={['bottom']} contentStyle={{ gap: spacing[4], flex: 1 }}>
      {isUuid(sessionId) ? <ClassroomView key={sessionId} bookingId={sessionId} seat={seat} group /> : <NothingHere />}
    </Screen>
  );
}
