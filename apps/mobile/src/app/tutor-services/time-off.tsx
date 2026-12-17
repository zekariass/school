import { TimeOffView } from '@/components/tutor-services/time-off-view';
import { TutorGate } from '@/components/tutor-services/tutor-gate';
import { Screen } from '@/components/ui';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** "Time off": days or hours when nobody can book this tutor (`/tutors/me/availability/exceptions`). */
export default function TimeOff() {
  const { spacing } = useAppTheme();
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <TutorGate>{() => <TimeOffView />}</TutorGate>
    </Screen>
  );
}
